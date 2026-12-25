package dev.lovelace.lovecore.content;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Reads folders laid out like ItemsAdder contents: {@code <pack>/configs/*.yml} (or yml files directly in the
 * pack) plus {@code <pack>/resourcepack/assets}, or the old {@code <pack>/textures} and {@code models}.
 * A broken file or entry is reported and skipped; the rest still loads.
 */
final class ContentParser {

    private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9_.-]+");
    private static final Pattern NAME = Pattern.compile("[a-z0-9_./-]+");

    private ContentParser() {
    }

    static ContentSet load(Path packs) throws IOException {
        ContentSet set = new ContentSet();
        if (!Files.isDirectory(packs)) {
            return set;
        }
        for (Path pack : list(packs)) {
            if (!Files.isDirectory(pack)) {
                continue;
            }
            String folder = pack.getFileName().toString().toLowerCase(Locale.ROOT);
            Path configs = pack.resolve("configs");
            String namespace = folder;
            for (Path file : yaml(Files.isDirectory(configs) ? configs : pack)) {
                String read = read(file, folder, set);
                if (read != null) {
                    namespace = read;
                }
            }
            Path assets = pack.resolve("resourcepack").resolve("assets");
            if (Files.isDirectory(assets)) {
                set.assets.add(new ContentSet.Assets(assets, "assets"));
            } else if (Files.isDirectory(pack.resolve("assets"))) {
                set.assets.add(new ContentSet.Assets(pack.resolve("assets"), "assets"));
            }
            for (String kind : List.of("textures", "models", "sounds")) {
                for (Path loose : List.of(pack.resolve(kind), pack.resolve("resourcepack").resolve(kind))) {
                    if (Files.isDirectory(loose)) {
                        set.assets.add(new ContentSet.Assets(loose, "assets/" + namespace + "/" + kind));
                    }
                }
            }
        }
        return set;
    }

    private static List<Path> list(Path directory) throws IOException {
        try (Stream<Path> stream = Files.list(directory)) {
            return stream.sorted().toList();
        }
    }

    private static List<Path> yaml(Path directory) throws IOException {
        try (Stream<Path> stream = Files.walk(directory)) {
            return stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".yml"))
                    .sorted().toList();
        }
    }

    /** Returns the namespace of the file, or null when the file was not usable. */
    private static String read(Path file, String folder, ContentSet set) {
        YamlConfiguration yml = new YamlConfiguration();
        try {
            yml.loadFromString(Files.readString(file));
        } catch (IOException | InvalidConfigurationException e) {
            set.problems.add(file.getFileName() + ": не читается (" + firstLine(e.getMessage()) + ")");
            return null;
        }
        String namespace = yml.getString("info.namespace", folder).toLowerCase(Locale.ROOT);
        if (!NAMESPACE.matcher(namespace).matches()) {
            set.problems.add(file.getFileName() + ": недопустимый namespace " + namespace);
            return null;
        }
        ConfigurationSection items = yml.getConfigurationSection("items");
        if (items != null) {
            for (String key : items.getKeys(false)) {
                ConfigurationSection s = items.getConfigurationSection(key);
                if (s == null || !s.getBoolean("enabled", true)) {
                    continue;
                }
                ItemDef def = item(namespace, key.toLowerCase(Locale.ROOT), s);
                if (!NAME.matcher(def.name()).matches()) {
                    set.problems.add(file.getFileName() + ": недопустимое имя предмета " + key);
                } else if (set.items.putIfAbsent(def.id(), def) != null) {
                    set.problems.add(file.getFileName() + ": предмет " + def.id() + " объявлен дважды");
                }
            }
        }
        ConfigurationSection images = yml.getConfigurationSection("font_images");
        if (images != null) {
            for (String key : images.getKeys(false)) {
                ConfigurationSection s = images.getConfigurationSection(key);
                if (s == null || !s.getBoolean("enabled", true)) {
                    continue;
                }
                String name = key.toLowerCase(Locale.ROOT);
                String path = s.getString("path", s.getString("texture"));
                if (path == null || !NAME.matcher(name).matches()) {
                    set.problems.add(file.getFileName() + ": у картинки " + key + " нет path или плохое имя");
                    continue;
                }
                ImageDef def = new ImageDef(namespace, name, stripPng(path),
                        Math.max(0, s.getInt("scale_ratio", s.getInt("height", 0))),
                        s.contains("y_position") ? Integer.valueOf(s.getInt("y_position"))
                                : s.contains("ascent") ? Integer.valueOf(s.getInt("ascent")) : null);
                if (set.images.putIfAbsent(def.id(), def) != null) {
                    set.problems.add(file.getFileName() + ": картинка " + def.id() + " объявлена дважды");
                }
            }
        }
        return namespace;
    }

    private static ItemDef item(String namespace, String name, ConfigurationSection s) {
        ConfigurationSection resource = s.getConfigurationSection("resource");
        String material = resource != null ? resource.getString("material", s.getString("material")) : s.getString("material");
        String modelPath = resource != null ? resource.getString("model_path") : null;
        List<String> textures = new ArrayList<>();
        if (resource != null) {
            for (String texture : resource.getStringList("textures")) {
                textures.add(stripPng(texture));
            }
            String single = resource.getString("texture");
            if (textures.isEmpty() && single != null) {
                textures.add(stripPng(single));
            }
        }
        Map<String, Map<String, Double>> attributes = new LinkedHashMap<>();
        ConfigurationSection modifiers = s.getConfigurationSection("attribute_modifiers");
        if (modifiers != null) {
            for (String slot : modifiers.getKeys(false)) {
                ConfigurationSection values = modifiers.getConfigurationSection(slot);
                if (values == null) {
                    continue;
                }
                Map<String, Double> map = new LinkedHashMap<>();
                for (String attribute : values.getKeys(false)) {
                    map.put(attribute, values.getDouble(attribute));
                }
                attributes.put(slot.toLowerCase(Locale.ROOT), map);
            }
        }
        return new ItemDef(namespace, name, s.getString("display_name", s.getString("name", name)),
                List.copyOf(s.getStringList("lore")), material == null ? "PAPER" : material.toUpperCase(Locale.ROOT),
                s.getString("item_model", resource != null ? resource.getString("item_model") : null),
                modelPath, List.copyOf(textures), color(s.getString("potion.color")), attributes);
    }

    /** "r, g, b" or "#rrggbb" as 0xRRGGBB, null when absent or malformed. */
    static Integer color(String text) {
        if (text == null) {
            return null;
        }
        try {
            if (text.startsWith("#")) {
                return Integer.parseInt(text.substring(1), 16) & 0xFFFFFF;
            }
            String[] parts = text.split(",");
            if (parts.length != 3) {
                return null;
            }
            int rgb = 0;
            for (String part : parts) {
                int v = Integer.parseInt(part.trim());
                if (v < 0 || v > 255) {
                    return null;
                }
                rgb = rgb << 8 | v;
            }
            return rgb;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String stripPng(String path) {
        String clean = path.replace('\\', '/');
        return clean.endsWith(".png") ? clean.substring(0, clean.length() - 4) : clean;
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "?";
        }
        int end = message.indexOf('\n');
        return end < 0 ? message : message.substring(0, end);
    }
}
