package dev.lovelace.lovecore.api.bypass;

import org.bukkit.entity.Player;

/**
 * Administrative "bypass" mode shared by the whole ecosystem (LoveEssential {@code /lea bypass}).
 *
 * <p>The mode lifts counts, cooldowns, warm-ups and prices. It deliberately does NOT lift combat rules,
 * authentication, territory protection or server-stability budgets: a plugin must keep enforcing those.
 * Registered by LoveEssential; without it every query answers {@code false}.</p>
 */
public interface BypassService {

    /**
     * Whether the player has the mode switched on right now.
     *
     * <p>The permission is re-checked on every call, so losing it turns the mode off immediately.
     * Safe to call on the main thread only (reads the online player).</p>
     */
    boolean isBypassing(Player player);
}
