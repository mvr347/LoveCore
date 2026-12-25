package dev.lovelace.lovecore.content;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Characters of the font images and of the horizontal offsets. Code points are remembered between builds: a
 * glyph already stored in a title, sign or config must keep meaning the same picture after a new image is added.
 */
final class Glyphs {

    /** Images take the private use area from here; offsets sit above them. */
    private static final int FIRST_IMAGE = 0xE000;
    private static final int LAST_IMAGE = 0xF7FF;
    private static final int OFFSET_MINUS = 0xF800;
    private static final int OFFSET_PLUS = 0xF810;
    static final int MAX_OFFSET = 4095;

    private static final Pattern TOKEN = Pattern.compile("%(?:img|ia)_([a-zA-Z0-9_./:-]+?)%");

    private final Map<String, Integer> codepoints = new LinkedHashMap<>();

    Glyphs(Map<String, Integer> remembered) {
        codepoints.putAll(remembered);
    }

    /** Keeps known code points and gives every new image the next free one. */
    void assign(Iterable<String> imageIds) {
        int next = codepoints.values().stream().mapToInt(Integer::intValue).max().orElse(FIRST_IMAGE - 1) + 1;
        for (String id : imageIds) {
            if (!codepoints.containsKey(id)) {
                if (next > LAST_IMAGE) {
                    return;
                }
                codepoints.put(id, next++);
            }
        }
    }

    Map<String, Integer> codepoints() {
        return codepoints;
    }

    String glyph(String id) {
        Integer code = codepoints.get(id);
        return code == null ? null : Character.toString(code);
    }

    /** Space advances of the font: character -> pixels. Powers of two up to 2048 in both directions. */
    static Map<String, Integer> advances() {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (int bit = 0; bit < 12; bit++) {
            map.put(Character.toString(OFFSET_MINUS + bit), -(1 << bit));
            map.put(Character.toString(OFFSET_PLUS + bit), 1 << bit);
        }
        return map;
    }

    /** The characters that move the cursor by the given number of pixels. */
    static String offset(int pixels) {
        int left = Math.min(Math.abs(pixels), MAX_OFFSET);
        int base = pixels < 0 ? OFFSET_MINUS : OFFSET_PLUS;
        StringBuilder out = new StringBuilder();
        for (int bit = 11; bit >= 0; bit--) {
            while (left >= 1 << bit) {
                out.appendCodePoint(base + bit);
                left -= 1 << bit;
            }
        }
        return out.toString();
    }

    /**
     * Replaces every token the resolver knows. The resolver gets the token name and the text before the token
     * and returns the replacement, or null to leave the token as written.
     */
    static String replace(String text, java.util.function.BiFunction<String, String, String> resolver) {
        if (text == null || text.indexOf('%') < 0) {
            return text;
        }
        Matcher m = TOKEN.matcher(text);
        StringBuilder out = new StringBuilder();
        int from = 0;
        while (m.find()) {
            String value = resolver.apply(m.group(1), text.substring(0, m.start()));
            if (value == null) {
                continue;
            }
            out.append(text, from, m.start()).append(value);
            from = m.end();
        }
        return from == 0 ? text : out.append(text.substring(from)).toString();
    }

    /** The raw characters of a token name: an offset or an image; null when unknown. */
    String raw(String name, Function<String, String> imageId) {
        if (name.startsWith("offset_")) {
            try {
                return offset(Integer.parseInt(name.substring(7)));
            } catch (NumberFormatException ignored) {
                // not a number: may still be an image called offset_something
            }
        }
        String id = imageId.apply(name);
        return id == null ? null : glyph(id);
    }

    private static final Pattern LEGACY_COLOR = Pattern.compile("[§&](?:x(?:[§&][0-9a-fA-F]){6}|#[0-9a-fA-F]{6}|[0-9a-fA-FrR])");

    /** The colour in effect at the end of a legacy string, or "" when none was set. */
    static String activeColor(String before) {
        Matcher m = LEGACY_COLOR.matcher(before);
        String last = "";
        while (m.find()) {
            last = m.group();
        }
        return last;
    }
}
