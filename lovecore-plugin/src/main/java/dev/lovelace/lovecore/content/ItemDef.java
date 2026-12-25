package dev.lovelace.lovecore.content;

import java.util.List;
import java.util.Map;

/**
 * One item read from an ItemsAdder style file. Strings only, so parsing needs no running server.
 *
 * @param attributes slot name -> (ItemsAdder attribute name -> amount added to the attribute)
 */
record ItemDef(String namespace, String name, String displayName, List<String> lore, String material,
               String itemModel, String modelPath, List<String> textures, Integer potionColor,
               Map<String, Map<String, Double>> attributes) {

    String id() {
        return namespace + ":" + name;
    }

    /** The {@code item_model} component of the finished item, or null to keep the vanilla look. */
    String modelKey() {
        if (itemModel != null) {
            return itemModel;
        }
        return modelPath != null || !textures.isEmpty() ? id() : null;
    }
}
