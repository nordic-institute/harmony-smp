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

import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.cron.SMPDynamicCronTrigger;
import eu.europa.ec.edelivery.smp.data.model.DBConfiguration;
import eu.europa.ec.edelivery.smp.data.ui.PropertyRO;
import eu.europa.ec.edelivery.smp.data.ui.PropertyValidationRO;
import eu.europa.ec.edelivery.smp.data.ui.ServiceResultProperties;
import eu.europa.ec.edelivery.smp.services.AbstractServiceIntegrationTest;
import org.apache.commons.lang3.Strings;
import org.hamcrest.CoreMatchers;
import org.hamcrest.MatcherAssert;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.context.ContextConfiguration;

import java.util.Collections;
import java.util.Map;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.HTTP_HSTS_MAX_AGE;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.SMP_CLUSTER_ENABLED;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.SMP_PROPERTY_REFRESH_CRON;
import static eu.europa.ec.edelivery.smp.cron.CronTriggerConfig.TRIGGER_BEAN_PROPERTY_REFRESH;
import static org.junit.jupiter.api.Assertions.*;


@ContextConfiguration(classes = {UIPropertyService.class})
class UIPropertyServiceIntegrationTest extends AbstractServiceIntegrationTest {

    @Autowired
    protected UIPropertyService testInstance;
    @Autowired
    @Qualifier(TRIGGER_BEAN_PROPERTY_REFRESH)
    SMPDynamicCronTrigger refreshPropertiesTrigger;


    @Test
    void getTableListAll() {

        //when
        ServiceResultProperties res = testInstance.getTableList(-1, -1, null, null, null);
        // then
        assertNotNull(res);
        assertEquals(SMPPropertyEnum.values().length, res.getCount().intValue());
        assertEquals(-1, res.getPage().intValue());
        assertEquals(-1, res.getPageSize().intValue());
        assertEquals(SMPPropertyEnum.values().length, res.getServiceEntities().size());
        assertNull(res.getFilter());
    }

    @Test
    void getTableListFilterByCas() {

        //when
        String filter = ".cas";
        ServiceResultProperties res = testInstance.getTableList(-1, -1, null, null, filter);
        // then
        assertNotNull(res);
        assertTrue(res.getCount().intValue() < SMPPropertyEnum.values().length);
        assertEquals(-1, res.getPage().intValue());
        assertEquals(-1, res.getPageSize().intValue());
        for (PropertyRO propertyRO : res.getServiceEntities()) {
            assertTrue(Strings.CI.contains(propertyRO.getProperty(), filter));
        }
        assertEquals(filter, res.getFilter());
    }

    @Test
    void createPropertyPendingToUpdate() {
        SMPPropertyEnum propertyType = SMP_PROPERTY_REFRESH_CRON;
        DBConfiguration dbConfiguration = new DBConfiguration();
        dbConfiguration.setProperty(propertyType.getProperty());
        dbConfiguration.setValue("1 1 * * * *");

        Map<String, DBConfiguration> dbProperties = Collections.singletonMap(propertyType.getProperty(), dbConfiguration);
        PropertyRO propertyRO = testInstance.createProperty(propertyType, dbProperties,
                configurationDao.getStoredPropertyNames());

        assertEquals(dbConfiguration.getProperty(), propertyRO.getProperty());
        assertEquals(propertyType.getDesc(), propertyRO.getDesc());
        assertEquals(configurationDao.getCachedProperty(propertyType), propertyRO.getValue());

        assertEquals(dbConfiguration.getValue(), propertyRO.getNewValue());
        assertEquals(refreshPropertiesTrigger.getNextExecutionDate(), propertyRO.getUpdateDate());

        assertEquals(propertyType.isEncrypted(), propertyRO.isEncrypted());
        assertEquals(propertyType.isMandatory(), propertyRO.isMandatory());
        assertEquals(propertyType.isRestartNeeded(), propertyRO.isRestartNeeded());
    }

    @Test
    void resetDeletesTheStoreRowSoThePropertyFallsToItsDefault() {
        SMPPropertyEnum propertyType = SMP_PROPERTY_REFRESH_CRON;
        configurationDao.setPropertyToDatabase(propertyType.getProperty(), "3 1 * * * *");
        configurationDao.reloadPropertiesFromDatabase();
        assertTrue(configurationDao.getStoredPropertyNames().contains(propertyType.getProperty()));

        testInstance.resetProperty(propertyType.getProperty());

        assertFalse(configurationDao.getStoredPropertyNames().contains(propertyType.getProperty()));
        assertEquals(propertyType.getDefValue(), configurationDao.getCachedProperty(propertyType));
    }

    @Test
    void aResetOfAValueTheNodeStartedOnAsksForARestart() {
        SMPPropertyEnum propertyType = HTTP_HSTS_MAX_AGE;
        configurationDao.setPropertyToDatabase(propertyType.getProperty(), "600");
        startNodeOnTheStoredConfiguration();
        assertFalse(isRestartAsked(), "a node started on the stored value asks for no restart");

        testInstance.resetProperty(propertyType.getProperty());

        assertEquals(propertyType.getDefValue(), configurationDao.getCachedProperty(propertyType));
        assertTrue(isRestartAsked(), "the node still runs on the value it started with");
    }

    @Test
    void aPeerThatAppliesAResetAtItsRefreshAsksForARestart() {
        SMPPropertyEnum propertyType = HTTP_HSTS_MAX_AGE;
        configurationDao.setPropertyToDatabase(propertyType.getProperty(), "600");
        startNodeOnTheStoredConfiguration();
        assertFalse(isRestartAsked(), "a node started on the stored value asks for no restart");

        // another node resets the property, and this one meets the deletion at its refresh
        configurationDao.deletePropertyFromDatabase(propertyType);
        configurationDao.refreshProperties();

        assertEquals(propertyType.getDefValue(), configurationDao.getCachedProperty(propertyType));
        assertTrue(isRestartAsked(), "the peer still runs on the value it started with");
    }

    @Test
    void anEditAnotherNodeCommittedAsksForARestartBeforeThisNodeRefreshes() {
        SMPPropertyEnum propertyType = HTTP_HSTS_MAX_AGE;
        startNodeOnTheStoredConfiguration();
        assertFalse(isRestartAsked(), "a node that just started asks for no restart");

        // the row another node wrote is in the shared store, and this node has not published it
        configurationDao.setPropertyToDatabase(propertyType.getProperty(), "600");

        assertEquals(propertyType.getDefValue(), configurationDao.getCachedProperty(propertyType));
        assertTrue(isRestartAsked(), "the row alone asks for the restart");
    }

    /** The estate empties the store before each case, so a case publishes it before the start. */
    private void startNodeOnTheStoredConfiguration() {
        configurationDao.reloadPropertiesFromDatabase();
        configurationDao.contextRefreshedEvent();
    }

    private boolean isRestartAsked() {
        return testInstance.getTableList(-1, -1, null, null, null).isServerRestartNeeded();
    }

    @Test
    void updatePropertyList() {
        configurationDao.setPropertyToDatabase(SMP_PROPERTY_REFRESH_CRON.getProperty(), SMP_PROPERTY_REFRESH_CRON.getDefValue());
        // set non cluster - to enable instant refresh
        configurationDao.setPropertyToDatabase(SMP_CLUSTER_ENABLED.getProperty(), "false");
        configurationDao.reloadPropertiesFromDatabase();

        SMPPropertyEnum propertyType = SMP_PROPERTY_REFRESH_CRON;
        String value = "2 1 * * * *";
        PropertyRO propertyRO = new PropertyRO(propertyType.getProperty(), value);
        assertNotEquals(value, configurationDao.getCachedProperty(propertyType));

        testInstance.updatePropertyList(Collections.singletonList(propertyRO));
        assertEquals(value, configurationDao.getCachedProperty(propertyType));
    }

    @Test
    void validatePropertyNotExists() {
        String propertyName = "DoesNotExist";
        String propertyValue = "DoesNotExistValue";
        PropertyRO property = new PropertyRO(propertyName, propertyValue);

        PropertyValidationRO result = testInstance.validateProperty(property);
        assertNotNull(result);
        assertEquals(propertyName, result.getProperty());
        assertEquals(propertyValue, result.getValue());
        assertFalse(result.isPropertyValid());
        assertEquals("error.invalid.property.unknown", result.getErrorMessageCode());
        MatcherAssert.assertThat(result.getErrorMessage(), CoreMatchers.containsString("Property [" + propertyName + "] is not SMP property!"));
    }

    @Test
    void validatePropertyInvalidValue() {
        String propertyName = SMPPropertyEnum.ACCESS_TOKEN_FAIL_DELAY.getProperty();
        String propertyValue = "NotANumber";
        PropertyRO property = new PropertyRO(propertyName, propertyValue);

        PropertyValidationRO result = testInstance.validateProperty(property);
        assertNotNull(result);
        assertEquals(propertyName, result.getProperty());
        assertEquals(propertyValue, result.getValue());
        assertFalse(result.isPropertyValid());
        assertEquals("error.configuration.property", result.getErrorMessageCode());
        MatcherAssert.assertThat(result.getErrorMessage(), CoreMatchers.containsString("has error"));
    }

    @Test
    void validatePropertyOK() {
        String propertyName = SMPPropertyEnum.ACCESS_TOKEN_FAIL_DELAY.getProperty();
        String propertyValue = "1223232";
        PropertyRO property = new PropertyRO(propertyName, propertyValue);

        PropertyValidationRO result = testInstance.validateProperty(property);
        assertNotNull(result);
        assertEquals(propertyName, result.getProperty());
        assertEquals(propertyValue, result.getValue());
        assertTrue(result.isPropertyValid());
        assertNull(result.getErrorMessage());
    }

}
