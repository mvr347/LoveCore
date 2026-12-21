package dev.lovelace.lovecore.preview;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/**
 * {@code /menutest <plugin> <menu> [state...]}: shows any plugin menu as a read-only copy.
 *
 * <p>The real menu is never shown: its opening is caught and cancelled, its contents are copied a few ticks later (menus
 * that fill asynchronously need them) into an inventory that only this class knows. No plugin recognises the copy, so no
 * button in it can spend money or change data.
 */
public final class MenuTestCommand implements TabExecutor, Listener {

    private static final long COPY_DELAY_TICKS = 10L;
    /** How long a menu that loads from storage may take before the preview gives up (10 ticks per try). */
    private static final int MAX_TRIES = 10;

    private final Plugin plugin;
    private final PreviewProviders providers;
    /** Players whose next opened menu is being captured. */
    private final Map<UUID, Capture> captures = new HashMap<>();

    private static final class Capture {
        Inventory inventory;
        Component title;
        int tries;
    }

    private static final class CopyHolder implements InventoryHolder {
        private Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    public MenuTestCommand(Plugin plugin) {
        this.plugin = plugin;
        this.providers = new PreviewProviders(plugin.getLogger());
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Только для игрока.", NamedTextColor.RED));
            return true;
        }
        Map<String, Plugin> offering = offering();
        if (args.length < 2) {
            list(player, offering, args.length == 1 && !args[0].equalsIgnoreCase("list") ? args[0] : null);
            return true;
        }
        Plugin target = offering.get(args[0].toLowerCase(Locale.ROOT));
        BiConsumer<Player, Set<String>> opener = target == null ? null
                : providers.previews(target).get(args[1].toLowerCase(Locale.ROOT));
        if (opener == null) {
            player.sendMessage(Component.text("Нет такого меню. /menutest list", NamedTextColor.RED));
            return true;
        }
        Set<String> states = PreviewArgs.states(args);
        List<String> supported = providers.states(target, args[1]);
        List<String> unknown = PreviewArgs.unknown(states, supported);
        if (!unknown.isEmpty()) {
            player.sendMessage(Component.text("Это меню не умеет: " + String.join(", ", unknown) + ". Умеет: "
                    + (supported.isEmpty() ? "только реальное состояние" : String.join(", ", supported)), NamedTextColor.RED));
            return true;
        }
        open(player, args[0] + " " + args[1], opener, states);
        return true;
    }

    private void open(Player player, String name, BiConsumer<Player, Set<String>> opener, Set<String> states) {
        player.closeInventory();
        Capture capture = new Capture();
        captures.put(player.getUniqueId(), capture);
        try {
            opener.accept(player, states);
        } catch (RuntimeException | LinkageError e) {
            captures.remove(player.getUniqueId());
            plugin.getLogger().log(Level.WARNING, "[menutest] " + name + " failed", e);
            player.sendMessage(Component.text("Меню упало с ошибкой, смотрите лог.", NamedTextColor.RED));
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> showCopy(player, name, capture), COPY_DELAY_TICKS);
    }

    private void showCopy(Player player, String name, Capture capture) {
        // A newer /menutest replaced this capture: its own task will show it.
        if (captures.get(player.getUniqueId()) != capture) return;
        // Nothing opened yet (history and the like load first): keep intercepting, or the late menu would be real.
        if (capture.inventory == null && ++capture.tries < MAX_TRIES && player.isOnline()) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> showCopy(player, name, capture), COPY_DELAY_TICKS);
            return;
        }
        captures.remove(player.getUniqueId());
        if (!player.isOnline()) return;
        Inventory source = capture.inventory;
        if (source == null) {
            player.sendMessage(Component.text("Меню " + name + " не открылось: нет нужных данных (клан, клейм, матч…).",
                    NamedTextColor.RED));
            return;
        }
        CopyHolder holder = new CopyHolder();
        Component title = capture.title == null ? Component.text(name) : capture.title;
        holder.inventory = source.getType() == InventoryType.CHEST
                ? Bukkit.createInventory(holder, source.getSize(), title)
                : Bukkit.createInventory(holder, source.getType(), title);
        ItemStack[] contents = source.getContents();
        for (int i = 0; i < contents.length && i < holder.inventory.getSize(); i++) {
            if (contents[i] != null) holder.inventory.setItem(i, contents[i].clone());
        }
        player.openInventory(holder.inventory);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void capture(InventoryOpenEvent event) {
        Capture capture = captures.get(event.getPlayer().getUniqueId());
        if (capture == null || event.getInventory().getHolder() instanceof CopyHolder) return;
        capture.inventory = event.getInventory();
        capture.title = event.getView().title();
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof CopyHolder)) return;
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player player) {
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 1f);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof CopyHolder) event.setCancelled(true);
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        captures.remove(event.getPlayer().getUniqueId());
    }

    /** Enabled plugins that offer at least one preview, by lower-case name. */
    private Map<String, Plugin> offering() {
        Map<String, Plugin> out = new LinkedHashMap<>();
        for (Plugin other : Bukkit.getPluginManager().getPlugins()) {
            if (other.isEnabled() && !providers.previews(other).isEmpty()) {
                out.put(other.getName().toLowerCase(Locale.ROOT), other);
            }
        }
        return out;
    }

    private void list(Player player, Map<String, Plugin> offering, String only) {
        player.sendMessage(Component.text("/menutest <плагин> <меню> [состояния]", NamedTextColor.GOLD));
        if (offering.isEmpty()) {
            player.sendMessage(Component.text("Ни один плагин пока не отдаёт меню на просмотр.", NamedTextColor.GRAY));
            return;
        }
        offering.forEach((id, target) -> {
            if (only != null && !id.equalsIgnoreCase(only)) return;
            player.sendMessage(Component.text(target.getName() + ": ", NamedTextColor.YELLOW)
                    .append(Component.text(String.join(", ", providers.previews(target).keySet()), NamedTextColor.WHITE)));
        });
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        Map<String, Plugin> offering = offering();
        if (args.length == 1) {
            List<String> names = new ArrayList<>(offering.keySet());
            names.add("list");
            return PreviewArgs.complete(names, args[0], Set.of());
        }
        Plugin target = offering.get(args[0].toLowerCase(Locale.ROOT));
        if (target == null) return List.of();
        if (args.length == 2) return PreviewArgs.complete(providers.previews(target).keySet(), args[1], Set.of());
        Set<String> used = PreviewArgs.states(java.util.Arrays.copyOf(args, args.length - 1));
        return PreviewArgs.complete(providers.states(target, args[1]), args[args.length - 1], used);
    }
}
