package eu.europa.ec.edelivery.smp.security.material;

import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.KeyPair;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import static eu.europa.ec.edelivery.smp.testutil.EnvironmentAssumptions.assumeUnset;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class HarmonyTlsMaterialToolTest {

    private static final String TLS_SUBJECT = "CN=node.example.org";

    private static final String FOUND_LINE = "TLS material found on this volume: keystore and truststore present, nothing generated.";

    @Test
    void aDanglingSelectedPasswordFileRefusesBeforeGeneration() throws Exception {
        Path passwordFile = HarmonyStoreFile.storePasswordFile(keystorePath);
        Path missing = securityDirectory.resolve("missing-password");
        Files.createSymbolicLink(passwordFile, missing);

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class, () -> tool().provision());

        assertEquals(HarmonyProvisionRefusal.Reason.STORE_UNREADABLE, refusal.getReason());
        assertEquals(missing, Files.readSymbolicLink(passwordFile));
        assertFalse(Files.exists(keystorePath));
        assertFalse(Files.exists(truststorePath));
        assertFalse(Files.exists(HarmonyStoreFile.storePasswordFile(truststorePath)));
    }

    @Test
    void aStoreInspectionErrorRefusesBeforeAnyCredentialIsGenerated() throws Exception {
        Path loop = securityDirectory.resolve("uninspectable");
        Files.createSymbolicLink(loop, loop.getFileName());
        Path inaccessibleStore = loop.resolve("keystore.p12");
        environment.put("HARMONY_TLS_KEYSTORE_PATH", inaccessibleStore.toString());
        environment.put("HARMONY_TLS_KEYSTORE_PASSWORD", "supplied-password");
        IOException inspection = assertThrows(IOException.class,
                () -> Files.readAttributes(inaccessibleStore, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS));
        assertFalse(inspection instanceof NoSuchFileException, "the fixture must fail inspection, not report absence");

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class, () -> tool().provision());

        assertEquals(HarmonyProvisionRefusal.Reason.STORE_UNREADABLE, refusal.getReason());
        assertTrue(refusal.getMessage().contains("cannot be inspected"), refusal.getMessage());
        assertEquals(loop.getFileName(), Files.readSymbolicLink(loop));
        assertFalse(Files.exists(keystorePath));
        assertFalse(Files.exists(truststorePath));
        assertFalse(Files.exists(HarmonyStoreFile.storePasswordFile(truststorePath)));
        try (Stream<Path> entries = Files.list(securityDirectory)) {
            assertEquals(List.of(loop), entries.toList(), "no material or credential is generated");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"HARMONY_TLS_KEYSTORE_PASSWORD", "HARMONY_TLS_KEYSTORE_PASSWORD_FILE"})
    void aSuppliedPasswordDisplacesADanglingPasswordFile(String variable) throws Exception {
        Path passwordFile = HarmonyStoreFile.storePasswordFile(keystorePath);
        Path missing = securityDirectory.resolve("missing-password");
        Files.createSymbolicLink(passwordFile, missing);
        Path supplied = securityDirectory.resolve("operator-password");
        Files.writeString(supplied, "supplied-password");
        environment.put(variable, variable.endsWith("_FILE") ? supplied.toString() : "supplied-password");
        environment.put("HARMONY_CLASS_OPERATOR", variable);

        tool().provision();

        assertEquals(missing, Files.readSymbolicLink(passwordFile));
        assertNotNull(open(keystorePath, "supplied-password"));
    }

    @Test
    void aUsablePasswordFileLinkIsPreservedAndUsed() throws Exception {
        Path passwordFile = HarmonyStoreFile.storePasswordFile(keystorePath);
        Path target = securityDirectory.resolve("kept-password");
        Files.writeString(target, "kept-password");
        Files.createSymbolicLink(passwordFile, target);

        tool().provision();

        assertEquals(target, Files.readSymbolicLink(passwordFile));
        assertEquals("kept-password", Files.readString(target));
        assertNotNull(open(keystorePath, "kept-password"));
    }

    @TempDir
    Path securityDirectory;

    private Map<String, String> environment;

    private Path keystorePath;

    private Path truststorePath;

    private Path publishedCertificate;

    @BeforeEach
    void setUp() {
        keystorePath = securityDirectory.resolve("tls-keystore.p12");
        truststorePath = securityDirectory.resolve("tls-truststore.p12");
        publishedCertificate = securityDirectory.resolve("certs/tls-selfsigned.cer");
        environment = new HashMap<>(Map.of(
                "HARMONY_TLS_KEYSTORE_PATH", keystorePath.toString(),
                "HARMONY_TLS_KEYSTORE_TYPE", "pkcs12",
                "HARMONY_TLS_TRUSTSTORE_PATH", truststorePath.toString(),
                "HARMONY_TLS_TRUSTSTORE_TYPE", "pkcs12",
                "HARMONY_TLS_CERT_PATH", publishedCertificate.toString()));
    }

    private HarmonyTlsMaterialTool tool() {
        return tool(TLS_SUBJECT);
    }

    private HarmonyTlsMaterialTool tool(String subject) {
        return new HarmonyTlsMaterialTool(environment, subject, "DNS:node.example.org");
    }

    /** The operator's channel: the value plus its membership in the operator class index. */
    private void operatorSets(String variable, String value) {
        environment.put(variable, value);
        String index = environment.getOrDefault(HarmonyProvenance.OPERATOR_INDEX, "");
        environment.put(HarmonyProvenance.OPERATOR_INDEX, index.isEmpty() ? variable : index + " " + variable);
    }

    private KeyStore open(Path path, String password) {
        try (InputStream content = Files.newInputStream(path)) {
            KeyStore keyStore = KeyStore.getInstance("pkcs12");
            keyStore.load(content, password.toCharArray());
            return keyStore;
        } catch (Exception openFailure) {
            throw new IllegalStateException("could not open " + path, openFailure);
        }
    }

    private X509Certificate certificateIn(Path path, String password) throws Exception {
        return (X509Certificate) open(path, password).getCertificate(HarmonyTlsMaterialTool.KEY_ALIAS);
    }

    private static X509Certificate certificateAt(Path file) throws Exception {
        try (InputStream content = Files.newInputStream(file)) {
            return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(content);
        }
    }

    private static boolean sameBytes(X509Certificate one, X509Certificate other) throws Exception {
        return Arrays.equals(one.getEncoded(), other.getEncoded());
    }

    private String passwordOf(Path storePath) {
        return HarmonyStoreFile.readPassword(HarmonyStoreFile.storePasswordFile(storePath));
    }

    private Path passwordFile(Path storePath) {
        return HarmonyStoreFile.storePasswordFile(storePath);
    }

    /**
     * Every file under the security directory with its content, to prove a start changed nothing.
     */
    private Map<String, String> volumeSnapshot() throws IOException {
        Map<String, String> snapshot = new TreeMap<>();
        try (Stream<Path> files = Files.walk(securityDirectory)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                snapshot.put(securityDirectory.relativize(file).toString(),
                        Integer.toHexString(Arrays.hashCode(Files.readAllBytes(file))));
            }
        }
        return snapshot;
    }

    private String provisionCapturingOutput() {
        PrintStream original = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured));
        try {
            tool().provision();
        } finally {
            System.setOut(original);
        }
        return captured.toString();
    }

    // --- Generation and what it leaves
    // -------------------------------------------------------------

    @Test
    void aFirstStartGeneratesStoresExportsTheCertificateAndTrustsItself() throws Exception {
        tool().provision();

        assertTrue(Files.isRegularFile(keystorePath));
        assertTrue(Files.isRegularFile(truststorePath));
        // the password of every store sits beside it, and it opens the store
        X509Certificate inKeystore = certificateIn(keystorePath, passwordOf(keystorePath));
        assertNotNull(inKeystore);
        // the key entry opens under the keystore's own password: no separate key password exists
        assertNotNull(open(keystorePath, passwordOf(keystorePath)).getKey(
                HarmonyTlsMaterialTool.KEY_ALIAS, passwordOf(keystorePath).toCharArray()));
        // the truststore trusts this node's own endpoint, so it can reach itself
        assertTrue(sameBytes(inKeystore, certificateIn(truststorePath, passwordOf(truststorePath))));
        assertTrue(sameBytes(inKeystore, certificateAt(publishedCertificate)));
    }

    @Test
    void aSecondStartRegeneratesNothingAndSaysWhatItFound() throws Exception {
        tool().provision();
        Map<String, String> afterFirstStart = volumeSnapshot();

        String secondStart = provisionCapturingOutput();

        assertEquals(afterFirstStart, volumeSnapshot());
        assertTrue(secondStart.contains(FOUND_LINE), secondStart);
        assertFalse(secondStart.contains("Creating new"), secondStart);
    }

    /**
     * The password file is written before the store it opens, so the state a crash in between
     * leaves is completable by a plain re-run, with the file's password.
     */
    @Test
    void aPasswordFileWithoutItsStoreIsReusedToCompleteTheGeneration() throws Exception {
        HarmonyStoreFile.writePassword(passwordFile(keystorePath), "crash-left-password");

        tool().provision();

        assertNotNull(certificateIn(keystorePath, "crash-left-password"));
        assertEquals("crash-left-password", passwordOf(keystorePath));
    }

    /** The export is written by the generation alone: a present keystore is never exported from. */
    @Test
    void aPresentKeystoreIsOpenedAndNeverExportedFrom() throws Exception {
        tool().provision();
        byte[] placedKeystore = Files.readAllBytes(keystorePath);
        String placedPassword = passwordOf(keystorePath);
        Files.delete(publishedCertificate);
        Files.delete(passwordFile(keystorePath));
        operatorSets("HARMONY_TLS_KEYSTORE_PATH", keystorePath.toString());
        operatorSets("HARMONY_TLS_KEYSTORE_PASSWORD", placedPassword);

        String output = provisionCapturingOutput();

        assertTrue(Arrays.equals(placedKeystore, Files.readAllBytes(keystorePath)), "the present keystore is never rewritten");
        assertFalse(Files.isRegularFile(passwordFile(keystorePath)), "a supplied password is never written down");
        assertFalse(Files.exists(publishedCertificate), "a start that generated nothing exports nothing");
        assertFalse(output.contains("Warning"), "a declared location holding a store is not warned about");
    }

    /** A stale or unreadable export is left as it is: nothing reads it and nothing maintains it. */
    @Test
    void aStaleOrUnreadableExportIsLeftAsItIs() throws Exception {
        tool().provision();
        Files.writeString(publishedCertificate, "not a certificate");

        String output = provisionCapturingOutput();

        assertFalse(output.contains("Exported"), output);
        assertEquals("not a certificate", Files.readString(publishedCertificate));
    }

    /**
     * A truststore created beside a keystore already there trusts the certificate that keystore
     * holds.
     */
    @Test
    void aNewTruststoreBesideAPresentKeystoreTrustsItsCertificate() throws Exception {
        KeyPair keyPair = HarmonyCertificateGenerator.generateKeyPair();
        X509Certificate placedCertificate = HarmonyCertificateGenerator.selfSignedCertificate(
                HarmonyCertificateGenerator.CertificateProfile.TLS_ENDPOINT, keyPair,
                "CN=operator.example.org", null);
        KeyStore placedStore = HarmonyStoreFile.emptyStore("pkcs12", "TLS keystore");
        HarmonyStoreFile.putKeyEntry(placedStore, HarmonyTlsMaterialTool.KEY_ALIAS, keyPair,
                placedCertificate, "placed-store-password");
        HarmonyStoreFile.save(keystorePath, "TLS keystore", placedStore, "placed-store-password");
        byte[] placedBytes = Files.readAllBytes(keystorePath);
        operatorSets("HARMONY_TLS_KEYSTORE_PASSWORD", "placed-store-password");

        String output = provisionCapturingOutput();

        assertTrue(output.contains("Creating new TLS truststore."), output);
        assertFalse(output.contains("Creating new TLS keystore."), output);
        assertTrue(Arrays.equals(placedBytes, Files.readAllBytes(keystorePath)), "the present keystore is untouched");
        assertFalse(Files.isRegularFile(publishedCertificate), "nothing is exported from a present keystore");
        assertTrue(sameBytes(placedCertificate, certificateIn(truststorePath, passwordOf(truststorePath))));
    }

    // --- What exists is never mutated ------------------------------------------------------------

    /** An existing truststore whose alias is free stays as it is: no entry is seeded into it. */
    @Test
    void anExistingTruststoreMissingTheOwnCertificateIsLeftAsItIs() throws Exception {
        tool().provision();
        KeyStore truststore = open(truststorePath, passwordOf(truststorePath));
        truststore.deleteEntry(HarmonyTlsMaterialTool.KEY_ALIAS);
        HarmonyStoreFile.save(truststorePath, "TLS truststore", truststore, passwordOf(truststorePath));
        byte[] emptied = Files.readAllBytes(truststorePath);

        String output = provisionCapturingOutput();

        assertTrue(Arrays.equals(emptied, Files.readAllBytes(truststorePath)), "the truststore is byte-identical after the start");
        assertFalse(output.contains("Imported"), output);
    }

    /**
     * A migrated truststore can hold a private-key entry under the platform alias. It is never
     * written over and the start succeeds without a word about it.
     */
    @Test
    void aTruststoreKeyEntryUnderTheAliasIsLeftUntouchedAndTheStartSucceeds() throws Exception {
        tool().provision();
        String password = passwordOf(truststorePath);
        KeyStore fabricated = KeyStore.getInstance("pkcs12");
        fabricated.load(null, null);
        KeyPair keyPair = HarmonyCertificateGenerator.generateKeyPair();
        fabricated.setKeyEntry(HarmonyTlsMaterialTool.KEY_ALIAS, keyPair.getPrivate(), password.toCharArray(),
                new Certificate[]{
                        HarmonyCertificateGenerator.selfSignedCertificate(
                                HarmonyCertificateGenerator.CertificateProfile.TLS_ENDPOINT, keyPair,
                                "CN=migrated", null)});
        HarmonyStoreFile.save(truststorePath, "TLS truststore", fabricated, password);
        byte[] fabricatedBytes = Files.readAllBytes(truststorePath);

        String output = provisionCapturingOutput();

        assertTrue(Arrays.equals(fabricatedBytes, Files.readAllBytes(truststorePath)),
                "the truststore is byte-identical after the start");
        assertTrue(output.contains(FOUND_LINE), output);
    }

    /**
     * The endpoint re-keyed: the existing truststore keeps the entry it had, nothing follows the
     * keystore.
     */
    @Test
    void aRegeneratedKeystoreLeavesTheExistingTruststoreEntryAsItIs() throws Exception {
        tool().provision();
        byte[] truststoreBytes = Files.readAllBytes(truststorePath);
        Files.delete(keystorePath);
        Files.delete(passwordFile(keystorePath));

        String output = provisionCapturingOutput();

        assertTrue(output.contains("Creating new TLS keystore."), output);
        assertTrue(Arrays.equals(truststoreBytes, Files.readAllBytes(truststorePath)),
                "the truststore is byte-identical after the start");
        assertFalse(sameBytes(certificateIn(keystorePath, passwordOf(keystorePath)),
                certificateIn(truststorePath, passwordOf(truststorePath))), "the old entry stays, the new certificate is not imported");
    }

    // --- The location
    // -----------------------------------------------------------------------------

    /**
     * A declared location holding no store receives a generated one under the supplied password,
     * with a warning naming the governing variable and no password file written for a supplied
     * password.
     */
    @Test
    void aDeclaredLocationHoldingNoStoreGeneratesUnderTheSuppliedPasswordWithAWarning() throws Exception {
        operatorSets("HARMONY_TLS_KEYSTORE_PATH", keystorePath.toString());
        operatorSets("HARMONY_TLS_KEYSTORE_PASSWORD", "operator-secret");

        String output = provisionCapturingOutput();

        assertTrue(output.contains("Warning: the TLS keystore is being created at [" + keystorePath
                + "], a location declared through HARMONY_TLS_KEYSTORE_PATH where no store was found."), output);
        assertFalse(output.contains("a location declared through HARMONY_TLS_TRUSTSTORE_PATH"), output);
        assertNotNull(certificateIn(keystorePath, "operator-secret"));
        assertFalse(Files.isRegularFile(passwordFile(keystorePath)), "a supplied password is never written down");
        assertTrue(Files.isRegularFile(passwordFile(truststorePath)), "the sibling with no supplied password settles its own");
    }

    /**
     * A present store at a declared path is read and validated as any other, whatever its
     * password's alphabet.
     */
    @Test
    void aPresentJksStoreAtADeclaredPathOpensUnderANonAsciiPasswordAndIsLeftAlone() throws Exception {
        String nonAscii = "Ä1aöπ€üñ-Στλς";
        Path declared = securityDirectory.resolve("operator-tls-truststore.jks");
        KeyStore placedStore = KeyStore.getInstance("JKS");
        placedStore.load(null, null);
        try (var content = Files.newOutputStream(declared)) {
            placedStore.store(content, nonAscii.toCharArray());
        }
        byte[] placed = Files.readAllBytes(declared);
        environment.put("HARMONY_TLS_TRUSTSTORE_TYPE", "JKS");
        operatorSets("HARMONY_TLS_TRUSTSTORE_PATH", declared.toString());
        operatorSets("HARMONY_TLS_TRUSTSTORE_PASSWORD", nonAscii);

        String output = provisionCapturingOutput();

        assertTrue(Arrays.equals(placed, Files.readAllBytes(declared)), "the placed store is byte-identical after the start");
        assertFalse(output.contains("Warning"), output);
    }

    /**
     * A directory at the location is an occupied name: nothing is generated over it, and nothing
     * else either.
     */
    @Test
    void aDirectoryAtTheStoreLocationRefusesBeforeAnyGeneration() throws Exception {
        Files.createDirectories(keystorePath);
        Map<String, String> beforeStart = volumeSnapshot();

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class, () -> tool().provision());

        assertEquals(HarmonyProvisionRefusal.Reason.STORE_UNREADABLE, refusal.getReason());
        assertTrue(refusal.getMessage().contains("occupied by something that is not a store file"), refusal.getMessage());
        assertTrue(Files.isDirectory(keystorePath));
        assertEquals(beforeStart, volumeSnapshot(), "a refusal writes nothing");
        assertFalse(Files.exists(truststorePath), "the sibling is not generated either");
    }

    /** A link whose target is gone occupies the name: it is not a free location. */
    @Test
    void aDanglingLinkAtTheStoreLocationRefusesAsAnOccupiedName() throws Exception {
        Files.createSymbolicLink(keystorePath, securityDirectory.resolve("gone.p12"));

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class, () -> tool().provision());

        assertEquals(HarmonyProvisionRefusal.Reason.STORE_UNREADABLE, refusal.getReason());
        assertTrue(Files.isSymbolicLink(keystorePath), "the link is left as it was");
        assertFalse(Files.exists(truststorePath));
        assertFalse(Files.isRegularFile(passwordFile(keystorePath)), "no credential is generated");
    }

    /** A usable link to a store file is a present store: it opens and nothing is generated. */
    @Test
    void aLinkToAStoreFileIsAPresentStoreThatOpens() throws Exception {
        tool().provision();
        Path moved = securityDirectory.resolve("delivered").resolve("keystore.p12");
        Files.createDirectories(moved.getParent());
        Files.move(keystorePath, moved);
        Files.createSymbolicLink(keystorePath, moved);

        String output = provisionCapturingOutput();

        assertFalse(output.contains("Creating new"), output);
        assertTrue(output.contains(FOUND_LINE), output);
    }

    @Test
    void aMissingSubjectRefusesWhenGenerating() throws Exception {
        Map<String, String> beforeStart = volumeSnapshot();

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class,
                () -> tool(null).provision());

        assertEquals(HarmonyProvisionRefusal.Reason.CERTIFICATE_SUBJECT_MISSING, refusal.getReason());
        assertEquals(beforeStart, volumeSnapshot(), "a refused start writes nothing");
    }

    @Test
    void aMissingRequiredVariableFailsNamingIt() {
        environment.remove("HARMONY_TLS_CERT_PATH");

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> tool().provision());

        assertTrue(failure.getMessage().contains("HARMONY_TLS_CERT_PATH"));
    }

    // --- The password selected for a store
    // --------------------------------------------------------

    @Test
    void aSuppliedPasswordWinsAndIsNeverPersisted() throws Exception {
        operatorSets("HARMONY_TLS_KEYSTORE_PASSWORD", "operator-secret");

        tool().provision();

        assertNotNull(certificateIn(keystorePath, "operator-secret"));
        assertFalse(Files.isRegularFile(passwordFile(keystorePath)),
                "a supplied password is never written down");
        assertTrue(Files.isRegularFile(passwordFile(truststorePath)),
                "the sibling with no supplied password settles its own file");
    }

    @Test
    void aPasswordDeliveredAsAFileIsSuppliedJustTheSame() throws Exception {
        Path delivered = Files.writeString(securityDirectory.resolve("mounted-tls-keystore"),
                "operator-secret" + System.lineSeparator());
        operatorSets("HARMONY_TLS_KEYSTORE_PASSWORD_FILE", delivered.toString());

        tool().provision();

        assertNotNull(certificateIn(keystorePath, "operator-secret"));
        assertFalse(Files.isRegularFile(passwordFile(keystorePath)),
                "a supplied password is never written down, whichever form delivered it");
    }

    /**
     * A password is the variable's value whatever its class, as the connector reads it: the store
     * the tool generates opens under the value the connector will present.
     */
    @Test
    void aPasswordValueIsTheStoresPasswordWhateverItsClass() throws Exception {
        environment.put("HARMONY_TLS_KEYSTORE_PASSWORD", "unclassified-value");

        tool().provision();

        assertNotNull(certificateIn(keystorePath, "unclassified-value"));
    }

    /**
     * A supplied empty password is a password, not an absence: nothing is created under it and no
     * other source is tried.
     */
    @Test
    void aSuppliedEmptyPasswordRefusesCreationAndWritesNothing() throws Exception {
        operatorSets("HARMONY_TLS_KEYSTORE_PASSWORD", "");
        Map<String, String> beforeStart = volumeSnapshot();

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class, () -> tool().provision());

        assertEquals(HarmonyProvisionRefusal.Reason.STORE_PASSWORD_REJECTED, refusal.getReason());
        assertTrue(refusal.getMessage().contains("TLS keystore password validation failed: a nonempty password is"
                + " required to create it."), refusal.getMessage());
        assertTrue(refusal.getMessage().contains("came from the operator environment"), refusal.getMessage());
        assertEquals(beforeStart, volumeSnapshot(), "a refusal writes nothing, no generated credential included");
    }

    /**
     * A supplied empty password beside a present store is tried as it is, and the conserved file is
     * never consulted.
     */
    @Test
    void aSuppliedEmptyPasswordBesideAPresentStoreNeverConsultsTheConservedFile() throws Exception {
        tool().provision();
        byte[] keystoreBytes = Files.readAllBytes(keystorePath);
        operatorSets("HARMONY_TLS_KEYSTORE_PASSWORD", "");

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class, () -> tool().provision());

        assertEquals(HarmonyProvisionRefusal.Reason.STORE_PASSWORD_REJECTED, refusal.getReason());
        assertTrue(refusal.getMessage().contains("came from the operator environment"), refusal.getMessage());
        assertFalse(refusal.getMessage().contains("password file"), refusal.getMessage());
        assertTrue(Arrays.equals(keystoreBytes, Files.readAllBytes(keystorePath)));
    }

    @Test
    void aWrongPasswordFileRefusesNamingTheFileChannel() throws Exception {
        tool().provision();
        HarmonyStoreFile.writePassword(passwordFile(keystorePath), "not-the-password");
        Map<String, String> beforeStart = volumeSnapshot();

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class,
                () -> tool().provision());

        assertEquals(HarmonyProvisionRefusal.Reason.STORE_PASSWORD_REJECTED, refusal.getReason());
        assertTrue(refusal.getMessage().contains("came from the password file"));
        assertEquals(beforeStart, volumeSnapshot(), "a refused start writes nothing");
    }

    @Test
    void aWrongOperatorPasswordRefusesNamingTheOperatorChannel() {
        tool().provision();
        operatorSets("HARMONY_TLS_KEYSTORE_PASSWORD", "not-the-password");

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class,
                () -> tool().provision());

        assertEquals(HarmonyProvisionRefusal.Reason.STORE_PASSWORD_REJECTED, refusal.getReason());
        assertTrue(refusal.getMessage().contains("came from the operator environment"));
    }

    @Test
    void aMissingPasswordRefusesNamingBothAbsentChannels() throws Exception {
        tool().provision();
        Files.delete(passwordFile(keystorePath));

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class,
                () -> tool().provision());

        assertEquals(HarmonyProvisionRefusal.Reason.STORE_PASSWORD_REJECTED, refusal.getReason());
        assertTrue(refusal.getMessage().contains("No TLS keystore password is available"));
    }

    /** A conserved file that is empty is an empty password, said as such, never a missing one. */
    @Test
    void aBlankPasswordFileBesideAPresentStoreRefusesSayingItExistsButIsEmpty() throws Exception {
        tool().provision();
        Files.writeString(passwordFile(keystorePath), "\n");

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class, () -> tool().provision());

        assertEquals(HarmonyProvisionRefusal.Reason.STORE_PASSWORD_REJECTED, refusal.getReason());
        assertTrue(refusal.getMessage().contains("exists but is empty"), refusal.getMessage());
        assertFalse(refusal.getMessage().contains("does not exist"), refusal.getMessage());
    }

    /**
     * An empty conserved file beside an absent store refuses the creation and is never replaced.
     */
    @Test
    void aBlankPasswordFileBesideAnAbsentStoreRefusesAndIsNeverReplaced() throws Exception {
        Files.writeString(passwordFile(keystorePath), "\n");
        Map<String, String> beforeStart = volumeSnapshot();

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class, () -> tool().provision());

        assertEquals(HarmonyProvisionRefusal.Reason.STORE_PASSWORD_REJECTED, refusal.getReason());
        assertTrue(refusal.getMessage().contains("a nonempty password is required to create it"), refusal.getMessage());
        assertTrue(refusal.getMessage().contains("exists but is empty"), refusal.getMessage());
        assertEquals(beforeStart, volumeSnapshot(), "the empty file is left as it is and nothing is generated");
    }

    /**
     * A conserved file that cannot be read refuses as the file's fault, not as a missing password.
     */
    @Test
    void anUnreadablePasswordFileRefusesAsAFileFault() throws Exception {
        tool().provision();
        Path passwordFile = passwordFile(keystorePath);
        passwordFile.toFile().setReadable(false);
        assumeTrue(!Files.isReadable(passwordFile), "this user can read the file regardless of its mode");

        try {
            HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class, () -> tool().provision());

            assertEquals(HarmonyProvisionRefusal.Reason.STORE_UNREADABLE, refusal.getReason());
            assertTrue(refusal.getMessage().contains(passwordFile.toString()), refusal.getMessage());
        } finally {
            passwordFile.toFile().setReadable(true);
        }
    }

    /** A store file fault refuses as its own class: the password channel is not the remediation. */
    @Test
    void anUnreadableStoreRefusesAsAFileFaultNotAsAPassword() throws Exception {
        tool().provision();
        Files.writeString(keystorePath, "left truncated by a disk fault");
        Map<String, String> beforeStart = volumeSnapshot();

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class,
                () -> tool().provision());

        assertEquals(HarmonyProvisionRefusal.Reason.STORE_UNREADABLE, refusal.getReason());
        assertEquals(beforeStart, volumeSnapshot(), "a refused start writes nothing");
    }

    /** The rule and the channel are both named, and the refusal writes nothing. */
    @Test
    void aNonAsciiOperatorStorePasswordRefusesNamingTheRuleAndTheChannel() throws Exception {
        operatorSets("HARMONY_TLS_TRUSTSTORE_PASSWORD", "Ä1aöπ€üñ-Στλς");
        Map<String, String> beforeStart = volumeSnapshot();

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class,
                () -> tool().provision());

        assertEquals(HarmonyProvisionRefusal.Reason.STORE_PASSWORD_NOT_ASCII, refusal.getReason());
        assertTrue(refusal.getMessage().contains("printable ASCII"));
        assertTrue(refusal.getMessage().contains("came from the operator environment"));
        assertEquals(beforeStart, volumeSnapshot());
    }

    /**
     * The rule does not look at the store format: material is never created under such a password.
     */
    @Test
    void aNonAsciiPasswordRefusesGenerationOfAJksStoreToo() throws Exception {
        environment.put("HARMONY_TLS_TRUSTSTORE_TYPE", "JKS");
        operatorSets("HARMONY_TLS_TRUSTSTORE_PASSWORD", "Ä1aöπ€üñ-Στλς");
        Map<String, String> beforeStart = volumeSnapshot();

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class,
                () -> tool().provision());

        assertEquals(HarmonyProvisionRefusal.Reason.STORE_PASSWORD_NOT_ASCII, refusal.getReason());
        assertEquals(beforeStart, volumeSnapshot());
    }

    /** A control character is outside printable ASCII and is refused with the same rule. */
    @Test
    void aControlCharacterInASettledPasswordIsRefused() {
        operatorSets("HARMONY_TLS_KEYSTORE_PASSWORD", "tab\there");

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class,
                () -> tool().provision());

        assertEquals(HarmonyProvisionRefusal.Reason.STORE_PASSWORD_NOT_ASCII, refusal.getReason());
    }

    /**
     * Material that already exists is not judged by its alphabet. A password that cannot open it
     * refuses as a rejected password, and the alphabet travels as the hint it is.
     */
    @Test
    void anExistingStoreWhosePasswordTurnedNonAsciiRefusesAsRejectedWithTheAlphabetHint() throws Exception {
        tool().provision();
        HarmonyStoreFile.writePassword(passwordFile(keystorePath), "Ä1aöπ€üñ-Στλς");

        HarmonyProvisionRefusal refusal = assertThrows(HarmonyProvisionRefusal.class,
                () -> tool().provision());

        assertEquals(HarmonyProvisionRefusal.Reason.STORE_PASSWORD_REJECTED, refusal.getReason());
        assertTrue(refusal.getMessage().contains("came from the password file"));
        assertTrue(refusal.getMessage().contains("outside printable ASCII"));
    }

    @Test
    void aSuppliedPasswordBesideAConservedFileIsNoticedOnce() throws Exception {
        tool().provision();
        String generated = passwordOf(truststorePath);
        operatorSets("HARMONY_TLS_TRUSTSTORE_PASSWORD", generated);

        String output = provisionCapturingOutput();

        String notice = "The TLS truststore password came from HARMONY_TLS_TRUSTSTORE_PASSWORD, the file ["
                + passwordFile(truststorePath) + "] is left unused.";
        assertTrue(output.contains(notice), output);
        assertEquals(output.indexOf(notice), output.lastIndexOf(notice));
        assertFalse(output.contains("came from HARMONY_TLS_KEYSTORE_PASSWORD"), output);
    }

    /**
     * A conserved file displaced by a supplied password is neither read nor compared: a bad one is
     * no refusal.
     */
    @Test
    void aDisplacedConservedFileThatOpensNothingIsNotReadWhenAPasswordIsSupplied() throws Exception {
        tool().provision();
        String generated = passwordOf(truststorePath);
        Files.writeString(passwordFile(truststorePath), "displaced-value-that-opens-nothing");
        operatorSets("HARMONY_TLS_TRUSTSTORE_PASSWORD", generated);

        String output = provisionCapturingOutput();

        assertTrue(output.contains("is left unused"), output);
        assertEquals("displaced-value-that-opens-nothing", Files.readString(passwordFile(truststorePath)));
    }

    @Test
    void aCompanionNamingTheConservedFileItselfIsNotNoticed() throws Exception {
        tool().provision();
        operatorSets("HARMONY_TLS_TRUSTSTORE_PASSWORD_FILE", passwordFile(truststorePath).toString());

        String output = provisionCapturingOutput();

        assertFalse(output.contains("is left unused"), output);
    }

    // --- The command line
    // ----------------------------------------------------------------------------

    @Test
    void anArgumentTheToolDoesNotDeclareIsItsOwnFailureAndIsNeverEchoed() {
        String failure = failureOf("--tls-dn", TLS_SUBJECT, "--tls-san", "", "--db-password", "s3cret");

        assertEquals("Unknown option [--db-password]. Usage: HarmonyTlsMaterialTool --tls-dn <distinguished name>"
                + " --tls-san <subject alternative name>" + System.lineSeparator(), failure);
    }

    /**
     * The start path passes both options, an empty alternative name included, and the run goes on
     * to the environment.
     */
    @Test
    void theStartPathInvocationPassesTheParserWithAnEmptyAlternativeName() {
        assumeUnset("HARMONY_TLS_KEYSTORE_PATH", HarmonyProvenance.OPERATOR_INDEX, HarmonyProvenance.LEGACY_INDEX,
                HarmonyProvenance.DERIVED_INDEX, HarmonyProvenance.DEFAULT_INDEX, HarmonyProvenance.NATIVE_INDEX);
        String failure = failureOf("--tls-dn", TLS_SUBJECT, "--tls-san", "");

        assertTrue(failure.startsWith("TLS material provisioning failed: The resolved environment carries no"
                + " HARMONY_TLS_KEYSTORE_PATH, without which the TLS material cannot be provisioned."), failure);
    }

    /**
     * Runs the tool from its command line in this JVM and returns what it printed on standard
     * error.
     */
    private static String failureOf(String... arguments) {
        PrintStream original = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try (PrintStream capture = new PrintStream(captured, true, StandardCharsets.UTF_8)) {
            System.setErr(capture);
            assertEquals(HarmonyTlsMaterialTool.EXIT_ERROR, HarmonyTlsMaterialTool.run(arguments));
        } finally {
            System.setErr(original);
        }
        return captured.toString(StandardCharsets.UTF_8);
    }
}
