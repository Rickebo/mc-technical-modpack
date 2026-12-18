package dev.rickebo.inventorytools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ChestRecoveryJournalTest {
    private static final UUID PLAYER = UUID.fromString("ef998c4b-a9b2-4c28-a91d-5e250c1f0101");

    @Test
    void integratedJournalFingerprintRetains26_3Identity() throws Exception {
        Path worldPath = Path.of("journal-world").toAbsolutePath().normalize();
        long biomeZoomSeed = 0xfedcba9876543210L;
        String oldIdentity = "singleplayer:" + worldPath + "|" + PLAYER + "|"
                + Long.toUnsignedString(biomeZoomSeed);

        assertEquals(sha256(oldIdentity), ChestRecoveryJournal.singleplayerFingerprint(worldPath, PLAYER, biomeZoomSeed));
    }

    @Test
    void multiplayerFingerprintUsesNewNamespaceAndNormalizedAddress() throws Exception {
        String fingerprint = ChestRecoveryJournal.multiplayerFingerprint(" Example.Test:25565 ", PLAYER);

        assertEquals(fingerprint, ChestRecoveryJournal.multiplayerFingerprint("example.test:25565", PLAYER));
        assertNotEquals(sha256("server:example.test:25565|" + PLAYER + "|"
                + Long.toUnsignedString(0xfedcba9876543210L)), fingerprint);
        assertNotEquals(fingerprint, ChestRecoveryJournal.multiplayerFingerprint("example.test", PLAYER));
    }

    @Test
    void multiplayerFingerprintFailsClosedWithoutAddress() throws Exception {
        assertNull(ChestRecoveryJournal.multiplayerFingerprint("  ", PLAYER));
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
