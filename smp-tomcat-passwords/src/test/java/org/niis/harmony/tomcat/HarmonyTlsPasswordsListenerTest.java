package org.niis.harmony.tomcat;

import org.apache.catalina.Lifecycle;
import org.apache.catalina.LifecycleEvent;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.core.StandardServer;
import org.apache.catalina.core.StandardService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.apache.tomcat.util.net.SSLHostConfigCertificate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class HarmonyTlsPasswordsListenerTest {

    private static final String HOSTILE_PASSWORD = "A1a 'single \"double $dollar `tick \\back ${SOME_VARIABLE} end";

    @TempDir
    Path tempDir;

    private StandardServer server;

    private SSLHostConfig sslHostConfig;

    private SSLHostConfigCertificate certificate;

    @BeforeEach
    void setUp() throws Exception {
        server = new StandardServer();
        StandardService service = new StandardService();
        Connector connector = new Connector("HTTP/1.1");
        sslHostConfig = new SSLHostConfig();
        certificate = new SSLHostConfigCertificate(sslHostConfig, SSLHostConfigCertificate.Type.UNDEFINED);
        sslHostConfig.addCertificate(certificate);
        connector.addSslHostConfig(sslHostConfig);
        service.addConnector(connector);
        server.addService(service);
    }

    private HarmonyTlsPasswordsListener listener(Map<String, String> environment) {
        HarmonyTlsPasswordsListener listener = new HarmonyTlsPasswordsListener(environment);
        listener.setKeystorePasswordVariable("KEYSTORE_PASSWORD_VARIABLE");
        listener.setTruststorePasswordVariable("TRUSTSTORE_PASSWORD_VARIABLE");
        return listener;
    }

    @Test
    void bothPasswordsReachTheParsedConfigurationByteForByte() {
        listener(Map.of(
                "KEYSTORE_PASSWORD_VARIABLE", HOSTILE_PASSWORD,
                "TRUSTSTORE_PASSWORD_VARIABLE", "trust-secret"))
                .lifecycleEvent(new LifecycleEvent(server, Lifecycle.BEFORE_INIT_EVENT, null));

        assertEquals(HOSTILE_PASSWORD, certificate.getCertificateKeystorePassword());
        assertEquals("trust-secret", sslHostConfig.getTruststorePassword());
    }

    @Test
    void anUnsetVariableLeavesTheParsedConfigurationUntouched() {
        listener(Map.of("KEYSTORE_PASSWORD_VARIABLE", "store-secret"))
                .lifecycleEvent(new LifecycleEvent(server, Lifecycle.BEFORE_INIT_EVENT, null));

        assertEquals("store-secret", certificate.getCertificateKeystorePassword());
        assertNull(sslHostConfig.getTruststorePassword());
    }

    @Test
    void otherLifecycleEventsAreNoOps() {
        String untouched = certificate.getCertificateKeystorePassword();

        listener(Map.of("KEYSTORE_PASSWORD_VARIABLE", "store-secret"))
                .lifecycleEvent(new LifecycleEvent(server, Lifecycle.BEFORE_START_EVENT, null));

        assertEquals(untouched, certificate.getCertificateKeystorePassword());
    }

    @Test
    void anEventFromSomethingOtherThanTheServerIsANoOp() throws Exception {
        Connector other = new Connector("HTTP/1.1");
        String untouched = certificate.getCertificateKeystorePassword();

        listener(Map.of("KEYSTORE_PASSWORD_VARIABLE", "store-secret"))
                .lifecycleEvent(new LifecycleEvent(other, Lifecycle.BEFORE_INIT_EVENT, null));

        assertEquals(untouched, certificate.getCertificateKeystorePassword());
    }

    @Test
    void passwordsDeliveredAsFilesReachTheParsedConfiguration() throws IOException {
        Path keystorePassword = tempDir.resolve("tls-keystore.p12.password");
        Path truststorePassword = tempDir.resolve("tls-truststore.p12.password");
        Files.writeString(keystorePassword, HOSTILE_PASSWORD + "\n", StandardCharsets.UTF_8);
        Files.writeString(truststorePassword, "trust-secret\n", StandardCharsets.UTF_8);

        listener(Map.of(
                "KEYSTORE_PASSWORD_VARIABLE_FILE", keystorePassword.toString(),
                "TRUSTSTORE_PASSWORD_VARIABLE_FILE", truststorePassword.toString()))
                .lifecycleEvent(new LifecycleEvent(server, Lifecycle.BEFORE_INIT_EVENT, null));

        assertEquals(HOSTILE_PASSWORD, certificate.getCertificateKeystorePassword());
        assertEquals("trust-secret", sslHostConfig.getTruststorePassword());
    }

    @Test
    void theFileBesideTheStoreServesWhenNeitherFormIsSet() throws IOException {
        Path keystore = tempDir.resolve("tls-keystore.p12");
        Path truststore = tempDir.resolve("tls-truststore.p12");
        Files.writeString(tempDir.resolve("tls-keystore.p12.password"), HOSTILE_PASSWORD + "\n", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("tls-truststore.p12.password"), "trust-secret\r\n", StandardCharsets.UTF_8);
        certificate.setCertificateKeystoreFile(keystore.toString());
        sslHostConfig.setTruststoreFile(truststore.toString());

        listener(Map.of()).lifecycleEvent(new LifecycleEvent(server, Lifecycle.BEFORE_INIT_EVENT, null));

        assertEquals(HOSTILE_PASSWORD, certificate.getCertificateKeystorePassword());
        assertEquals("trust-secret", sslHostConfig.getTruststorePassword());
    }

    @Test
    void theVariableAndItsCompanionWinOverTheFileBesideTheStoreInThatOrder() throws IOException {
        Path keystore = tempDir.resolve("tls-keystore.p12");
        Path truststore = tempDir.resolve("tls-truststore.p12");
        Files.writeString(tempDir.resolve("tls-keystore.p12.password"), "beside-keystore\n", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("tls-truststore.p12.password"), "beside-truststore\n", StandardCharsets.UTF_8);
        Path companion = tempDir.resolve("mounted.secret");
        Files.writeString(companion, "from-companion\n", StandardCharsets.UTF_8);
        certificate.setCertificateKeystoreFile(keystore.toString());
        sslHostConfig.setTruststoreFile(truststore.toString());

        listener(Map.of(
                "KEYSTORE_PASSWORD_VARIABLE", "from-variable",
                "TRUSTSTORE_PASSWORD_VARIABLE_FILE", companion.toString()))
                .lifecycleEvent(new LifecycleEvent(server, Lifecycle.BEFORE_INIT_EVENT, null));

        assertEquals("from-variable", certificate.getCertificateKeystorePassword());
        assertEquals("from-companion", sslHostConfig.getTruststorePassword());
    }

    @Test
    void aBlankFileBesideTheStoreHoldsNoPasswordAndLeavesTheConfigurationUntouched() throws IOException {
        Path keystore = tempDir.resolve("tls-keystore.p12");
        Files.writeString(tempDir.resolve("tls-keystore.p12.password"), "\n\n", StandardCharsets.UTF_8);
        certificate.setCertificateKeystoreFile(keystore.toString());
        String untouched = certificate.getCertificateKeystorePassword();

        listener(Map.of()).lifecycleEvent(new LifecycleEvent(server, Lifecycle.BEFORE_INIT_EVENT, null));

        assertEquals(untouched, certificate.getCertificateKeystorePassword());
    }

    @Test
    void aFileBesideTheStoreThatCannotBeReadAbortsTheStartNamingThePath() throws IOException {
        Path keystore = tempDir.resolve("tls-keystore.p12");
        Path unreadable = Files.writeString(tempDir.resolve("tls-keystore.p12.password"), "secret\n", StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(unreadable, PosixFilePermissions.fromString("---------"));
        assumeFalse(Files.isReadable(unreadable), "this process reads every file, the refusal cannot be shown here");
        certificate.setCertificateKeystoreFile(keystore.toString());

        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                () -> listener(Map.of()).lifecycleEvent(new LifecycleEvent(server, Lifecycle.BEFORE_INIT_EVENT, null)));

        assertTrue(refusal.getMessage().contains(unreadable.toString()), refusal.getMessage());
    }

    @Test
    void aPointerThatCannotBeReadAbortsTheStart() {
        // the connector would otherwise initialize with no password and fail later, far from its
        // cause: the refusal has to leave the lifecycle event
        String absent = tempDir.resolve("absent.password").toString();

        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                () -> listener(Map.of("KEYSTORE_PASSWORD_VARIABLE_FILE", absent))
                        .lifecycleEvent(new LifecycleEvent(server, Lifecycle.BEFORE_INIT_EVENT, null)));

        assertTrue(refusal.getMessage().contains("KEYSTORE_PASSWORD_VARIABLE_FILE"), refusal.getMessage());
        assertTrue(refusal.getMessage().contains(absent), refusal.getMessage());
    }
}
