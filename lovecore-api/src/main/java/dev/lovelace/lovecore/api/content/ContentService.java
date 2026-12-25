package dev.lovelace.lovecore.api.content;

import org.bukkit.inventory.ItemStack;

import java.util.Optional;
import java.util.Set;

/**
 * Custom items and font images, served by the LoveCore content module or by ItemsAdder when it is installed.
 * Ask through {@code LoveCore.service(ContentService.class)}; call from the main thread.
 */
public interface ContentService {

    enum Mode { OWN, ITEMSADDER }

    Mode mode();

    /** Namespaced ids ({@code voidcore:gold_coin}) of all known items. */
    Set<String> itemIds();

    /** A fresh stack of one item. The id may omit the namespace when the name is unique. */
    Optional<ItemStack> item(String id);

    /** Namespaced id of the stack, empty for a vanilla or foreign item. */
    Optional<String> itemId(ItemStack stack);

    /** True when the stack is the given item; namespaces are compared only when both ids carry one. */
    default boolean isItem(ItemStack stack, String id) {
        return itemId(stack).map(actual -> {
            if (id.indexOf(':') >= 0) {
                return actual.equalsIgnoreCase(id);
            }
            return actual.substring(actual.indexOf(':') + 1).equalsIgnoreCase(id);
        }).orElse(false);
    }

    /**
     * Replaces {@code %img_name%}, {@code %ia_name%} and {@code %img_offset_N%} in a MiniMessage string with the
     * glyph wrapped in {@code <white>}, so the surrounding colour never tints the image. Unknown names stay as written.
     */
    String images(String miniMessage);

    /** The same for a legacy string: the glyph is preceded by the white colour code and the previous colour restored. */
    String imagesLegacy(String legacy);
}
