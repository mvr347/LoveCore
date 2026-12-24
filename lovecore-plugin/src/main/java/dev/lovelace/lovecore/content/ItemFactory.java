package dev.lovelace.lovecore.content;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.Locale;
import java.util.Map;

/** Turns a definition into a stack. The id lives in the item's data, so renaming the item changes nothing. */
final class ItemFactory {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private final Plugin plugin;
    private final NamespacedKey idKey;

    ItemFactory(Plugin plugin) {
        this.plugin = plugin;
        this.idKey = new NamespacedKey(plugin, "content_id");
    }

    String idOf(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) {
            return null;
        }
        return stack.getItemMeta().getPersistentDataContainer().get(idKey, PersistentDataType.STRING);
    }

    static Component text(String legacy) {
        return LEGACY.deserialize(legacy).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    ItemStack create(ItemDef def) {
        Material material = Material.matchMaterial(def.material());
        if (material == null || !material.isItem()) {
            plugin.getLogger().warning("content: " + def.id() + ": неизвестный материал " + def.material());
            material = Material.PAPER;
        }
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.getPersistentDataContainer().set(idKey, PersistentDataType.STRING, def.id());
        meta.displayName(text(def.displayName()));
        if (!def.lore().isEmpty()) {
            meta.lore(def.lore().stream().map(ItemFactory::text).toList());
        }
        String model = def.modelKey();
        if (model != null) {
            NamespacedKey key = NamespacedKey.fromString(model);
            if (key != null) {
                meta.setItemModel(key);
            }
        }
        if (def.potionColor() != null && meta instanceof PotionMeta potion) {
            potion.setColor(Color.fromRGB(def.potionColor()));
        }
        attributes(def, meta);
        stack.setItemMeta(meta);
        return stack;
    }

    /** ItemsAdder semantics: the number is added to the player's base value (vanilla add_value). */
    private void attributes(ItemDef def, ItemMeta meta) {
        def.attributes().forEach((slot, values) -> {
            EquipmentSlotGroup group = EquipmentSlotGroup.getByName(slot);
            if (group == null) {
                plugin.getLogger().warning("content: " + def.id() + ": неизвестный слот " + slot);
                return;
            }
            for (Map.Entry<String, Double> value : values.entrySet()) {
                String name = value.getKey().replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
                Attribute attribute = Registry.ATTRIBUTE.get(NamespacedKey.minecraft(name));
                if (attribute == null) {
                    plugin.getLogger().warning("content: " + def.id() + ": неизвестный атрибут " + value.getKey());
                    continue;
                }
                meta.addAttributeModifier(attribute, new AttributeModifier(
                        new NamespacedKey(plugin, def.name().replace('/', '_') + "." + slot + "." + name),
                        value.getValue(), AttributeModifier.Operation.ADD_NUMBER, group));
            }
        });
    }
}
