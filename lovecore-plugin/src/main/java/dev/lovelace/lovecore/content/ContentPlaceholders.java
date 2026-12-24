package dev.lovelace.lovecore.content;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

/**
 * {@code %img_<name>%} (the ItemsAdder syntax, bare glyph, registered only without ItemsAdder) and
 * {@code %lovepack_<name>%} (the glyph already coloured white, for DeluxeMenus and other legacy configs).
 */
public final class ContentPlaceholders extends PlaceholderExpansion {

    private final Plugin plugin;
    private final ContentModule module;
    private final String identifier;
    private final boolean white;

    private ContentPlaceholders(Plugin plugin, ContentModule module, String identifier, boolean white) {
        this.plugin = plugin;
        this.module = module;
        this.identifier = identifier;
        this.white = white;
    }

    public static void register(Plugin plugin, ContentModule module) {
        new ContentPlaceholders(plugin, module, "lovepack", true).register();
        if (plugin.getServer().getPluginManager().getPlugin("ItemsAdder") == null) {
            new ContentPlaceholders(plugin, module, "img", false).register();
        }
    }

    @Override
    public @NotNull String getIdentifier() {
        return identifier;
    }

    @Override
    public @NotNull String getAuthor() {
        return "lovelace";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, @NotNull String params) {
        String glyph = module.glyph(params);
        if (glyph == null) {
            return null;
        }
        return white ? "§f" + glyph : glyph;
    }
}
