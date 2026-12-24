package dev.lovelace.lovecore.content;

import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The parts of the ItemsAdder API the content service needs, by reflection. Classes are looked up through the
 * loader of the running ItemsAdder on every call, so the load order of the two plugins does not matter.
 */
final class ItemsAdderBridge {

    private final Logger log;
    private boolean warned;

    ItemsAdderBridge(Logger log) {
        this.log = log;
    }

    private static Class<?> type(String name) throws ClassNotFoundException {
        Plugin owner = Bukkit.getPluginManager().getPlugin("ItemsAdder");
        if (owner == null || !owner.isEnabled()) {
            return null;
        }
        return Class.forName(name, true, owner.getClass().getClassLoader());
    }

    ItemStack item(String id) {
        try {
            Class<?> stacks = type("dev.lone.itemsadder.api.CustomStack");
            if (stacks == null) {
                return null;
            }
            Object stack = stacks.getMethod("getInstance", String.class).invoke(null, id);
            return stack == null ? null : ((ItemStack) stacks.getMethod("getItemStack").invoke(stack)).clone();
        } catch (ReflectiveOperationException | LinkageError e) {
            warn(e);
            return null;
        }
    }

    String itemId(ItemStack item) {
        try {
            Class<?> stacks = type("dev.lone.itemsadder.api.CustomStack");
            if (stacks == null) {
                return null;
            }
            Object stack = stacks.getMethod("byItemStack", ItemStack.class).invoke(null, item);
            return stack == null ? null : (String) stacks.getMethod("getNamespacedID").invoke(stack);
        } catch (ReflectiveOperationException | LinkageError e) {
            warn(e);
            return null;
        }
    }

    Set<String> ids() {
        Set<String> out = new LinkedHashSet<>();
        try {
            Class<?> stacks = type("dev.lone.itemsadder.api.CustomStack");
            if (stacks != null && stacks.getMethod("getNamespacedIdsInRegistry").invoke(null) instanceof Set<?> ids) {
                ids.forEach(id -> out.add(String.valueOf(id)));
            }
        } catch (ReflectiveOperationException | LinkageError e) {
            warn(e);
        }
        return out;
    }

    /** The glyph of an image or offset token name, or null when ItemsAdder does not know it. */
    String glyph(String name) {
        try {
            Class<?> fonts = type("dev.lone.itemsadder.api.FontImages.FontImageWrapper");
            if (fonts == null) {
                return null;
            }
            String token = ":" + name + ":";
            Object result = fonts.getMethod("replaceFontImages", String.class).invoke(null, token);
            return result instanceof String s && !s.equals(token) ? s : null;
        } catch (ReflectiveOperationException | LinkageError e) {
            warn(e);
            return null;
        }
    }

    private void warn(Throwable e) {
        if (!warned) {
            warned = true;
            log.log(Level.WARNING, "ItemsAdder API не отвечает так, как ожидалось", e);
        }
    }
}
