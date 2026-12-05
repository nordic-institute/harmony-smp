package eu.europa.ec.edelivery.smp.security.material;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyPair;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class HarmonyStoreFileTest {

    private static final String DESCRIPTION = "TLS keystore";

    @TempDir
    Path securityDirectory;

    private Path storePath() {
        return securityDirectory.resolve("tls-keystore.p12");
    }

    @Test
    void saveOpenAndCertificateRoundTrip() throws IOException {
        Path path = storePath();
        assertFalse(Files.isRegularFile(path));

        KeyPair keyPair = HarmonyCertificateGenerator.generateKeyPair();
        X509Certificate certificate = HarmonyCertificateGenerator.selfSignedCertificate(
                HarmonyCertificateGenerator.CertificateProfile.TLS_ENDPOINT, keyPair,
                "CN=unit.example.org", "DNS:unit.example.org");
        KeyStore created = HarmonyStoreFile.emptyStore("pkcs12", DESCRIPTION);
        HarmonyStoreFile.putKeyEntry(created, "unit-alias", keyPair, certificate, "store-password");
        HarmonyStoreFile.save(path, DESCRIPTION, created, "store-password");

        assertTrue(Files.isRegularFile(path));
        assertTrue(HarmonyStoreFile.opens(path, "pkcs12", DESCRIPTION, "store-password"));
        KeyStore reopened = HarmonyStoreFile.open(path, "pkcs12", DESCRIPTION, "store-password");
        assertNotNull(HarmonyStoreFile.certificateOf(reopened, "unit-alias"));
        assertNull(HarmonyStoreFile.certificateOf(reopened, "not-the-alias"));
        assertEquals("rw-r-----", PosixFilePermissions.toString(Files.getPosixFilePermissions(path)));
    }

    /**
     * The two path-based writers: the creation writer refuses a name that is taken, a dangling link
     * included, and leaves the file as it was, and the replacing writer publishes over it.
     */
    @Test
    void saveNewRefusesATakenNameAndSaveReplacesIt() throws IOException {
        Path path = storePath();
        KeyStore first = HarmonyStoreFile.emptyStore("pkcs12", DESCRIPTION);
        HarmonyStoreFile.saveNew(path, DESCRIPTION, first, "first-password");
        byte[] firstBytes = Files.readAllBytes(path);
        assertTrue(HarmonyStoreFile.opens(path, "pkcs12", DESCRIPTION, "first-password"));
        assertEquals("rw-r-----", PosixFilePermissions.toString(Files.getPosixFilePermissions(path)));

        KeyStore second = HarmonyStoreFile.emptyStore("pkcs12", DESCRIPTION);
        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                () -> HarmonyStoreFile.saveNew(path, DESCRIPTION, second, "second-password"));
        assertTrue(refusal.getMessage().contains("the name is already taken"), refusal.getMessage());
        assertArrayEquals(firstBytes, Files.readAllBytes(path));
        try (var files = Files.list(securityDirectory)) {
            assertEquals(1, files.count(), "the refused creation leaves no temporary file beside the store");
        }

        Path dangling = securityDirectory.resolve("dangling.p12");
        Files.createSymbolicLink(dangling, securityDirectory.resolve("gone.p12"));
        assertThrows(IllegalStateException.class,
                () -> HarmonyStoreFile.saveNew(dangling, DESCRIPTION, second, "second-password"));
        assertTrue(Files.isSymbolicLink(dangling), "the dangling link is left as it was");

        HarmonyStoreFile.save(path, DESCRIPTION, second, "second-password");
        assertFalse(HarmonyStoreFile.opens(path, "pkcs12", DESCRIPTION, "first-password"));
        assertTrue(HarmonyStoreFile.opens(path, "pkcs12", DESCRIPTION, "second-password"));
    }

    @Test
    void opensAnswersFalseForAWrongStorePassword() {
        Path path = storePath();
        HarmonyStoreFile.save(path, DESCRIPTION, HarmonyStoreFile.emptyStore("pkcs12", DESCRIPTION),
                "store-password");

        assertFalse(HarmonyStoreFile.opens(path, "pkcs12", DESCRIPTION, "not-the-store-password"));
    }

    /**
     * A file fault must not answer as a rejected password: the operator would fix the wrong thing.
     */
    @Test
    void opensFailsLoudlyWhenTheFileIsNotAStore() throws IOException {
        Path path = storePath();
        Files.writeString(path, "not a keystore at all");

        assertThrows(IllegalStateException.class,
                () -> HarmonyStoreFile.opens(path, "pkcs12", DESCRIPTION, "any-password"));
    }

    @Test
    void opensFailsLoudlyWhenTheFileCannotBeRead() {
        Path path = storePath();
        HarmonyStoreFile.save(path, DESCRIPTION, HarmonyStoreFile.emptyStore("pkcs12", DESCRIPTION),
                "store-password");
        path.toFile().setReadable(false);
        assumeTrue(!Files.isReadable(path), "this user can read the file regardless of its mode");

        try {
            assertThrows(IllegalStateException.class,
                    () -> HarmonyStoreFile.opens(path, "pkcs12", DESCRIPTION, "store-password"));
        } finally {
            path.toFile().setReadable(true);
        }
    }

    @Test
    void aPublishedCertificateRoundTripsAsTheSameBytes() throws Exception {
        KeyPair keyPair = HarmonyCertificateGenerator.generateKeyPair();
        X509Certificate certificate = HarmonyCertificateGenerator.selfSignedCertificate(
                HarmonyCertificateGenerator.CertificateProfile.TLS_ENDPOINT, keyPair,
                "CN=unit.example.org", null);
        Path published = securityDirectory.resolve("certs/tls-selfsigned.cer");

        HarmonyStoreFile.writeCertificate(published, certificate);

        X509Certificate read;
        try (InputStream content = Files.newInputStream(published)) {
            read = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(content);
        }
        assertArrayEquals(certificate.getEncoded(), read.getEncoded());
    }

    // --- Password files under the trailing-terminator contract
    // ------------------------------------

    @Test
    void aPasswordRoundTripsUnderOwnerOnlyMode() throws IOException {
        Path passwordFile = HarmonyStoreFile.storePasswordFile(storePath());

        HarmonyStoreFile.writePassword(passwordFile, "store-password");

        assertEquals("tls-keystore.p12.password", passwordFile.getFileName().toString());
        assertEquals("store-password", HarmonyStoreFile.readPassword(passwordFile));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(passwordFile)));
    }

    /** The line terminators are the file medium's own, never password bytes. */
    @Test
    void aReadStripsExactlyTheTrailingLineTerminators() throws IOException {
        Path passwordFile = securityDirectory.resolve("restored.password");
        Files.writeString(passwordFile, "hand-restored\n");

        assertEquals("hand-restored", HarmonyStoreFile.readPassword(passwordFile));
    }

    /** A space is a legal password byte everywhere, ends included. */
    @Test
    void aReadPreservesSurroundingSpaces() throws IOException {
        Path passwordFile = securityDirectory.resolve("spaced.password");
        Files.writeString(passwordFile, " padded password \r\n");

        assertEquals(" padded password ", HarmonyStoreFile.readPassword(passwordFile));
    }

    @Test
    void aFileOfNothingButTerminatorsReadsAsNoPasswordAtAll() throws IOException {
        Path passwordFile = securityDirectory.resolve("blank.password");
        Files.writeString(passwordFile, "\n\n");

        assertNull(HarmonyStoreFile.readPassword(passwordFile));
    }

    /** The write strips what the read strips, so the file never carries invisible characters. */
    @Test
    void aWriteStripsTheTrailingTerminatorsAndRefusesABlankPassword() throws IOException {
        Path passwordFile = securityDirectory.resolve("written.password");

        HarmonyStoreFile.writePassword(passwordFile, "store-password\n");
        assertEquals("store-password", Files.readString(passwordFile));

        assertThrows(IllegalStateException.class,
                () -> HarmonyStoreFile.writePassword(passwordFile, "\n"));
        assertThrows(IllegalStateException.class,
                () -> HarmonyStoreFile.writePassword(passwordFile, null));
    }

}
