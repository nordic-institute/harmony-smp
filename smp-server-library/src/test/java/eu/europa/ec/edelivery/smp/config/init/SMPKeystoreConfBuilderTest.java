/*-
 * #START_LICENSE#
 * smp-server-library
 * %%
 * Copyright (C) 2017 - 2024 European Commission | eDelivery | DomiSMP
 * %%
 * Licensed under the EUPL, Version 1.2 or – as soon they will be approved by the European Commission - subsequent
 * versions of the EUPL (the "Licence");
 * You may not use this work except in compliance with the Licence.
 * You may obtain a copy of the Licence at:
 * 
 * [PROJECT_HOME]\license\eupl-1.2\license.txt or https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 * 
 * Unless required by applicable law or agreed to in writing, software distributed under the Licence is
 * distributed on an "AS IS" basis, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the Licence for the specific language governing permissions and limitations under the Licence.
 * #END_LICENSE#
 */
package eu.europa.ec.edelivery.smp.config.init;

import eu.europa.ec.edelivery.security.utils.SecurityUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.util.Collections;
import java.util.List;

import javax.security.auth.x500.X500Principal;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_PASSWORD;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_TYPE;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_PASSWORD;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_TYPE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The store builder as pure mechanism: it receives the password already encrypted, writes the store
 * file, puts the signing identity in it when one is given, and persists the three coordinates.
 * Choosing between an operator preset and a generated password, delivering a generated one and
 * resolving the signing identity belong to the caller and are covered by
 * {@link HarmonySecurityMaterialGenerationTest}.
 */
class SMPKeystoreConfBuilderTest {

    private static final String SIGNING_SUBJECT = "CN=unit-test-signing,O=Harmony";

    private static final String SIGNING_ALIAS = "unit-alias";

    @TempDir
    Path outputFolder;

    @Test
    void theTruststoreIsBornEmptyAndItsPasswordPersistedOnlyInItsEncryptedForm() throws Exception {
        SecurityUtils.Secret secret = SecurityUtils.generatePrivateSymmetricKey(true);
        String encryptedToken = SecurityUtils.encryptStringToBase64(secret, "the-store-password");
        SMPConfigurationInitializer rowWriter = Mockito.mock(SMPConfigurationInitializer.class);
        when(rowWriter.getApplicationInitPropertyValue(TRUSTSTORE_FILENAME)).thenReturn("built-truststore.p12");
        when(rowWriter.getApplicationInitPropertyValue(TRUSTSTORE_TYPE)).thenReturn("PKCS12");

        KeyStore built = SMPKeystoreConfBuilder.create()
                .propertySecurityToken(TRUSTSTORE_PASSWORD)
                .propertyType(TRUSTSTORE_TYPE)
                .propertyFilename(TRUSTSTORE_FILENAME)
                .outputFolder(outputFolder.toFile())
                .secret(secret)
                .encryptedToken(encryptedToken)
                .initPropertyService(rowWriter)
                .build();

        assertNotNull(built);
        assertTrue(Files.exists(outputFolder.resolve("built-truststore.p12")));
        // a store built without a signing identity is born empty, which is what a truststore is
        assertEquals(List.of(), Collections.list(built.aliases()));
        assertEquals(List.of(), Collections.list(load(outputFolder.resolve("built-truststore.p12"),
                "the-store-password").aliases()));
        // the row carries exactly the token it was handed, and these three rows are all the builder
        // writes: a cleartext twin of the password would be a fourth
        verify(rowWriter).storeProperty(TRUSTSTORE_PASSWORD, encryptedToken);
        verify(rowWriter).storeProperty(TRUSTSTORE_FILENAME, "built-truststore.p12");
        verify(rowWriter).storeProperty(TRUSTSTORE_TYPE, "PKCS12");
        verify(rowWriter, times(3)).storeProperty(any(), anyString());
    }

    @Test
    void theStoreOnDiskIsProtectedByThePasswordItsRowCarries() throws Exception {
        // the coupling the whole custody rests on: the row is the only record of what opens the
        // file
        SecurityUtils.Secret secret = SecurityUtils.generatePrivateSymmetricKey(true);
        String password = "the-store-password";
        SMPConfigurationInitializer rowWriter = Mockito.mock(SMPConfigurationInitializer.class);
        when(rowWriter.getApplicationInitPropertyValue(TRUSTSTORE_FILENAME)).thenReturn("round-trip.p12");
        when(rowWriter.getApplicationInitPropertyValue(TRUSTSTORE_TYPE)).thenReturn("PKCS12");

        SMPKeystoreConfBuilder.create()
                .propertySecurityToken(TRUSTSTORE_PASSWORD)
                .propertyType(TRUSTSTORE_TYPE)
                .propertyFilename(TRUSTSTORE_FILENAME)
                .outputFolder(outputFolder.toFile())
                .secret(secret)
                .encryptedToken(SecurityUtils.encryptStringToBase64(secret, password))
                .initPropertyService(rowWriter)
                .build();

        Path store = outputFolder.resolve("round-trip.p12");
        load(store, password);
        assertThrows(IOException.class, () -> load(store, "another-password"));
    }

    /**
     * The keystore the platform generates for the metadata signature: one key entry, under the
     * alias and the subject the caller resolved, in the signing profile a peer imports as a trust
     * anchor.
     */
    @Test
    void theKeystoreHoldsOneSigningEntryUnderTheAliasAndSubjectItIsGiven() throws Exception {
        SecurityUtils.Secret secret = SecurityUtils.generatePrivateSymmetricKey(true);
        String password = "the-keystore-password";
        SMPConfigurationInitializer rowWriter = Mockito.mock(SMPConfigurationInitializer.class);
        when(rowWriter.getApplicationInitPropertyValue(KEYSTORE_FILENAME)).thenReturn("built-keystore.p12");
        when(rowWriter.getApplicationInitPropertyValue(KEYSTORE_TYPE)).thenReturn("PKCS12");

        SMPKeystoreConfBuilder.create()
                .propertySecurityToken(KEYSTORE_PASSWORD)
                .propertyType(KEYSTORE_TYPE)
                .propertyFilename(KEYSTORE_FILENAME)
                .outputFolder(outputFolder.toFile())
                .signingIdentity(SIGNING_SUBJECT, SIGNING_ALIAS)
                .secret(secret)
                .encryptedToken(SecurityUtils.encryptStringToBase64(secret, password))
                .initPropertyService(rowWriter)
                .build();

        KeyStore written = load(outputFolder.resolve("built-keystore.p12"), password);
        assertEquals(List.of(SIGNING_ALIAS), Collections.list(written.aliases()));
        // the key entry opens with the store password: no separate key password exists on this
        // platform
        assertNotNull(written.getKey(SIGNING_ALIAS, password.toCharArray()));
        X509Certificate certificate = (X509Certificate) written.getCertificate(SIGNING_ALIAS);
        // The certificate subject is the caller's distinguished name under the JDK and keytool
        // contract.
        assertEquals(new X500Principal(SIGNING_SUBJECT), certificate.getSubjectX500Principal());
        assertEquals(certificate.getSubjectX500Principal(), certificate.getIssuerX500Principal());
        assertEquals(3072, ((RSAPublicKey) certificate.getPublicKey()).getModulus().bitLength());
        assertNull(certificate.getExtendedKeyUsage());
        assertNull(certificate.getSubjectAlternativeNames());
        verify(rowWriter).storeProperty(KEYSTORE_FILENAME, "built-keystore.p12");
    }

    private static KeyStore load(Path store, String password) throws Exception {
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream stored = Files.newInputStream(store)) {
            keyStore.load(stored, password.toCharArray());
        }
        return keyStore;
    }
}
