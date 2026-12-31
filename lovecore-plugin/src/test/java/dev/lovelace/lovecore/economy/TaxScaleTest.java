package dev.lovelace.lovecore.economy;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TaxScaleTest {

    @Test
    void npcRateFollowsThePolitenessScale() {
        double[] scale = {75, 30, 25, 20, 15, 10, 5};
        assertEquals(75.0, TaxOracleImpl.npcPercent(scale, 0));
        assertEquals(20.0, TaxOracleImpl.npcPercent(scale, 3));
        assertEquals(5.0, TaxOracleImpl.npcPercent(scale, 6));
        assertEquals(75.0, TaxOracleImpl.npcPercent(scale, -1));
        assertEquals(5.0, TaxOracleImpl.npcPercent(scale, 9));
    }
}
