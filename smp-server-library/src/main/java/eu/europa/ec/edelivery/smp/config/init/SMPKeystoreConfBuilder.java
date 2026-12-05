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
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import eu.europa.ec.edelivery.smp.security.material.HarmonyCertificateGenerator;
import eu.europa.ec.edelivery.smp.security.material.HarmonyStoreFile;

import java.io.File;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyStore;
import java.security.cert.X509Certificate;

/**
 * DomiSMP uses various keystores/truststores to store the keys and certifictes. This configuration builder helps to build
 * the keystores for various DomiSMP properties.
 * <p>
 * The Keystore configuration builder generates and updates SMP keystore/truststore properties.
 */
public class SMPKeystoreConfBuilder {
    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(SMPKeystoreConfBuilder.class);

    SMPPropertyEnum propertySecurityToken;
    SMPPropertyEnum propertyType;
    SMPPropertyEnum propertyFileName;
    File outputFolder;
    SecurityUtils.Secret secret;
    SMPConfigurationInitializer initPropertyService;
    String signingDistinguishedName;
    String signingAlias;
    String encryptedToken;

    private SMPKeystoreConfBuilder() {
    }

    public static SMPKeystoreConfBuilder create() {
        return new SMPKeystoreConfBuilder();
    }

    public SMPKeystoreConfBuilder propertySecurityToken(SMPPropertyEnum propertySecurityToken) {
        this.propertySecurityToken = propertySecurityToken;
        return this;
    }

    public SMPKeystoreConfBuilder propertyType(SMPPropertyEnum propertyType) {
        this.propertyType = propertyType;
        return this;
    }

    public SMPKeystoreConfBuilder propertyFilename(SMPPropertyEnum propertyFileName) {
        this.propertyFileName = propertyFileName;
        return this;
    }

    public SMPKeystoreConfBuilder outputFolder(File outputFolder) {
        this.outputFolder = outputFolder;
        return this;
    }

    public SMPKeystoreConfBuilder secret(SecurityUtils.Secret secret) {
        this.secret = secret;
        return this;
    }

    public SMPKeystoreConfBuilder initPropertyService(SMPConfigurationInitializer initPropertyService) {
        this.initPropertyService = initPropertyService;
        return this;
    }

    /**
     * The signing key and its self-signed certificate the new keystore holds. A store built
     * without this call is born empty, which is what a truststore is.
     */
    public SMPKeystoreConfBuilder signingIdentity(String distinguishedName, String alias) {
        this.signingDistinguishedName = distinguishedName;
        this.signingAlias = alias;
        return this;
    }

    /**
     * The store password, already encrypted under the secret above. The caller owns the choice
     * between an operator preset and a generated password, and owns delivering a generated one, so
     * this builder only writes the store and its rows.
     */
    public SMPKeystoreConfBuilder encryptedToken(String encryptedToken) {
        this.encryptedToken = encryptedToken;
        return this;
    }

    public KeyStore build() {
        String initFilename = initPropertyService.getApplicationInitPropertyValue(propertyFileName);
        String keystoreType = initPropertyService.getApplicationInitPropertyValue(propertyType);
        LOG.info("Start initialization of the keystore [{}].", initFilename);
        String storePassword = SecurityUtils.decryptBase64ToString(secret, encryptedToken);
        Path storePath = outputFolder.toPath().resolve(initFilename);

        KeyStore store = HarmonyStoreFile.emptyStore(keystoreType, initFilename);
        if (signingAlias != null) {
            KeyPair keyPair = HarmonyCertificateGenerator.generateKeyPair();
            X509Certificate certificate = HarmonyCertificateGenerator.selfSignedCertificate(
                    HarmonyCertificateGenerator.CertificateProfile.SIGNING, keyPair, signingDistinguishedName, null);
            // the key entry takes the store password: the row means the keystore and keys password
            HarmonyStoreFile.putKeyEntry(store, signingAlias, keyPair, certificate, storePassword);
        }
        LOG.info("Generate new store to file [{}] in folder [{}]!", initFilename, outputFolder.getAbsolutePath());
        HarmonyStoreFile.save(storePath, initFilename, store, storePassword);

        initPropertyService.storeProperty(propertyType, keystoreType);
        initPropertyService.storeProperty(propertySecurityToken, encryptedToken);
        initPropertyService.storeProperty(propertyFileName, storedStoreLocation(outputFolder, storePath));
        return store;
    }

    /**
     * The value a store's row records. Under the security folder it is the store's path relative
     * to that folder, which every node of a cluster composes onto its own folder. Elsewhere it is
     * the absolute path, because no relative form exists for a store the operator placed outside.
     */
    static String storedStoreLocation(File securityFolder, Path storeFile) {
        Path folder = securityFolder.toPath().toAbsolutePath().normalize();
        Path store = storeFile.toAbsolutePath().normalize();
        return store.startsWith(folder) ? folder.relativize(store).toString() : store.toString();
    }

    public interface PropertySerializer {
        void storeProperty(SMPPropertyEnum property, String value);
    }
}
