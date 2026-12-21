package dev.lovelace.lovecore.preview;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Finds the menu previews other plugins offer.
 *
 * <p>The contract uses only JDK and Bukkit types and is read by reflection, so no plugin has to depend on a new LoveCore
 * API (and no jitpack hash has to move). A plugin's main class may declare:
 *
 * <pre>
 * public Map&lt;String, BiConsumer&lt;Player, Set&lt;String&gt;&gt;&gt; menuPreviews();  // menu id -&gt; opens that menu
 * public Map&lt;String, List&lt;String&gt;&gt; menuPreviewStates();                 // optional: menu id -&gt; supported states
 * </pre>
 *
 * An opener must only OPEN its menu: no money, data or items may change. LoveCore shows the player a read-only copy.
 */
public final class PreviewProviders {

    private final Logger log;

    public PreviewProviders(Logger log) {
        this.log = log;
    }

    public Map<String, BiConsumer<Player, Set<String>>> previews(Plugin plugin) {
        Map<String, BiConsumer<Player, Set<String>>> out = new LinkedHashMap<>();
        for (var e : call(plugin, "menuPreviews").entrySet()) {
            if (e.getKey() instanceof String id && e.getValue() instanceof BiConsumer<?, ?> opener) {
                @SuppressWarnings("unchecked")
                BiConsumer<Player, Set<String>> typed = (BiConsumer<Player, Set<String>>) opener;
                out.put(id.toLowerCase(Locale.ROOT), typed);
            }
        }
        return out;
    }

    /** States a menu says it can show; empty when it only shows the real state. */
    public List<String> states(Plugin plugin, String menu) {
        for (var e : call(plugin, "menuPreviewStates").entrySet()) {
            if (e.getKey() instanceof String id && id.equalsIgnoreCase(menu) && e.getValue() instanceof List<?> list) {
                List<String> out = new ArrayList<>();
                for (Object o : list) out.add(String.valueOf(o).toLowerCase(Locale.ROOT));
                return out;
            }
        }
        return List.of();
    }

    private Map<?, ?> call(Plugin plugin, String method) {
        try {
            Object result = plugin.getClass().getMethod(method).invoke(plugin);
            return result instanceof Map<?, ?> map ? map : Map.of();
        } catch (NoSuchMethodException absent) {
            return Map.of();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            log.log(Level.WARNING, "[menutest] " + plugin.getName() + "#" + method + " failed", e);
            return Map.of();
        }
    }
}
