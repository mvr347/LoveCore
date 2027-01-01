package dev.lovelace.lovecore.api.economy;

import java.util.UUID;

/**
 * Налог по репутации на денежные операции (кроме чёрного/секретного рынка).
 *
 * <p>{@link #rate(UUID)} - операции с NPC и сервером: ставка только по ступени вежливости (Изгой 75%, дальше от 30 до 5).
 * {@link #tradeRate(UUID)} - рынок между игроками (лавки): своя формула по вежливости и стилю игры, смягчённая вдвое,
 * кроме ужасной вежливости. Подробности в реализации.</p>
 *
 * <p>{@link #applyToCost} увеличивает то, что платит игрок, {@link #applyToPayout} уменьшает то, что он получает.</p>
 */
public interface TaxOracle {

    /** Ставка налога 0.0..1.0 для операций игрока с NPC/сервером. */
    double rate(UUID playerId);

    /** Ставка рынка между игроками: половина рыночной, кроме ужасной вежливости, где смягчения нет. */
    double tradeRate(UUID playerId);

    /** Запрещено ли игроку данное действие из-за низкой вежливости (например, создание клана). */
    boolean isGatedAction(UUID playerId, GatedAction action);

    /** Действия, которые полностью блокируются при низкой вежливости, а не облагаются налогом. */
    enum GatedAction {
        /** Создание клана — недоступно при вежливости «Ужасно» и «Плохо» (ступени 0-1). */
        CLAN_CREATION
    }

    /** Применяет налог к сумме, которую игрок платит (увеличивает стоимость). */
    default long applyToCost(UUID playerId, long baseCost) {
        return Math.round(baseCost * (1.0 + rate(playerId)));
    }

    /** Применяет налог к сумме, которую игрок получает (уменьшает выплату). */
    default long applyToPayout(UUID playerId, long basePayout) {
        return Math.round(basePayout * (1.0 - rate(playerId)));
    }

    /** То же самое, смягчённое для прямой сделки между двумя игроками. */
    default long applyTradeCost(UUID playerId, long baseCost) {
        return Math.round(baseCost * (1.0 + tradeRate(playerId)));
    }

    /** То же самое, смягчённое для прямой сделки между двумя игроками. */
    default long applyTradePayout(UUID playerId, long basePayout) {
        return Math.round(basePayout * (1.0 - tradeRate(playerId)));
    }
}
