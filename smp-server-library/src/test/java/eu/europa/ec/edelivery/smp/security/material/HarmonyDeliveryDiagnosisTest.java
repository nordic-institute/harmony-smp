package eu.europa.ec.edelivery.smp.security.material;

import eu.europa.ec.edelivery.smp.exceptions.HarmonyImmutableDeliveryException.DeliveryShape;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HarmonyDeliveryDiagnosisTest {

    private static final String DESCRIPTION = "TLS keystore";

    @TempDir
    Path securityDirectory;

    private Path storePath() {
        return securityDirectory.resolve("tls-keystore.p12");
    }

    /**
     * The startup notice's classification: the two shapes a console change will be refused on, else
     * nothing.
     */
    @Test
    void theDeliveryShapeNamesASingleFileMountBeforeAReadOnlyStoreAndIsEmptyForAnOrdinaryFile() {
        Path mounted = Paths.get("/var/lib/harmony-smp/smp-truststore.p12");
        Path ordinary = Paths.get("/var/lib/harmony-smp/security/smp-keystore.p12");

        assertEquals(Optional.of(DeliveryShape.SINGLE_FILE_MOUNT),
                HarmonyDeliveryDiagnosis.deliveryShape(mounted, mountinfoLines(), false));
        assertEquals(Optional.of(DeliveryShape.SINGLE_FILE_MOUNT),
                HarmonyDeliveryDiagnosis.deliveryShape(mounted, mountinfoLines(), true));
        assertEquals(Optional.of(DeliveryShape.READ_ONLY_DELIVERY),
                HarmonyDeliveryDiagnosis.deliveryShape(ordinary, mountinfoLines(), true));
        assertEquals(Optional.empty(), HarmonyDeliveryDiagnosis.deliveryShape(ordinary, mountinfoLines(), false));
    }

    /** The probe over a real file: an ordinary writable store on this host answers nothing. */
    @Test
    void theDeliveryShapeOfAnOrdinaryStoreIsEmptyAndOfAMissingFileToo() {
        Path path = storePath();
        HarmonyStoreFile.save(path, DESCRIPTION, HarmonyStoreFile.emptyStore("pkcs12", DESCRIPTION),
                "store-password");

        assertEquals(Optional.empty(), HarmonyDeliveryDiagnosis.deliveryShape(path));
        assertEquals(Optional.empty(), HarmonyDeliveryDiagnosis.deliveryShape(securityDirectory.resolve("absent.p12")));
    }

    @Test
    void theDiagnosisRecognisesADestinationThatIsItselfAMountPoint() {
        assertTrue(HarmonyDeliveryDiagnosis.diagnoseMountPoint(
                Paths.get("/var/lib/harmony-smp/smp-truststore.p12"), mountinfoLines()));
    }

    @Test
    void theDiagnosisAnswersNoForADestinationInsideAMountedDirectory() {
        assertFalse(HarmonyDeliveryDiagnosis.diagnoseMountPoint(
                Paths.get("/var/lib/harmony-smp/security/smp-keystore.p12"), mountinfoLines()));
    }

    /** The kernel escapes the characters that would otherwise split a field, a space as 040. */
    @Test
    void theDiagnosisUndoesTheOctalEscapesOfAMountPointHoldingASpace() {
        assertTrue(HarmonyDeliveryDiagnosis.diagnoseMountPoint(
                Paths.get("/var/lib/harmony-smp/my store.p12"), mountinfoLines()));
    }

    /** Shaped exactly as the kernel writes them, a bind-mounted file among ordinary mounts. */
    private static List<String> mountinfoLines() {
        return List.of(
                "111 72 0:52 / / rw,relatime - overlay overlay rw,lowerdir=/snapshots/1",
                "113 111 0:61 / /proc rw,nosuid,nodev,noexec,relatime - proc proc rw",
                "120 111 0:46 /host/smp-truststore.p12 /var/lib/harmony-smp/smp-truststore.p12"
                        + " rw,nosuid,nodev,relatime - virtiofs virtiofs2 rw,ignore_atime",
                "121 111 0:46 /host/my\\040store.p12 /var/lib/harmony-smp/my\\040store.p12"
                        + " rw,nosuid,nodev,relatime - virtiofs virtiofs2 rw,ignore_atime",
                "122 111 0:47 / /var/lib/harmony-smp/security rw,relatime - ext4 /dev/sda1 rw");
    }
}
