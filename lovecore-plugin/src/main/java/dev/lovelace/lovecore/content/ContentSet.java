package dev.lovelace.lovecore.content;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Everything read from {@code content/packs}: items and images by namespaced id, asset folders, problems. */
final class ContentSet {

    /** One asset folder and where it lands inside the pack. */
    record Assets(Path source, String target) {}

    final Map<String, ItemDef> items = new LinkedHashMap<>();
    final Map<String, ImageDef> images = new LinkedHashMap<>();
    final List<Assets> assets = new ArrayList<>();
    final List<String> problems = new ArrayList<>();

    ItemDef item(String id) {
        return find(items, id);
    }

    ImageDef image(String id) {
        return find(images, id);
    }

    /** Exact id first, then the name without namespace (first match wins). */
    private static <T> T find(Map<String, T> map, String id) {
        if (id == null) {
            return null;
        }
        String key = id.toLowerCase(java.util.Locale.ROOT);
        T exact = map.get(key);
        if (exact != null || key.indexOf(':') >= 0) {
            return exact;
        }
        for (Map.Entry<String, T> e : map.entrySet()) {
            if (e.getKey().endsWith(":" + key)) {
                return e.getValue();
            }
        }
        return null;
    }
}
