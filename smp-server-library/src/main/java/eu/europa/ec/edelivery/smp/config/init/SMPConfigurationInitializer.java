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
package eu.europa.ec.edelivery.smp.config.init;

import eu.europa.ec.edelivery.smp.config.DatabaseProperties;
import eu.europa.ec.edelivery.smp.config.HarmonyConfigurationResolver;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.data.model.DBConfiguration;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import eu.europa.ec.edelivery.smp.utils.PropertyUtils;
import jakarta.persistence.EntityManager;
import org.apache.commons.lang3.StringUtils;

import java.time.OffsetDateTime;

/**
 * Reads and writes the DomiSMP configuration rows for the boot-time initializers: it answers the
 * effective value of a property before the configuration cache exists, and it is the writer the
 * keystore builders persist their result through.
 *
 * @author Joze Rihtarsic
 * @since 4.2
 */
public class SMPConfigurationInitializer implements SMPKeystoreConfBuilder.PropertySerializer {

    public static final SMPLogger LOG = SMPLoggerFactory.getLogger(SMPConfigurationInitializer.class);

    final DatabaseProperties properties;
    final EntityManager entityManager;
    final HarmonyProvenance provenance;

    public SMPConfigurationInitializer(EntityManager entityManager, HarmonyProvenance provenance) {
        this.entityManager = entityManager;
        this.provenance = provenance;
        this.properties = new DatabaseProperties(entityManager);
    }

    /**
     * The effective value of an init-time property, through the single resolution ladder. The floor
     * is the property's own factory default, the one the running ladder falls back to, so an
     * init-time question and a runtime question answer the same for the same rows.
     */
    public String getApplicationInitPropertyValue(final SMPPropertyEnum property) {
        return HarmonyConfigurationResolver.effectiveRawValue(property, properties, provenance, property.getDefValue());
    }

    public DatabaseProperties getProperties() {
        return properties;
    }

    /**
     * stores the property to the database. If the property value is already set in the properties, the update is skipped!
     *
     * @param property property name
     * @param value    property value
     */
    @Override
    public void storeProperty(final SMPPropertyEnum property, final String value) {
        String internalValue = StringUtils.trimToEmpty(value);

        LOG.debug("Store property [{}], value [{}]", property.getProperty(), PropertyUtils.getMaskedData(property.getProperty(), internalValue));
        if (properties.containsKey(property.getProperty())
                && StringUtils.equals(properties.getProperty(property.getProperty()), internalValue)) {
            LOG.debug("Property [{}] has already the same value! Skip database update!", property.getProperty());
            return;
        }

        properties.setProperty(property.getProperty(), internalValue);
        DBConfiguration cnt = createDBEntry(property.getProperty(), internalValue, property.getDesc());
        entityManager.merge(cnt);
    }

    /**
     * Create database entry for storing the  SMP configuration to the database table.
     *
     * @param key   property name
     * @param value property value
     * @param desc  property description
     * @return DBConfiguration entity
     */
    protected DBConfiguration createDBEntry(String key, String value, String desc) {
        DBConfiguration configuration = new DBConfiguration();
        configuration.setProperty(key);
        configuration.setDescription(desc);
        configuration.setValue(value);
        configuration.setCreatedOn(OffsetDateTime.now());
        configuration.setLastUpdatedOn(configuration.getCreatedOn());
        return configuration;
    }
}
