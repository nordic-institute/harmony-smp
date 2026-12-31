/*-
 * #START_LICENSE#
 * smp-server-library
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
package eu.europa.ec.edelivery.smp.services.ui;

import eu.europa.ec.edelivery.smp.config.SMPEnvironmentProperties;
import eu.europa.ec.edelivery.smp.config.enums.SMPEnvPropertyEnum;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Feed;
import eu.europa.ec.edelivery.smp.config.init.HarmonySecurityMaterialProvisioner;
import eu.europa.ec.edelivery.smp.cron.SMPDynamicCronTrigger;
import eu.europa.ec.edelivery.smp.data.dao.ConfigurationDao;
import eu.europa.ec.edelivery.smp.data.model.DBConfiguration;
import eu.europa.ec.edelivery.smp.data.ui.PropertyRO;
import eu.europa.ec.edelivery.smp.data.ui.PropertyValidationRO;
import eu.europa.ec.edelivery.smp.data.ui.ServiceResultProperties;
import eu.europa.ec.edelivery.smp.exceptions.BadRequestException;
import eu.europa.ec.edelivery.smp.exceptions.ErrorMessageArgument;
import eu.europa.ec.edelivery.smp.exceptions.ErrorMessageType;
import eu.europa.ec.edelivery.smp.exceptions.HarmonyPropertyCustodyException;
import eu.europa.ec.edelivery.smp.exceptions.HarmonyPropertyLockedException;
import eu.europa.ec.edelivery.smp.exceptions.SMPRuntimeException;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import eu.europa.ec.edelivery.smp.services.SMPExceptionLanguageService;
import eu.europa.ec.edelivery.smp.utils.LocaleUtils;
import eu.europa.ec.edelivery.smp.utils.PropertyUtils;
import org.apache.commons.lang3.Strings;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.io.File;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.SMP_CLUSTER_ENABLED;
import static eu.europa.ec.edelivery.smp.cron.CronTriggerConfig.TRIGGER_BEAN_PROPERTY_REFRESH;
import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.apache.commons.lang3.time.DateFormatUtils.ISO_8601_EXTENDED_DATETIME_FORMAT;

/**
 * UI property services
 *
 * @author Joze Rihtarsic
 * @since 4.2
 */
@Service
public class UIPropertyService {
    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(UIPropertyService.class);

    /** Why the console may not operate on a property, as the response carries it to the dialog. */
    static final String REFUSED_LOCKED = "LOCKED";
    static final String REFUSED_CUSTODY = "CUSTODY";
    static final String REFUSED_NO_STORE_ROW = "NO_STORE_ROW";

    /**
     * The custody set of each door. An edit refuses only the rows that hold the provisioning
     * decision: their values open artifacts on disk, so a value changed on its own would only surface
     * as a store that no longer opens, at the next start, while re-pointing a store coordinate is a
     * legitimate change. A reset refuses every provisioned row: those rows pin the installation to
     * the files and formats it actually uses, and deleting a state pin is never a meaningful operation.
     */
    private static final Set<String> EDIT_CUSTODY_ROWS = HarmonySecurityMaterialProvisioner.SECURITY_ROW_PROPERTIES;
    private static final Set<String> RESET_CUSTODY_ROWS = HarmonySecurityMaterialProvisioner.PROVISIONED_ROW_PROPERTIES;

    ConfigurationDao configurationDao;
    final SMPDynamicCronTrigger refreshPropertiesTrigger;
    final SMPExceptionLanguageService smpExceptionLanguageService;

    public UIPropertyService(ConfigurationDao configurationDao,
                             @Qualifier(TRIGGER_BEAN_PROPERTY_REFRESH) SMPDynamicCronTrigger refreshPropertiesTrigger,
                             SMPExceptionLanguageService smpExceptionLanguageService) {
        this.smpExceptionLanguageService = smpExceptionLanguageService;
        this.configurationDao = configurationDao;
        this.refreshPropertiesTrigger = refreshPropertiesTrigger;
    }

    /**
     * Method returns system properties for the given page and filter. If vault is enabled, and vault write is disabled,
     * skip secret properties as they can not be changed/managed via UI.
     *
     * @param page   (page number, if -1 return all)
     * @param pageSize  (page size, if -1 return all)
     * @param sortField (sort field, can be null or empty)
     * @param sortOrder (sort order ASC or DESC)
     * @param filterByProperty filter by property name, case insensitive, can be null or empty
     * @return ServiceResultProperties with list of PropertyRO for the givan page and filter
     */
    public ServiceResultProperties getTableList(int page, int pageSize,
                                                String sortField,
                                                String sortOrder, String filterByProperty) {

        LOG.debug("Get properties for page [{}], pageSize [{}] and filter [{}]", page, pageSize, filterByProperty);
        // if vault is enabled, but write is disabled, skip vault properties as they can not be changed/managed via UI
        boolean skipSecretProperty = configurationDao.isVaultEnabled() && !configurationDao.isVaultWriteEnabled();
        List<SMPPropertyEnum> filteredProperties = Arrays.stream(SMPPropertyEnum.values())
                .filter(prop -> !(prop.isEncrypted() && skipSecretProperty)
                        && (isBlank(filterByProperty) || Strings.CI.contains(prop.getProperty(), filterByProperty))
                )
                .toList();
        Map<String, DBConfiguration> changedProps = configurationDao.getPendingUpdateProperties().stream()
                .collect(Collectors.toMap(DBConfiguration::getProperty, Function.identity()));
        // which properties the console owns a row for, so the page offers Reset only where it applies
        Set<String> storedProperties = configurationDao.getStoredPropertyNames();

        List<PropertyRO> properties = filteredProperties.stream()
                .skip(page < 0 ? 0 : page * (long) pageSize)
                .limit(pageSize < 0 ? SMPPropertyEnum.values().length : pageSize)
                .map(prop -> createProperty(prop, changedProps, storedProperties))
                .toList();

        ServiceResultProperties result = new ServiceResultProperties();
        result.getServiceEntities().addAll(properties);
        result.setCount((long) filteredProperties.size());
        result.setPage(page);
        result.setPageSize(pageSize);
        result.setFilter(filterByProperty);
        result.setServerRestartNeeded(configurationDao.isServerRestartNeeded());
        // in a cluster, tell the operator when UI edits reach the other nodes
        if (Boolean.TRUE.equals(configurationDao.getPropertyValue(SMP_CLUSTER_ENABLED))) {
            result.setClusterRefreshDate(refreshPropertiesTrigger.getNextExecutionDate());
        }
        return result;
    }

    public PropertyRO createProperty(SMPPropertyEnum propertyType, Map<String, DBConfiguration> changedProps,
                                     Set<String> storedProperties) {

        PropertyRO property = new PropertyRO(propertyType.getProperty(),
                propertyType.isEncrypted()? PropertyUtils.MASKED_VALUE :configurationDao.getCachedProperty(propertyType),
                propertyType.getPropertyType().name(),
                propertyType.getDesc());

        property.setEncrypted(propertyType.isEncrypted());
        property.setRestartNeeded(propertyType.isRestartNeeded());
        property.setMandatory(propertyType.isMandatory());
        property.setValuePattern(property.getValuePattern());
        // there is something to reset only where the console owns a row
        boolean hasStoreRow = storedProperties.contains(propertyType.getProperty());
        property.setHasStoreRow(hasStoreRow);

        // an operator or platform environment feed makes the property read-only in the console
        Optional<Feed> lock = configurationDao.getOperatorProvenance(propertyType);
        // the rules the two doors apply, projected so the dialog offers only what the server admits
        property.setEditRefusedReason(refusal(propertyType, EDIT_CUSTODY_ROWS, lock)
                .map(Refusal::reason).orElse(null));
        property.setResetRefusedReason(refusal(propertyType, RESET_CUSTODY_ROWS, lock)
                .map(Refusal::reason).orElse(hasStoreRow ? null : REFUSED_NO_STORE_ROW));
        if (lock.isPresent()) {
            property.setLocked(true);
            property.setLockedByChannel(lock.get().channel().name());
            property.setLockedByVariable(lock.get().variableName());
            // a locked property is never pending: env wins, a stored edit can never be applied over it
            return property;
        }

        if (changedProps.containsKey(property.getProperty())) {
            String newVal = changedProps.get(propertyType.getProperty()).getValue();
            if (!Strings.CI.equals(newVal, property.getValue())) {
                // a pending secret is shown as pending, never as the representation the store holds
                property.setNewValue(propertyType.isEncrypted() ? PropertyUtils.MASKED_VALUE : newVal);
                property.setUpdateDate(refreshPropertiesTrigger.getNextExecutionDate());
            } else {
                LOG.debug("Property [{}] has newer update time, but it has the same value as the current value!", propertyType);
            }
        }
        return property;
    }

    /**
     * Applies a batch of property edits, all of them or none. Every entry is checked before the first
     * write: an unknown property name and a property the environment provides are both refused, and
     * the refusal aborts the whole batch. Applying the rest and dropping the refused entry would
     * report a success the caller never asked for and hide a takeover the operator must see.
     * A rebuild that fails after the batch committed answers this request with that failure while
     * the stored change stands: the peers converge at their next poll and this node at its own.
     */
    public void updatePropertyList(List<PropertyRO> properties) {
        for (PropertyRO property : properties) {
            requireWritable(property.getProperty(), EDIT_CUSTODY_ROWS);
        }
        Map<String, String> validatedValues = new LinkedHashMap<>();
        for (PropertyRO property : properties) {
            validatedValues.put(property.getProperty(), property.getValue());
        }
        configurationDao.setPropertiesToDatabase(validatedValues);
        // the editing node applies the change locally and immediately, also in cluster mode. The
        // batch committed in the call above, so this rebuild publishes the durable result
        configurationDao.reloadPropertiesFromDatabase();
        if (Boolean.TRUE.equals(configurationDao.getPropertyValue(SMP_CLUSTER_ENABLED))) {
            LOG.info("Properties applied locally. Other cluster nodes refresh at: [{}]",
                    ISO_8601_EXTENDED_DATETIME_FORMAT.format(refreshPropertiesTrigger.getNextExecutionDate()));
        }
    }

    /**
     * Resets a property to the configuration sources below the console: deletes its store row so the
     * property falls to the catalog or factory default. The editing node applies the change locally
     * and immediately. Peers pick the deletion up at the next refresh.
     * A property the environment provides is refused rather than reset: the way to give
     * it back to the console is to remove the variable.
     */
    public void resetProperty(String propertyName) {
        SMPPropertyEnum propertyEnum = requireWritable(propertyName, RESET_CUSTODY_ROWS);
        configurationDao.deletePropertyFromDatabase(propertyEnum);
        // apply locally and immediately, also in cluster mode. The deletion committed in the call
        // above, so this rebuild publishes the durable result
        configurationDao.reloadPropertiesFromDatabase();
        if (propertyEnum.isRestartNeeded()) {
            LOG.warn("Property [{}] was reset. A server restart is needed for the change to fully apply", propertyName);
        }
        if (Boolean.TRUE.equals(configurationDao.getPropertyValue(SMP_CLUSTER_ENABLED))) {
            LOG.info("Property [{}] reset applied locally. Other cluster nodes refresh at: [{}]",
                    propertyName, ISO_8601_EXTENDED_DATETIME_FORMAT.format(refreshPropertiesTrigger.getNextExecutionDate()));
        }
    }

    /**
     * The property this name refers to, when the console may write it through the calling door. An
     * unknown name is answered with the native unknown-property error, a property the environment
     * provides with the conflict the client renders as a lock, and a property in the door's custody
     * set with the custody conflict. The doors differ in that set only.
     */
    private SMPPropertyEnum requireWritable(String propertyName, Set<String> custodyRows) {
        SMPPropertyEnum property = SMPPropertyEnum.getByProperty(propertyName)
                .orElseThrow(() -> new BadRequestException(ErrorMessageType.INVALID_PROPERTY_UNKNOWN)
                        .addParam(ErrorMessageArgument.PROPERTY_NAME, propertyName));
        Optional<Refusal> refusal = refusal(property, custodyRows, configurationDao.getOperatorProvenance(property));
        if (refusal.isPresent()) {
            if (REFUSED_LOCKED.equals(refusal.get().reason())) {
                Feed feed = refusal.get().feed();
                throw new HarmonyPropertyLockedException(propertyName, feed.channel().name(), feed.variableName());
            }
            throw new HarmonyPropertyCustodyException(propertyName);
        }
        return property;
    }

    /** One refusal of a door: the reason the response carries, and the feed behind a lock. */
    private record Refusal(String reason, Feed feed) {
    }

    /**
     * Why one door refuses the property, or empty when the door is open: the door's custody set
     * first, then the environment feed above the store. A row a variable declares and the door
     * keeps under custody answers custody, because changing it takes matching material beside the
     * new value. The write doors throw on it and the property projection shows it, from this one
     * decision.
     */
    private static Optional<Refusal> refusal(SMPPropertyEnum property, Set<String> custodyRows, Optional<Feed> lock) {
        if (custodyRows.contains(property.getProperty())) {
            return Optional.of(new Refusal(REFUSED_CUSTODY, null));
        }
        if (lock.isPresent()) {
            return Optional.of(new Refusal(REFUSED_LOCKED, lock.get()));
        }
        return Optional.empty();
    }

    public PropertyValidationRO validateProperty(PropertyRO propertyRO) {
        LOG.info("Validate property: [{}]", propertyRO.getProperty());
        PropertyValidationRO propertyValidationRO = new PropertyValidationRO();
        propertyValidationRO.setProperty(propertyRO.getProperty());
        propertyValidationRO.setValue(propertyRO.getValue());

        Optional<SMPPropertyEnum> optPropertyEnum = SMPPropertyEnum.getByProperty(propertyRO.getProperty());
        if (optPropertyEnum.isEmpty()) {
            LOG.warn("Property: [{}] is not SMP property!", propertyRO.getProperty());
            ErrorMessageType msg = ErrorMessageType.INVALID_PROPERTY_UNKNOWN;
            propertyValidationRO.setMessageCode(msg.getMessageCode());
            propertyValidationRO.setPropertyValid(false);
            propertyValidationRO.setErrorMessage(msg.getMessageTranslation(Map.of(ErrorMessageArgument.PROPERTY_NAME, propertyRO.getProperty())));
            return propertyValidationRO;
        }
        SMPPropertyEnum propertyEnum = optPropertyEnum.get();
        if (isBlank(propertyRO.getValue()) && propertyEnum.isMandatory()) {
            LOG.warn("Mandatory Property: [{}] must not be blank!", propertyRO.getProperty());
            ErrorMessageType msg = ErrorMessageType.INVALID_PROPERTY_MISSING;
            propertyValidationRO.setMessageCode(msg.getMessageCode());
            propertyValidationRO.setPropertyValid(false);
            propertyValidationRO.setErrorMessage(msg.getMessageTranslation(Map.of(ErrorMessageArgument.PROPERTY_NAME, propertyRO.getProperty())));
            return propertyValidationRO;
        }

        // try to parse value
        try {
            File confDir = Paths.get(SMPEnvironmentProperties.getInstance().getEnvPropertyValue(SMPEnvPropertyEnum.SECURITY_FOLDER)).toFile();
            PropertyUtils.parseProperty(propertyEnum, propertyRO.getValue(), confDir);
        } catch (SMPRuntimeException ex) {
            String currentLocale = LocaleUtils.getCurrentLocale();
            String message = smpExceptionLanguageService.getMessageTranslation(ex.getMessageCode(), ex.getMessageArgs(), currentLocale);
            propertyValidationRO.setErrorMessage(message);
            propertyValidationRO.setPropertyValid(false);
            propertyValidationRO.setMessageCode(ex.getMessageCode());
            return propertyValidationRO;
        }

        propertyValidationRO.setPropertyValid(true);
        return propertyValidationRO;
    }
}
