package dev.lovelace.lovecore.content;

import com.sun.net.httpserver.HttpServer;
import org.bukkit.configuration.ConfigurationSection;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Where players download the pack from: a built-in web server, a fixed external link, an S3 compatible bucket,
 * or nowhere. {@link #publish} returns the download link, or null when the pack is not to be sent.
 */
final class PackHost implements AutoCloseable {

    record Settings(String type, int port, String publicUrl, String externalUrl, String endpoint, String region,
                    String bucket, String accessKey, String secretKey, String s3PublicUrl) {

        static Settings from(ConfigurationSection c) {
            return new Settings(text(c, "host.type", "none").toLowerCase(java.util.Locale.ROOT),
                    c.getInt("host.self.port", 8163), text(c, "host.self.public-url", ""),
                    text(c, "host.external.url", ""), text(c, "host.s3.endpoint", ""),
                    text(c, "host.s3.region", "auto"), text(c, "host.s3.bucket", ""),
                    text(c, "host.s3.access-key", ""), text(c, "host.s3.secret-key", ""),
                    text(c, "host.s3.public-url", ""));
        }

        private static String text(ConfigurationSection c, String key, String fallback) {
            String value = c.getString(key, fallback);
            return value == null ? fallback : value.trim();
        }

        @Override
        public String toString() {
            return "Settings[type=" + type + "]"; // never print the keys
        }
    }

    private record Served(String name, byte[] zip) {}

    private final Settings settings;
    private volatile Served served;
    private HttpServer server;
    private ExecutorService workers;

    PackHost(Settings settings) {
        this.settings = settings;
    }

    Settings settings() {
        return settings;
    }

    /** Blocking: call off the main thread. */
    String publish(byte[] zip, String sha1) throws IOException {
        return switch (settings.type()) {
            case "self" -> serve(zip, sha1);
            case "external" -> require(settings.externalUrl(), "host.external.url");
            case "s3" -> upload(zip, sha1);
            case "none" -> null;
            default -> throw new IOException("host.type должен быть self, external, s3 или none, а не " + settings.type());
        };
    }

    private static String require(String value, String key) throws IOException {
        if (value.isEmpty()) {
            throw new IOException("не заполнен " + key);
        }
        return value;
    }

    private static String join(String base, String name) {
        return base.endsWith("/") ? base + name : base + "/" + name;
    }

    private synchronized String serve(byte[] zip, String sha1) throws IOException {
        String base = require(settings.publicUrl(), "host.self.public-url");
        String name = sha1 + ".zip";
        served = new Served(name, zip);
        if (server == null) {
            HttpServer created = HttpServer.create(new InetSocketAddress(settings.port()), 0);
            workers = Executors.newFixedThreadPool(4, r -> {
                Thread t = new Thread(r, "LoveCore-pack-http");
                t.setDaemon(true);
                return t;
            });
            created.setExecutor(workers);
            created.createContext("/", exchange -> {
                try (exchange) {
                    Served current = served;
                    String method = exchange.getRequestMethod();
                    boolean head = method.equals("HEAD");
                    if (current == null || !(head || method.equals("GET"))
                            || !exchange.getRequestURI().getPath().endsWith("/" + current.name())) {
                        exchange.sendResponseHeaders(404, -1);
                        return;
                    }
                    exchange.getResponseHeaders().set("Content-Type", "application/zip");
                    exchange.sendResponseHeaders(200, head ? -1 : current.zip().length);
                    if (!head) {
                        try (OutputStream body = exchange.getResponseBody()) {
                            body.write(current.zip());
                        }
                    }
                }
            });
            created.start();
            server = created;
        }
        return join(base, name);
    }

    private String upload(byte[] zip, String sha1) throws IOException {
        String endpoint = require(settings.endpoint(), "host.s3.endpoint");
        String bucket = require(settings.bucket(), "host.s3.bucket");
        String publicUrl = require(settings.s3PublicUrl(), "host.s3.public-url");
        require(settings.accessKey(), "host.s3.access-key");
        require(settings.secretKey(), "host.s3.secret-key");
        String name = sha1 + ".zip";
        URI uri = URI.create(join(join(endpoint, bucket), name));
        String date = ZonedDateTime.now(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'"));
        String payload = sha256(zip);
        String host = uri.getPort() < 0 ? uri.getHost() : uri.getHost() + ":" + uri.getPort();
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMinutes(2))
                .header("Authorization", authorization("PUT", uri.getRawPath(), host, date, payload,
                        settings.region(), settings.accessKey(), settings.secretKey()))
                .header("x-amz-date", date)
                .header("x-amz-content-sha256", payload)
                .header("Content-Type", "application/zip")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(zip))
                .build();
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build()) {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new IOException("хранилище ответило " + response.statusCode());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("загрузка прервана", e);
        }
        return join(publicUrl, name);
    }

    /** AWS Signature Version 4 for a request without a query string. */
    static String authorization(String method, String path, String host, String date, String payloadHash,
                                String region, String accessKey, String secretKey) {
        String day = date.substring(0, 8);
        String signed = "host;x-amz-content-sha256;x-amz-date";
        String canonical = method + "\n" + path + "\n\n"
                + "host:" + host + "\nx-amz-content-sha256:" + payloadHash + "\nx-amz-date:" + date + "\n\n"
                + signed + "\n" + payloadHash;
        String scope = day + "/" + region + "/s3/aws4_request";
        String toSign = "AWS4-HMAC-SHA256\n" + date + "\n" + scope + "\n"
                + sha256(canonical.getBytes(StandardCharsets.UTF_8));
        byte[] key = hmac(("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8), day);
        key = hmac(hmac(hmac(key, region), "s3"), "aws4_request");
        return "AWS4-HMAC-SHA256 Credential=" + accessKey + "/" + scope + ", SignedHeaders=" + signed
                + ", Signature=" + HexFormat.of().formatHex(hmac(key, toSign));
    }

    private static byte[] hmac(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public synchronized void close() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
        if (workers != null) {
            workers.shutdownNow();
            workers = null;
        }
        served = null;
    }
}
