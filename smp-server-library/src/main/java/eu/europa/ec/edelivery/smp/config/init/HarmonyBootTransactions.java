package eu.europa.ec.edelivery.smp.config.init;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The transaction boundary of every unit of the boot pass, and of the extension registration that
 * follows it. Each unit runs in a transaction of its own, opened when its observation must be
 * fresh, and the callback is handed that transaction's own entity manager, so the statement the
 * unit issues first sees the latest committed state instead of a view taken before the pass
 * waited for anything.
 *
 * <p>The application's transaction manager is the single transaction authority: units are
 * demarcated through it rather than through hand-written begin and commit blocks over a second
 * manager of their own. The propagation is {@code REQUIRES_NEW}, so a unit commits
 * independently of the reader's transaction that triggered the pass, and what it wrote is
 * visible to every peer the moment it returns.
 */
final class HarmonyBootTransactions {

    private final TransactionTemplate template;
    private final EntityManagerFactory entityManagerFactory;

    HarmonyBootTransactions(PlatformTransactionManager transactionManager,
                            EntityManagerFactory entityManagerFactory) {
        this.template = new TransactionTemplate(transactionManager);
        this.template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.entityManagerFactory = entityManagerFactory;
    }

    /** Runs one unit that observes something, and returns what it read. */
    <T> T inNewTransaction(Function<EntityManager, T> unit) {
        return template.execute(status -> unit.apply(transactionalEntityManager()));
    }

    /** Runs one unit that writes or logs and returns nothing. */
    void runInNewTransaction(Consumer<EntityManager> unit) {
        inNewTransaction(entityManager -> {
            unit.accept(entityManager);
            return null;
        });
    }

    private EntityManager transactionalEntityManager() {
        EntityManager entityManager =
                EntityManagerFactoryUtils.getTransactionalEntityManager(entityManagerFactory);
        if (entityManager == null) {
            throw new IllegalStateException("No entity manager is bound to the transaction of this boot unit."
                    + " A unit runs inside the transaction this class opens for it, and a unit that reaches"
                    + " here without one would silently read outside it");
        }
        return entityManager;
    }
}
