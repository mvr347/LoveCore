package dev.lovelace.lovecore.content;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContentTest {

    @TempDir
    Path dir;

    private void file(String path, String text) throws IOException {
        Path file = dir.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private void png(String path, int size) throws IOException {
        Path file = dir.resolve(path);
        Files.createDirectories(file.getParent());
        ImageIO.write(new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB), "png", file.toFile());
    }

    /** The shapes the owner's ItemsAdder folder uses: flat textures, potion, attributes, item_model, model_path, fonts. */
    private ContentSet pack() throws IOException {
        file("core/configs/items.yml", """
                info:
                  namespace: voidcore
                items:
                  copper_coin:
                    name: "&6Медная монета"
                    resource:
                      material: COPPER_INGOT
                      generate: true
                      textures:
                        - item/coin.png
                  magnet_potion:
                    name: "Зелье"
                    resource:
                      material: POTION
                      textures: [item/coin]
                    potion:
                      color: 0, 235, 235
                  iron_dagger:
                    resource:
                      material: IRON_SWORD
                      textures: [item/coin]
                    attribute_modifiers:
                      mainhand:
                        attackDamage: 4.5
                  waystone_1:
                    material: PAPER
                    item_model: voidcore:waystone_1
                  siege_camp:
                    display_name: "Лагерь"
                    resource:
                      material: PAPER
                      model_path: siege/camp
                  broken:
                    resource:
                      material: PAPER
                      textures: [item/absent]
                  off:
                    enabled: false
                font_images:
                  stats_menu:
                    path: font/menu.png
                  copper_coin:
                    path: font/coin.png
                    scale_ratio: 9
                    y_position: 8
                """);
        file("core/configs/bad.yml", "items: [unclosed");
        png("core/resourcepack/assets/voidcore/textures/item/coin.png", 16);
        png("core/resourcepack/assets/voidcore/textures/font/menu.png", 256);
        png("core/resourcepack/assets/voidcore/textures/font/coin.png", 16);
        file("core/resourcepack/assets/voidcore/items/waystone_1.json", "{\"model\":{}}");
        file("core/resourcepack/assets/voidcore/models/siege/camp.json", "{\"elements\":[]}");
        file("core/resourcepack/assets/voidcore/models/Bad Name.json", "{}");
        return ContentParser.load(dir);
    }

    private static Map<String, byte[]> unzip(byte[] zip) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                out.put(e.getName(), in.readAllBytes());
            }
        }
        return out;
    }

    private static JsonObject json(Map<String, byte[]> files, String name) {
        assertNotNull(files.get(name), name);
        return JsonParser.parseString(new String(files.get(name), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    @Test
    void readsItemsAdderFilesAndKeepsGoingPastBrokenOnes() throws IOException {
        ContentSet set = pack();
        assertEquals(6, set.items.size());
        assertNull(set.item("off"));
        assertEquals("voidcore:copper_coin", set.item("copper_coin").id());
        assertNull(set.item("other:copper_coin"));
        assertEquals("item/coin", set.item("copper_coin").textures().getFirst());
        assertEquals(0x00EBEB, set.item("magnet_potion").potionColor());
        assertEquals(4.5, set.item("iron_dagger").attributes().get("mainhand").get("attackDamage"));
        assertEquals(1, set.problems.size(), set.problems.toString());
    }

    @Test
    void buildsAPackForBothGameVersions() throws IOException {
        ContentSet set = pack();
        Glyphs glyphs = new Glyphs(Map.of());
        glyphs.assign(set.images.keySet());

        PackBuilder.Result result = PackBuilder.build(set, glyphs, "test");
        Map<String, byte[]> files = unzip(result.zip());

        JsonObject meta = json(files, "pack.mcmeta").getAsJsonObject("pack");
        assertEquals(97, meta.get("min_format").getAsInt());
        assertEquals(104, meta.get("max_format").getAsInt());
        assertEquals("item/handheld", json(files, "assets/voidcore/models/generated/iron_dagger.json")
                .get("parent").getAsString());
        assertTrue(json(files, "assets/voidcore/items/magnet_potion.json").getAsJsonObject("model").has("tints"));
        JsonObject potion = json(files, "assets/voidcore/models/generated/magnet_potion.json").getAsJsonObject("textures");
        assertEquals("minecraft:item/potion_overlay", potion.get("layer0").getAsString());
        assertEquals("voidcore:item/coin", potion.get("layer1").getAsString());
        assertEquals("voidcore:siege/camp", json(files, "assets/voidcore/items/siege_camp.json")
                .getAsJsonObject("model").get("model").getAsString());
        assertTrue(!files.containsKey("assets/voidcore/items/broken.json"));
        assertTrue(!files.containsKey("assets/voidcore/models/Bad Name.json"));
        assertEquals(5, result.items());
        assertEquals(2, result.images());

        var providers = json(files, "assets/minecraft/font/default.json").getAsJsonArray("providers");
        JsonObject menu = providers.get(1).getAsJsonObject();
        assertEquals(256, menu.get("height").getAsInt(), "menu picture is scaled automatically");
        assertEquals(13, menu.get("ascent").getAsInt());
        JsonObject coin = providers.get(2).getAsJsonObject();
        assertEquals(9, coin.get("height").getAsInt());
        assertEquals(8, coin.get("ascent").getAsInt());

        assertEquals(result.sha1(), PackBuilder.build(set, glyphs, "test").sha1(), "same input, same bytes");
        List<String> keys = List.copyOf(meta.keySet());
        assertEquals(keys.stream().sorted().toList(), keys, "keys are sorted, so the bytes survive a restart");
    }

    @Test
    void autoScaleWithoutAnySettings() {
        ImageDef icon = new ImageDef("a", "b", "p", 0, null).fit(32);
        assertEquals(9, icon.height());
        assertEquals(8, icon.ascent());
        ImageDef menu = new ImageDef("a", "b", "p", 0, null).fit(512);
        assertEquals(256, menu.height());
        assertEquals(13, menu.ascent());
    }

    @Test
    void codePointsSurviveNewImages() {
        Glyphs first = new Glyphs(Map.of());
        first.assign(java.util.List.of("a:b"));
        Glyphs second = new Glyphs(first.codepoints());
        second.assign(java.util.List.of("a:aaa", "a:b"));
        assertEquals(first.glyph("a:b"), second.glyph("a:b"));
        assertTrue(!second.glyph("a:aaa").equals(second.glyph("a:b")));
    }

    @Test
    void offsetsAddUpToTheRequestedPixels() {
        Map<String, Integer> advances = Glyphs.advances();
        for (int pixels : new int[] {-8, 0, 1, -177, 1024, 4095}) {
            int sum = Glyphs.offset(pixels).codePoints().map(c -> advances.get(Character.toString(c))).sum();
            assertEquals(pixels, sum);
        }
    }

    @Test
    void replacesKnownTokensAndLeavesTheRest() {
        String out = Glyphs.replace("&7x %img_coin% %img_no% 100%", (name, before) -> name.equals("coin") ? "C" : null);
        assertEquals("&7x C %img_no% 100%", out);
        assertEquals("§a", Glyphs.activeColor("§7text §a more "));
    }

    @Test
    void signsS3UploadsLikeTheAwsSdk() {
        // Reference value produced by botocore S3SigV4Auth for the same request.
        String header = PackHost.authorization("PUT", "/bucket/abc.zip", "s3.example.com", "20261224T120000Z",
                "4862f447f2c7f272fa2f4aaf89dadb3b1ac09105bd5864f8d1a0c9452bb0a226", "auto", "AKIDEXAMPLE", "secretKey");
        assertTrue(header.endsWith("Signature=2f01a1377d5660fe1dbcc26d81537f8caa2915d86afef71b5b20b2368372bd28"), header);
    }

    @Test
    void builtInHostServesOnlyTheCurrentPack() throws Exception {
        int port;
        try (var socket = new java.net.ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        var settings = new PackHost.Settings("self", port, "http://127.0.0.1:" + port, "", "", "", "", "", "", "");
        try (PackHost host = new PackHost(settings); var client = java.net.http.HttpClient.newHttpClient()) {
            String url = host.publish(new byte[] {1, 2, 3}, "abc");
            var ok = client.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(url)).build(),
                    java.net.http.HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, ok.statusCode());
            assertEquals(3, ok.body().length);
            var other = client.send(java.net.http.HttpRequest.newBuilder(
                    java.net.URI.create("http://127.0.0.1:" + port + "/config.yml")).build(),
                    java.net.http.HttpResponse.BodyHandlers.discarding());
            assertEquals(404, other.statusCode());
        }
    }
}
