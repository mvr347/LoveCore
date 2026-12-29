package dev.lovelace.lovecore.content;

import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Who has been offered the pack and who still has to load it. Plain state with no Bukkit calls, so the rules are
 * testable; {@link PackGuard} turns the verdicts into kicks and freezes. Main thread only.
 */
final class PackGate {

    enum Verdict {
        /** Keep waiting. */
        NONE,
        /** The player may play: the pack is loaded, or failing it is tolerated. */
        RELEASE,
        /** The player refused the pack. */
        KICK_DECLINED,
        /** The pack could not be downloaded or applied. */
        KICK_FAILED,
        /** The pack was taken off a player who had it: offer it again. */
        RESEND
    }

    private static final long RESEND_COOLDOWN_MS = 30_000;

    private final class Session {
        String sha1;
        boolean waiting;
        long ticket;
        long resentAt = Long.MIN_VALUE / 2;
    }

    private final Map<UUID, Session> sessions = new HashMap<>();
    private long tickets;

    /**
     * Records that the pack with this hash is being sent. With {@code hold} the player waits until it is loaded.
     *
     * @return the ticket of this wait, for {@link #stillWaiting}
     */
    long offered(UUID player, String sha1, boolean hold, long now) {
        Session session = sessions.computeIfAbsent(player, id -> new Session());
        session.sha1 = sha1;
        session.waiting |= hold;
        session.ticket = ++tickets;
        // A client that gets the same pack again drops the old copy first: that is not a removal.
        session.resentAt = now;
        return session.ticket;
    }

    boolean offeredAlready(UUID player, String sha1) {
        Session session = sessions.get(player);
        return session != null && sha1.equals(session.sha1);
    }

    boolean offeredAny(UUID player) {
        return sessions.containsKey(player);
    }

    boolean waiting(UUID player) {
        Session session = sessions.get(player);
        return session != null && session.waiting;
    }

    boolean stillWaiting(UUID player, long ticket) {
        Session session = sessions.get(player);
        return session != null && session.waiting && session.ticket == ticket;
    }

    Verdict status(UUID player, Status status, boolean kickOnDecline, boolean kickOnFail, long now) {
        Session session = sessions.get(player);
        if (session == null) {
            return Verdict.NONE;
        }
        return switch (status) {
            case ACCEPTED, DOWNLOADED -> Verdict.NONE;
            case SUCCESSFULLY_LOADED -> release(session);
            case DECLINED -> kickOnDecline ? Verdict.KICK_DECLINED : release(session);
            case FAILED_DOWNLOAD, FAILED_RELOAD, INVALID_URL -> kickOnFail ? Verdict.KICK_FAILED : release(session);
            // While waiting this is the old copy making way for the new one.
            case DISCARDED -> {
                if (session.waiting || now - session.resentAt < RESEND_COOLDOWN_MS) {
                    yield Verdict.NONE;
                }
                session.resentAt = now;
                yield Verdict.RESEND;
            }
        };
    }

    private static Verdict release(Session session) {
        session.waiting = false;
        return Verdict.RELEASE;
    }

    void forget(UUID player) {
        sessions.remove(player);
    }

    void clear() {
        sessions.clear();
    }
}
