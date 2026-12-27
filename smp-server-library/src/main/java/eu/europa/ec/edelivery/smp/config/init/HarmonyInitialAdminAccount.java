package eu.europa.ec.edelivery.smp.config.init;

import eu.europa.ec.edelivery.smp.cluster.HarmonyLockRegistry;
import eu.europa.ec.edelivery.smp.config.HarmonyConfigurationResolver;
import eu.europa.ec.edelivery.smp.config.env.HarmonyEnvironmentSecret;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.data.dao.QueryNames;
import eu.europa.ec.edelivery.smp.data.enums.AlertScope;
import eu.europa.ec.edelivery.smp.data.enums.ApplicationRoleType;
import eu.europa.ec.edelivery.smp.data.enums.CredentialTargetType;
import eu.europa.ec.edelivery.smp.data.enums.CredentialType;
import eu.europa.ec.edelivery.smp.data.enums.ExpiringEntity;
import eu.europa.ec.edelivery.smp.data.model.DBPeriodicalAlert;
import eu.europa.ec.edelivery.smp.data.model.user.DBCredential;
import eu.europa.ec.edelivery.smp.data.model.user.DBUser;
import eu.europa.ec.edelivery.smp.exceptions.SMPRuntimeException;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import eu.europa.ec.edelivery.smp.security.material.HarmonyPasswordGenerator;
import eu.europa.ec.edelivery.smp.security.HarmonyPasswordPolicy;
import eu.europa.ec.edelivery.smp.utils.BCryptPasswordHash;
import jakarta.persistence.EntityManager;
import org.apache.commons.lang3.StringUtils;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.UnaryOperator;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.PASSWORD_POLICY_VALID_DAYS;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.PASSWORD_POLICY_REGULAR_EXPRESSION;
import static eu.europa.ec.edelivery.smp.exceptions.ErrorMessageArgument.ERROR;
import static eu.europa.ec.edelivery.smp.exceptions.ErrorMessageType.CONFIGURATION;

/**
 * The administrator account an installation needs to be able to log in for the first time, created
 * at the first start that finds none.
 *
 * <p>Creating it belongs to the application that owns accounts, credential policy and the audit
 * trail, rather than to whatever installed it. The installer only collects the operator's answer
 * and transports it: an environment variable where the platform has one, a one-shot file where it
 * does not.
 *
 * <p>The password comes from the first channel that carries one: the operator's own variable, then
 * the file an installer left, then a generated password. A generated password is delivered to a
 * file only its owner can read, before the account exists, and never reaches a log line. Supplied
 * and generated passwords must satisfy the effective policy before persistence.
 *
 * <p>The account is settled only when no active administrator exists, and what happens then depends
 * on the name this installation gives its first administrator:
 *
 * <ul>
 * <li>a row is created only when that name is free,</li>
 * <li>a row that already carries it and is this installation's own administrative identity is
 * recovered in place, keeping its primary key and its memberships,</li>
 * <li>with no password supplied, a new one is generated and delivered to the credentials file,</li>
 * <li>with a password supplied through the environment variable, its {@code _FILE} companion or the
 * installer preset, that exact value is used and no delivery file is written,</li>
 * <li>a name held by an identity this installation cannot use as its administrator, or a name that
 * resolves to an incoherent state, is logged and changes nothing.</li>
 * </ul>
 *
 * <p>Every node of a cluster runs this at every start, so the decision is taken under the
 * {@link HarmonyLockRegistry} lock, in a transaction of its own through the boot pass's
 * transactions: whichever node arrives second finds the account the first one committed and does
 * nothing. The file an installer left is opened under that lock, by the node that has an account to
 * settle, and removed once the step has decided, so a start that decided nothing leaves it for the
 * one that does. The transaction is this step's alone, so an infrastructure failure rolls back the
 * account and lets the boot continue. An incompatible password policy refuses the boot, because
 * retrying cannot satisfy the operator's configuration.
 */
public final class HarmonyInitialAdminAccount {

    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(HarmonyInitialAdminAccount.class);

    static final String USERNAME_VARIABLE = "HARMONY_AUTH_CONSOLE_ADMIN_USERNAME";

    static final String PASSWORD_VARIABLE = "HARMONY_AUTH_CONSOLE_ADMIN_PASSWORD";

    static final String CREATE_VARIABLE = "HARMONY_AUTH_CONSOLE_ADMIN_CREATE_ENABLED";

    static final String PRESET_FILE_NAME = "admin-password.preset";

    static final String CREDENTIALS_FILE_NAME = "initial-admin-credentials";

    static final String CREDENTIALS_TITLE = "Harmony SMP initial admin credentials";

    /** Used where no operator chose a name, which is outside a Harmony platform. */
    private static final String DEFAULT_USERNAME = "admin";

    private final HarmonyBootTransactions transactions;
    private final File securityFolder;
    private final HarmonyProvenance provenance;
    private final UnaryOperator<String> environmentReader;

    HarmonyInitialAdminAccount(HarmonyBootTransactions transactions, File securityFolder,
                               HarmonyProvenance provenance) {
        this(transactions, securityFolder, provenance, System::getenv);
    }

    /**
     * The environment seam: the operator answers and the delivery target come from the platform.
     */
    HarmonyInitialAdminAccount(HarmonyBootTransactions transactions, File securityFolder,
                               HarmonyProvenance provenance,
                               UnaryOperator<String> environmentReader) {
        this.transactions = transactions;
        this.securityFolder = securityFolder;
        this.provenance = provenance;
        this.environmentReader = environmentReader;
    }

    /**
     * Makes the account exist, or leaves the one that already does, and removes the password an
     * installer left once that is decided. Infrastructure failures are reported and retried on a
     * later start, which still finds that password. A password policy refusal ends this start.
     *
     * @param databaseRows the store rows this boot read, which carry the credential policy in force
     */
    public void provision(Properties databaseRows) {
        try {
            provisionUnderLock(databaseRows);
        } catch (PolicyRefusal refusal) {
            throw refusal;
        } catch (RuntimeException failure) {
            LOG.error("Could not settle the initial administrator account. The console has no account to log in"
                    + " with until a later start settles it", failure);
            return;
        }
        removePreset();
    }

    private void provisionUnderLock(Properties databaseRows) {
        if (!creationEnabled()) {
            LOG.debug("Creating the initial administrator is disabled by [{}]", CREATE_VARIABLE);
            return;
        }

        transactions.runInNewTransaction(entityManager -> {
            // the lock is the first statement of this transaction, so a node that arrives while a
            // peer is creating the account waits here and then reads what that peer committed
            HarmonyLockRegistry.acquire(entityManager, HarmonyLockRegistry.INITIAL_ADMIN_ACCOUNT);
            if (hasAdministratorThatCanLogIn(entityManager)) {
                LOG.debug("An administrator can log in, so no initial account is created");
            } else {
                settle(entityManager, databaseRows);
            }
        });
    }

    /**
     * Creates the account, recovers the identity that already holds the name, or refuses to touch
     * it.
     */
    private void settle(EntityManager entityManager, Properties databaseRows) {
        String userName = userName();
        List<DBUser> usersWithName = usersNamed(entityManager, userName);
        if (usersWithName.size() > 1) {
            refuseIncoherentState(userName, usersWithName.size() + " identities carry it");
            return;
        }
        if (usersWithName.isEmpty()) {
            create(entityManager, databaseRows, userName);
            return;
        }
        recover(entityManager, databaseRows, userName, usersWithName.get(0));
    }

    private void create(EntityManager entityManager, Properties databaseRows, String userName) {
        String password = password(userName, databaseRows);

        DBUser administrator = new DBUser();
        administrator.setUsername(userName);
        administrator.setApplicationRole(ApplicationRoleType.SYSTEM_ADMIN);
        administrator.setActive(true);
        entityManager.persist(administrator);

        DBCredential credential = consoleCredentialFor(administrator, userName);
        settlePassword(credential, password, databaseRows);
        entityManager.persist(credential);

        LOG.info("Created the initial administrator [{}]", userName);
    }

    /**
     * Brings the identity that already holds the name back instead of persisting an account beside
     * it, which the uniqueness of USERNAME would refuse anyway. Whether that identity is this
     * installation's administrator, and whether its credential state is coherent, are decided
     * before a password is generated, so a refusal never overwrites the delivery an operator may
     * still be using.
     */
    private void recover(EntityManager entityManager, Properties databaseRows, String userName,
                         DBUser administrator) {
        if (administrator.getApplicationRole() != ApplicationRoleType.SYSTEM_ADMIN) {
            refuseIneligibleIdentity(userName);
            return;
        }
        List<DBCredential> credentials = consoleCredentialsOf(entityManager, administrator);
        if (credentials.size() > 1) {
            refuseIncoherentState(userName, credentials.size() + " console credentials belong to it");
            return;
        }
        boolean credentialIsNew = credentials.isEmpty();
        if (credentialIsNew && consoleCredentialNameIsTaken(entityManager, userName)) {
            refuseIncoherentState(userName, "another identity holds the console credential of that name");
            return;
        }

        String password = password(userName, databaseRows);
        administrator.setActive(true);

        DBCredential credential = credentialIsNew
                ? consoleCredentialFor(administrator, userName)
                : credentials.get(0);
        settlePassword(credential, password, databaseRows);
        credential.setActive(true);
        credential.setSequentialLoginFailureCount(0);
        credential.setLastFailedLoginAttempt(null);
        credential.setResetToken(null);
        credential.setResetExpireOn(null);
        credential.setExpireAlertOn(null);
        if (credentialIsNew) {
            entityManager.persist(credential);
        }
        // The alert bookkeeping identifies the credential by its own id, which a credential that
        // was never flushed does not have yet.
        entityManager.flush();
        restartExpiryAlertCycle(entityManager, credential);

        LOG.info("Recovered the existing administrator [{}]", userName);
    }

    /**
     * The console credential of an account, one per user, which is what the console itself
     * enforces.
     */
    private static DBCredential consoleCredentialFor(DBUser administrator, String credentialName) {
        DBCredential credential = new DBCredential();
        credential.setUser(administrator);
        credential.setName(credentialName);
        credential.setCredentialType(CredentialType.USERNAME_PASSWORD);
        credential.setCredentialTarget(CredentialTargetType.UI);
        return credential;
    }

    /**
     * The password and the lifetime a settled credential carries, at creation and at recovery
     * alike.
     */
    private void settlePassword(DBCredential credential, String password, Properties databaseRows) {
        OffsetDateTime now = OffsetDateTime.now();
        credential.setValue(BCryptPasswordHash.hashPassword(password));
        credential.setChangedOn(now);
        credential.setActiveFrom(now);
        long validDays = passwordValidDays(databaseRows);
        credential.setExpireOn(validDays == 0 ? null : now.plusDays(validDays));
        credential.setChangeRequired(false);
    }

    /**
     * Clears the marker the expiry alerting leaves behind, so its cycle starts over for the
     * lifetime the credential has just been given instead of staying suppressed by an alert sent
     * for the one it replaced. The console route does this through its own repository, which a boot
     * that builds this step by hand has no service graph to reach.
     */
    private void restartExpiryAlertCycle(EntityManager entityManager, DBCredential credential) {
        ExpiringEntity entityType = ExpiringEntity.getExpiringEntity(credential.getCredentialType());
        String entityIdentifier = Long.toString(credential.getId());
        DBPeriodicalAlert alert = entityManager
                .createNamedQuery(QueryNames.QUERY_PERIODICAL_ALERTS_BY_ENTITY_IDENTIFIER_AND_ALERT_TYPE,
                        DBPeriodicalAlert.class)
                .setParameter(QueryNames.PARAM_ENTITY_TYPE, entityType)
                .setParameter(QueryNames.PARAM_IDENTIFIER, entityIdentifier)
                .setParameter(QueryNames.PARAM_ALERT_SCOPE, AlertScope.USER_CREDENTIAL)
                .getSingleResultOrNull();
        if (alert == null) {
            entityManager.persist(new DBPeriodicalAlert(entityType, entityIdentifier, AlertScope.USER_CREDENTIAL));
            return;
        }
        alert.setLastAlertOn(null);
    }

    /**
     * Every identity the selected name resolves to, with the case insensitivity the console
     * applies.
     */
    private List<DBUser> usersNamed(EntityManager entityManager, String userName) {
        return entityManager
                .createNamedQuery(QueryNames.QUERY_USER_BY_CI_USERNAME, DBUser.class)
                .setParameter(QueryNames.PARAM_USER_USERNAME, userName)
                .getResultList();
    }

    private List<DBCredential> consoleCredentialsOf(EntityManager entityManager, DBUser administrator) {
        return entityManager
                .createNamedQuery(QueryNames.QUERY_CREDENTIALS_BY_USERID_CREDENTIAL_TYPE_TARGET, DBCredential.class)
                .setParameter(QueryNames.PARAM_USER_ID, administrator.getId())
                .setParameter(QueryNames.PARAM_CREDENTIAL_TYPE, CredentialType.USERNAME_PASSWORD)
                .setParameter(QueryNames.PARAM_CREDENTIAL_TARGET, CredentialTargetType.UI)
                .getResultList();
    }

    private boolean consoleCredentialNameIsTaken(EntityManager entityManager, String credentialName) {
        return !entityManager
                .createNamedQuery(QueryNames.QUERY_CREDENTIAL_BY_CREDENTIAL_NAME_TYPE_TARGET, DBCredential.class)
                .setParameter(QueryNames.PARAM_CREDENTIAL_NAME, credentialName)
                .setParameter(QueryNames.PARAM_CREDENTIAL_TYPE, CredentialType.USERNAME_PASSWORD)
                .setParameter(QueryNames.PARAM_CREDENTIAL_TARGET, CredentialTargetType.UI)
                .getResultList().isEmpty();
    }

    private void refuseIneligibleIdentity(String userName) {
        LOG.error("Cannot settle the initial administrator: the name [{}] is held by an identity this"
                + " installation cannot use as its administrator. Nothing was changed and no credentials"
                + " were delivered. Set " + USERNAME_VARIABLE + " to a free name, or correct the"
                + " role and scope of that identity deliberately, and restart.", userName);
    }

    private void refuseIncoherentState(String userName, String state) {
        LOG.error("Cannot settle the initial administrator: the name [{}] resolves to an incoherent state"
                + " [{}]. Nothing was changed and no credentials were delivered. Resolve that state and"
                + " restart.", userName, state);
    }

    /**
     * The first channel that carries one: the operator's variable, the installer preset,
     * generation. The preset is opened here and nowhere earlier, so it is read by the node that
     * holds the lock and has an account to settle, and by no start that does not need it.
     */
    private String password(String userName, Properties databaseRows) {
        HarmonyPasswordPolicy policy = HarmonyPasswordPolicy.of(HarmonyConfigurationResolver.effectiveRawValue(
                PASSWORD_POLICY_REGULAR_EXPRESSION, databaseRows, provenance,
                PASSWORD_POLICY_REGULAR_EXPRESSION.getDefValue()));
        String variablePassword = new HarmonyEnvironmentSecret(environmentReader).read(PASSWORD_VARIABLE);
        if (StringUtils.isNotEmpty(variablePassword)) {
            requirePassword(policy, variablePassword, "");
            return variablePassword;
        }
        String presetPassword = presetPassword();
        if (StringUtils.isNotEmpty(presetPassword)) {
            requirePassword(policy, presetPassword, ". The password is the one given at installation, kept at ["
                    + presetFile() + "]. Remove that file to have a password generated, and start again");
            return presetPassword;
        }
        return generatedAndDeliveredPassword(userName, policy);
    }

    /**
     * Refuses a password the effective policy does not accept.
     *
     * @param refusalDetail what the refusal adds about where the password came from, empty when the
     *                      violation says it all
     */
    private static void requirePassword(HarmonyPasswordPolicy policy, String password, String refusalDetail) {
        policy.violation(password).ifPresent(violation -> {
            throw new PolicyRefusal("Cannot settle the initial administrator under "
                    + PASSWORD_POLICY_REGULAR_EXPRESSION.getProperty() + ": " + violation + refusalDetail);
        });
    }

    static final class PolicyRefusal extends IllegalStateException {
        private PolicyRefusal(String message) {
            super(message);
        }
    }

    /**
     * Whether an administrator that can actually log in exists. A deactivated one does not count,
     * so an installation left without a usable administrator converges at the next start.
     */
    private boolean hasAdministratorThatCanLogIn(EntityManager entityManager) {
        return entityManager
                .createNamedQuery(QueryNames.QUERY_USER_BY_APPLICATION_ROLES, DBUser.class)
                .setParameter(QueryNames.PARAM_USER_APPLICATION_ROLES, List.of(ApplicationRoleType.SYSTEM_ADMIN))
                .getResultList().stream()
                .anyMatch(DBUser::isActive);
    }

    /**
     * Absent means created, which is what an installation that was never told otherwise expects.
     */
    private boolean creationEnabled() {
        String configured = environmentReader.apply(CREATE_VARIABLE);
        return StringUtils.isBlank(configured) || Boolean.parseBoolean(configured.trim());
    }

    private String userName() {
        String chosen = environmentReader.apply(USERNAME_VARIABLE);
        return StringUtils.isBlank(chosen) ? DEFAULT_USERNAME : chosen;
    }

    /**
     * How long the credential lasts, read through the same ladder the running application reads.
     */
    private long passwordValidDays(Properties databaseRows) {
        String validDays = HarmonyConfigurationResolver.effectiveRawValue(PASSWORD_POLICY_VALID_DAYS, databaseRows, provenance,
                PASSWORD_POLICY_VALID_DAYS.getDefValue());
        return Long.parseLong(StringUtils.trim(validDays));
    }

    /**
     * The password an installer collected for this installation, if it left one. It answers one
     * installation and must never become a standing channel that outlives the answer, so the start
     * that decides the account removes it whether or not it used it. The one exception is a start
     * that decided nothing, because its transaction failed or the policy refused the password: it
     * leaves the answer where it was for the start that does decide.
     */
    private String presetPassword() {
        Path preset = presetFile();
        if (!Files.isRegularFile(preset)) {
            return null;
        }
        try {
            // Shell writers terminate their lines, so the medium adds what the password does not
            // own. Everything else survives byte for byte, trailing spaces included.
            String password = HarmonyEnvironmentSecret.stripTrailingLineTerminators(
                    Files.readString(preset, StandardCharsets.UTF_8));
            return StringUtils.isEmpty(password) ? null : password;
        } catch (IOException presetFailure) {
            throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                    "Could not read the administrator password left at [" + preset + "]: " + presetFailure);
        }
    }

    /**
     * Removes the preset once the step has decided. Where a transaction ran, it runs after that
     * transaction committed and never inside it, so a commit that fails leaves the answer for the
     * start that settles the account. A peer that decided removes it too, and whichever comes
     * second finds nothing to remove. A removal that fails is reported and undoes nothing: what the
     * step decided stands. The cause is logged with its type, because the message of a file system
     * exception is often the path alone.
     */
    private void removePreset() {
        Path preset = presetFile();
        try {
            Files.deleteIfExists(preset);
        } catch (IOException presetFailure) {
            LOG.error("Could not remove the administrator password left at [{}]. It stays there in clear"
                    + " until it is removed by hand: [{}]", preset, presetFailure.toString());
        }
    }

    /** Where an installer leaves its answer, in the credential class of the security directory. */
    private Path presetFile() {
        return securityFolder.toPath().resolve(HarmonyInitialCredentialsFile.CREDENTIALS_DIRECTORY_NAME)
                .resolve(PRESET_FILE_NAME);
    }

    /**
     * Generates the password and delivers it where the operator retrieves it once, before the
     * account exists. A start that dies in between leaves a file no account matches, and the next
     * start regenerates and overwrites it. The opposite order can leave an account whose password
     * was never written anywhere.
     */
    private String generatedAndDeliveredPassword(String userName, HarmonyPasswordPolicy policy) {
        String password = HarmonyPasswordGenerator.generate();
        requirePassword(policy, password, ". The generated password has 24 characters from the generator's alphabet");
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("Username", userName);
        entries.put("Password", password);
        HarmonyInitialCredentialsFile.write(credentialsFile(), CREDENTIALS_TITLE, entries);
        return password;
    }

    /**
     * The delivery target, beside the preset it answers. The credential class of the security
     * directory is where the deployment keeps this material, and on a cluster that directory is
     * shared, so the file is readable from every node instead of only from the one that generated
     * it.
     */
    private Path credentialsFile() {
        return securityFolder.toPath().resolve(HarmonyInitialCredentialsFile.CREDENTIALS_DIRECTORY_NAME)
                .resolve(CREDENTIALS_FILE_NAME);
    }
}
