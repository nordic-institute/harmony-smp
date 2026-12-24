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

import eu.europa.ec.edelivery.security.utils.KeystoreUtils;
import eu.europa.ec.edelivery.smp.data.ui.CertificateRO;
import eu.europa.ec.edelivery.smp.data.ui.KeystoreImportResult;
import eu.europa.ec.edelivery.smp.data.ui.enums.EntityROStatus;
import eu.europa.ec.edelivery.smp.exceptions.HarmonyImmutableDeliveryException;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import eu.europa.ec.edelivery.smp.services.PayloadValidatorService;
import eu.europa.ec.edelivery.smp.services.ui.UIKeystoreService;
import eu.europa.ec.edelivery.smp.utils.SessionSecurityUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.NoSuchAlgorithmException;
import java.security.UnrecoverableKeyException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static eu.europa.ec.edelivery.smp.ui.ResourceConstants.*;
import static org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE;
import static org.springframework.util.MimeTypeUtils.APPLICATION_JSON_VALUE;

/**
 * @author Joze Rihtarsic
 * @since 4.1
 */
@RestController
@RequestMapping(value = CONTEXT_PATH_INTERNAL_KEYSTORE)
public class KeystoreAdminController {

    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(KeystoreAdminController.class);

    private final UIKeystoreService uiKeystoreService;
    private final PayloadValidatorService payloadValidatorService;

    public KeystoreAdminController(UIKeystoreService uiKeystoreService, PayloadValidatorService payloadValidatorService) {
        this.uiKeystoreService = uiKeystoreService;
        this.payloadValidatorService = payloadValidatorService;
    }

    @GetMapping(path = "/{user-id}", produces = MimeTypeUtils.APPLICATION_JSON_VALUE)
    @PreAuthorize("@smpAuthorizationService.isCurrentlyLoggedIn(#userId) and @smpAuthorizationService.isSystemAdministrator")
    public List<CertificateRO> getSystemKeystoreCertificates(@PathVariable(PATH_PARAM_ENC_USER_ID) String userId) {
        logAdminAccess("getSystemKeystoreCertificates");

        List<CertificateRO> keystoreEntriesList = uiKeystoreService.getKeystoreEntriesList();
        // clear encoded value to reduce http traffic
        keystoreEntriesList.forEach(certificateRO -> {
            certificateRO.setStatus(EntityROStatus.PERSISTED.getStatusNumber());
        });
        return keystoreEntriesList;
    }

    /**
     * Imports the keys of an uploaded keystore. The store and the password that opens it travel as
     * parts of one multipart request: a password in the path lands in access logs and proxy logs,
     * and a header would carry arbitrary password bytes over a transport defined for text.
     */
    @PreAuthorize("@smpAuthorizationService.systemAdministrator AND @smpAuthorizationService.isCurrentlyLoggedIn(#userEncId)")
    @PostMapping(path = "/{user-id}/upload/{keystoreType}", produces = APPLICATION_JSON_VALUE, consumes = MULTIPART_FORM_DATA_VALUE)
    public KeystoreImportResult uploadKeystore(@PathVariable(PATH_PARAM_ENC_USER_ID) String userEncId,
                                               @PathVariable("keystoreType") String keystoreType,
                                               @RequestPart("file") MultipartFile keystoreFile,
                                               @RequestParam("password") String password) throws IOException {
        LOG.info("Got keystore data size: {}, type {}", keystoreFile.getSize(), keystoreType);
        byte[] fileBytes = keystoreFile.getBytes();
        // validate uploaded content
        payloadValidatorService.validateUploadedContent(new ByteArrayInputStream(fileBytes), MimeTypeUtils.APPLICATION_OCTET_STREAM_VALUE);
        // try to open keystore
        KeystoreImportResult keystoreImportResult = new KeystoreImportResult();
        try {
            KeyStore keyStore = KeyStore.getInstance(keystoreType);
            keyStore.load(new ByteArrayInputStream(fileBytes), password.toCharArray());
            Set<String> ignoredAliases = removeDuplicateCertificates(keyStore);
            List<CertificateRO> certificateROList = uiKeystoreService.importKeys(keyStore, password);
            certificateROList.forEach(cert -> cert.setStatus(EntityROStatus.NEW.getStatusNumber()));
            keystoreImportResult.getAddedCertificates().addAll(certificateROList);
            keystoreImportResult.getIgnoredAliases().addAll(ignoredAliases);
        } catch (HarmonyImmutableDeliveryException refusal) {
            // a refusal is not a failure to read the upload: it states what the deployment allows,
            // and the operator reads it as it is
            LOG.warn("Keystore change refused: {}", refusal.getMessage());
            keystoreImportResult.setErrorMessage(refusal.getMessage());
        } catch (KeyStoreException | CertificateException | NoSuchAlgorithmException | IOException |
                 UnrecoverableKeyException e) {
            String msg = e.getClass().getName() + " occurred while reading the keystore: " + e.getMessage();
            LOG.error(msg, e);
            keystoreImportResult.setErrorMessage(msg);
        }
        return keystoreImportResult;
    }

    private Set<String> removeDuplicateCertificates(KeyStore keyStore) throws KeyStoreException {
        Set<String> duplicateAliases = new HashSet<>();

        Set<String> duplicateCertificateAliases = uiKeystoreService.findDuplicateCertificates(keyStore);
        for (String alias: duplicateCertificateAliases) {
            KeystoreUtils.deleteCertificate(keyStore, alias);
            duplicateAliases.add(alias);
        }

        return duplicateAliases;
    }

    @PreAuthorize("@smpAuthorizationService.systemAdministrator AND @smpAuthorizationService.isCurrentlyLoggedIn(#userEncId)")
    @DeleteMapping(value = "/{user-id}/delete/{cert-alias}", produces = APPLICATION_JSON_VALUE)
    public CertificateRO deleteCertificate(@PathVariable(PATH_PARAM_ENC_USER_ID) String userEncId,
                                           @PathVariable(PATH_PARAM_CERT_ALIAS) String alias) {
        LOG.info("Remove alias by user id {}, alias {}.", userEncId, alias);
        CertificateRO response;
        try {
            X509Certificate x509Certificate = uiKeystoreService.deleteKey(alias);
            if (x509Certificate == null) {
                String msg = "Certificate Key not removed because alias [" + alias + "] does not exist in keystore!";
                LOG.error(msg);
                response = creatEmptyResponse(alias, EntityROStatus.REMOVED, msg);
            } else {
                response = uiKeystoreService.convertToRo(x509Certificate);
                response.setAlias(alias);
                response.setStatus(EntityROStatus.REMOVED.getStatusNumber());
            }
        } catch (HarmonyImmutableDeliveryException refusal) {
            // a refusal is not a failure to read the keystore: it states what the deployment
            // allows, and the operator reads it as it is
            LOG.warn("Keystore change refused: {}", refusal.getMessage());
            response = creatEmptyResponse(alias, EntityROStatus.ERROR, refusal.getMessage());
        } catch (KeyStoreException | CertificateException | NoSuchAlgorithmException | IOException e) {
            String msg = e.getClass().getName() + " occurred while reading the keystore: " + e.getMessage();
            LOG.error(msg, e);
            response = creatEmptyResponse(alias, EntityROStatus.ERROR, msg);
        }
        return response;
    }

    protected void logAdminAccess(String action) {
        LOG.info(SMPLogger.SECURITY_MARKER, "Admin Truststore action [{}] by user [{}], ", action, SessionSecurityUtils.getSessionUserDetails());
    }

    public CertificateRO creatEmptyResponse(String alias, EntityROStatus status, String message) {
        CertificateRO certificateRO = new CertificateRO();
        certificateRO.setAlias(alias);
        certificateRO.setActionMessage(message);
        certificateRO.setStatus(status.getStatusNumber());
        return certificateRO;
    }
}
