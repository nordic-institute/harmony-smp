package eu.europa.ec.edelivery.smp.cluster;

import eu.europa.ec.edelivery.smp.exceptions.SMPRuntimeException;
import jakarta.persistence.EntityManager;

import static eu.europa.ec.edelivery.smp.exceptions.ErrorMessageArgument.ERROR;
import static eu.europa.ec.edelivery.smp.exceptions.ErrorMessageType.CONFIGURATION;

/**
 * The cross-node lock the application takes when exactly one node of a cluster may do a piece of
 * work: one table, one row per named lock, and the database as the arbiter.
 *
 * <p>Taking a lock is a locking read of its row, issued as the first statement of the caller's
 * transaction, so what the caller reads afterwards is what the previous holder committed. The
 * engine releases the lock at commit and at rollback, which is the whole point of using it: a node
 * that dies mid-work strands nothing, so there is no lease to refresh, no staleness to judge and no
 * holder to identify.
 *
 * <p>There are two ways to take a lock, and they differ only in what a node does when a peer
 * already holds it. The boot's first-administrator step and its extension registration wait on the
 * holder, because the work is done once and every node needs the answer before it can serve. A
 * scheduled pass does not wait: it skips the row a peer holds, and with it the run it would have
 * duplicated, because that peer is running exactly that pass and the next run comes around on its
 * own.
 *
 * <p>Growing this is adding a row, never a table and never another mechanism. A new caller declares
 * its key beside the ones below, seeds it in the same migration that seeds these, and takes it the
 * same way. The rows carry no state: their existence is the lock, and the work they protect decides
 * for itself whether it still has anything to do once it holds one.
 *
 * <p>The rows are seeded by the schema migration, so a lock that is missing at runtime means the
 * database was not migrated to this version, which is a refusal rather than something to create on
 * the fly: a node that seeded its own row would be the second node to hold the same lock.
 */
public final class HarmonyLockRegistry {

    /** Held while a node decides whether an installation still needs its first administrator. */
    public static final String INITIAL_ADMIN_ACCOUNT = "initial-admin-account";

    /**
     * Held while a node runs the credential-expiration alert pass, so one node of a cluster alerts.
     */
    public static final String CREDENTIAL_EXPIRATION_ALERTS = "credential-expiration-alerts";

    /**
     * Held while a node runs the system-certificate alert pass, so one node of a cluster alerts.
     */
    public static final String SYSTEM_CERTIFICATE_ALERTS = "system-certificate-alerts";

    /**
     * Held while a node registers the shipped extensions and their resource definitions, so the
     * boot writes those rows from one node at a time.
     */
    public static final String EXTENSION_REGISTRATION = "extension-registration";

    private static final String LOCK_ROW =
            "SELECT LOCK_KEY FROM HARMONY_SMP_LOCK WHERE LOCK_KEY = :lockKey";
    private static final String LOCK_ROW_WAITING_FOR_HOLDER = LOCK_ROW + " FOR UPDATE";
    private static final String LOCK_ROW_UNLESS_HELD = LOCK_ROW + " FOR UPDATE SKIP LOCKED";

    private HarmonyLockRegistry() {
    }

    /**
     * Takes the named lock for the rest of the caller's transaction. Must be the transaction's
     * first statement.
     */
    public static void acquire(EntityManager entityManager, String lockKey) {
        if (!returnsLockRow(entityManager, LOCK_ROW_WAITING_FOR_HOLDER, lockKey)) {
            throw missingLockRefusal(lockKey);
        }
    }

    /**
     * Takes the named lock for the rest of the caller's transaction when no other node holds it,
     * and reports without waiting when one does. Must be the transaction's first statement, like
     * {@link #acquire}. A missing row is the migration refusal, never a reason to skip.
     *
     * <p>The engine skips a row a peer holds rather than refusing the statement, so a held lock
     * arrives as an empty result and not as an error. That is what keeps a skip silent: no layer
     * between the engine and this method has an error to report, and the caller's transaction is
     * left usable. An empty result means held or absent, and the plain read that follows on that
     * path is what tells the two apart.
     */
    public static boolean tryAcquire(EntityManager entityManager, String lockKey) {
        if (returnsLockRow(entityManager, LOCK_ROW_UNLESS_HELD, lockKey)) {
            return true;
        }
        if (!returnsLockRow(entityManager, LOCK_ROW, lockKey)) {
            throw missingLockRefusal(lockKey);
        }
        return false;
    }

    private static boolean returnsLockRow(EntityManager entityManager, String statement, String lockKey) {
        return !entityManager.createNativeQuery(statement)
                .setParameter("lockKey", lockKey)
                .getResultList()
                .isEmpty();
    }

    private static SMPRuntimeException missingLockRefusal(String lockKey) {
        return new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                "The lock [" + lockKey + "] is missing from this database, which means it was not migrated"
                        + " to the schema this version needs");
    }
}
