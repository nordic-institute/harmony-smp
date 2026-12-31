package eu.europa.ec.edelivery.smp.cluster;

import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs a unit of work on exactly one node of the cluster: the node that takes the named lock runs
 * it inside the transaction that holds the lock, so every row the work writes commits when the lock
 * releases, and a node that finds the lock held skips the run and says so. The unit runs
 * identically on a single node, where the row is never contended.
 */
@Component
public final class HarmonyExclusiveRun {

    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(HarmonyExclusiveRun.class);

    private final TransactionTemplate template;
    private final EntityManagerFactory entityManagerFactory;

    public HarmonyExclusiveRun(PlatformTransactionManager transactionManager,
                               EntityManagerFactory entityManagerFactory) {
        this.template = new TransactionTemplate(transactionManager);
        this.template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.entityManagerFactory = entityManagerFactory;
    }

    /** Runs the work when this node takes the lock, and returns whether it ran. */
    public boolean run(String lockKey, Runnable work) {
        Boolean ran = template.execute(status -> {
            if (!HarmonyLockRegistry.tryAcquire(transactionalEntityManager(), lockKey)) {
                // a run that took no lock has written nothing, so there is nothing to commit
                status.setRollbackOnly();
                LOG.info("Skipping [{}] on this node: another node holds its lock and is running it", lockKey);
                return false;
            }
            work.run();
            return true;
        });
        return Boolean.TRUE.equals(ran);
    }

    private EntityManager transactionalEntityManager() {
        EntityManager entityManager =
                EntityManagerFactoryUtils.getTransactionalEntityManager(entityManagerFactory);
        if (entityManager == null) {
            throw new IllegalStateException("No entity manager is bound to the transaction of this run.");
        }
        return entityManager;
    }
}
