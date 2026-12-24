package dev.lovelace.lovecore.content;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The catalogue of items and font images (54 slots, gui_gen layout): tabs in the header slots 2, 4, 6, work area
 * 19-25/28-34/37-43, page arrows 36 and 44, reload 50, close 52.
 */
public final class ContentMenu implements Listener {

    enum Tab { ITEMS, IMAGES, MENUS }

    private static final int[] CONTENT = {19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43};
    private static final int PREVIOUS = 36;
    private static final int NEXT = 44;
    private static final int RELOAD = 50;
    private static final int CLOSE = 52;

    private static final String HEAD_CLOSE = "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvM2VkMWFiYTczZjYzOWY0YmM0MmJkNDgxOTZjNzE1MTk3YmUyNzEyYzNiOTYyYzk3ZWJmOWU5ZWQ4ZWZhMDI1In19fQ==";
    private static final String HEAD_PREVIOUS = "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvODRkZjJjZWZhZDQ4YzEwMDYzZDczNTM5OWY5MDRmYWE0NjA4ZmQ0NjZkZWYxZGU5ZTU1YjFhMzY2NWUzODYwMyJ9fX0=";
    private static final String HEAD_NEXT = "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvOWM4YzJhMDExYmU4ZTI2NDk4YjAzNmJjNDA3OTc3NDA4ODczYTYxYTc0MjYxMmM0OTdhMjI1MzU5YTMwYjRjZDMifX19";
    private static final String HEAD_SETTINGS = "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvZDBkNWE0ZWJhMTQwY2JiMzRkNDVlNDBkNjJkZDNmN2U2NTg0YjJhYjBiNDE1NWEwYmNjNjAzZDVkNzUwZjc5MyJ9fX0=";

    /** Marks our inventories; {@code ids} holds what each content slot shows. */
    private static final class Holder implements InventoryHolder {
        private final Tab tab;
        private final int page;
        private final boolean preview;
        private final List<String> ids = new ArrayList<>();
        private Inventory inventory;

        private Holder(Tab tab, int page, boolean preview) {
            this.tab = tab;
            this.page = page;
            this.preview = preview;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private final Plugin plugin;
    private final ContentModule module;

    public ContentMenu(Plugin plugin, ContentModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    private static Component mini(String text) {
        return MiniMessage.miniMessage().deserialize(text).decoration(TextDecoration.ITALIC, false);
    }

    private static ItemStack icon(ItemStack stack, String name, List<String> lore) {
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(mini(name));
        meta.lore(lore.stream().map(ContentMenu::mini).toList());
        stack.setItemMeta(meta);
        return stack;
    }

    private static ItemStack head(String texture, String name, List<String> lore) {
        ItemStack stack = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) stack.getItemMeta();
        PlayerProfile profile = Bukkit.createProfile(UUID.nameUUIDFromBytes(texture.getBytes()));
        profile.setProperty(new ProfileProperty("textures", texture));
        meta.setPlayerProfile(profile);
        stack.setItemMeta(meta);
        return icon(stack, name, lore);
    }

    private static ItemStack glass() {
        ItemStack stack = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta meta = stack.getItemMeta();
        meta.setHideTooltip(true);
        stack.setItemMeta(meta);
        return stack;
    }

    private static final String DIVIDER = "<dark_gray><st>─────────────────────";

    private ItemStack tab(Tab tab, Tab current, Material material, String name) {
        ItemStack stack = icon(new ItemStack(material), (tab == current ? "<gold>" : "<gray>") + name,
                tab == current ? List.of("<dark_gray>Раздел", "", "<green>✓ <gray>открыт")
                        : List.of("<dark_gray>Раздел", "", DIVIDER, "<green>ЛКМ <dark_gray>— <gray>открыть"));
        if (tab == current) {
            ItemMeta meta = stack.getItemMeta();
            meta.setEnchantmentGlintOverride(true);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private List<String> entries(Tab tab) {
        if (tab == Tab.ITEMS) {
            return module.itemIds().stream().sorted().toList();
        }
        return module.loaded().set().images.values().stream()
                .filter(image -> (tab == Tab.MENUS) == isMenuPicture(image))
                .map(ImageDef::id).sorted().toList();
    }

    /** Menu backgrounds are the big images; a configured height wins, otherwise the name tells. */
    private static boolean isMenuPicture(ImageDef image) {
        return image.height() > 64 || image.height() == 0 && image.name().endsWith("_menu");
    }

    void open(Player player, Tab tab, int requested) {
        List<String> all = entries(tab);
        int pages = Math.max(1, (all.size() + CONTENT.length - 1) / CONTENT.length);
        int page = Math.clamp(requested, 0, pages - 1);
        Holder holder = new Holder(tab, page, false);
        Inventory inventory = Bukkit.createInventory(holder, 54, mini("<dark_gray>Ресурсы " + (page + 1) + "/" + pages));
        holder.inventory = inventory;

        ItemStack glass = glass();
        for (int slot = 0; slot < 18; slot++) {
            inventory.setItem(slot, glass);
        }
        for (int slot = 45; slot < 54; slot++) {
            inventory.setItem(slot, glass);
        }
        ItemStack skull = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) skull.getItemMeta();
        meta.setOwningPlayer(player);
        skull.setItemMeta(meta);
        inventory.setItem(0, icon(skull, "<gold>Ресурсы сервера", List.of("<dark_gray>Каталог", "",
                "<gray>Предметов: <white>" + module.itemIds().size(),
                "<gray>Картинок: <white>" + module.loaded().set().images.size())));
        inventory.setItem(2, tab(Tab.ITEMS, tab, Material.CHEST, "Предметы"));
        inventory.setItem(4, tab(Tab.IMAGES, tab, Material.PAINTING, "Значки"));
        inventory.setItem(6, tab(Tab.MENUS, tab, Material.MAP, "Меню"));

        for (int i = 0; i < CONTENT.length && page * CONTENT.length + i < all.size(); i++) {
            String id = all.get(page * CONTENT.length + i);
            holder.ids.add(id);
            inventory.setItem(CONTENT[i], entry(tab, id));
        }
        if (page > 0) {
            inventory.setItem(PREVIOUS, head(HEAD_PREVIOUS, "<gold>Предыдущая страница",
                    List.of(DIVIDER, "<green>ЛКМ <dark_gray>— <gray>назад")));
        }
        if (page < pages - 1) {
            inventory.setItem(NEXT, head(HEAD_NEXT, "<gold>Следующая страница",
                    List.of(DIVIDER, "<green>ЛКМ <dark_gray>— <gray>вперёд")));
        }
        if (player.hasPermission(PackCommand.ADMIN)) {
            inventory.setItem(RELOAD, head(HEAD_SETTINGS, "<gold>Перезагрузить",
                    List.of("<dark_gray>Ресурс-пак", "", "<gray>Перечитать файлы и пересобрать пак", DIVIDER,
                            "<green>ЛКМ <dark_gray>— <gray>перезагрузить")));
        }
        inventory.setItem(CLOSE, head(HEAD_CLOSE, "<red>Закрыть", List.of(DIVIDER, "<green>ЛКМ <dark_gray>— <gray>закрыть")));
        player.openInventory(inventory);
    }

    private ItemStack entry(Tab tab, String id) {
        if (tab == Tab.ITEMS) {
            ItemStack item = module.item(id).orElseGet(() -> new ItemStack(Material.BARRIER));
            ItemMeta meta = item.getItemMeta();
            List<Component> lore = new ArrayList<>(meta.hasLore() ? meta.lore() : List.of());
            lore.add(Component.empty());
            lore.add(mini("<dark_gray>" + id));
            lore.add(mini(DIVIDER));
            lore.add(mini("<green>ЛКМ <dark_gray>— <gray>взять 1"));
            lore.add(mini("<gold>ПКМ <dark_gray>— <gray>взять стак"));
            meta.lore(lore);
            item.setItemMeta(meta);
            return item;
        }
        String name = id.substring(id.indexOf(':') + 1);
        return icon(new ItemStack(tab == Tab.MENUS ? Material.MAP : Material.PAPER), "<gold>" + name,
                List.of("<dark_gray>" + id, "", "<gray>Токен: <white>%img_" + name + "%", DIVIDER,
                        tab == Tab.MENUS ? "<green>ЛКМ <dark_gray>— <gray>посмотреть меню"
                                : "<green>ЛКМ <dark_gray>— <gray>скопировать из чата"));
    }

    /** An empty chest titled with the picture: exactly what a plugin menu with this background looks like. */
    private void preview(Player player, String id) {
        String name = id.substring(id.indexOf(':') + 1);
        Holder holder = new Holder(Tab.MENUS, 0, true);
        holder.inventory = Bukkit.createInventory(holder, 54,
                mini(module.images("%img_offset_-8%%img_" + name + "%")));
        player.openInventory(holder.inventory);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Holder holder)) {
            return;
        }
        event.setCancelled(true);
        if (holder.preview || event.getClickedInventory() != event.getView().getTopInventory()
                || !(event.getWhoClicked() instanceof Player player) || !player.hasPermission(PackCommand.MENU)) {
            return;
        }
        int slot = event.getRawSlot();
        boolean right = event.isRightClick();
        // Opening or closing an inventory inside its own click event is unsafe: do it on the next tick.
        Bukkit.getScheduler().runTask(plugin, () -> click(player, holder, slot, right));
    }

    private void click(Player player, Holder holder, int slot, boolean right) {
        if (player.getOpenInventory().getTopInventory().getHolder() != holder) {
            return; // a second click of an already handled menu
        }
        switch (slot) {
            case 2 -> open(player, Tab.ITEMS, 0);
            case 4 -> open(player, Tab.IMAGES, 0);
            case 6 -> open(player, Tab.MENUS, 0);
            case PREVIOUS -> {
                if (holder.page > 0) {
                    open(player, holder.tab, holder.page - 1);
                }
            }
            case NEXT -> open(player, holder.tab, holder.page + 1);
            case RELOAD -> {
                if (player.hasPermission(PackCommand.ADMIN)) {
                    player.closeInventory();
                    module.reload(line -> PackCommand.say(player, line));
                }
            }
            case CLOSE -> player.closeInventory();
            default -> {
                for (int i = 0; i < holder.ids.size(); i++) {
                    if (CONTENT[i] == slot) {
                        choose(player, holder.tab, holder.ids.get(i), right);
                        return;
                    }
                }
            }
        }
    }

    private void choose(Player player, Tab tab, String id, boolean right) {
        switch (tab) {
            case ITEMS -> {
                if (!player.hasPermission(PackCommand.GIVE)) {
                    player.playSound(player, Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 1f);
                    PackCommand.say(player, "нет права " + PackCommand.GIVE);
                    return;
                }
                module.item(id).ifPresent(item ->
                        PackCommand.give(player, item, right ? item.getMaxStackSize() : 1));
            }
            case IMAGES -> {
                String token = "%img_" + id.substring(id.indexOf(':') + 1) + "%";
                player.closeInventory();
                player.sendMessage(Component.text("[LovePack] нажми, чтобы скопировать: " + token, NamedTextColor.GRAY)
                        .clickEvent(ClickEvent.copyToClipboard(token)));
            }
            case MENUS -> preview(player, id);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Holder) {
            event.setCancelled(true);
        }
    }
}
