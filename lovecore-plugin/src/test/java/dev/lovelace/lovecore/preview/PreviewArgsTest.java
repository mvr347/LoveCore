package dev.lovelace.lovecore.preview;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PreviewArgsTest {

    @Test
    void statesAreLoweredAndUnique() {
        assertEquals(Set.of("locked", "admin"), PreviewArgs.states(new String[] {"p", "m", "Locked", "admin", "locked", ""}));
    }

    @Test
    void unsupportedStateIsReported() {
        assertEquals(List.of("lockd"), PreviewArgs.unknown(Set.of("lockd"), List.of("locked")));
    }

    @Test
    void completionSkipsUsed() {
        assertEquals(List.of("empty"), PreviewArgs.complete(List.of("empty", "locked"), "", Set.of("locked")));
    }
}
