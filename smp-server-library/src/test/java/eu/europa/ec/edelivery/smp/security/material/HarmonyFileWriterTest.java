package eu.europa.ec.edelivery.smp.security.material;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HarmonyFileWriterTest {

    @TempDir
    Path securityDirectory;

    /** The variant for content a tool writes itself, filling the temporary file it is handed. */
    @Test
    void theProducerVariantSettlesWhatTheProducerWroteUnderTheModeItWasGiven() throws IOException {
        Path keyFile = securityDirectory.resolve("keys").resolve("encrypted.key");

        HarmonyFileWriter.writeAtomically(keyFile,
                target -> Files.writeString(target, "the-key-material"), HarmonyFileWriter.OWNER_ONLY);

        assertEquals("the-key-material", Files.readString(keyFile));
        assertEquals(HarmonyFileWriter.OWNER_ONLY,
                PosixFilePermissions.toString(Files.getPosixFilePermissions(keyFile)));
    }

    @Test
    void aFailedWriteLeavesNothingBesideTheDestination() throws IOException {
        Path keyFile = securityDirectory.resolve("encrypted.key");

        assertThrows(IllegalStateException.class, () -> HarmonyFileWriter.writeAtomically(keyFile,
                target -> {
                    throw new IOException("the producer gave up");
                }, HarmonyFileWriter.OWNER_ONLY));

        assertFalse(Files.exists(keyFile));
        try (var files = Files.list(securityDirectory)) {
            assertEquals(0, files.count());
        }
    }

}
