package dev.lovelace.lovecore.economy;

import dev.lovelace.lovecore.api.LoveCore;
import dev.lovelace.lovecore.api.economy.TaxOracle;
import dev.lovelace.lovecore.api.social.BehaviorLevels;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Считает единую ставку налога по ступеням LoveBehavior.
 *
 * <p>2026-12-31: покупки у NPC ({@link #rate}) идут по своей шкале {@code tax.npc-percent-by-politeness}
 * (выбор владельца: та же, что в обмене LoveTrades). Формула ниже теперь только для рынка ({@link #tradeRate}).</p>
 *
 * <p>Формула: ступень вежливости "Ужасно" (0) всегда даёт {@code terrible-forced-percent} без
 * исключений — стиль игры её не трогает. На остальных ступенях берётся базовая ставка по
 * вежливости (config: {@code base-percent-by-politeness}), после чего стиль игры сдвигает её:
 * нейтральный стиль (ступень 3) ставку не меняет, агрессивный (0) поднимает линейно до
 * {@code base + aggressive-bonus-percent}, добрый (6) опускает линейно до {@code min-percent}.
 * Итог зажимается в [{@code min-percent}, {@code max-percent}].</p>
 *
 * <p>Если LoveBehavior не установлен ({@link BehaviorLevels} не зарегистрирован), обе ступени
 * считаются нейтральными (3) — игрок платит базовую ставку для середины шкалы вежливости, без
 * поправки стиля игры.</p>
 */
public final class TaxOracleImpl implements TaxOracle {

    private final Plugin plugin;
    // rate()/tradeRate()/isGatedAction() carry no thread-confinement contract (unlike
    // PhysicalEconomy, which needs a live Player) — other plugins may legitimately call them
    // from an async task, while load() rewrites these fields on the main thread during
    // /lovecoreadmin reload or /tax reload. volatile (and a concurrent map, so a reader never
    // observes an in-progress clear()+refill()) keeps that safe without changing behavior.
    private volatile boolean enabled;
    private final Map<Integer, Double> basePercentByPoliteness = new ConcurrentHashMap<>();
    private volatile double terribleForcedPercent;
    private volatile double minPercent;
    private volatile double maxPercent;
    private volatile double aggressiveBonusPercent;
    private volatile double tradeSofteningPercent;
    private volatile int clanCreationBlockedBelowPoliteness;
    private volatile double[] npcPercentByPoliteness = DEFAULT_NPC_PERCENT;

    private static final double[] DEFAULT_NPC_PERCENT = {75, 30, 25, 20, 15, 10, 5};

    public TaxOracleImpl(Plugin plugin) {
        this.plugin = plugin;
        load();
    }

    public void reload() {
        load();
    }

    private void load() {
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("tax");
        enabled = section == null || section.getBoolean("enabled", true);

        basePercentByPoliteness.clear();
        ConfigurationSection base = section == null ? null : section.getConfigurationSection("base-percent-by-politeness");
        for (int level = 0; level <= BehaviorLevels.MAX_LEVEL; level++) {
            double fallback = defaultBasePercent(level);
            double value = base == null ? fallback : base.getDouble(String.valueOf(level), fallback);
            basePercentByPoliteness.put(level, value);
        }

        terribleForcedPercent = section == null ? 75.0 : section.getDouble("terrible-forced-percent", 75.0);
        minPercent = section == null ? 5.0 : section.getDouble("min-percent", 5.0);
        maxPercent = section == null ? 75.0 : section.getDouble("max-percent", 75.0);
        aggressiveBonusPercent = section == null ? 12.0 : section.getDouble("aggressive-bonus-percent", 12.0);
        tradeSofteningPercent = section == null ? 50.0 : section.getDouble("trade-softening-percent", 50.0);
        List<Double> npc = section == null ? List.of() : section.getDoubleList("npc-percent-by-politeness");
        npcPercentByPoliteness = npc.size() == DEFAULT_NPC_PERCENT.length
                ? npc.stream().mapToDouble(Double::doubleValue).toArray() : DEFAULT_NPC_PERCENT;
        clanCreationBlockedBelowPoliteness = section == null ? 2 : section.getInt("clan-creation-blocked-below-politeness", 2);
    }

    private static double defaultBasePercent(int level) {
        return switch (level) {
            case 0 -> 75.0;
            case 1 -> 45.0;
            case 2 -> 35.0;
            case 3 -> 25.0;
            case 4 -> 18.0;
            case 5 -> 12.0;
            default -> 5.0;
        };
    }

    @Override
    public double rate(UUID playerId) {
        if (!enabled) {
            return 0.0;
        }
        BehaviorLevels levels = LoveCore.service(BehaviorLevels.class).orElse(null);
        int politeness = levels == null || playerId == null ? BehaviorLevels.MAX_LEVEL / 2 : levels.politenessLevel(playerId);
        return npcPercent(npcPercentByPoliteness, politeness) / 100.0;
    }

    static double npcPercent(double[] scale, int politeness) {
        return Math.max(0.0, Math.min(100.0, scale[Math.max(0, Math.min(scale.length - 1, politeness))]));
    }

    /** The market rate (player shops and trades), before the trade softening: politeness shifted by play style. */
    private double marketRate(UUID playerId) {
        if (!enabled) {
            return 0.0;
        }
        BehaviorLevels levels = LoveCore.service(BehaviorLevels.class).orElse(null);
        int politeness = levels == null || playerId == null ? BehaviorLevels.MAX_LEVEL / 2 : levels.politenessLevel(playerId);
        if (politeness <= 0) {
            return clampPercent(terribleForcedPercent) / 100.0;
        }
        int playstyle = levels == null || playerId == null ? BehaviorLevels.MAX_LEVEL / 2 : levels.playstyleLevel(playerId);
        double base = basePercentByPoliteness.getOrDefault(politeness, defaultBasePercent(politeness));

        double adjusted;
        int neutral = BehaviorLevels.MAX_LEVEL / 2;
        if (playstyle <= neutral) {
            double t = neutral == 0 ? 0 : (neutral - playstyle) / (double) neutral;
            adjusted = base + t * aggressiveBonusPercent;
        } else {
            double span = BehaviorLevels.MAX_LEVEL - neutral;
            double t = span == 0 ? 0 : (playstyle - neutral) / span;
            adjusted = base - t * (base - minPercent);
        }
        return clampPercent(adjusted) / 100.0;
    }

    @Override
    public double tradeRate(UUID playerId) {
        if (!enabled) {
            return 0.0;
        }
        BehaviorLevels levels = LoveCore.service(BehaviorLevels.class).orElse(null);
        int politeness = levels == null || playerId == null ? BehaviorLevels.MAX_LEVEL / 2 : levels.politenessLevel(playerId);
        double full = marketRate(playerId);
        if (politeness <= 0) {
            return full;
        }
        return full * (1.0 - clampPercent(tradeSofteningPercent) / 100.0);
    }

    @Override
    public boolean isGatedAction(UUID playerId, GatedAction action) {
        if (action != GatedAction.CLAN_CREATION) {
            return false;
        }
        BehaviorLevels levels = LoveCore.service(BehaviorLevels.class).orElse(null);
        if (levels == null || playerId == null) {
            return false;
        }
        return levels.politenessLevel(playerId) < clanCreationBlockedBelowPoliteness;
    }

    private double clampPercent(double value) {
        return Math.max(minPercent, Math.min(maxPercent, value));
    }
}
