package eu.europa.ec.edelivery.smp.config.init;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import eu.europa.ec.edelivery.smp.cluster.HarmonyLockRegistry;
import eu.europa.ec.edelivery.smp.config.SMPEnvironmentProperties;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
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
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.security.crypto.bcrypt.BCrypt;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static eu.europa.ec.edelivery.smp.testutil.HarmonyLogAssertions.assertLogged;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HarmonyInitialAdminAccountTest {

    private static final String OPERATOR_PASSWORD = "operator-chosen-password";
    private static final String PRESET_PASSWORD = "installer-collected-password";
    private static final String CHOSEN_NAME = "harmony";
    private static final long RETIRED_ID = 880533844885430976L;
    private static final long CREDENTIAL_ID = 880533844885430977L;

    @TempDir
    Path installation;

    private final EntityManagerFactory entityManagerFactory = mock(EntityManagerFactory.class);
    private final EntityManager entityManager = mock(EntityManager.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final SMPEnvironmentProperties environmentProperties = mock(SMPEnvironmentProperties.class);
    private final Map<String, String> environment = new HashMap<>();

    private ListAppender<ILoggingEvent> emittedLog;

    @BeforeEach
    void stageAnInstallationWithoutAnAdministrator() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        // the manager the transaction of a unit hands its callback, which is what the helper
        // resolves
        TransactionSynchronizationManager.bindResource(entityManagerFactory, new EntityManagerHolder(entityManager));
        stageLock(HarmonyLockRegistry.INITIAL_ADMIN_ACCOUNT);
        stageAdministrators();
        stageIdentitiesNamed();
        stagePeriodicalAlert(null);

        emittedLog = new ListAppender<>();
        emittedLog.start();
        componentLogger().addAppender(emittedLog);
    }

    @AfterEach
    void releaseTheComponentLog() {
        TransactionSynchronizationManager.unbindResource(entityManagerFactory);
        componentLogger().detachAppender(emittedLog);
    }

    @Test
    void theOperatorVariableWinsOverThePresetFile() {
        environment.put(HarmonyInitialAdminAccount.PASSWORD_VARIABLE, OPERATOR_PASSWORD);
        writePreset(PRESET_PASSWORD);

        account().provision(noStoredRows());

        assertTrue(BCrypt.checkpw(OPERATOR_PASSWORD, createdCredential().getValue()));
        assertFalse(Files.exists(presetFile()), "the preset answers one installation and must not survive it");
    }

    @Test
    void thePresetFileIsUsedWhenNoVariableCarriesThePassword() {
        writePreset(PRESET_PASSWORD);

        account().provision(noStoredRows());

        assertTrue(BCrypt.checkpw(PRESET_PASSWORD, createdCredential().getValue()));
        assertFalse(Files.exists(presetFile()), "a consumed preset is removed");
    }

    @Test
    void aPresetWrittenByAShellKeepsEverythingButItsLineTerminator() {
        writePreset("password ending in a space \r\n");

        account().provision(noStoredRows());

        assertTrue(BCrypt.checkpw("password ending in a space ", createdCredential().getValue()));
    }

    @Test
    void thePresetIsRemovedEvenWhenNoAccountIsCreated() {
        stageAdministrators(activeAdministrator());
        writePreset(PRESET_PASSWORD);

        account().provision(noStoredRows());

        assertFalse(Files.exists(presetFile()), "the answer is consumed by the start that finds it, used or not");
        verify(entityManager, never()).persist(any());
    }

    @Test
    void anExistingAdministratorNeedsNoInitialAccount() {
        stageAdministrators(activeAdministrator());

        account().provision(noStoredRows());

        verify(entityManager, never()).persist(any());
        verify(transactionManager).commit(any());
    }

    @Test
    void anAdministratorThatCannotLogInDoesNotCount() {
        stageAdministrators(deactivatedAdministrator());

        account().provision(noStoredRows());

        assertEquals(CHOSEN_NAME, createdAdministrator().getUsername());
    }

    @Test
    void theCreatedAccountAdministersTheApplicationAndIsActive() {
        account().provision(noStoredRows());

        DBUser administrator = createdAdministrator();
        assertEquals(CHOSEN_NAME, administrator.getUsername());
        assertEquals(ApplicationRoleType.SYSTEM_ADMIN, administrator.getApplicationRole());
        assertTrue(administrator.isActive());

        DBCredential credential = createdCredential();
        assertEquals(CHOSEN_NAME, credential.getName());
        assertEquals(CredentialType.USERNAME_PASSWORD, credential.getCredentialType());
        assertEquals(CredentialTargetType.UI, credential.getCredentialTarget());
        assertEquals(administrator, credential.getUser());
        assertNotNull(credential.getActiveFrom());
        assertNotNull(credential.getChangedOn());
    }

    @Test
    void aSuppliedPasswordOutsideTheDefaultPolicyRefusesAndRollsBack() {
        environment.put(HarmonyInitialAdminAccount.PASSWORD_VARIABLE, "short1");
        HarmonyInitialAdminAccount.PolicyRefusal refusal = assertThrows(HarmonyInitialAdminAccount.PolicyRefusal.class,
                () -> account().provision(noStoredRows()));
        assertTrue(refusal.getMessage().contains("smp.passwordPolicy.validationRegex"));
        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
        verify(entityManager, never()).persist(any());
    }

    @Test
    void anUnsatisfiableGeneratedPasswordPolicyRefusesBeforeDeliveryOrPersistence() {
        Properties rows = new Properties();
        rows.setProperty(SMPPropertyEnum.PASSWORD_POLICY_REGULAR_EXPRESSION.getProperty(), "^[a-z]{100}$");
        HarmonyInitialAdminAccount.PolicyRefusal refusal = assertThrows(HarmonyInitialAdminAccount.PolicyRefusal.class,
                () -> account().provision(rows));
        assertTrue(refusal.getMessage().contains("smp.passwordPolicy.validationRegex"));
        assertTrue(refusal.getMessage().contains("24 characters"));
        assertFalse(Files.exists(credentialsFile()));
        verify(transactionManager).rollback(any());
        verify(entityManager, never()).persist(any());
    }

    @Test
    void theRawPolicyFeedAdmitsTheFixturePassword() {
        environment.put("SMP_PASSWORDPOLICY_VALIDATIONREGEX", "^.{6,64}$");
        environment.put(HarmonyInitialAdminAccount.PASSWORD_VARIABLE, "short1");
        account().provision(noStoredRows());
        assertTrue(BCrypt.checkpw("short1", createdCredential().getValue()));
        verify(transactionManager).commit(any());
    }

    @Test
    void zeroValidityDaysSetNoExpiry() {
        Properties rows = new Properties();
        rows.setProperty(SMPPropertyEnum.PASSWORD_POLICY_VALID_DAYS.getProperty(), "0");
        account().provision(rows);
        assertNull(createdCredential().getExpireOn());
    }

    @Test
    void theCredentialExpiresAfterTheConfiguredNumberOfDays() {
        Properties storedRows = new Properties();
        storedRows.setProperty(SMPPropertyEnum.PASSWORD_POLICY_VALID_DAYS.getProperty(), "30");

        account().provision(storedRows);

        OffsetDateTime expiry = createdCredential().getExpireOn();
        assertTrue(expiry.isAfter(OffsetDateTime.now().plusDays(29)) && expiry.isBefore(OffsetDateTime.now().plusDays(31)),
                "the credential must expire after the configured number of days, expires at " + expiry);
    }

    @Test
    void theDisabledGateCreatesNothingAndTakesNoLock() {
        environment.put("HARMONY_AUTH_CONSOLE_ADMIN_CREATE_ENABLED", "false");

        account().provision(noStoredRows());

        verify(transactionManager, never()).getTransaction(any());
    }

    @Test
    void theDisabledGateStillConsumesThePreset() {
        environment.put("HARMONY_AUTH_CONSOLE_ADMIN_CREATE_ENABLED", "false");
        writePreset(PRESET_PASSWORD);

        account().provision(noStoredRows());

        assertFalse(Files.exists(presetFile()), "the answer is consumed by the start that finds it, used or not");
        verify(transactionManager, never()).getTransaction(any());
    }

    @Test
    void theLockIsTakenBeforeTheAccountsAreRead() {
        account().provision(noStoredRows());

        InOrder arbitration = inOrder(entityManager);
        arbitration.verify(entityManager).createNativeQuery(anyString());
        arbitration.verify(entityManager).createNamedQuery(QueryNames.QUERY_USER_BY_APPLICATION_ROLES, DBUser.class);
    }

    @Test
    void aGeneratedPasswordIsDeliveredBeforeTheAccountIsPersisted() throws IOException {
        when(entityManager.createNamedQuery(QueryNames.QUERY_USER_BY_APPLICATION_ROLES, DBUser.class))
                .thenAnswer(invocation -> {
                    assertFalse(Files.exists(credentialsFile()), "the delivery belongs after the decision");
                    return administratorQuery();
                });
        expectCredentialsFileBeforePersist();

        account().provision(noStoredRows());

        String delivered = Files.readString(credentialsFile(), StandardCharsets.UTF_8);
        assertTrue(delivered.startsWith(HarmonyInitialAdminAccount.CREDENTIALS_TITLE), delivered);
        assertTrue(delivered.contains("Username: " + CHOSEN_NAME), delivered);
        String deliveredPassword = delivered.replaceAll("(?s).*Password: ", "").strip();
        assertTrue(BCrypt.checkpw(deliveredPassword, createdCredential().getValue()),
                "the delivered password must be the one the account holds");
    }

    @Test
    void theGeneratedPasswordNeverReachesTheLog() throws IOException {
        account().provision(noStoredRows());

        String delivered = Files.readString(credentialsFile(), StandardCharsets.UTF_8);
        String password = delivered.replaceAll("(?s).*Password: ", "").strip();
        boolean disclosed = emittedLog.list.stream()
                .anyMatch(event -> event.getFormattedMessage().contains(password));
        assertFalse(disclosed, "the generated password must exist only in the account and its delivery file");
    }

    @Test
    void aFailureRollsBackTheAccountAndLetsTheBootContinue() {
        when(entityManager.createNativeQuery(anyString())).thenThrow(new IllegalStateException("the database is gone"));

        account().provision(noStoredRows());

        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
        assertLogged(emittedLog, Level.ERROR, "Could not settle the initial administrator account");
    }

    @Test
    void aStartWhoseCommitFailedLeavesThePresetForTheStartThatSettlesTheAccount() {
        writePreset(PRESET_PASSWORD);
        doThrow(new TransactionSystemException("the database is gone")).doNothing()
                .when(transactionManager).commit(any());

        account().provision(noStoredRows());

        assertLogged(emittedLog, Level.ERROR, "Could not settle the initial administrator account");
        assertTrue(Files.exists(presetFile()), "a start that settled nothing leaves the preset for the one that does");

        account().provision(noStoredRows());

        List<DBCredential> credentials = persistedEntities(DBCredential.class);
        assertTrue(BCrypt.checkpw(PRESET_PASSWORD, credentials.get(credentials.size() - 1).getValue()),
                "the start that settles the account uses the password the installer left");
        assertFalse(Files.exists(credentialsFile()), "a password was supplied, so none is generated and delivered");
        assertFalse(Files.exists(presetFile()), "the preset is removed once the account is decided");
    }

    @Test
    void aPresetThePolicyRefusesStaysAndTheRefusalNamesTheWayOut() throws IOException {
        writePreset("short1");

        HarmonyInitialAdminAccount.PolicyRefusal refusal = assertThrows(HarmonyInitialAdminAccount.PolicyRefusal.class,
                () -> account().provision(noStoredRows()));

        assertTrue(refusal.getMessage().contains("smp.passwordPolicy.validationRegex"), refusal.getMessage());
        assertTrue(refusal.getMessage().contains("The password is the one given at installation, kept at ["
                + presetFile() + "]. Remove that file to have a password generated, and start again"),
                refusal.getMessage());
        assertTrue(Files.exists(presetFile()), "the refused answer waits for the operator and is never replaced in silence");
        assertThrows(HarmonyInitialAdminAccount.PolicyRefusal.class, () -> account().provision(noStoredRows()),
                "the next start refuses too");
        assertFalse(Files.exists(credentialsFile()), "no password is generated in place of the one the operator gave");
        verify(entityManager, never()).persist(any());

        environment.put(HarmonyInitialAdminAccount.PASSWORD_VARIABLE, "short2");
        HarmonyInitialAdminAccount.PolicyRefusal refusalOfTheVariable = assertThrows(
                HarmonyInitialAdminAccount.PolicyRefusal.class, () -> account().provision(noStoredRows()));
        assertFalse(refusalOfTheVariable.getMessage().contains("given at installation"),
                "a password that came by variable is never laid at the door of the installer");

        environment.remove(HarmonyInitialAdminAccount.PASSWORD_VARIABLE);
        Files.delete(presetFile());
        account().provision(noStoredRows());
        assertTrue(BCrypt.checkpw(deliveredPassword(), createdCredential().getValue()),
                "removing the file is the way out the refusal names: a password is generated and delivered");
    }

    @Test
    void aPresetThatCannotBeRemovedIsReportedAndTheAccountStaysSettled() throws IOException {
        environment.put(HarmonyInitialAdminAccount.PASSWORD_VARIABLE, OPERATOR_PASSWORD);
        // a directory that holds something is the one thing no user can clear with a file removal
        Files.createDirectories(presetFile().resolve("held"));

        account().provision(noStoredRows());

        assertTrue(BCrypt.checkpw(OPERATOR_PASSWORD, createdCredential().getValue()));
        verify(transactionManager).commit(any());
        assertLogged(emittedLog, Level.ERROR, "Could not remove the administrator password left at [" + presetFile()
                + "]. It stays there in clear until it is removed by hand: [" + DirectoryNotEmptyException.class.getName());
        boolean reportedAsUnsettled = emittedLog.list.stream()
                .anyMatch(event -> event.getFormattedMessage().contains("Could not settle the initial administrator"));
        assertFalse(reportedAsUnsettled, "the account is settled, so nothing says it is not");
    }

    @Test
    void aDeactivatedAdministratorIsRecoveredInPlace() {
        DBUser retired = retiredAdministrator();
        stageIdentitiesNamed(retired);
        stageConsoleCredentials(consoleCredentialOf(retired));

        account().provision(noStoredRows());

        assertEquals(RETIRED_ID, retired.getId().longValue(), "the identity is recovered, never replaced");
        assertTrue(retired.isActive(), "the recovered administrator can log in again");
        verify(entityManager, never()).persist(any(DBUser.class));
    }

    @Test
    void theExistingConsoleCredentialIsUpdatedAndNeverDuplicated() throws IOException {
        DBUser retired = retiredAdministrator();
        DBCredential existing = consoleCredentialOf(retired);
        stageIdentitiesNamed(retired);
        stageConsoleCredentials(existing);

        account().provision(noStoredRows());

        verify(entityManager, never()).persist(any(DBCredential.class));
        assertTrue(BCrypt.checkpw(deliveredPassword(), existing.getValue()),
                "the credential the operator reads is the credential the account holds");
    }

    @Test
    void aRecoveredAdministratorWithoutAConsoleCredentialGetsExactlyOne() {
        DBUser retired = retiredAdministrator();
        stageIdentitiesNamed(retired);
        stageConsoleCredentials();
        stageCredentialsNamed();
        stageIdentifierOnPersist();

        account().provision(noStoredRows());

        List<DBCredential> persisted = persistedEntities(DBCredential.class);
        assertEquals(1, persisted.size(), "a recovery persists one credential and never a second");
        assertEquals(CHOSEN_NAME, persisted.get(0).getName());
        assertEquals(retired, persisted.get(0).getUser());
        assertEquals(CredentialType.USERNAME_PASSWORD, persisted.get(0).getCredentialType());
        assertEquals(CredentialTargetType.UI, persisted.get(0).getCredentialTarget());
    }

    @Test
    void theRecoveredCredentialCarriesEveryFrozenValue() {
        DBUser retired = retiredAdministrator();
        DBCredential existing = consoleCredentialOf(retired);
        existing.setActive(false);
        existing.setSequentialLoginFailureCount(7);
        existing.setLastFailedLoginAttempt(OffsetDateTime.now().minusDays(1));
        existing.setResetToken("a reset the operator never completed");
        existing.setResetExpireOn(OffsetDateTime.now().minusHours(1));
        existing.setExpireAlertOn(OffsetDateTime.now().minusHours(2));
        stageIdentitiesNamed(retired);
        stageConsoleCredentials(existing);
        Properties storedRows = new Properties();
        storedRows.setProperty(SMPPropertyEnum.PASSWORD_POLICY_VALID_DAYS.getProperty(), "30");

        account().provision(storedRows);

        assertTrue(existing.isActive());
        assertEquals(0, existing.getSequentialLoginFailureCount().intValue());
        assertNull(existing.getLastFailedLoginAttempt());
        assertNull(existing.getResetToken());
        assertNull(existing.getResetExpireOn());
        assertNull(existing.getExpireAlertOn());
        assertNotNull(existing.getChangedOn());
        assertNotNull(existing.getActiveFrom());
        OffsetDateTime expiry = existing.getExpireOn();
        assertTrue(expiry.isAfter(OffsetDateTime.now().plusDays(29)) && expiry.isBefore(OffsetDateTime.now().plusDays(31)),
                "the recovered credential lasts the configured number of days, expires at " + expiry);
    }

    @Test
    void thePeriodicalAlertMarkerIsResetForTheRecoveredCredential() {
        DBUser retired = retiredAdministrator();
        DBCredential existing = consoleCredentialOf(retired);
        stageIdentitiesNamed(retired);
        stageConsoleCredentials(existing);
        DBPeriodicalAlert marker = new DBPeriodicalAlert(ExpiringEntity.USERNAME_PASSWORD,
                Long.toString(CREDENTIAL_ID), AlertScope.USER_CREDENTIAL);
        marker.setLastAlertOn(OffsetDateTime.now().minusDays(2));
        stagePeriodicalAlert(marker);

        account().provision(noStoredRows());

        assertNull(marker.getLastAlertOn(), "the expiry alert cycle starts over for the lifetime just given");
        verify(entityManager, never()).persist(any(DBPeriodicalAlert.class));
    }

    @Test
    void anIdentityThatDoesNotAdministerIsRefusedAndLeftAlone() {
        DBUser ordinary = retiredAdministrator();
        ordinary.setApplicationRole(ApplicationRoleType.USER);
        ordinary.setActive(true);
        stageIdentitiesNamed(ordinary);

        account().provision(noStoredRows());

        verify(entityManager, never()).persist(any());
        assertTrue(ordinary.isActive(), "an ordinary identity is never promoted, renamed or retired automatically");
        assertFalse(Files.exists(credentialsFile()), "a refusal never delivers credentials that open nothing");
        assertLogged(emittedLog, Level.ERROR, "is held by an identity this installation cannot use as its administrator");
    }

    @Test
    void moreThanOneIdentityCarryingTheNameIsRefusedBeforeAnyDelivery() {
        stageIdentitiesNamed(retiredAdministrator(), retiredAdministrator());

        account().provision(noStoredRows());

        verify(entityManager, never()).persist(any());
        assertFalse(Files.exists(credentialsFile()), "a refusal never delivers credentials that open nothing");
        assertLogged(emittedLog, Level.ERROR, "resolves to an incoherent state [2 identities carry it]");
    }

    @Test
    void moreThanOneConsoleCredentialIsRefusedBeforeAnyDelivery() {
        DBUser retired = retiredAdministrator();
        stageIdentitiesNamed(retired);
        stageConsoleCredentials(consoleCredentialOf(retired), consoleCredentialOf(retired));

        account().provision(noStoredRows());

        verify(entityManager, never()).persist(any());
        assertFalse(Files.exists(credentialsFile()), "a refusal never delivers credentials that open nothing");
        assertLogged(emittedLog, Level.ERROR, "resolves to an incoherent state [2 console credentials belong to it]");
    }

    @Test
    void aConsoleCredentialNameHeldByAnotherIdentityIsRefused() {
        DBUser retired = retiredAdministrator();
        DBUser other = retiredAdministrator();
        other.setId(RETIRED_ID + 1);
        stageIdentitiesNamed(retired);
        stageConsoleCredentials();
        stageCredentialsNamed(consoleCredentialOf(other));

        account().provision(noStoredRows());

        verify(entityManager, never()).persist(any());
        assertFalse(Files.exists(credentialsFile()), "a refusal never delivers credentials that open nothing");
        assertLogged(emittedLog, Level.ERROR, "another identity holds the console credential of that name");
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRecoveredGeneratedPasswordIsDeliveredBeforeTheDatabaseIsTouched() throws IOException {
        DBUser retired = retiredAdministrator();
        DBCredential existing = consoleCredentialOf(retired);
        stageIdentitiesNamed(retired);
        TypedQuery<DBCredential> credentials = mock(TypedQuery.class);
        when(entityManager.createNamedQuery(QueryNames.QUERY_CREDENTIALS_BY_USERID_CREDENTIAL_TYPE_TARGET,
                DBCredential.class)).thenReturn(credentials);
        when(credentials.setParameter(anyString(), any())).thenReturn(credentials);
        when(credentials.getResultList()).thenAnswer(invocation -> {
            assertFalse(Files.exists(credentialsFile()), "the delivery belongs after the decision");
            return List.of(existing);
        });
        doAnswer(invocation -> {
            assertTrue(Files.exists(credentialsFile()),
                    "a recovery whose password was never written anywhere locks the operator out");
            return null;
        }).when(entityManager).flush();

        account().provision(noStoredRows());

        verify(entityManager).flush();
        assertTrue(BCrypt.checkpw(deliveredPassword(), existing.getValue()));
    }

    @Test
    void anOperatorSuppliedPasswordRecoversWithNoDelivery() {
        environment.put(HarmonyInitialAdminAccount.PASSWORD_VARIABLE, OPERATOR_PASSWORD);
        DBUser retired = retiredAdministrator();
        DBCredential existing = consoleCredentialOf(retired);
        stageIdentitiesNamed(retired);
        stageConsoleCredentials(existing);

        account().provision(noStoredRows());

        assertTrue(BCrypt.checkpw(OPERATOR_PASSWORD, existing.getValue()), "the operator value is taken as given");
        assertFalse(Files.exists(credentialsFile()), "the operator supplied the value, so there is nothing to deliver");
    }

    @Test
    void aRefusedRecoveryStillConsumesThePreset() {
        DBUser ordinary = retiredAdministrator();
        ordinary.setApplicationRole(ApplicationRoleType.USER);
        stageIdentitiesNamed(ordinary);
        writePreset(PRESET_PASSWORD);

        account().provision(noStoredRows());

        assertFalse(Files.exists(presetFile()), "the answer is consumed by the start that finds it, used or not");
        verify(entityManager, never()).persist(any());
    }

    @Test
    void theRecoveryAnnouncesARecoveryAndNeverACreation() {
        DBUser retired = retiredAdministrator();
        stageIdentitiesNamed(retired);
        stageConsoleCredentials(consoleCredentialOf(retired));

        account().provision(noStoredRows());

        assertLogged(emittedLog, Level.INFO, "Recovered the existing administrator [" + CHOSEN_NAME + "]");
        boolean announcedACreation = emittedLog.list.stream()
                .anyMatch(event -> event.getFormattedMessage().contains("Created the initial administrator"));
        assertFalse(announcedACreation, "nothing was created, so nothing announces a creation");
    }

    private HarmonyInitialAdminAccount account() {
        environment.putIfAbsent(HarmonyInitialAdminAccount.USERNAME_VARIABLE, CHOSEN_NAME);
        return new HarmonyInitialAdminAccount(
                new HarmonyBootTransactions(transactionManager, entityManagerFactory),
                securityDirectory().toFile(),
                new HarmonyProvenance(HarmonyProvenance.parseIndexes(Map.of()), Map.copyOf(environment)),
                environment::get);
    }

    private void stageLock(String lockKey) {
        Query lock = mock(Query.class);
        when(entityManager.createNativeQuery(anyString())).thenReturn(lock);
        when(lock.setParameter(anyString(), any())).thenReturn(lock);
        when(lock.getResultList()).thenReturn(List.of(lockKey));
    }

    @SuppressWarnings("unchecked")
    private void stageAdministrators(DBUser... administrators) {
        TypedQuery<DBUser> query = mock(TypedQuery.class);
        when(entityManager.createNamedQuery(QueryNames.QUERY_USER_BY_APPLICATION_ROLES, DBUser.class))
                .thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of(administrators));
    }

    @SuppressWarnings("unchecked")
    private TypedQuery<DBUser> administratorQuery() {
        TypedQuery<DBUser> query = mock(TypedQuery.class);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of());
        return query;
    }

    /** Proves the delivery precedes the account rather than following it. */
    private void expectCredentialsFileBeforePersist() {
        doAnswer(invocation -> {
            assertTrue(Files.exists(credentialsFile()),
                    "an account whose password was never written anywhere is unusable");
            return null;
        }).when(entityManager).persist(any());
    }

    private static DBUser activeAdministrator() {
        DBUser administrator = new DBUser();
        administrator.setUsername("in-place");
        administrator.setApplicationRole(ApplicationRoleType.SYSTEM_ADMIN);
        administrator.setActive(true);
        return administrator;
    }

    /**
     * The row an operator reset leaves behind: it still holds the name and can no longer log in.
     */
    private static DBUser retiredAdministrator() {
        DBUser administrator = activeAdministrator();
        administrator.setId(RETIRED_ID);
        administrator.setUsername(CHOSEN_NAME);
        administrator.setActive(false);
        return administrator;
    }

    private static DBCredential consoleCredentialOf(DBUser owner) {
        DBCredential credential = new DBCredential();
        credential.setId(CREDENTIAL_ID);
        credential.setUser(owner);
        credential.setName(owner.getUsername());
        credential.setCredentialType(CredentialType.USERNAME_PASSWORD);
        credential.setCredentialTarget(CredentialTargetType.UI);
        credential.setValue(BCrypt.hashpw("the password the reset retired", BCrypt.gensalt()));
        return credential;
    }

    @SuppressWarnings("unchecked")
    private void stageIdentitiesNamed(DBUser... identities) {
        TypedQuery<DBUser> query = mock(TypedQuery.class);
        when(entityManager.createNamedQuery(QueryNames.QUERY_USER_BY_CI_USERNAME, DBUser.class)).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of(identities));
    }

    @SuppressWarnings("unchecked")
    private void stageConsoleCredentials(DBCredential... credentials) {
        TypedQuery<DBCredential> query = mock(TypedQuery.class);
        when(entityManager.createNamedQuery(QueryNames.QUERY_CREDENTIALS_BY_USERID_CREDENTIAL_TYPE_TARGET,
                DBCredential.class)).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of(credentials));
    }

    @SuppressWarnings("unchecked")
    private void stageCredentialsNamed(DBCredential... credentials) {
        TypedQuery<DBCredential> query = mock(TypedQuery.class);
        when(entityManager.createNamedQuery(QueryNames.QUERY_CREDENTIAL_BY_CREDENTIAL_NAME_TYPE_TARGET,
                DBCredential.class)).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of(credentials));
    }

    @SuppressWarnings("unchecked")
    private void stagePeriodicalAlert(DBPeriodicalAlert alert) {
        TypedQuery<DBPeriodicalAlert> query = mock(TypedQuery.class);
        when(entityManager.createNamedQuery(QueryNames.QUERY_PERIODICAL_ALERTS_BY_ENTITY_IDENTIFIER_AND_ALERT_TYPE,
                DBPeriodicalAlert.class)).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getSingleResultOrNull()).thenReturn(alert);
    }

    /**
     * What a flush does for a credential the recovery has just persisted: it gives it its
     * identifier.
     */
    private void stageIdentifierOnPersist() {
        doAnswer(invocation -> {
            Object entity = invocation.getArgument(0);
            if (entity instanceof DBCredential credential && credential.getId() == null) {
                credential.setId(CREDENTIAL_ID);
            }
            return null;
        }).when(entityManager).persist(any());
    }

    private static DBUser deactivatedAdministrator() {
        DBUser administrator = activeAdministrator();
        administrator.setActive(false);
        return administrator;
    }

    private DBUser createdAdministrator() {
        return persistedEntity(DBUser.class);
    }

    private DBCredential createdCredential() {
        return persistedEntity(DBCredential.class);
    }

    private <T> T persistedEntity(Class<T> entityType) {
        ArgumentCaptor<Object> persisted = ArgumentCaptor.captor();
        verify(entityManager, times(2)).persist(persisted.capture());
        return persisted.getAllValues().stream()
                .filter(entityType::isInstance)
                .map(entityType::cast)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no " + entityType.getSimpleName() + " was persisted"));
    }

    private <T> List<T> persistedEntities(Class<T> entityType) {
        ArgumentCaptor<Object> persisted = ArgumentCaptor.captor();
        verify(entityManager, atLeastOnce()).persist(persisted.capture());
        return persisted.getAllValues().stream()
                .filter(entityType::isInstance)
                .map(entityType::cast)
                .toList();
    }

    /** The password the operator reads from the delivery this run wrote. */
    private String deliveredPassword() throws IOException {
        return Files.readString(credentialsFile(), StandardCharsets.UTF_8)
                .replaceAll("(?s).*Password: ", "").strip();
    }

    private static Properties noStoredRows() {
        return new Properties();
    }

    private Path securityDirectory() {
        return installation.resolve("data").resolve("security");
    }

    private Path presetFile() {
        return credentialsDirectory().resolve(HarmonyInitialAdminAccount.PRESET_FILE_NAME);
    }

    private Path credentialsFile() {
        return credentialsDirectory().resolve(HarmonyInitialAdminAccount.CREDENTIALS_FILE_NAME);
    }

    /** The one home of both the preset an installer leaves and the delivery that answers it. */
    private Path credentialsDirectory() {
        return securityDirectory().resolve(HarmonyInitialCredentialsFile.CREDENTIALS_DIRECTORY_NAME);
    }

    private void writePreset(String password) {
        try {
            Files.createDirectories(presetFile().getParent());
            Files.writeString(presetFile(), password, StandardCharsets.UTF_8);
        } catch (IOException writeFailure) {
            throw new UncheckedIOException(writeFailure);
        }
    }

    private static Logger componentLogger() {
        return (Logger) LoggerFactory.getLogger(HarmonyInitialAdminAccount.class);
    }
}
