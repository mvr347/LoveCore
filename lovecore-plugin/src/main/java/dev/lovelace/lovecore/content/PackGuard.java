package dev.lovelace.lovecore.content;

import dev.lovelace.lovecore.api.LoveCore;
import dev.lovelace.lovecore.api.auth.AuthOracle;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;
import java.util.UUID;

/**
 * Keeps a player out of the game until the pack is loaded, and off the server when it is refused or fails. A client
 * that claims "loaded" without loading cannot be told apart from an honest one.
 */
final class PackGuard implements Listener {

    private final JavaPlugin plugin;
    private final ContentModule module;
    private final PackGate gate = new PackGate();

    PackGuard(JavaPlugin plugin, ContentModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    PackGate gate() {
        return gate;
    }

    private boolean option(String key) {
        return module.config().getBoolean("protect." + key, true);
    }

    boolean kicksOnDecline() {
        return option("enabled") && option("kick-on-decline");
    }

    /** Called right before the pack is sent. */
    void offered(Player player, String sha1, boolean hold) {
        hold &= option("enabled");
        long ticket = gate.offered(player.getUniqueId(), sha1, hold, System.currentTimeMillis());
        if (!hold) {
            return;
        }
        if (option("freeze")) {
            player.leaveVehicle();
        }
        int seconds = module.config().getInt("protect.timeout-seconds", 120);
        if (seconds <= 0) {
            return;
        }
        UUID id = player.getUniqueId();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Player online = Bukkit.getPlayer(id);
            if (online != null && gate.stillWaiting(id, ticket) && option("kick-on-fail")) {
                kick(online, "message-timeout", "<red>Ресурс-пак грузился слишком долго.");
            }
        }, seconds * 20L);
    }

    private void kick(Player player, String key, String fallback) {
        String text = module.config().getString("protect." + key, fallback);
        player.kick(MiniMessage.miniMessage().deserialize(text == null || text.isBlank() ? fallback : text));
    }

    @EventHandler
    public void onStatus(PlayerResourcePackStatusEvent event) {
        if (!ContentModule.packId().equals(event.getID())) {
            return;
        }
        Player player = event.getPlayer();
        boolean enabled = option("enabled");
        PackGate.Verdict verdict = gate.status(player.getUniqueId(), event.getStatus(),
                enabled && option("kick-on-decline"), enabled && option("kick-on-fail"), System.currentTimeMillis());
        switch (verdict) {
            case KICK_DECLINED -> kick(player, "message-declined", "<red>Для игры на сервере нужен ресурс-пак.");
            case KICK_FAILED -> kick(player, "message-failed", "<red>Ресурс-пак не загрузился.");
            case RESEND -> {
                if (enabled) {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (player.isOnline()) {
                            module.send(player, true);
                        }
                    });
                }
            }
            case NONE, RELEASE -> {
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        gate.forget(event.getPlayer().getUniqueId());
    }

    private boolean held(Entity entity) {
        return entity instanceof Player player && gate.waiting(player.getUniqueId())
                && option("enabled") && option("freeze");
    }

    private void block(Entity entity, Cancellable event) {
        if (held(entity)) {
            event.setCancelled(true);
        }
    }

    /** Looking around and falling stay: holding a player in the air would look like flying to the server. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (held(event.getPlayer())
                && (to.getX() != from.getX() || to.getZ() != from.getZ() || to.getY() > from.getY())) {
            Location stay = from.clone();
            stay.setYaw(to.getYaw());
            stay.setPitch(to.getPitch());
            event.setTo(stay);
        }
    }

    /** Teleports by plugins stay (the login moves players); only the player's own ways out are closed. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getCause() == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                || event.getCause() == PlayerTeleportEvent.TeleportCause.SPECTATE) {
            block(event.getPlayer(), event);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent event) {
        block(event.getPlayer(), event);
    }

    /** Before the login the commands belong to the login plugin. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (!held(player) || event.getMessage().toLowerCase(Locale.ROOT).startsWith("/lovepack")) {
            return;
        }
        if (LoveCore.service(AuthOracle.class)
                .map(oracle -> oracle.isAuthenticated(player.getUniqueId())).orElse(true)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent event) {
        block(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        block(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        block(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        block(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        block(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        block(event.getEntity(), event);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        block(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        block(event.getWhoClicked(), event);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        block(event.getWhoClicked(), event);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        block(event.getEntity(), event);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent event) {
        Entity attacker = event.getDamager();
        if (attacker instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            attacker = shooter;
        }
        block(attacker, event);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onTarget(EntityTargetEvent event) {
        if (event.getTarget() != null) {
            block(event.getTarget(), event);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFood(FoodLevelChangeEvent event) {
        block(event.getEntity(), event);
    }
}
