/*-
 * #START_LICENSE#
 * smp-webapp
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

package eu.europa.ec.edelivery.smp.data.dao;

import eu.europa.ec.edelivery.security.utils.SecurityUtils;
import eu.europa.ec.edelivery.smp.config.DatabaseProperties;
import eu.europa.ec.edelivery.smp.config.HarmonyConfigurationResolver;
import eu.europa.ec.edelivery.smp.config.HarmonyConfigurationResolver.ResolvedConfiguration;
import eu.europa.ec.edelivery.smp.config.HarmonyFatalValueException;
import eu.europa.ec.edelivery.smp.config.PropertyUpdateListener;
import eu.europa.ec.edelivery.smp.config.SMPEnvironmentProperties;
import eu.europa.ec.edelivery.smp.config.enums.SMPEnvPropertyEnum;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyTypeEnum;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Feed;
import eu.europa.ec.edelivery.smp.config.init.HarmonyConfigBoot;
import eu.europa.ec.edelivery.smp.data.model.DBConfiguration;
import eu.europa.ec.edelivery.smp.exceptions.SMPRuntimeException;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import eu.europa.ec.edelivery.smp.utils.PropertyUtils;
import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.TypedQuery;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.ContextStoppedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.security.KeyException;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.*;
import static eu.europa.ec.edelivery.smp.exceptions.ErrorMessageArgument.*;
import static eu.europa.ec.edelivery.smp.exceptions.ErrorMessageType.*;

/**
 * @author Joze Rihtarsic
 * @since 4.2
 */
@Repository(value = "configurationDao")
public class ConfigurationDao extends BaseDao<DBConfiguration> {

    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(ConfigurationDao.class);
    // serializes rebuilds without ever skipping one, see reloadPropertiesFromDatabasePrivate
    private final ReentrantLock rebuildLock = new ReentrantLock();
    // serializes the fan-outs: each hands the listeners what is published when its turn comes, see
    // updatePropertyListeners. Taken before rebuildLock and never while holding it
    private final ReentrantLock fanOutLock = new ReentrantLock();
    // the rebuild's reads run in a transaction of their own, opened under the lock
    private final TransactionTemplate rebuildTransaction;
    // swapped by reference, never mutated in place, so a lock-free reader sees a whole snapshot
    volatile Properties cachedProperties = new Properties();
    volatile Map<String, Object> cachedPropertyValues = new HashMap<>();
    // max(lastUpdatedOn) at the last load, the watermark the pending-update queries read from
    OffsetDateTime lastUpdate = null;
    // the stored content the published snapshot was built from: a refresh tick rebuilds only when the
    // store's logical content (which rows exist and what each holds) differs from it, so a peer's
    // write that leaves max(lastUpdatedOn) and the row count unchanged is still detected
    volatile StoredContent lastPublishedContent = null;
    // have we loaded at least once, so an empty table does not refresh on every read
    volatile boolean initialized = false;
    OffsetDateTime initiateDate = null;
    // what was published when initiateDate was taken, which restart-only consumers were built on
    private volatile Properties publishedAtStart = null;
    boolean serverRestartNeeded = false;
    private final VaultDao vaultDao;
    // everything that happens once per boot, including the operator provenance the rebuild and the UI
    // lock both read. Its units commit in transactions of their own, through the application's
    // transaction manager
    private final HarmonyConfigBoot harmonyConfigBoot;

    protected final SMPEnvironmentProperties environmentProperties = SMPEnvironmentProperties.getInstance();
    protected final ApplicationContext applicationContext;


    public ConfigurationDao(ApplicationContext applicationContext, VaultDao vaultDao,
                            EntityManagerFactory entityManagerFactory,
                            PlatformTransactionManager transactionManager) {
        this.applicationContext = applicationContext;
        this.vaultDao = vaultDao;
        this.harmonyConfigBoot = new HarmonyConfigBoot(transactionManager,
                entityManagerFactory);
        this.rebuildTransaction = new TransactionTemplate(transactionManager);
        this.rebuildTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Searches for a configuration entity by its  key and returns it if found. Returns an empty {@code Optional} if missing.
     *
     * @param property The property key of the user entity to find
     * @return an optional user entity
     */

    public Optional<DBConfiguration> getConfigurationEntityFromDatabase(SMPPropertyEnum property) {
        return findConfigurationProperty(property.getProperty());
    }

    public Optional<DBConfiguration> findConfigurationProperty(String key) {
        DBConfiguration dbConfiguration = memEManager.find(DBConfiguration.class, key);
        return Optional.ofNullable(dbConfiguration);
    }

    @Transactional
    public DBConfiguration setPropertyToDatabase(String key, String value) {
        Optional<SMPPropertyEnum> optionalSMPPropertyEnum = SMPPropertyEnum.getByProperty(key);
        if (optionalSMPPropertyEnum.isEmpty()) {
            LOG.warn("Property: [{}] is not SMP property and it is ignored!", key);
            return null;
        }

        return setPropertyToDatabase(optionalSMPPropertyEnum.get(), value, null);
    }

    /**
     * Applies a batch of property edits in one transaction: all of them or none. The caller applies
     * the committed result to the runtime by rebuilding after this method returns, so nothing built
     * from this batch is ever published before it is durable.
     */
    @Transactional
    public void setPropertiesToDatabase(Map<String, String> propertyValues) {
        propertyValues.forEach(this::setPropertyToDatabase);
    }

    @Transactional
    public DBConfiguration setPropertyToDatabase(SMPPropertyEnum key, String value, String description) {
        File rootFolder = getSecurityFolder();
        if (!PropertyUtils.isValidProperty(key, value, rootFolder)) {
            throw new SMPRuntimeException(CONFIGURATION_PROPERTY)
                    .addParam(PROPERTY_NAME, key.getProperty())
                    .addParam(ERROR_MESSAGE_CODE, key.getPropertyType().getErrorMessageCode());
        }

        // if is  vault secret store it to vault
        if (isVaultManagedProperty(key)) {
            if ( isVaultWriteEnabled()) {
                return vaultDao.storeSecret(key.getProperty(), value,
                        StringUtils.isBlank(description) ? key.getDesc() : description);
            } else {
                LOG.warn("Property [{}] is vault managed property but vault write permission is disabled! Property is ignored!", key.getProperty());
                return null;
            }
        }

        Optional<DBConfiguration> result = getConfigurationEntityFromDatabase(key);
        DBConfiguration configurationEntity;
        if (result.isEmpty()) {
            configurationEntity = new DBConfiguration();
            configurationEntity.setProperty(key.getProperty());
            configurationEntity.setValue(prepareValue(key, value));
            configurationEntity.setDescription(StringUtils.isBlank(description) ? key.getDesc() : description);
            memEManager.persist(configurationEntity);

        } else {
            configurationEntity = result.get();
            configurationEntity.setValue(prepareValue(key, value));
            // set default  for null value
            if (description != null) {
                configurationEntity.setDescription(description);
            }
            configurationEntity = memEManager.merge(configurationEntity);
        }

        if (key.isRestartNeeded()) {
            // set flag that server restart is needed
            LOG.warn("Property [{}] changed and server restart is needed!", key.getProperty());
            serverRestartNeeded = true;
        }
        return configurationEntity;
    }

    private String prepareValue(SMPPropertyEnum prop, String value) {

        if (Objects.equals(prop.getPropertyType(), SMPPropertyTypeEnum.BOOLEAN)) {
            return value.toLowerCase();
        }

        if (prop.isEncrypted() && !StringUtils.isBlank(value)) {
            return encryptStringToBase64(prop, value);
        }
        return value;
    }

    @Transactional
    public Optional<DBConfiguration> deletePropertyFromDatabase(SMPPropertyEnum key) {
        Optional<DBConfiguration> result = getConfigurationEntityFromDatabase(key);
        if (result.isEmpty()) {
            return Optional.empty();
        }
        memEManager.remove(result.get());
        return result;
    }

    @Transactional
    public String getCachedProperty(SMPPropertyEnum key) {
        return getCachedProperty(key.getProperty(), key.getDefValue());
    }

    @Transactional
    public String getCachedProperty(String property, String defValue) {
        return cachedProperties.getProperty(property, defValue);
    }

    @Transactional
    public <T> T getPropertyValue(SMPPropertyEnum key) {
        if (key.isEncrypted()) {
            return (T) getSecurityToken(key);
        }
        return (T) cachedPropertyValues.get(key.getProperty());
    }

    /**
     * Builds the configuration once, as part of this bean's own initialization, so every consumer
     * that receives the DAO receives a configuration that is already built: the boot pass settles the
     * security material and publishes the first snapshot, and a pass that fails fails the
     * initialization, so a node whose configuration could not be built refuses to serve instead of
     * answering with factory defaults. The pass commits each of its units before the rebuild runs,
     * so the snapshot published here is read after them and carries what they settled. The listeners
     * are not notified from here: the context is not initialized yet, and the refresh event that
     * follows hands them the published snapshot.
     */
    @PostConstruct
    public void prepareConfiguration() {
        harmonyConfigBoot.run(environmentProperties, getSecurityFolder(), this::reloadPropertiesFromDatabasePrivate);
    }

    @Transactional
    public void refreshAndUpdateProperties() {
        if (shouldReload(StoredContent.read(memEManager))) {
            reloadPropertiesFromDatabase();
            // check and update non encrypted tokens
            updateCurrentEncryptedValues();
        } else {
            LOG.info("Skip property update: the stored configuration is unchanged since it was last published.");
        }
    }

    @Transactional
    public void refreshProperties() {
        // one sample of the stored content per tick: an unchanged store neither rebuilds nor fans out
        if (shouldReload(StoredContent.read(memEManager))) {
            reloadPropertiesFromDatabasePrivate();
        } else {
            LOG.info("Skip property update: the stored configuration is unchanged since it was last published.");
        }
    }

    @Transactional
    public void reloadPropertiesFromDatabase() {
        reloadPropertiesFromDatabasePrivate();
    }

    protected void reloadPropertiesFromDatabasePrivate() {
        // Rebuilds serialize and none is ever skipped: upstream returned on a busy guard, which could
        // silently discard the apply of a console edit. The wait here is bounded by one rebuild, so
        // a caller that already holds a transaction keeps its pooled connection for that bound and
        // for the fan-out that follows, and a plain lock is enough because nothing this short is
        // worth interrupting.
        rebuildLock.lock();
        try {
            // The reads run in a transaction of their own, opened under the lock, so the snapshot is
            // always built from committed state read after any concurrent rebuild published, and
            // publications are monotone whatever transaction the caller holds.
            CommittedSnapshot snapshot = rebuildTransaction.execute(status -> {
                DatabaseProperties databaseProperties = new DatabaseProperties(memEManager);
                updateDeprecatedValues(databaseProperties);
                // operator env is a live tier above the store on every rebuild, so the cron reload cannot
                // wipe it. One invalid value falls to the next source instead of aborting the whole cycle
                ResolvedConfiguration resolved = HarmonyConfigurationResolver.resolve(
                        databaseProperties, harmonyConfigBoot.provenance(), getSecurityFolder(), this::parseSingleValue);
                return new CommittedSnapshot(resolved, databaseProperties.getLastUpdate(),
                        StoredContent.read(memEManager));
            });
            // atomic publish: swap whole snapshots, never mutate the live maps in place
            cachedProperties = snapshot.resolved().effectiveRaw();
            cachedPropertyValues = snapshot.resolved().parsedValues();
            lastUpdate = snapshot.lastUpdate();
            // the input the next refresh tick compares the store against, read in the same transaction
            // as the rows this snapshot was built from
            lastPublishedContent = snapshot.content();
            initialized = true;
            warnOnMissingMandatoryProperties();
            warnOnInconsistentSmlConfiguration();
        } finally {
            rebuildLock.unlock();
        }
        // update all listeners outside the rebuild lock, so listener work (including vault I/O)
        // never extends the serialization of the rebuilds. The fan-out hands out what is published
        // when its turn comes, never the snapshot this rebuild saved, so it cannot overwrite a
        // later one. A caller waits here for the fan-outs ahead of it, with whatever transaction it
        // holds
        updatePropertyListeners();
    }

    /** What one rebuild read from committed state: the snapshot, its watermark and the content it was built from. */
    private record CommittedSnapshot(ResolvedConfiguration resolved, OffsetDateTime lastUpdate,
                                     StoredContent content) {
    }

    /**
     * The logical content of the configuration store: which rows exist and the representation each
     * holds, before any decryption or parsing. Two reads with the same rows and values are equal,
     * whatever their timestamps, so comparing them is what tells a changed store from an unchanged
     * one. A row holding no value is kept as present, distinct from a removed row.
     */
    record StoredContent(Map<String, String> rowsByKey) {

        static StoredContent read(EntityManager entityManager) {
            Map<String, String> rows = new HashMap<>();
            for (DBConfiguration row : entityManager
                    .createNamedQuery("DBConfiguration.getAll", DBConfiguration.class).getResultList()) {
                rows.put(row.getProperty(), row.getValue());
            }
            return new StoredContent(Collections.unmodifiableMap(rows));
        }

        /** Counts only: a row may hold a secret. */
        @Override
        public String toString() {
            return "StoredContent[rows=" + rowsByKey.size() + "]";
        }
    }

    /**
     * The above-store operator or derived environment feed governing a property, if any. Present means
     * the property is environment-locked: the UI renders it read-only and suppresses its pending and
     * restart-needed state (it cannot be edited here, and env changes apply only on restart).
     */
    public Optional<Feed> getOperatorProvenance(SMPPropertyEnum key) {
        return harmonyConfigBoot.provenance().aboveStoreFeed(key.getProperty());
    }

    /**
     * Whether a fresh sample of the store differs from what the published snapshot was built from.
     * The environment is immutable within a process, so only a store change warrants a reload, and a
     * change is a difference in the rows or their values: a write that keeps max(lastUpdatedOn) and
     * the row count where they were still counts, and an unchanged store never rebuilds.
     */
    private boolean shouldReload(StoredContent fresh) {
        return !initialized || !fresh.equals(lastPublishedContent);
    }

    /**
     * Parses one resolved raw value into its effective object, applying the upstream encryption and
     * type rules. Encrypted values normalise to String whichever tier wins, so an {@code {DEC}} env
     * wrap and a stored ciphertext yield the same type and listeners behave identically.
     *
     * @throws SMPRuntimeException if the raw value is invalid (drives the resolver fall-through)
     */
    private Object parseSingleValue(SMPPropertyEnum property, String value, File encryptionKeyFile) {
        if (property == ENCRYPTION_FILENAME) {
            return new File(getSecurityFolder(), value);
        }
        if (property.isEncrypted()) {
            if (StringUtils.isBlank(value)) {
                return null;
            }
            if (value.startsWith(SecurityUtils.DECRYPTED_TOKEN_PREFIX)) {
                return SecurityUtils.getNonEncryptedValue(value);
            }
            try {
                return decryptStringToString(property, value, encryptionKeyFile);
            } catch (SMPRuntimeException ex) {
                // a stored ciphertext that will not decrypt signals a wrong or missing encryption
                // key, not a recoverable tuning typo: flag it fatal so the resolver aborts the rebuild
                // instead of silently falling through to the (empty) default secret.
                throw new HarmonyFatalValueException(
                        "Cannot decrypt encrypted property [" + property.getProperty() + "]: the row was "
                                + "encrypted under another key. Restore the encryption key file matching the "
                                + "stored values from a coherent backup.", ex);
            }
        }
        return PropertyUtils.parseProperty(property, value, getSecurityFolder());
    }

    private void warnOnMissingMandatoryProperties() {
        List<String> missing = new ArrayList<>();
        for (SMPPropertyEnum prop : SMPPropertyEnum.values()) {
            if (prop.isMandatory() && StringUtils.isEmpty(cachedProperties.getProperty(prop.getProperty()))) {
                missing.add(prop.getProperty());
            }
        }
        if (!missing.isEmpty()) {
            LOG.error("Missing mandatory properties: [{}]. Fix the SMP configuration!", missing);
        }
    }

    private void warnOnInconsistentSmlConfiguration() {
        Boolean smlEnabled = (Boolean) cachedPropertyValues.get(SML_ENABLED.getProperty());
        if (Boolean.TRUE.equals(smlEnabled)) {
            for (SMPPropertyEnum required : new SMPPropertyEnum[]{SML_URL, SML_PHYSICAL_ADDRESS, SML_LOGICAL_ADDRESS}) {
                if (cachedPropertyValues.get(required.getProperty()) == null) {
                    LOG.warn("SML integration is enabled but [{}] is not set. SML features will not work until it is configured.",
                            required.getProperty());
                }
            }
        }
    }

    /**
     * Application event when an {@code ApplicationContext} gets initialized or start
     */
    @EventListener({ContextRefreshedEvent.class})
    public void contextRefreshedEvent() {
        LOG.info("Application context is initialized: triggered  refresh  to update all property listeners");
        setInitializedTime(OffsetDateTime.now());
    }

    /**
     * Application event when an application stops {@code ApplicationContext}
     */
    @EventListener({ContextStoppedEvent.class})
    protected void contextStopEvent() {
        LOG.debug("Application context is stopped!");
        setInitializedTime(null);
    }

    protected void setInitializedTime(OffsetDateTime dateTime) {
        initiateDate = dateTime;
        publishedAtStart = dateTime == null ? null : cachedProperties;
        // update property listeners for the first time
        updatePropertyListeners();
    }

    /**
     * The snapshot currently published, its raw and parsed maps read together under the rebuild
     * lock that every publication holds, so the two always come from the same rebuild.
     */
    private ResolvedConfiguration publishedConfiguration() {
        rebuildLock.lock();
        try {
            return new ResolvedConfiguration(cachedProperties, cachedPropertyValues);
        } finally {
            rebuildLock.unlock();
        }
    }


    public OffsetDateTime getInitiateDate() {
        return initiateDate;
    }

    public boolean isApplicationInitialized() {
        return initiateDate != null;
    }

    /**
     * Takes a turn at the fan-out and hands every listener what is published when the turn comes,
     * or nothing while the application is not initialized. Fan-outs never overlap, so no listener
     * works on two of them at once. Every publication is followed by a fan-out of its own, so the
     * fan-out that takes the last turn hands out the last publication. The lock is reentrant, so a
     * listener must never rebuild on its own thread: the fan-out nested there would hand out the
     * newer snapshot and this one would then finish its loop with the older sample.
     */
    private void updatePropertyListeners() {
        fanOutLock.lock();
        try {
            updatePropertyListeners(publishedConfiguration());
        } finally {
            fanOutLock.unlock();
        }
    }

    /**
     * Fans one published snapshot out to every listener. Each listener's arguments, and the
     * conditions and values of the Vault update, are built from that one sample, so a rebuild that
     * publishes meanwhile cannot hand two listeners, or one listener's two updates, different
     * configurations. A listener that throws does not stop the others: its failure is logged, the
     * remaining listeners still receive the update, and one exception naming every failed listener
     * is thrown after the loop. The caller holds the fan-out lock.
     */
    private void updatePropertyListeners(ResolvedConfiguration published) {
        // wait to get all property listener beans to avoid cyclic initialization
        // some beans are using ConfigurationService also are in PropertyUpdateListener
        // for listener to update properties
        if (!isApplicationInitialized()) {
            LOG.debug("Application is not yet started. Skip Property Update Event for listeners!");
            return;
        }
        LOG.debug("Update all property listeners");
        Map<String, PropertyUpdateListener> updateListenerList = getPropertyUpdateListener();
        if (updateListenerList == null) {
            LOG.debug("No property listeners found to be updated!");
            return;
        }

        List<String> failed = new ArrayList<>();
        for (Map.Entry<String, PropertyUpdateListener> entry : updateListenerList.entrySet()) {
            try {
                updateListener(entry.getKey(), entry.getValue(), published);
            } catch (RuntimeException failure) {
                LOG.error("Property update listener [{}] failed: [{}]. The remaining listeners are still updated",
                        entry.getKey(), ExceptionUtils.getRootCauseMessage(failure), failure);
                failed.add(entry.getKey());
            }
        }
        if (!failed.isEmpty()) {
            throw new IllegalStateException("Property update listeners failed: " + failed
                    + ". The configuration was published, their consumers may need a restart or a reconfiguration");
        }
    }

    /**
     * To avoid circular dependencies (some update PropertyUpdateListener can use objects with ConfigurationService )
     */
    public Map<String, PropertyUpdateListener> getPropertyUpdateListener() {
        return applicationContext.getBeansOfType(PropertyUpdateListener.class);
    }

    protected void updateListener(String name, PropertyUpdateListener listener) {
        updateListener(name, listener, publishedConfiguration());
    }

    private void updateListener(String name, PropertyUpdateListener listener, ResolvedConfiguration published) {
        LOG.debug("updateListener [{}]", name);
        Map<String, Object> publishedValues = published.parsedValues();
        EnumMap<SMPPropertyEnum, Object> mapProp = new EnumMap<>(SMPPropertyEnum.class);
        for (SMPPropertyEnum prop : listener.handledProperties()) {
            LOG.debug("Put property [{}]", prop.getProperty());
            if (publishedValues.containsKey(prop.getProperty())) {
                LOG.debug("Put property [{}] from the published map", prop.getProperty());
                mapProp.put(prop, publishedValues.get(prop.getProperty()));
            } else {
                LOG.debug("Property [{}] does not exist in cached map!", prop.getProperty());
            }
        }
        listener.updateProperties(mapProp);
        //
        if (listener instanceof VaultDao vaultListener) {
            updateVaultManagedProperties(vaultListener, published.effectiveRaw());
        }
    }

    private void updateVaultManagedProperties(VaultDao vaultListener, Properties published) {
        if (!Boolean.parseBoolean(published.getProperty(VAULT_ENABLED.getProperty(), VAULT_ENABLED.getDefValue()))
                || !Boolean.parseBoolean(published.getProperty(VAULT_PERMISSION_WRITE_ENABLED.getProperty(),
                VAULT_PERMISSION_WRITE_ENABLED.getDefValue()))) {
            LOG.debug("Vault is not enabled or write permission is disabled. Skip vault property update!");
            return;
        }
        List<SMPPropertyEnum> vaultProperties = Arrays.stream(SMPPropertyEnum.values())
                .filter(SMPPropertyEnum::isEncrypted)
                .toList();
        Map<SMPPropertyEnum, Object> vaultProp = new HashMap<>();
        for (SMPPropertyEnum prop : vaultProperties) {
            if (published.containsKey(prop.getProperty())) {
                String val = published.getProperty(prop.getProperty());
                String decVal = null;
                try {
                    decVal = decryptStringToString(prop, val);
                } catch (KeyException e) {
                    LOG.warn("Can not decrypt property [{}]. Error: [{}]", val, ExceptionUtils.getRootCauseMessage(e));
                }
                vaultProp.put(prop, decVal);
            }
        }
        vaultListener.updateVaultOnMissingProperties(vaultProp);
    }


    public String getSecurityToken(SMPPropertyEnum key) {
        if (isVaultEnabled()) {
            return vaultDao.getSecretAsString(key.getProperty());
        }

        String value = cachedProperties.getProperty(key.getProperty());
        if (StringUtils.isBlank(value)) {
            return null;
        }
        try {
            return decryptStringToString(key, value);
        } catch (KeyException e) {
            LOG.error("Can not decrypt token [{}]! Error: [{}]", key, ExceptionUtils.getRootCauseMessage(e));
        }
        return null;
    }

    public boolean isVaultEnabled() {
        return Boolean.parseBoolean(getCachedProperty(VAULT_ENABLED));
    }

    public boolean isVaultWriteEnabled() {
        return Boolean.parseBoolean(getCachedProperty(VAULT_PERMISSION_WRITE_ENABLED));
    }

    /**
     * Check if the property is a vault property and it should be stored or retrieved from the vault.
     *
     * @param key the property key
     * @return true if the property is a vault property else false
     */
    boolean isVaultManagedProperty(SMPPropertyEnum key) {

        return key != null
                && isVaultEnabled()
                && key.isEncrypted();
    }

    public OffsetDateTime getLastUpdate() {
        TypedQuery<OffsetDateTime> query = memEManager.createNamedQuery("DBConfiguration.maxUpdateDate", OffsetDateTime.class);
        return query.getSingleResult();
    }

    /**
     * The property names the configuration store holds a row for. A row is the signal that the console
     * owns the value, so this is what tells the administration page which properties can be reset.
     */
    public Set<String> getStoredPropertyNames() {
        return new HashSet<>(memEManager
                .createNamedQuery("DBConfiguration.getAllPropertyNames", String.class)
                .getResultList());
    }

    /**
     * Method returns all properties which were changed in database and not yet updated in application by the cron job
     *
     * @return List of changed properties.
     */
    public List<DBConfiguration> getPendingUpdateProperties() {
        if (lastUpdate == null) {
            LOG.debug("The properties were not yet loaded. Skip pending properties");
            return Collections.emptyList();
        }
        TypedQuery<DBConfiguration> query = memEManager.createNamedQuery("DBConfiguration.getPendingProperties",
                DBConfiguration.class);
        query.setParameter("updateDate", lastUpdate);
        return query.getResultList();
    }

    @Transactional
    public void updateCurrentEncryptedValues() {
        for (SMPPropertyEnum prop : SMPPropertyEnum.values()) {
            String value = getProperty(cachedProperties, prop);
            if (prop.isEncrypted() && !StringUtils.isBlank(value) && value.startsWith(SecurityUtils.DECRYPTED_TOKEN_PREFIX)) {
                String valToEncrypt = SecurityUtils.getNonEncryptedValue(value);
                setPropertyToDatabase(prop, valToEncrypt, prop.getDesc());
            }
        }
    }


    /**
     * Method validates if new value for deprecated value is already set. If not it set the value from deprecated property if exists!
     *
     * @param properties Properties to update
     * @return Updated properties with deprecated values set
     */
    public Properties updateDeprecatedValues(Properties properties) {
        if (!properties.containsKey(EXTERNAL_TLS_AUTHENTICATION_CLIENT_CERT_HEADER_ENABLED.getProperty())
                && properties.containsKey(CLIENT_CERT_HEADER_ENABLED_DEPRECATED.getProperty())) {

            properties.setProperty(EXTERNAL_TLS_AUTHENTICATION_CLIENT_CERT_HEADER_ENABLED.getProperty(),
                    properties.getProperty(CLIENT_CERT_HEADER_ENABLED_DEPRECATED.getProperty()));
        }

        return properties;
    }


    private static String getProperty(Properties properties, SMPPropertyEnum key) {
        return StringUtils.trimToNull(properties.getProperty(key.getProperty()));
    }


    public String decryptStringToString(SMPPropertyEnum key, String value) throws KeyException {
        try {
            File location = getEncryptionKeyFilepath();
            if (location == null) {
                throw new KeyException("Bad configuration. Encryption key does not exist!");
            }
            return decryptStringToString(key, value, location);
        } catch (KeyException kexc) {
            throw kexc;
        } catch (Exception exc) {
            throw new KeyException(exc.getMessage(), exc);
        }
    }

    protected String decryptStringToString(SMPPropertyEnum key, String value, File encryptionKey) {
        byte[] decValue = decryptString(key, value, encryptionKey);
        return new String(decValue, StandardCharsets.UTF_8);
    }

    protected byte[] decryptString(SMPPropertyEnum key, String value, File encryptionKey) {
        // check if value is not encrypted value e.g. starts with "DEC{....}"
        if (SecurityUtils.isNonEncryptedValue(value)) {
            return SecurityUtils.getNonEncryptedValue(value).getBytes(StandardCharsets.UTF_8);
        }
        try {
            return SecurityUtils.decryptBase64(encryptionKey, value);
        } catch (Exception exc) {
            throw new SMPRuntimeException(CONFIGURATION_PROPERTY_DECRYPTION)
                    .addParam(PROPERTY_VALUE, key.getProperty())
                    .addParam(ERROR, ExceptionUtils.getRootCause(exc));
        }
    }

    public String encryptStringToBase64(SMPPropertyEnum key, String value, File encryptionKey) {
        try {
            return SecurityUtils.encryptStringToBase64(encryptionKey, value);
        } catch (Exception exc) {
            throw new SMPRuntimeException(CONFIGURATION_PROPERTY_ENCRYPTION)
                    .addParam(PROPERTY_VALUE, key.getProperty())
                    .addParam(ERROR, ExceptionUtils.getRootCause(exc));
        }
    }

    public String encryptStringToBase64(SMPPropertyEnum key, String value) {
        File encryptionKey = (File) cachedPropertyValues.get(ENCRYPTION_FILENAME.getProperty());
        return encryptStringToBase64(key, value, encryptionKey);
    }

    public List<DBConfiguration> getPendingRestartProperties() {

        if (initiateDate == null) {
            LOG.warn("No pending restart properties because application is not yet initialized!");
            return Collections.emptyList();
        }
        TypedQuery<DBConfiguration> query = memEManager.createNamedQuery("DBConfiguration.getPendingRestartProperties",
                DBConfiguration.class);
        query.setParameter("serverStartedDate", initiateDate);
        query.setParameter("restartPropertyList", SMPPropertyEnum.getRestartOnChangeProperties().stream().map(SMPPropertyEnum::getProperty).collect(Collectors.toList()));

        // env-locked restart-needed properties never raise the banner: they cannot be edited in the
        // UI and an environment change applies on restart, so a stored row is not a pending restart
        return query.getResultList().stream()
                .filter(config -> SMPPropertyEnum.getByProperty(config.getProperty())
                        .map(prop -> getOperatorProvenance(prop).isEmpty())
                        .orElse(true))
                .collect(Collectors.toList());
    }

    public boolean isServerRestartNeeded() {
        List<DBConfiguration> restartPendingProperties = getPendingRestartProperties();
        boolean restartNeeded = !restartPendingProperties.isEmpty();
        if (restartNeeded) {
            LOG.warn("Server restart is needed! Pending properties [{}]",
                    restartPendingProperties.stream().map(DBConfiguration::getProperty).collect(Collectors.toList()));
        }
        // a reset leaves no row for the query above to find, so published values are compared too
        boolean changedWithoutRow = isRestartOnlyValueChangedWithoutRow(restartPendingProperties);
        return restartNeeded || changedWithoutRow;
    }

    /**
     * Whether this node has published, for a restart-only property that no pending row names,
     * another value than the one published when it started. A reset deletes the row, so only the
     * value tells it, at once on the node that took the reset and on each peer once its refresh has
     * applied the deletion. It needs no filter for a property the environment provides, because a
     * value that governs cannot change inside a process.
     */
    private boolean isRestartOnlyValueChangedWithoutRow(List<DBConfiguration> pendingRows) {
        Properties atStart = publishedAtStart;
        Properties published = cachedProperties;
        if (atStart == null) {
            return false;
        }
        Set<String> named = pendingRows.stream()
                .map(DBConfiguration::getProperty).collect(Collectors.toSet());
        List<String> changed = SMPPropertyEnum.getRestartOnChangeProperties().stream()
                .map(SMPPropertyEnum::getProperty)
                .filter(property -> !named.contains(property))
                .filter(property -> !Objects.equals(
                        atStart.getProperty(property), published.getProperty(property)))
                .toList();
        if (!changed.isEmpty()) {
            LOG.warn("Server restart is needed! Properties published with another value than at the start [{}]",
                    changed);
        }
        return !changed.isEmpty();
    }

    public File getSecurityFolder() {
        return Paths.get(environmentProperties.getEnvPropertyValue(SMPEnvPropertyEnum.SECURITY_FOLDER)).toFile();
    }

    public File getEncryptionKeyFilepath() {
        File configFolder = getSecurityFolder();
        String encryptionKeyFilename = cachedProperties.getProperty(ENCRYPTION_FILENAME.getProperty());
        return new File(configFolder, encryptionKeyFilename);
    }

    public File getLocaleFolder() {
        return Paths.get(environmentProperties.getEnvPropertyValue(SMPEnvPropertyEnum.LOCALE_FOLDER)).toFile();
    }
}
