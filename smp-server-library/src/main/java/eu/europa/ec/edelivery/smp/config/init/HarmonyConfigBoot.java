package eu.europa.ec.edelivery.smp.config.init;

import eu.europa.ec.edelivery.smp.config.DatabaseProperties;
import eu.europa.ec.edelivery.smp.config.HarmonyConfigurationResolver;
import eu.europa.ec.edelivery.smp.config.SMPEnvironmentProperties;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.config.init.HarmonySecurityMaterialProvisioner.ManagedStore;
import eu.europa.ec.edelivery.smp.exceptions.HarmonyImmutableDeliveryException.DeliveryShape;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import eu.europa.ec.edelivery.smp.security.material.HarmonyDeliveryDiagnosis;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.transaction.PlatformTransactionManager;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Everything the SMP configuration does exactly once per boot, in one pass and in one place: it
 * takes the operator provenance the web application published, makes the security material exist,
 * builds the first configuration snapshot, reports the stored rows the environment masks on this
 * node, and logs the operator census line.
 *
 * <p>Once-ness is structural. The DAO runs the pass once, from its own initialization after
 * injection, so every reader that receives the DAO receives a configuration that is already built:
 * there are no per-job flags, because a job that belongs to boot is simply a step of this pass. A
 * pass that fails fails that initialization, and the node refuses to serve rather than answering with
 * factory defaults. The periodic rebuild that follows re-reads the store and nothing else, so security
 * material lost at runtime surfaces at the next boot rather than being silently recreated under a
 * running node.
 *
 * <p>Binding constraint on every step below: nothing the pass calls may read a configuration property
 * back through {@code ConfigurationDao}, because the DAO is still being initialized while the pass
 * runs. Steps that legitimately need a configuration value take it from the sources threaded through
 * here (the provenance, the store rows and the property enum defaults) through the single resolution
 * ladder.
 *
 * <p>Each unit of the pass runs in a transaction of its own, through the boot pass's transactions,
 * and no unit touches the reader's entity manager. That is what lets a unit whose statement must see
 * the latest committed state open its view after everything it waited for, and it is what keeps a
 * unit's rollback its own. The reader's snapshot is read at the rebuild, after every unit committed,
 * so what this node publishes first already carries what a peer settled.
 *
 * <p>It is held by the DAO in one final field, and it is built with the application's transaction
 * manager and entity manager factory, the infrastructure the DAO already holds.
 */
public final class HarmonyConfigBoot {

    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(HarmonyConfigBoot.class);

    /**
     * Operator variables that legitimately differ per node: excluded from the census line and its
     * digest so identically configured cluster nodes render identical lines.
     */
    private static final Set<String> PER_NODE_VARIABLES = Set.of("HARMONY_NODE_ID");

    /** The rendered length the masked-settings summary never exceeds, the fixed wording and count included. */
    static final int SUMMARY_CHARACTER_CAP = 500;

    /** How many property names the summary spells out before counting the rest. */
    private static final int SUMMARY_SAMPLE_SIZE = 3;

    static final String MASKED_PREFIX = "Saved settings overridden by deployment configuration";
    static final String MASKED_ACTION =
            "The saved values are retained. Review the deployment configuration to change which values apply.";

    private final HarmonyBootTransactions transactions;
    private volatile HarmonyProvenance provenance;

    public HarmonyConfigBoot(PlatformTransactionManager transactionManager,
                             EntityManagerFactory entityManagerFactory) {
        this.transactions = new HarmonyBootTransactions(transactionManager, entityManagerFactory);
    }

    /**
     * Runs the boot pass, once per boot, from the DAO's initialization. A failure propagates as
     * itself to that initialization, so a node whose configuration could not be built refuses to
     * serve rather than answering with factory defaults.
     *
     * @param rebuild the caller's per-rebuild body, which publishes the first configuration snapshot
     */
    public void run(SMPEnvironmentProperties environmentProperties, File securityFolder, Runnable rebuild) {
        provenance = HarmonyProvenance.requirePublishedBootProvenance();
        DatabaseProperties databaseRows = transactions.inNewTransaction(DatabaseProperties::new);
        new HarmonySecurityMaterialProvisioner(securityFolder, environmentProperties, provenance,
                transactions)
                .provision(databaseRows);
        noticeImmutableStoreDeliveries(securityFolder, databaseRows);
        rebuild.run();
        reportMaskedRows();
        new HarmonyInitialAdminAccount(transactions, securityFolder, provenance)
                .provision(databaseRows);
        LOG.info(operatorConfigLine(provenance.operatorVariables()));
    }

    /**
     * The boot provenance snapshot. Callers reach it through the DAO, which runs the pass before any
     * of them is wired.
     */
    public HarmonyProvenance provenance() {
        return provenance;
    }

    /**
     * Says at boot, once per store, when a console change to the identity keystore or truststore
     * will be refused: a single file the operator mounted, which a rename cannot replace, or a
     * read-only delivery. The probe writes nothing and refuses nothing, because the store is served
     * either way: it only spares the operator the discovery at the first upload.
     */
    private void noticeImmutableStoreDeliveries(File securityFolder, Properties databaseRows) {
        for (ManagedStore managedStore : ManagedStore.values()) {
            Path store = securityFolder.toPath().resolve(
                    HarmonyConfigurationResolver.effectiveRawValue(managedStore.filename(), databaseRows,
                            provenance, managedStore.filename().getDefValue()));
            HarmonyDeliveryDiagnosis.deliveryShape(store).ifPresent(shape -> LOG.warn(
                    consoleRefusalNotice(managedStore.label(), store, shape)));
        }
    }

    /** The notice an operator reads before the first console change meets the refusal. */
    static String consoleRefusalNotice(String storeLabel, Path store, DeliveryShape shape) {
        String reason = shape == DeliveryShape.SINGLE_FILE_MOUNT ? "single-file mount" : "read-only delivery";
        return "Console changes to the " + storeLabel + " at [" + store + "] will be refused: the destination is a "
                + reason + " that cannot take a complete replacement.";
    }

    /**
     * Reports, once per boot and by name only, the stored configuration rows a declaration above
     * the store masks on this node. The rows stay as they are: a declaration is local policy while
     * it is present, and withdrawing it reveals the stored value again at the next start. Nothing is
     * logged when no row is masked.
     */
    private void reportMaskedRows() {
        List<String> storedProperties = transactions.inNewTransaction(entityManager -> entityManager
                .createNamedQuery("DBConfiguration.getAllPropertyNames", String.class)
                .getResultList());
        Set<String> masked = maskedStoredProperties(storedProperties);
        if (masked.isEmpty()) {
            return;
        }
        LOG.info(maskedSettingsSummary(masked));
        LOG.debug("Saved settings overridden by deployment configuration, all [{}]: {}", masked.size(), masked);
    }

    /** The stored property names an environment feed above the store masks, sorted. */
    private Set<String> maskedStoredProperties(Collection<String> storedProperties) {
        Set<String> masked = new TreeSet<>();
        for (String property : storedProperties) {
            if (provenance.aboveStoreFeed(property).isPresent()) {
                masked.add(property);
            }
        }
        return masked;
    }

    /**
     * Renders {@code <prefix> [N]: [<up to three sorted names>, +M more]. <action>} within
     * {@link #SUMMARY_CHARACTER_CAP} characters. The prefix, the count, the omitted-name indication
     * and the action always survive: only the sample text is cut, with an ellipsis. Names only, never
     * values.
     */
    static String maskedSettingsSummary(Collection<String> properties) {
        List<String> sorted = new ArrayList<>(new TreeSet<>(properties));
        int count = sorted.size();
        String samples = String.join(", ", sorted.subList(0, Math.min(SUMMARY_SAMPLE_SIZE, count)));
        String omitted = count > SUMMARY_SAMPLE_SIZE ? ", +" + (count - SUMMARY_SAMPLE_SIZE) + " more" : "";
        String head = MASKED_PREFIX + " [" + count + "]: [";
        String tail = omitted + "]. " + MASKED_ACTION;
        int room = SUMMARY_CHARACTER_CAP - head.length() - tail.length();
        if (samples.length() > room) {
            samples = samples.substring(0, Math.max(0, room - 3)) + "...";
        }
        return head + samples + tail;
    }

    /**
     * Renders the census line: {@code operator config: <n> vars [NAMES...] digest <12-hex>}. The
     * digest is the truncated SHA-256 of the name-sorted {@code NAME=value\n} concatenation, and
     * variables in {@link #PER_NODE_VARIABLES} enter neither the names nor the digest. Values feed
     * the digest but are never logged.
     */
    static String operatorConfigLine(Map<String, String> operatorVariables) {
        // names are ASCII by construction, so natural order is byte order
        Map<String, String> included = new TreeMap<>(operatorVariables);
        included.keySet().removeAll(PER_NODE_VARIABLES);
        StringBuilder names = new StringBuilder();
        StringBuilder canonical = new StringBuilder();
        for (Map.Entry<String, String> variable : included.entrySet()) {
            if (names.length() > 0) {
                names.append(' ');
            }
            names.append(variable.getKey());
            canonical.append(variable.getKey()).append('=').append(variable.getValue()).append('\n');
        }
        return "operator config: " + included.size() + " vars [" + names + "] digest "
                + sha256Hex12(canonical.toString());
    }

    private static String sha256Hex12(String canonical) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, 12);
        } catch (NoSuchAlgorithmException unavailable) {
            // SHA-256 is mandated by every JVM. Absence is a broken runtime, not a recoverable state.
            throw new IllegalStateException("SHA-256 is not available", unavailable);
        }
    }

}
