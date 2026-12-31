/*-
 * #START_LICENSE#
 * smp-webapp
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
package eu.europa.ec.edelivery.smp.ui.internal;


import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import eu.europa.ec.edelivery.smp.data.ui.CertificateRO;
import eu.europa.ec.edelivery.smp.data.ui.KeystoreImportResult;
import eu.europa.ec.edelivery.smp.data.ui.UserRO;
import eu.europa.ec.edelivery.smp.exceptions.HarmonyImmutableDeliveryException;
import eu.europa.ec.edelivery.smp.security.material.HarmonyCertificateGenerator;
import eu.europa.ec.edelivery.smp.security.material.HarmonyCertificateGenerator.CertificateProfile;
import eu.europa.ec.edelivery.smp.services.ConfigurationService;
import eu.europa.ec.edelivery.smp.services.ui.UIKeystoreService;
import eu.europa.ec.edelivery.smp.ui.AbstractControllerTest;
import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.mock.web.MockPart;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyPair;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import static eu.europa.ec.edelivery.smp.test.testutils.MockMvcUtils.*;
import static eu.europa.ec.edelivery.smp.ui.ResourceConstants.CONTEXT_PATH_INTERNAL_KEYSTORE;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.util.MimeTypeUtils.APPLICATION_OCTET_STREAM_VALUE;

class KeystoreAdminControllerIT extends AbstractControllerTest {
    private static final String PATH = CONTEXT_PATH_INTERNAL_KEYSTORE;
    Path keystore = Paths.get("src", "test", "resources", "keystores", "smp-keystore.jks");

    @SpyBean
    private UIKeystoreService uiKeystoreService;

    @Autowired
    private ConfigurationService configurationService;

    @BeforeEach
    public void setup() throws IOException {
        super.setup();
        uiKeystoreService.refreshData();
    }

    @Test
    void getKeyCertificateList() throws Exception {
        // given when
        int countStart = uiKeystoreService.getKeystoreEntriesList().size();
        MockHttpSession session = loginWithSystemAdmin(mvc);
        UserRO userRO = getLoggedUserData(mvc, session);
        MvcResult result = mvc.perform(get(PATH + "/" + userRO.getUserId())
                        .session(session)
                        .with(csrf()))
                .andExpect(status().isOk()).andReturn();

        //then
        ObjectMapper mapper = getObjectMapper();
        List<CertificateRO> listCerts = mapper.readValue(result.getResponse().getContentAsString(), new TypeReference<List<CertificateRO>>() {
        });

        assertNotNull(listCerts);
        assertEquals(countStart, listCerts.size());
        listCerts.forEach(sgMap -> {
            CertificateRO cert = mapper.convertValue(sgMap, CertificateRO.class);
            assertNotNull(cert.getAlias());
            assertNotNull(cert.getCertificateId());
            assertNotNull(cert.getClientCertHeader());
        });
    }

    @Test
    void uploadKeystoreFailed() throws Exception {
        // given when
        // login
        MockHttpSession session = loginWithSystemAdmin(mvc);
        UserRO userRO = getLoggedUserData(mvc, session);
        MvcResult result = mvc.perform(uploadKeystore(userRO, "Not keystore".getBytes(StandardCharsets.UTF_8), "test123")
                        .session(session)
                        .with(csrf())).
                andExpect(status().isOk()).andReturn();

        //then
        KeystoreImportResult res = getObjectFromResponse(result, KeystoreImportResult.class);

        assertNotNull(res);
        assertEquals("java.io.IOException occurred while reading the keystore: Invalid keystore format", res.getErrorMessage());
    }

    @Test
    void uploadKeystoreInvalidPassword() throws Exception {
        // login
        MockHttpSession session = loginWithSystemAdmin(mvc);
        UserRO userRO = (UserRO) session.getAttribute(MOCK_LOGGED_USER);
        // given when
        MvcResult result = mvc.perform(uploadKeystore(userRO, Files.readAllBytes(keystore), "NewPassword1234")
                        .session(session)
                        .with(csrf()))
                .andExpect(status().isOk()).andReturn();

        //then
        KeystoreImportResult res = getObjectFromResponse(result, KeystoreImportResult.class);
        assertNotNull(res);
        assertEquals("java.io.IOException occurred while reading the keystore: Keystore was tampered with, or password was incorrect", res.getErrorMessage());
    }

    @Test
    void uploadKeystoreOK_removeDuplicateCertificates() throws Exception {
        MockHttpSession session = loginWithSystemAdmin(mvc);
        UserRO userRO = getLoggedUserData(mvc, session);
        assertEquals(uiKeystoreService.getKeystoreEntriesList().stream()
                .map(CertificateRO::getAlias)
                .collect(Collectors.toSet()), new HashSet<>(Arrays.asList("second_domain_alias", "single_domain_key")));

        // given when
        MvcResult result = mvc.perform(uploadKeystore(userRO, Files.readAllBytes(keystore), "test123")
                        .session(session)
                        .with(csrf()))
                .andExpect(status().isOk()).andReturn();

        //then
        KeystoreImportResult res = getObjectFromResponse(result, KeystoreImportResult.class);

        assertNotNull(res);
        assertNull(res.getErrorMessage());
        assertTrue(res.getAddedCertificates().isEmpty());
        assertEquals(res.getIgnoredAliases(), new HashSet(Arrays.asList("single_domain_key")));
        assertEquals(uiKeystoreService.getKeystoreEntriesList().stream()
                .map(CertificateRO::getAlias)
                .collect(Collectors.toSet()), new HashSet<>(Arrays.asList("second_domain_alias", "single_domain_key")));
    }

    /**
     * The upload password only opens the uploaded store: the imported key settles in the
     * destination under the keystore's own credential, so a source password outside printable
     * ASCII is accepted whenever the source provider opens the store with it. The password travels
     * as a multipart form field decoded as text, so the key is imported only if every character
     * arrived intact.
     */
    @Test
    void uploadKeystoreImportsAKeyWhoseSourcePasswordIsNotAscii() throws Exception {
        MockHttpSession session = loginWithSystemAdmin(mvc);
        UserRO userRO = getLoggedUserData(mvc, session);
        String sourcePassword = "pässwörd-ключ-钥匙";
        String alias = "unicode-upload-" + UUID.randomUUID();
        KeyPair keyPair = HarmonyCertificateGenerator.generateKeyPair();
        X509Certificate certificate = HarmonyCertificateGenerator.selfSignedCertificate(
                CertificateProfile.SIGNING, keyPair, "CN=" + alias + ",O=Harmony,C=FI", null);
        KeyStore uploaded = KeyStore.getInstance("JKS");
        uploaded.load(null, null);
        uploaded.setKeyEntry(alias, keyPair.getPrivate(), sourcePassword.toCharArray(), new Certificate[]{certificate});
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        uploaded.store(content, sourcePassword.toCharArray());
        String destinationCredential = configurationService.getKeystoreCredentialToken();

        MvcResult result = mvc.perform(uploadKeystore(userRO, content.toByteArray(), sourcePassword)
                        .session(session)
                        .with(csrf()))
                .andExpect(status().isOk()).andReturn();

        KeystoreImportResult res = getObjectFromResponse(result, KeystoreImportResult.class);
        assertNotNull(res);
        assertNull(res.getErrorMessage());
        assertEquals(List.of(alias), res.getAddedCertificates().stream().map(CertificateRO::getAlias).toList());
        assertEquals(destinationCredential, configurationService.getKeystoreCredentialToken());
        KeyStore destination = KeyStore.getInstance(StringUtils.defaultIfEmpty(configurationService.getKeystoreType(), "JKS"));
        try (InputStream persisted = Files.newInputStream(configurationService.getKeystoreFile().toPath())) {
            destination.load(persisted, destinationCredential.toCharArray());
        }
        assertArrayEquals(keyPair.getPrivate().getEncoded(),
                destination.getKey(alias, destinationCredential.toCharArray()).getEncoded());
    }

    /**
     * The upload as the console sends it: the store and the password that opens it as parts of one
     * multipart request, so neither reaches an access log. The password rides as a real form-field
     * part: a builder parameter would bypass the multipart codepath this contract lives on.
     */
    private MockMultipartHttpServletRequestBuilder uploadKeystore(UserRO userRO, byte[] store, String password) {
        MockMultipartHttpServletRequestBuilder upload =
                multipart(PATH + "/" + userRO.getUserId() + "/upload/JKS");
        upload.file(new MockMultipartFile("file", "keystore.jks", APPLICATION_OCTET_STREAM_VALUE, store));
        upload.part(new MockPart("password", password.getBytes(StandardCharsets.UTF_8)));
        return upload;
    }

    @Test
    void deleteCertificateOK() throws Exception {
        MockHttpSession session = loginWithSystemAdmin(mvc);
        UserRO userRO = getLoggedUserData(mvc, session);
        String alias = "second_domain_alias";

        int countStart = uiKeystoreService.getKeystoreEntriesList().size();
        // given when
        MvcResult result = mvc.perform(delete(PATH + "/" + userRO.getUserId() + "/delete/" + alias)
                        .session(session)
                        .with(csrf()))
                .andExpect(status().isOk()).andReturn();

        //then
        CertificateRO res = getObjectFromResponse(result, CertificateRO.class);

        assertNotNull(res);
        assertNull(res.getActionMessage());
        uiKeystoreService.refreshData();
        assertEquals(countStart - 1, uiKeystoreService.getKeystoreEntriesList().size());
    }

    @Test
    void deleteCertificateNotExists() throws Exception {
        MockHttpSession session = loginWithSystemAdmin(mvc);
        UserRO userRO = getLoggedUserData(mvc, session);
        String alias = "alias-not-exists";

        // given when
        MvcResult result = mvc.perform(delete(PATH + "/" + userRO.getUserId() + "/delete/"+ alias)
                        .session(session)
                        .with(csrf()))
                .andExpect(status().isOk()).andReturn();

        CertificateRO res = getObjectFromResponse(result, CertificateRO.class);
        assertEquals("Certificate Key not removed because alias ["+alias+"] does not exist in keystore!", res.getActionMessage());
    }

    /**
     * A refusal reaches the operator through this controller's own error body, saying what the
     * deployment allows. Answering it as a storage failure would send them looking at the disk.
     */
    @Test
    void aDeliveryRefusalReachesTheErrorBodyOfADelete() throws Exception {
        String alias = "alias-on-a-mount";
        Mockito.doThrow(new HarmonyImmutableDeliveryException(
                        Paths.get("/var/lib/harmony-smp/smp-keystore.p12"),
                        HarmonyImmutableDeliveryException.DeliveryShape.SINGLE_FILE_MOUNT,
                        new IOException("Device or resource busy")))
                .when(uiKeystoreService).deleteKey(alias);
        MockHttpSession session = loginWithSystemAdmin(mvc);
        UserRO userRO = getLoggedUserData(mvc, session);

        MvcResult result = mvc.perform(delete(PATH + "/" + userRO.getUserId() + "/delete/" + alias)
                        .session(session)
                        .with(csrf()))
                .andExpect(status().isOk()).andReturn();

        CertificateRO res = getObjectFromResponse(result, CertificateRO.class);
        assertTrue(res.getActionMessage().contains("single-file mount"));
    }
}
