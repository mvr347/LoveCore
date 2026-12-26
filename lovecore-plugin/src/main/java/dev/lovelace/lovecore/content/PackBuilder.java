package dev.lovelace.lovecore.content;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Builds the resource pack zip in memory. The same input always gives the same bytes, so the hash only changes
 * when the content does and clients do not download the pack again. No Bukkit calls: safe off the main thread.
 */
final class PackBuilder {

    /** Resource pack formats of Minecraft 26.3 and 26.4. */
    static final int MIN_FORMAT = 97;
    static final int MAX_FORMAT = 104;

    record Result(byte[] zip, String sha1, int items, int images, List<String> problems) {}

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private PackBuilder() {
    }

    static Result build(ContentSet set, Glyphs glyphs, String description) throws IOException {
        List<String> problems = new ArrayList<>(set.problems);
        TreeMap<String, byte[]> files = new TreeMap<>();
        for (ContentSet.Assets assets : set.assets) {
            copy(assets, files, problems);
        }

        files.put("pack.mcmeta", json(Map.of("pack", Map.of(
                "description", description,
                "min_format", MIN_FORMAT,
                "max_format", MAX_FORMAT))));

        int items = 0;
        for (ItemDef item : set.items.values()) {
            if (item(item, files, problems)) {
                items++;
            }
        }
        int images = font(set, glyphs, files, problems);

        byte[] zip = zip(files);
        return new Result(zip, sha1(zip), items, images, problems);
    }

    private static void copy(ContentSet.Assets assets, Map<String, byte[]> files, List<String> problems)
            throws IOException {
        List<Path> sources;
        try (Stream<Path> walk = Files.walk(assets.source())) {
            sources = walk.filter(Files::isRegularFile).sorted().toList();
        }
        for (Path file : sources) {
            String relative = assets.source().relativize(file).toString().replace('\\', '/');
            String name = assets.target() + "/" + relative;
            byte[] data = Files.readAllBytes(file);
            // The client refuses the whole pack over one bad file name, so such files stay out.
            if (!name.matches("[a-z0-9_./-]+")) {
                problems.add("файл пропущен, в имени допустимы только a-z 0-9 _ . -: " + name);
                continue;
            }
            if (name.endsWith(".json") && !validJson(data)) {
                problems.add("файл пропущен, это не JSON: " + name);
                continue;
            }
            if (files.putIfAbsent(name, data) != null) {
                problems.add("файл есть в двух паках, взят первый: " + name);
            }
        }
    }

    private static boolean validJson(byte[] data) {
        try {
            JsonElement parsed = JsonParser.parseString(new String(data, StandardCharsets.UTF_8));
            return parsed.isJsonObject();
        } catch (JsonParseException e) {
            return false;
        }
    }

    /** Adds the item definition (and a model for flat textures). False when the item has no usable look. */
    private static boolean item(ItemDef item, Map<String, byte[]> files, List<String> problems) {
        if (item.modelKey() == null) {
            return true;
        }
        if (item.itemModel() != null) {
            String[] key = split(item.itemModel(), item.namespace());
            if (!key[0].equals("minecraft") && !files.containsKey("assets/" + key[0] + "/items/" + key[1] + ".json")) {
                problems.add(item.id() + ": нет файла items для item_model " + item.itemModel());
                return false;
            }
            return true;
        }
        String definition = "assets/" + item.namespace() + "/items/" + item.name() + ".json";
        if (files.containsKey(definition)) {
            return true; // hand written definition wins over the generated one
        }
        String model;
        if (item.modelPath() != null) {
            String[] key = split(item.modelPath(), item.namespace());
            if (!key[0].equals("minecraft") && !files.containsKey("assets/" + key[0] + "/models/" + key[1] + ".json")) {
                problems.add(item.id() + ": нет модели " + key[0] + ":" + key[1]);
                return false;
            }
            model = key[0] + ":" + key[1];
        } else {
            Map<String, String> layers = new LinkedHashMap<>();
            // Only layer0 is tinted. For a coloured potion that is the vanilla liquid, under the owner's bottle.
            if (item.potionColor() != null && item.material().endsWith("POTION")) {
                layers.put("layer0", "minecraft:item/potion_overlay");
            }
            for (String texture : item.textures()) {
                String[] key = split(texture, item.namespace());
                if (!key[0].equals("minecraft") && !files.containsKey("assets/" + key[0] + "/textures/" + key[1] + ".png")) {
                    problems.add(item.id() + ": нет текстуры " + key[0] + ":" + key[1]);
                    return false;
                }
                layers.put("layer" + layers.size(), key[0] + ":" + key[1]);
            }
            String parent = item.material().matches(".*_(SWORD|AXE|PICKAXE|SHOVEL|HOE)") ? "item/handheld" : "item/generated";
            model = item.namespace() + ":generated/" + item.name();
            files.put("assets/" + item.namespace() + "/models/generated/" + item.name() + ".json",
                    json(Map.of("parent", parent, "textures", layers)));
        }
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("type", "minecraft:model");
        node.put("model", model);
        if (item.potionColor() != null) {
            node.put("tints", List.of(Map.of("type", "minecraft:potion", "default", item.potionColor())));
        }
        files.put(definition, json(Map.of("model", node)));
        return true;
    }

    /** Images and offsets go to the default font, so they work in any title without a font tag. */
    private static int font(ContentSet set, Glyphs glyphs, Map<String, byte[]> files, List<String> problems)
            throws IOException {
        List<Object> providers = new ArrayList<>();
        providers.add(Map.of("type", "space", "advances", Glyphs.advances()));
        int count = 0;
        for (ImageDef image : set.images.values()) {
            String[] key = split(image.path(), image.namespace());
            byte[] png = files.get("assets/" + key[0] + "/textures/" + key[1] + ".png");
            String glyph = glyphs.glyph(image.id());
            if (png == null || glyph == null) {
                problems.add(image.id() + ": нет картинки " + key[0] + ":textures/" + key[1] + ".png");
                continue;
            }
            BufferedImage picture = ImageIO.read(new ByteArrayInputStream(png));
            if (picture == null) {
                problems.add(image.id() + ": файл не является PNG");
                continue;
            }
            ImageDef fitted = image.fit(picture.getHeight());
            Map<String, Object> provider = new LinkedHashMap<>();
            provider.put("type", "bitmap");
            provider.put("file", key[0] + ":" + key[1] + ".png");
            provider.put("height", fitted.height());
            provider.put("ascent", fitted.ascent());
            provider.put("chars", List.of(glyph));
            providers.add(provider);
            count++;
        }
        files.put("assets/minecraft/font/default.json", json(Map.of("providers", providers)));
        return count;
    }

    private static String[] split(String key, String namespace) {
        int colon = key.indexOf(':');
        return colon < 0 ? new String[] {namespace, key}
                : new String[] {key.substring(0, colon), key.substring(colon + 1)};
    }

    private static byte[] json(Object value) {
        return GSON.toJson(sorted(GSON.toJsonTree(value))).getBytes(StandardCharsets.UTF_8);
    }

    /** Keys in name order: {@code Map.of} iterates differently in every JVM, and the pack's SHA-1 must not. */
    private static JsonElement sorted(JsonElement element) {
        if (element instanceof JsonArray array) {
            JsonArray out = new JsonArray();
            array.forEach(item -> out.add(sorted(item)));
            return out;
        }
        if (element instanceof JsonObject object) {
            JsonObject out = new JsonObject();
            new TreeMap<>(object.asMap()).forEach((key, item) -> out.add(key, sorted(item)));
            return out;
        }
        return element;
    }

    private static byte[] zip(TreeMap<String, byte[]> files) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> file : files.entrySet()) {
                ZipEntry entry = new ZipEntry(file.getKey());
                entry.setTimeLocal(LocalDateTime.of(2000, 1, 1, 0, 0));
                out.putNextEntry(entry);
                out.write(file.getValue());
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    static String sha1(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
