package eu.europa.ec.edelivery.smp.cluster;

import eu.europa.ec.edelivery.smp.data.dao.AbstractBaseDao;
import eu.europa.ec.edelivery.smp.data.dao.HarmonyTestInstallation;
import eu.europa.ec.edelivery.smp.exceptions.SMPRuntimeException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;
import jakarta.persistence.PersistenceUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HarmonyLockRegistryTest extends AbstractBaseDao {

    @PersistenceUnit
    private EntityManagerFactory entityManagerFactory;

    @Test
    void anUnknownLockIsARefusalRatherThanSomethingToCreate() {
        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> acquireThen("a-lock-no-migration-seeded", EntityTransaction::rollback));

        assertTrue(refusal.getMessage().contains("a-lock-no-migration-seeded"), refusal.getMessage());
    }

    @Test
    @Timeout(60)
    void aLockIsFreeForTheNextCallerAfterACommitAndAfterARollback() {
        acquireThen(HarmonyLockRegistry.INITIAL_ADMIN_ACCOUNT, EntityTransaction::commit);

        // a lock the engine had not released would block both of these
        acquireThen(HarmonyLockRegistry.INITIAL_ADMIN_ACCOUNT, EntityTransaction::rollback);
        acquireThen(HarmonyLockRegistry.INITIAL_ADMIN_ACCOUNT, EntityTransaction::commit);
    }

    @Test
    void tryAcquireRefusesAnUnknownLock() {
        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> tryAcquireThen("another-lock-no-migration-seeded", EntityTransaction::rollback));

        assertTrue(refusal.getMessage().contains("another-lock-no-migration-seeded"), refusal.getMessage());
    }

    @Test
    @Timeout(60)
    void tryAcquireTakesAFreeLockUntilTheTransactionEnds() {
        EntityManager holder = entityManagerFactory.createEntityManager();
        EntityTransaction held = holder.getTransaction();
        try {
            held.begin();
            assertTrue(HarmonyLockRegistry.tryAcquire(holder, HarmonyLockRegistry.CREDENTIAL_EXPIRATION_ALERTS),
                    "an uncontended lock is taken");
            assertFalse(tryAcquireThen(HarmonyLockRegistry.CREDENTIAL_EXPIRATION_ALERTS, EntityTransaction::rollback),
                    "a peer finds the lock held for as long as the holder's transaction lasts");
        } finally {
            if (held.isActive()) {
                held.rollback();
            }
            holder.close();
        }

        assertTrue(tryAcquireThen(HarmonyLockRegistry.CREDENTIAL_EXPIRATION_ALERTS, EntityTransaction::commit),
                "the lock is free again once the holder's transaction ended");
    }

    @Test
    @Timeout(120)
    void tryAcquireReportsAHeldLockWithoutWaiting() {
        // a waiting read against this holder would sit here for the whole widened timeout, which is
        // what tells the two acquires apart: the answer must come back long before it elapses
        HarmonyTestInstallation.setEngineLockTimeout(entityManagerFactory, HarmonyTestInstallation.LOCK_WAIT_MILLISECONDS);
        EntityManager holder = entityManagerFactory.createEntityManager();
        EntityTransaction held = holder.getTransaction();
        try {
            held.begin();
            HarmonyLockRegistry.tryAcquire(holder, HarmonyLockRegistry.SYSTEM_CERTIFICATE_ALERTS);

            long startedAt = System.nanoTime();
            boolean taken = tryAcquireThen(HarmonyLockRegistry.SYSTEM_CERTIFICATE_ALERTS, EntityTransaction::rollback);
            long answeredInMilliseconds = (System.nanoTime() - startedAt) / 1_000_000;

            assertFalse(taken, "the lock is held by the peer");
            assertTrue(answeredInMilliseconds < HarmonyTestInstallation.ENGINE_DEFAULT_LOCK_TIMEOUT_MILLISECONDS,
                    "the answer must not wait for the lock, and it took " + answeredInMilliseconds + " ms");
        } finally {
            if (held.isActive()) {
                held.rollback();
            }
            holder.close();
            HarmonyTestInstallation.setEngineLockTimeout(entityManagerFactory, HarmonyTestInstallation.ENGINE_DEFAULT_LOCK_TIMEOUT_MILLISECONDS);
        }
    }

    private void acquireThen(String lockKey, Consumer<EntityTransaction> ending) {
        EntityManager entityManager = entityManagerFactory.createEntityManager();
        EntityTransaction transaction = entityManager.getTransaction();
        try {
            transaction.begin();
            HarmonyLockRegistry.acquire(entityManager, lockKey);
            ending.accept(transaction);
        } finally {
            if (transaction.isActive()) {
                transaction.rollback();
            }
            entityManager.close();
        }
    }

    private boolean tryAcquireThen(String lockKey, Consumer<EntityTransaction> ending) {
        EntityManager entityManager = entityManagerFactory.createEntityManager();
        EntityTransaction transaction = entityManager.getTransaction();
        try {
            transaction.begin();
            boolean taken = HarmonyLockRegistry.tryAcquire(entityManager, lockKey);
            ending.accept(transaction);
            return taken;
        } finally {
            if (transaction.isActive()) {
                transaction.rollback();
            }
            entityManager.close();
        }
    }

}
