package eu.europa.ec.edelivery.smp.security.material;

import eu.europa.ec.edelivery.smp.config.env.HarmonyEnvironmentSecret;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyStore;
import java.security.UnrecoverableKeyException;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;

public final class HarmonyStoreFile {

    private static final String STORE_PASSWORD_SUFFIX = ".password";

    private HarmonyStoreFile() {
    }

    /** The password file beside the store at the given location. */
    static Path storePasswordFile(Path storePath) {
        return storePath.resolveSibling(storePath.getFileName() + STORE_PASSWORD_SUFFIX);
    }

    /** The store as it is on disk. */
    static KeyStore open(Path path, String type, String description, String password) {
        try (InputStream content = Files.newInputStream(path)) {
            KeyStore keyStore = KeyStore.getInstance(type);
            keyStore.load(content, characters(password));
            return keyStore;
        } catch (IOException | GeneralSecurityException openFailure) {
            throw new IllegalStateException(
                    "Could not open the " + description + " at [" + path + "]", openFailure);
        }
    }

    /**
     * Whether the password opens the store, the question a per-start validation asks. False only
     * when the store rejected the password, which by the format's password-derived integrity check
     * also covers content tampered after the write, since the two are indistinguishable. Any other
     * failure is the file's own fault, permissions or content, and propagates loudly: answering it
     * as a rejected password would send the operator to the wrong channel.
     */
    static boolean opens(Path path, String type, String description, String password) {
        try {
            open(path, type, description, password);
            return true;
        } catch (IllegalStateException openFailure) {
            if (passwordRejected(openFailure)) {
                return false;
            }
            throw openFailure;
        }
    }

    /** The formats report a rejected password with this cause, and report nothing else with it. */
    private static boolean passwordRejected(Throwable failure) {
        for (Throwable cause = failure.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof UnrecoverableKeyException) {
                return true;
            }
        }
        return false;
    }

    /** An empty store of the declared format, to be filled and saved by the caller. */
    public static KeyStore emptyStore(String type, String description) {
        try {
            KeyStore keyStore = KeyStore.getInstance(type);
            keyStore.load(null, null);
            return keyStore;
        } catch (IOException | GeneralSecurityException storeFailure) {
            throw new IllegalStateException(
                    "Could not create a [" + type + "] store for the " + description, storeFailure);
        }
    }

    public static void putKeyEntry(KeyStore keyStore, String alias, KeyPair keyPair, X509Certificate certificate,
                                   String keyEntryPassword) {
        try {
            keyStore.setKeyEntry(alias, keyPair.getPrivate(), characters(keyEntryPassword),
                    new Certificate[]{certificate});
        } catch (GeneralSecurityException keyEntryFailure) {
            throw new IllegalStateException("Could not store the key [" + alias + "]", keyEntryFailure);
        }
    }

    static void putTrustedCertificate(KeyStore keyStore, String alias, X509Certificate certificate) {
        try {
            keyStore.setCertificateEntry(alias, certificate);
        } catch (GeneralSecurityException certificateEntryFailure) {
            throw new IllegalStateException(
                    "Could not store the certificate [" + alias + "]", certificateEntryFailure);
        }
    }

    /** The certificate under the alias, or null when the store holds no such entry. */
    public static X509Certificate certificateOf(KeyStore keyStore, String alias) {
        try {
            Certificate certificate = keyStore.getCertificate(alias);
            return certificate instanceof X509Certificate x509Certificate ? x509Certificate : null;
        } catch (GeneralSecurityException lookupFailure) {
            throw new IllegalStateException("Could not read the certificate [" + alias + "]", lookupFailure);
        }
    }

    public static void save(Path path, String description, KeyStore keyStore, String password) {
        HarmonyFileWriter.writeAtomically(path, serialize(path, description, keyStore, password), HarmonyFileWriter.SERVICE_GROUP_READABLE);
    }

    /**
     * Publishes a store at a path that holds nothing, the creation writer: a name that is taken
     * refuses instead of being replaced, because the caller arbitrated over the absence it observed
     * and a file that appeared since is not its to overwrite. The caller holds the generation
     * exclusion over that location from the moment it observed the absence until this returns, so
     * what is refused is a name taken by a writer sharing that exclusion. A name taken by an editor
     * outside it is outside the contract, because the rename replaces on this platform whether or
     * not it is asked to.
     */
    static void saveNew(Path path, String description, KeyStore keyStore, String password) {
        byte[] content = serialize(path, description, keyStore, password);
        try {
            HarmonyFileWriter.writeNew(path, content, HarmonyFileWriter.SERVICE_GROUP_READABLE);
        } catch (FileAlreadyExistsException taken) {
            throw new IllegalStateException("Refusing to create the " + description + " at [" + path
                    + "]: the name is already taken, and material that appeared outside this start is not"
                    + " overwritten.", taken);
        } catch (IOException writeFailure) {
            throw new IllegalStateException("Could not write [" + path + "]", writeFailure);
        }
    }

    private static byte[] serialize(Path path, String description, KeyStore keyStore, String password) {
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        try {
            keyStore.store(content, characters(password));
        } catch (IOException | GeneralSecurityException storeFailure) {
            throw new IllegalStateException(
                    "Could not assemble the " + description + " for [" + path + "]", storeFailure);
        }
        return content.toByteArray();
    }

    public static void writeCertificate(Path certificateFile, X509Certificate certificate) {
        try {
            HarmonyFileWriter.writeAtomically(certificateFile, certificate.getEncoded(), HarmonyFileWriter.SERVICE_GROUP_READABLE);
        } catch (GeneralSecurityException encodingFailure) {
            throw new IllegalStateException(
                    "Could not encode the certificate for [" + certificateFile + "]", encodingFailure);
        }
    }

    /** The password in the file, or null when the file holds nothing but line terminators. */
    static String readPassword(Path passwordFile) {
        try {
            String password = HarmonyEnvironmentSecret.stripTrailingLineTerminators(
                    Files.readString(passwordFile, StandardCharsets.UTF_8));
            return password.isEmpty() ? null : password;
        } catch (IOException readFailure) {
            throw new IllegalStateException(
                    "Could not read the password file [" + passwordFile + "]", readFailure);
        }
    }

    static void writePassword(Path passwordFile, String password) {
        String written = password == null ? "" : HarmonyEnvironmentSecret.stripTrailingLineTerminators(password);
        if (written.isEmpty()) {
            throw new IllegalStateException(
                    "Refusing to write a blank password to [" + passwordFile + "]: it would read back as no"
                            + " password at all.");
        }
        HarmonyFileWriter.writeAtomically(passwordFile, written.getBytes(StandardCharsets.UTF_8), HarmonyFileWriter.OWNER_ONLY);
    }

    /**
     * Whether a password can settle new material, with no password leaving selection to its caller.
     */
    public static boolean isPrintableAscii(String password) {
        return password == null
                || password.chars().allMatch(character -> character >= 0x20 && character <= 0x7E);
    }

    private static char[] characters(String password) {
        return password == null ? null : password.toCharArray();
    }
}
