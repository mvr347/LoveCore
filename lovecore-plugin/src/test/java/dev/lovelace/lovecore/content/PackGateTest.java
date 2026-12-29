package dev.lovelace.lovecore.content;

import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackGateTest {

    private final PackGate gate = new PackGate();
    private final UUID player = UUID.randomUUID();

    private PackGate.Verdict status(Status status, long now) {
        return gate.status(player, status, true, true, now);
    }

    @Test
    void waitsUntilThePackIsLoaded() {
        gate.offered(player, "a", true, 0);
        assertEquals(PackGate.Verdict.NONE, status(Status.ACCEPTED, 1));
        assertEquals(PackGate.Verdict.NONE, status(Status.DOWNLOADED, 2));
        assertTrue(gate.waiting(player));
        assertEquals(PackGate.Verdict.RELEASE, status(Status.SUCCESSFULLY_LOADED, 3));
        assertFalse(gate.waiting(player));
    }

    @Test
    void refusalAndFailureKickWhenAsked() {
        gate.offered(player, "a", true, 0);
        assertEquals(PackGate.Verdict.KICK_DECLINED, status(Status.DECLINED, 1));
        assertEquals(PackGate.Verdict.KICK_FAILED, status(Status.FAILED_DOWNLOAD, 1));
        assertEquals(PackGate.Verdict.KICK_FAILED, status(Status.INVALID_URL, 1));
        assertEquals(PackGate.Verdict.KICK_FAILED, status(Status.FAILED_RELOAD, 1));
        assertEquals(PackGate.Verdict.RELEASE, gate.status(player, Status.DECLINED, false, false, 2));
        assertFalse(gate.waiting(player));
    }

    @Test
    void replacingTheCopyIsNotARemoval() {
        gate.offered(player, "a", true, 0);
        assertEquals(PackGate.Verdict.NONE, status(Status.DISCARDED, 1));
        assertTrue(gate.waiting(player));
        status(Status.SUCCESSFULLY_LOADED, 2);
        gate.offered(player, "a", false, 100_000);
        assertEquals(PackGate.Verdict.NONE, status(Status.DISCARDED, 100_001));
    }

    @Test
    void aRemovedPackIsOfferedAgainButNotInALoop() {
        gate.offered(player, "a", true, 0);
        status(Status.SUCCESSFULLY_LOADED, 1);
        assertEquals(PackGate.Verdict.RESEND, status(Status.DISCARDED, 60_000));
        assertEquals(PackGate.Verdict.NONE, status(Status.DISCARDED, 60_001));
    }

    @Test
    void anOldTimeoutDoesNotHitANewWait() {
        long first = gate.offered(player, "a", true, 0);
        long second = gate.offered(player, "b", true, 1);
        assertFalse(gate.stillWaiting(player, first));
        assertTrue(gate.stillWaiting(player, second));
        assertTrue(gate.offeredAlready(player, "b"));
        gate.forget(player);
        assertFalse(gate.stillWaiting(player, second));
        assertEquals(PackGate.Verdict.NONE, status(Status.DECLINED, 2));
    }
}
