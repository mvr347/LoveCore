package dev.lovelace.lovecore.content;

/**
 * One font image. {@code height} and {@code ascent} are the bitmap font values; zero and null mean "derive from
 * the picture" ({@link #fit}).
 */
record ImageDef(String namespace, String name, String path, int height, Integer ascent) {

    String id() {
        return namespace + ":" + name;
    }

    /**
     * Automatic scale and position. A menu background (taller than 64 px) is drawn 1:1 (at most 256 px) with the
     * ascent that lines it up with a chest title; anything smaller is an inline icon of text height.
     */
    ImageDef fit(int pictureHeight) {
        boolean menu = pictureHeight > 64;
        int h = height > 0 ? height : menu ? Math.min(pictureHeight, 256) : 9;
        int a = ascent != null ? ascent : h > 64 ? 13 : h - 1;
        // The client rejects a font whose ascent is above its height.
        return new ImageDef(namespace, name, path, h, Math.min(a, h));
    }
}
