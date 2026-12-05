package eu.europa.ec.edelivery.smp.security.material;

import eu.europa.ec.edelivery.smp.config.env.HarmonyEnvironmentSecret;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Channel;
import eu.europa.ec.edelivery.smp.security.material.HarmonyProvisionRefusal.Reason;
import eu.europa.ec.edelivery.smp.utils.HarmonyCommandLine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyPair;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Prepares the TLS material the service endpoint presents: the keystore with the node's own key
 * and certificate and the truststore holding that same certificate, so the node can reach itself
 * over TLS, plus the public certificate a generation exports for the operator to hand to peers.
 * Runs once per start, before the server, from the platform's boot sequence
 * ({@code java -cp WEB-INF/lib/*} on the exploded WAR, the pattern of
 * {@link eu.europa.ec.edelivery.smp.utils.BCryptPasswordHash}), over the resolved environment,
 * with no Spring context and no database.
 *
 * <p>Two passes, and the order is the contract. The first pass only assesses: it reads what is at
 * each store's location and which password is selected for it, and checks that every store already
 * there opens under that password and that every store about to be created can be created under
 * its own. Any of those can refuse, and a refusal stops the start having written nothing, so the
 * volume is exactly as the operator left it and their remediation is the only thing that changes
 * it. Only when nothing refuses does the second pass write: a generated password before the store
 * it opens, the store before the certificate exported from it, so an interruption anywhere leaves
 * a state a re-run completes or leaves alone.
 *
 * <p>A location says nothing about who placed the material or whether any was ever there. A store
 * found at its location is opened and validated, whoever put it there. A location holding nothing
 * receives a generated store, at the default location or at one the operator declared, and the
 * start says so when the location was declared. Nothing distinguishes a first start from material
 * lost later, so nothing here claims to: a generated store is new material, and restoring the old
 * one from a backup remains the operator's when it is needed.
 *
 * <p>What exists is never mutated. An existing truststore keeps its entries whatever they are, an
 * existing keystore is never exported from, and an export left by an earlier generation is neither
 * read nor compared nor rewritten. The certificate is exported once, by the generation that
 * produced it.
 *
 * <p>The certificate subjects arrive as arguments rather than through the environment. They are
 * public, and their defaults are derived from the machine's own name by the boot script that knows
 * it, while the environment is reserved for values that carry a provenance class, which these do
 * not.
 */
public final class HarmonyTlsMaterialTool {

    static final int EXIT_OK = 0;

    static final int EXIT_ERROR = 1;

    static final String TLS_DISTINGUISHED_NAME = "--tls-dn";

    static final String TLS_SUBJECT_ALTERNATIVE_NAME = "--tls-san";

    private static final Set<String> VALUE_OPTIONS = Set.of(TLS_DISTINGUISHED_NAME, TLS_SUBJECT_ALTERNATIVE_NAME);

    /**
     * The alias the generated key and certificate take. A fixed platform name: the runtime iterates
     * keystore aliases rather than selecting by name, so there is no operative reason to expose it.
     */
    static final String KEY_ALIAS = "selfsigned";

    private final Map<String, String> environment;

    private final HarmonyEnvironmentSecret secrets;

    private final HarmonyProvenance provenance;

    private final String tlsDistinguishedName;

    private final String tlsSubjectAlternativeName;

    HarmonyTlsMaterialTool(Map<String, String> environment, String tlsDistinguishedName,
                           String tlsSubjectAlternativeName) {
        this.environment = environment;
        this.secrets = new HarmonyEnvironmentSecret(environment::get);
        this.tlsDistinguishedName = tlsDistinguishedName;
        this.tlsSubjectAlternativeName = tlsSubjectAlternativeName;
        // the tool reads the resolved environment it is handed, the one parser over its indexes
        this.provenance = new HarmonyProvenance(HarmonyProvenance.parseIndexes(environment), environment);
    }

    public static void main(String[] args) {
        System.exit(run(args));
    }

    static int run(String... args) {
        HarmonyCommandLine commandLine;
        try {
            commandLine = HarmonyCommandLine.parse(args, VALUE_OPTIONS, Set.of());
        } catch (IllegalArgumentException badCommandLine) {
            System.err.println(badCommandLine.getMessage() + ". Usage: HarmonyTlsMaterialTool "
                    + TLS_DISTINGUISHED_NAME + " <distinguished name> "
                    + TLS_SUBJECT_ALTERNATIVE_NAME + " <subject alternative name>");
            return EXIT_ERROR;
        }

        HarmonyTlsMaterialTool tool = new HarmonyTlsMaterialTool(System.getenv(),
                commandLine.value(TLS_DISTINGUISHED_NAME), commandLine.value(TLS_SUBJECT_ALTERNATIVE_NAME));
        try {
            tool.provision();
        } catch (HarmonyProvisionRefusal refusal) {
            System.err.println(refusal.getMessage());
            return EXIT_ERROR;
        } catch (RuntimeException failure) {
            System.err.println("TLS material provisioning failed: " + failure.getMessage());
            failure.printStackTrace();
            return EXIT_ERROR;
        }
        return EXIT_OK;
    }

    void provision() {
        StoreState keystore = inspect(store("TLS keystore", "HARMONY_TLS_KEYSTORE_PATH",
                "HARMONY_TLS_KEYSTORE_TYPE", "HARMONY_TLS_KEYSTORE_PASSWORD"));
        StoreState truststore = inspect(store("TLS truststore", "HARMONY_TLS_TRUSTSTORE_PATH",
                "HARMONY_TLS_TRUSTSTORE_TYPE", "HARMONY_TLS_TRUSTSTORE_PASSWORD"));
        Path exportedCertificate = Paths.get(required("HARMONY_TLS_CERT_PATH"));

        requireSubjectWhenGenerating(keystore);
        requireNewStorePassword(keystore);
        requireNewStorePassword(truststore);
        requireExistingStoreOpens(keystore);
        requireExistingStoreOpens(truststore);

        X509Certificate generated = null;
        if (!keystore.present()) {
            generated = createKeystore(keystore, exportedCertificate);
        }
        if (!truststore.present()) {
            X509Certificate own = keystore.present() ? keystoreCertificate(keystore) : generated;
            createTruststore(truststore, own);
        }
        if (keystore.present() && truststore.present()) {
            // A node that waited for the generation lock says what it found instead of staying
            // silent, which is what tells a real arbitration from a sequential boot.
            info("TLS material found on this volume: keystore and truststore present, nothing generated.");
        }
        noticeUnusedPasswordFile(keystore.store());
        noticeUnusedPasswordFile(truststore.store());
    }

    /**
     * One store of the TLS material as the resolved environment declares it.
     *
     * @param description       names the store in every operator-facing line
     * @param passwordVariable  the environment variable the supplied password travels through,
     *                          named when a conserved password file is left unused beside it
     * @param path              where the store file lives
     * @param type              the store format, as the store-type variable declares it
     * @param suppliedPassword  the password supplied for this store through its variable or the
     *                          file companion, the empty string included, null when no admitted
     *                          channel supplied one
     * @param declaredPathInput the path variable's name when the operator declared the location,
     *                          null otherwise, named by a generation at that location
     */
    private record Store(String description,
                         String passwordVariable,
                         Path path,
                         String type,
                         String suppliedPassword,
                         String declaredPathInput) {
    }

    /**
     * One store as this start found it: whether a store file is at its location, and the password
     * selected for it. Both are read once, here, so the assessment and the writes that follow
     * answer for the same facts and no sentence about them comes from a second read.
     */
    private record StoreState(Store store, boolean present, Credential credential) {
    }

    /**
     * The password selected for a store and where it came from. A supplied value, through the
     * variable or its file companion, is the password whatever it holds, the empty string included,
     * and the conserved file beside the store is then not read. Only with nothing supplied does
     * that file count, and a file that is there but holds nothing is a fact of its own: not a
     * missing password, an empty one, which is never replaced and never opens anything.
     */
    private record Credential(String password, Source source, Path passwordFile) {

        enum Source {
            SUPPLIED,
            FILE,
            FILE_EMPTY,
            ABSENT
        }

        boolean empty() {
            return source == Source.FILE_EMPTY || (password != null && password.isEmpty());
        }

        /** Which channel fed the password: an operator cannot fix what they cannot locate. */
        String chain(String description) {
            return switch (source) {
                case SUPPLIED -> String.format("The %s password came from the operator environment.", description);
                case FILE -> String.format("The %s password came from the password file '%s'.", description, passwordFile);
                case FILE_EMPTY -> String.format("The %s password file '%s' exists but is empty, so no password"
                        + " is read from it.", description, passwordFile);
                case ABSENT -> String.format("No %s password is available: no operator value is set and the password"
                        + " file '%s' does not exist.", description, passwordFile);
            };
        }
    }

    private static StoreState inspect(Store store) {
        return new StoreState(store, storeFilePresent(store), selectPassword(store));
    }

    /**
     * Whether a store file is at the location, so it is opened and validated, or the location holds
     * nothing, so a store is generated there. A name occupied by anything else refuses: a
     * directory, a link whose target is gone, a special file. Generating over it would write into
     * something the platform did not put there, and opening it would fail for a reason that is not
     * the password's. The answer never follows a final link, so a usable link to a store file is a
     * present store and a dangling one is an occupied name. A name that cannot be inspected refuses
     * too, instead of reading as free.
     */
    private static boolean storeFilePresent(Store store) {
        if (Files.isRegularFile(store.path())) {
            return true;
        }
        try {
            if (!HarmonyFileWriter.destinationTaken(store.path())) {
                return false;
            }
        } catch (IOException inspectionFailure) {
            throw new HarmonyProvisionRefusal(Reason.STORE_UNREADABLE,
                    "The " + store.description() + " location [" + store.path() + "] cannot be inspected [cause="
                            + inspectionFailure + "]. Nothing is generated over a name the platform cannot read:"
                            + " fix the path's permissions, or restore the store from your security-directory backup.");
        }
        throw new HarmonyProvisionRefusal(Reason.STORE_UNREADABLE,
                "The " + store.description() + " location [" + store.path() + "] is occupied by something that is"
                        + " not a store file: a directory, a link whose target is gone, or a special file. Nothing is"
                        + " generated over it: place the store file there, or remove what occupies the name to have"
                        + " a store generated.");
    }

    private static Credential selectPassword(Store store) {
        Path passwordFile = HarmonyStoreFile.storePasswordFile(store.path());
        if (store.suppliedPassword() != null) {
            return new Credential(store.suppliedPassword(), Credential.Source.SUPPLIED, passwordFile);
        }
        if (!Files.isRegularFile(passwordFile)) {
            try {
                if (!HarmonyFileWriter.destinationTaken(passwordFile)) {
                    return new Credential(null, Credential.Source.ABSENT, passwordFile);
                }
            } catch (IOException inspectionFailure) {
                throw new HarmonyProvisionRefusal(Reason.STORE_UNREADABLE,
                        "The " + store.description() + " password file [" + passwordFile
                                + "] cannot be inspected [cause=" + inspectionFailure
                                + "]. Fix the path's permissions or restore the password file.");
            }
            throw new HarmonyProvisionRefusal(Reason.STORE_UNREADABLE,
                    "The " + store.description() + " password file [" + passwordFile
                            + "] is occupied by something that is not a readable password file."
                            + " Restore the password file before starting the service.");
        }
        String filed = readPasswordFile(store, passwordFile);
        return filed == null
                ? new Credential(null, Credential.Source.FILE_EMPTY, passwordFile)
                : new Credential(filed, Credential.Source.FILE, passwordFile);
    }

    /**
     * A conserved file that is there but cannot be read refuses as the file's fault, never as a
     * missing password.
     */
    private static String readPasswordFile(Store store, Path passwordFile) {
        try {
            return HarmonyStoreFile.readPassword(passwordFile);
        } catch (IllegalStateException unreadable) {
            throw new HarmonyProvisionRefusal(Reason.STORE_UNREADABLE,
                    "The " + store.description() + " password file [" + passwordFile + "] exists but cannot be read"
                            + " [cause=" + unreadable.getCause() + "]. This is a fault of the file, not of the"
                            + " password: fix its permissions, or restore it from your security-directory backup.");
        }
    }

    /**
     * A keystore about to be generated needs its certificate subject, so a missing one refuses here
     * in the assessment rather than surfacing after sibling material was written.
     */
    private void requireSubjectWhenGenerating(StoreState keystore) {
        if (!keystore.present()) {
            requiredDistinguishedName();
        }
    }

    /**
     * A store about to be created is created under a password that can be settled and that every
     * store format accepts. A supplied empty password refuses: nothing is created under no
     * password, and no other source is tried in its place. A conserved file that is empty refuses
     * the same way and is never replaced. A password outside printable ASCII refuses whatever the
     * store format, because two formats reject it outright and a store of the remaining one cannot
     * move to the format the platform defaults to without being re-keyed first. Material that
     * already exists is not judged here: it either opens or it refuses as a rejected password. The
     * key entry carries the keystore's own password here, so this covers it.
     */
    private void requireNewStorePassword(StoreState state) {
        if (state.present()) {
            return;
        }
        Store store = state.store();
        Credential credential = state.credential();
        if (credential.empty()) {
            throw new HarmonyProvisionRefusal(Reason.STORE_PASSWORD_REJECTED,
                    store.description() + " password validation failed: a nonempty password is required to create"
                            + " it. [store=" + store.path() + "] " + credential.chain(store.description()));
        }
        if (!HarmonyStoreFile.isPrintableAscii(credential.password())) {
            throw new HarmonyProvisionRefusal(Reason.STORE_PASSWORD_NOT_ASCII,
                    store.description() + " password validation failed: store material is never created"
                            + " under a password carrying characters outside printable ASCII. [store="
                            + store.path() + "] " + credential.chain(store.description()));
        }
    }

    /** Added to a rejected-password refusal when the alphabet is the likely reason. */
    private static String nonAsciiHint(String password) {
        if (HarmonyStoreFile.isPrintableAscii(password)) {
            return "";
        }
        return " The password carries characters outside printable ASCII, which the Java platform"
                + " rejects for PKCS12 and JCEKS stores.";
    }

    /**
     * Every store already on disk opens with the password selected for it. This is what turns a
     * password the platform can no longer resolve into a refusal naming the channel it looked at,
     * instead of a server that starts its connector into a store it cannot open. A store that
     * cannot be read at all refuses as its own fault: pointing the operator at the password for
     * what is a permission or content fault would send them to the wrong remediation.
     */
    private void requireExistingStoreOpens(StoreState state) {
        if (!state.present()) {
            return;
        }
        Store store = state.store();
        String password = state.credential().password();
        boolean opens;
        try {
            opens = password != null
                    && HarmonyStoreFile.opens(store.path(), store.type(), store.description(), password);
        } catch (IllegalStateException fileFault) {
            throw new HarmonyProvisionRefusal(Reason.STORE_UNREADABLE,
                    "The " + store.description() + " at [" + store.path() + "] exists but cannot be"
                            + " read [cause=" + fileFault.getCause() + "]. This is a fault of the"
                            + " file, not of its password: fix the file's permissions, or restore"
                            + " it from your security-directory backup.");
        }
        if (!opens) {
            throw new HarmonyProvisionRefusal(Reason.STORE_PASSWORD_REJECTED,
                    store.description() + " validation failed. [store=" + store.path() + "] "
                            + state.credential().chain(store.description()) + nonAsciiHint(password));
        }
    }

    /**
     * Generates the keystore and exports its certificate, the one place the export is written: the
     * certificate is the generation's own, so the file beside the stores is true at the moment it
     * is written and is never maintained afterwards.
     */
    private X509Certificate createKeystore(StoreState keystore, Path exportedCertificate) {
        Store store = keystore.store();
        noticeDeclaredLocation(store);
        String password = settleStorePassword(keystore);
        info("Creating new " + store.description() + ".");
        KeyPair keyPair = HarmonyCertificateGenerator.generateKeyPair();
        X509Certificate certificate = HarmonyCertificateGenerator.selfSignedCertificate(
                HarmonyCertificateGenerator.CertificateProfile.TLS_ENDPOINT, keyPair,
                requiredDistinguishedName(), tlsSubjectAlternativeName);
        KeyStore created = HarmonyStoreFile.emptyStore(store.type(), store.description());
        // The key entry takes the keystore's own password: no separate TLS key password exists
        // anywhere on this platform (no variable, no file, no connector attribute).
        HarmonyStoreFile.putKeyEntry(created, KEY_ALIAS, keyPair, certificate, password);
        HarmonyStoreFile.saveNew(store.path(), store.description(), created, password);
        requireCreatedStoreHoldsAlias(store, password);
        HarmonyStoreFile.writeCertificate(exportedCertificate, certificate);
        info("Exported the TLS certificate to [" + exportedCertificate + "].");
        return certificate;
    }

    /**
     * A truststore is born holding this node's own certificate. The certificate comes from the
     * keystore, the one generated just above or the one already there, never from the exported
     * file, so the two are the same bytes by construction. A keystore whose alias holds no
     * certificate leaves the truststore empty, which is said.
     */
    private void createTruststore(StoreState truststore, X509Certificate own) {
        Store store = truststore.store();
        noticeDeclaredLocation(store);
        String password = settleStorePassword(truststore);
        info("Creating new " + store.description() + ".");
        KeyStore created = HarmonyStoreFile.emptyStore(store.type(), store.description());
        if (own != null) {
            HarmonyStoreFile.putTrustedCertificate(created, KEY_ALIAS, own);
        }
        HarmonyStoreFile.saveNew(store.path(), store.description(), created, password);
        if (own != null) {
            requireCreatedStoreHoldsAlias(store, password);
        } else if (!HarmonyStoreFile.opens(store.path(), store.type(), store.description(), password)) {
            throw new IllegalStateException("The " + store.description() + " just created at ["
                    + store.path() + "] does not open with the password beside it.");
        }
    }

    /**
     * The certificate under the platform alias in the keystore already there, or null when the
     * alias is not there, which an operator's replacement legitimately causes.
     */
    private X509Certificate keystoreCertificate(StoreState keystore) {
        Store store = keystore.store();
        KeyStore opened = HarmonyStoreFile.open(store.path(), store.type(), store.description(),
                keystore.credential().password());
        X509Certificate certificate = HarmonyStoreFile.certificateOf(opened, KEY_ALIAS);
        if (certificate == null) {
            info("Alias '" + KEY_ALIAS + "' is not in the " + store.description() + ": its certificate may have"
                    + " been replaced by the operator, so the new TLS truststore is created without it.");
        }
        return certificate;
    }

    private void requireCreatedStoreHoldsAlias(Store store, String password) {
        KeyStore created = HarmonyStoreFile.open(store.path(), store.type(), store.description(), password);
        if (HarmonyStoreFile.certificateOf(created, KEY_ALIAS) == null) {
            throw new IllegalStateException("The " + store.description() + " just created at ["
                    + store.path() + "] does not hold the alias '" + KEY_ALIAS + "'.");
        }
    }

    /**
     * A store generated at a location the operator declared says so, naming the governing input.
     */
    private void noticeDeclaredLocation(Store store) {
        if (store.declaredPathInput() != null) {
            info("Warning: the " + store.description() + " is being created at [" + store.path() + "], a location"
                    + " declared through " + store.declaredPathInput() + " where no store was found.");
        }
    }

    /**
     * The password of a store about to be created: a selected password is used as it is and never
     * written down, and with none a fresh password is generated and written before the store it
     * opens, so an interrupted generation is one a re-run completes under the same password. An
     * empty selection never reaches here: the assessment refused it.
     */
    private String settleStorePassword(StoreState state) {
        Credential credential = state.credential();
        if (credential.password() != null) {
            return credential.password();
        }
        String generated = HarmonyPasswordGenerator.generate();
        HarmonyStoreFile.writePassword(credential.passwordFile(), generated);
        return generated;
    }

    /**
     * A password supplied for a store beside a password file the platform wrote earlier: the file
     * is neither read nor compared, and the start says so once, so the file's later disappearance
     * is no surprise and its content is not mistaken for the credential in use.
     */
    private void noticeUnusedPasswordFile(Store store) {
        Path passwordFile = HarmonyStoreFile.storePasswordFile(store.path());
        if (store.suppliedPassword() == null || !Files.isRegularFile(passwordFile)) {
            return;
        }
        String companionVariable = store.passwordVariable() + HarmonyEnvironmentSecret.FILE_POINTER_SUFFIX;
        String companion = environment.get(companionVariable);
        if (companion != null && Paths.get(companion).toAbsolutePath().normalize()
                .equals(passwordFile.toAbsolutePath().normalize())) {
            return;
        }
        String channel = environment.get(store.passwordVariable()) != null ? store.passwordVariable() : companionVariable;
        info("The " + store.description() + " password came from " + channel + ", the file [" + passwordFile
                + "] is left unused.");
    }

    private Store store(String description, String pathVariable, String typeVariable,
                        String passwordVariable) {
        return new Store(description, passwordVariable, Paths.get(required(pathVariable)),
                required(typeVariable), secrets.read(passwordVariable), declaredPathInput(pathVariable));
    }

    private String required(String variable) {
        String declared = environment.get(variable);
        if (declared == null || declared.isBlank()) {
            throw new IllegalStateException("The resolved environment carries no " + variable
                    + ", without which the TLS material cannot be provisioned.");
        }
        return declared;
    }

    /**
     * The path variable's name when the operator set it, through its own name or a deprecated
     * alias, and null when its value is the catalog's or the platform's. A diagnostic input for the
     * line a generation at that location prints, never a decision.
     */
    private String declaredPathInput(String pathVariable) {
        Channel classification = provenance.classificationOf(pathVariable);
        boolean declared = classification != null
                && HarmonyProvenance.CATALOG_DECLARATION_CHANNELS.contains(classification);
        return declared ? pathVariable : null;
    }

    private String requiredDistinguishedName() {
        if (tlsDistinguishedName == null || tlsDistinguishedName.isBlank()) {
            throw new HarmonyProvisionRefusal(Reason.CERTIFICATE_SUBJECT_MISSING,
                    "The subject of the TLS certificate was not passed to the provisioning run,"
                            + " which cannot generate a certificate without it.");
        }
        return tlsDistinguishedName;
    }

    private void info(String message) {
        System.out.println(message);
    }
}
