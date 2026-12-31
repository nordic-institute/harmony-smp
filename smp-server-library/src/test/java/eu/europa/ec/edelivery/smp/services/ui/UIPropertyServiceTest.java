package eu.europa.ec.edelivery.smp.services.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Channel;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Feed;
import eu.europa.ec.edelivery.smp.cron.SMPDynamicCronTrigger;
import eu.europa.ec.edelivery.smp.data.dao.ConfigurationDao;
import eu.europa.ec.edelivery.smp.data.model.DBConfiguration;
import eu.europa.ec.edelivery.smp.data.ui.PropertyRO;
import eu.europa.ec.edelivery.smp.data.ui.ServiceResultProperties;
import eu.europa.ec.edelivery.smp.exceptions.BadRequestException;
import eu.europa.ec.edelivery.smp.exceptions.HarmonyPropertyCustodyException;
import eu.europa.ec.edelivery.smp.exceptions.HarmonyPropertyLockedException;
import eu.europa.ec.edelivery.smp.services.SMPExceptionLanguageService;
import eu.europa.ec.edelivery.smp.utils.PropertyUtils;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UIPropertyServiceTest {

    private static final SMPPropertyEnum EDITABLE = SMPPropertyEnum.SMP_INSTANCE_NAME;
    private static final SMPPropertyEnum ANOTHER_EDITABLE = SMPPropertyEnum.HTTP_PROXY_USER;
    private static final SMPPropertyEnum ENCRYPTED = SMPPropertyEnum.HTTP_PROXY_PASSWORD;
    private static final SMPPropertyEnum CUSTODY = SMPPropertyEnum.KEYSTORE_PASSWORD;
    private static final SMPPropertyEnum COORDINATE = SMPPropertyEnum.KEYSTORE_TYPE;
    private static final String UNKNOWN_PROPERTY = "not.an.smp.property";
    private static final String STORED_SECRET_REPRESENTATION = "stored-ciphertext-of-the-secret==";

    private final ConfigurationDao configurationDao = mock(ConfigurationDao.class);
    private final SMPDynamicCronTrigger refreshTrigger = mock(SMPDynamicCronTrigger.class);
    private final SMPExceptionLanguageService languageService = mock(SMPExceptionLanguageService.class);
    private final UIPropertyService service =
            new UIPropertyService(configurationDao, refreshTrigger, languageService);

    @Test
    void anEnvironmentProvidedPropertyIsReadOnlyAndNeverPending() {
        when(configurationDao.getCachedProperty(EDITABLE)).thenReturn("EnvName");
        when(configurationDao.getOperatorProvenance(EDITABLE))
                .thenReturn(Optional.of(new Feed(Channel.OPERATOR, "HARMONY_INSTANCE_NAME", "EnvName")));

        // a differing stored row would normally render as pending: the lock must suppress it, since
        // an edit below the environment can never become the effective value
        PropertyRO property = service.createProperty(EDITABLE,
                Map.of(EDITABLE.getProperty(), row(EDITABLE.getProperty(), "ConsoleName")), Set.of());

        assertTrue(property.isLocked());
        assertEquals("OPERATOR", property.getLockedByChannel());
        assertEquals("HARMONY_INSTANCE_NAME", property.getLockedByVariable());
        assertEquals("EnvName", property.getValue());
        assertNull(property.getNewValue());
        assertNull(property.getUpdateDate());
    }

    @Test
    void anEditablePropertyStillShowsItsPendingChange() {
        when(configurationDao.getCachedProperty(EDITABLE)).thenReturn("CurrentName");
        when(configurationDao.getOperatorProvenance(EDITABLE)).thenReturn(Optional.empty());
        when(refreshTrigger.getNextExecutionDate()).thenReturn(new Date(0));

        PropertyRO property = service.createProperty(EDITABLE,
                Map.of(EDITABLE.getProperty(), row(EDITABLE.getProperty(), "PendingName")), Set.of());

        assertFalse(property.isLocked());
        assertNull(property.getLockedByChannel());
        assertEquals("PendingName", property.getNewValue());
        assertEquals(new Date(0), property.getUpdateDate());
    }

    @Test
    void aRawEnvironmentLockNamesTheVariableTheOperatorSet() {
        when(configurationDao.getCachedProperty(EDITABLE)).thenReturn("RawName");
        when(configurationDao.getOperatorProvenance(EDITABLE))
                .thenReturn(Optional.of(new Feed(Channel.RAW, "SMP_INSTANCE_NAME", "RawName")));

        PropertyRO property = service.createProperty(EDITABLE, Map.of(), Set.of());

        assertTrue(property.isLocked());
        assertEquals("RAW", property.getLockedByChannel());
        assertEquals("SMP_INSTANCE_NAME", property.getLockedByVariable());
    }

    @Test
    void onlyAPropertyTheConsoleOwnsARowForOffersAReset() {
        when(configurationDao.getOperatorProvenance(any())).thenReturn(Optional.empty());

        assertTrue(service.createProperty(EDITABLE, Map.of(), Set.of(EDITABLE.getProperty())).isHasStoreRow());
        assertFalse(service.createProperty(EDITABLE, Map.of(), Set.of()).isHasStoreRow());
    }

    @Test
    void theProjectionTellsTheDialogWhyEachDoorRefusesTheProperty() {
        // the same rules the two doors apply, projected per class so the dialog offers only what
        // the server admits: a lock closes both doors, a security row closes both for custody, a
        // provisioned coordinate stays editable but is never reset, and an ordinary property is
        // reset only where a row exists
        when(configurationDao.getOperatorProvenance(any())).thenReturn(Optional.empty());
        when(configurationDao.getOperatorProvenance(EDITABLE))
                .thenReturn(Optional.of(new Feed(Channel.OPERATOR, "HARMONY_INSTANCE_NAME", "EnvName")));

        PropertyRO locked = service.createProperty(EDITABLE, Map.of(), Set.of(EDITABLE.getProperty()));
        PropertyRO custody = service.createProperty(CUSTODY, Map.of(), Set.of(CUSTODY.getProperty()));
        PropertyRO coordinate = service.createProperty(COORDINATE, Map.of(), Set.of(COORDINATE.getProperty()));
        PropertyRO ordinaryWithRow = service.createProperty(ANOTHER_EDITABLE, Map.of(), Set.of(ANOTHER_EDITABLE.getProperty()));
        PropertyRO ordinaryWithoutRow = service.createProperty(ANOTHER_EDITABLE, Map.of(), Set.of());

        assertEquals(UIPropertyService.REFUSED_LOCKED, locked.getEditRefusedReason());
        assertEquals(UIPropertyService.REFUSED_LOCKED, locked.getResetRefusedReason());
        assertEquals(UIPropertyService.REFUSED_CUSTODY, custody.getEditRefusedReason());
        assertEquals(UIPropertyService.REFUSED_CUSTODY, custody.getResetRefusedReason());
        assertNull(coordinate.getEditRefusedReason());
        assertEquals(UIPropertyService.REFUSED_CUSTODY, coordinate.getResetRefusedReason());
        assertNull(ordinaryWithRow.getEditRefusedReason());
        assertNull(ordinaryWithRow.getResetRefusedReason());
        assertNull(ordinaryWithoutRow.getEditRefusedReason());
        assertEquals(UIPropertyService.REFUSED_NO_STORE_ROW, ordinaryWithoutRow.getResetRefusedReason());
    }

    @Test
    void aPendingSecretIsShownAsPendingAndNeverAsTheRepresentationTheStoreHolds() throws Exception {
        when(configurationDao.getOperatorProvenance(ENCRYPTED)).thenReturn(Optional.empty());
        when(refreshTrigger.getNextExecutionDate()).thenReturn(new Date(0));

        PropertyRO property = service.createProperty(ENCRYPTED,
                Map.of(ENCRYPTED.getProperty(), row(ENCRYPTED.getProperty(), STORED_SECRET_REPRESENTATION)), Set.of());
        String serialized = new ObjectMapper().writeValueAsString(property);

        assertEquals(PropertyUtils.MASKED_VALUE, property.getNewValue());
        assertEquals(new Date(0), property.getUpdateDate(), "the pending indication stays");
        assertFalse(serialized.contains(STORED_SECRET_REPRESENTATION),
                "the stored representation must not leave the server, got " + serialized);
    }

    /**
     * A custody row a variable declares is locked by that variable and held for custody: the row
     * names its channel and variable, both doors answer custody, because changing it takes the
     * matching store beside the new value, and a write meets the custody refusal with nothing
     * written.
     */
    @Test
    void aDeclaredCustodyRowIsLockedAndAnswersCustodyAtBothDoors() {
        when(configurationDao.getOperatorProvenance(CUSTODY))
                .thenReturn(Optional.of(new Feed(Channel.OPERATOR, "HARMONY_IDENTITY_KEYSTORE_PASSWORD", "declared")));

        PropertyRO property = service.createProperty(CUSTODY, Map.of(), Set.of(CUSTODY.getProperty()));

        assertTrue(property.isLocked());
        assertEquals("OPERATOR", property.getLockedByChannel());
        assertEquals("HARMONY_IDENTITY_KEYSTORE_PASSWORD", property.getLockedByVariable());
        assertEquals(UIPropertyService.REFUSED_CUSTODY, property.getEditRefusedReason());
        assertEquals(UIPropertyService.REFUSED_CUSTODY, property.getResetRefusedReason());

        assertThrows(HarmonyPropertyCustodyException.class,
                () -> service.updatePropertyList(List.of(new PropertyRO(CUSTODY.getProperty(), "new-password"))));
        verify(configurationDao, never()).setPropertiesToDatabase(any());
        verify(configurationDao, never()).reloadPropertiesFromDatabase();
    }

    @Test
    void anEditIsAppliedLocallyAndAtOnceEvenInACluster() {
        when(configurationDao.getOperatorProvenance(any())).thenReturn(Optional.empty());
        when(configurationDao.getPropertyValue(SMPPropertyEnum.SMP_CLUSTER_ENABLED)).thenReturn(Boolean.TRUE);
        when(refreshTrigger.getNextExecutionDate()).thenReturn(new Date(0));

        service.updatePropertyList(List.of(new PropertyRO(EDITABLE.getProperty(), "MyInstance")));

        verify(configurationDao).setPropertiesToDatabase(Map.of(EDITABLE.getProperty(), "MyInstance"));
        verify(configurationDao).reloadPropertiesFromDatabase();
    }

    @Test
    void aClusterReportsWhenTheOtherNodesPickTheEditUp() {
        Date nextRefresh = new Date(0);
        when(configurationDao.getPendingUpdateProperties()).thenReturn(List.of());
        when(configurationDao.getStoredPropertyNames()).thenReturn(Set.of());
        when(configurationDao.getOperatorProvenance(any())).thenReturn(Optional.empty());
        when(configurationDao.getPropertyValue(SMPPropertyEnum.SMP_CLUSTER_ENABLED)).thenReturn(Boolean.TRUE);
        when(refreshTrigger.getNextExecutionDate()).thenReturn(nextRefresh);

        ServiceResultProperties result = service.getTableList(0, 1, null, null, null);

        assertEquals(nextRefresh, result.getClusterRefreshDate());
    }

    @Test
    void aSingleNodeHasNoRefreshDateToReport() {
        when(configurationDao.getPendingUpdateProperties()).thenReturn(List.of());
        when(configurationDao.getStoredPropertyNames()).thenReturn(Set.of());
        when(configurationDao.getOperatorProvenance(any())).thenReturn(Optional.empty());
        when(configurationDao.getPropertyValue(SMPPropertyEnum.SMP_CLUSTER_ENABLED)).thenReturn(Boolean.FALSE);

        ServiceResultProperties result = service.getTableList(0, 1, null, null, null);

        assertNull(result.getClusterRefreshDate());
    }

    @Test
    void writingAnEnvironmentProvidedPropertyIsRefusedWithTheFactsTheClientRenders() {
        when(configurationDao.getOperatorProvenance(EDITABLE))
                .thenReturn(Optional.of(new Feed(Channel.OPERATOR, "HARMONY_INSTANCE_NAME", "EnvName")));

        HarmonyPropertyLockedException refusal = assertThrows(HarmonyPropertyLockedException.class,
                () -> service.updatePropertyList(List.of(new PropertyRO(EDITABLE.getProperty(), "MyInstance"))));

        assertEquals(EDITABLE.getProperty(), refusal.getProperty());
        assertEquals("OPERATOR", refusal.getLockedByChannel());
        assertEquals("HARMONY_INSTANCE_NAME", refusal.getLockedByVariable());
        verify(configurationDao, never()).setPropertiesToDatabase(any());
        verify(configurationDao, never()).reloadPropertiesFromDatabase();
    }

    @Test
    void writingANameThatIsNotAPropertyIsRefused() {
        // the console cannot produce this, but an integrator working from a name that no longer
        // exists would otherwise be told the change succeeded
        assertThrows(BadRequestException.class,
                () -> service.updatePropertyList(List.of(new PropertyRO(UNKNOWN_PROPERTY, "value"))));

        verify(configurationDao, never()).setPropertiesToDatabase(any());
        verify(configurationDao, never()).reloadPropertiesFromDatabase();
    }

    @Test
    void oneRefusedEntryAbortsTheWholeBatchBeforeAnythingIsWritten() {
        // applying the rest and dropping the refused entry would report a success the caller never
        // asked for and hide the takeover the operator has to see
        when(configurationDao.getOperatorProvenance(EDITABLE)).thenReturn(Optional.empty());
        when(configurationDao.getOperatorProvenance(ANOTHER_EDITABLE))
                .thenReturn(Optional.of(new Feed(Channel.OPERATOR, "HARMONY_PROXY_USER", "env-user")));

        assertThrows(HarmonyPropertyLockedException.class, () -> service.updatePropertyList(List.of(
                new PropertyRO(EDITABLE.getProperty(), "MyInstance"),
                new PropertyRO(ANOTHER_EDITABLE.getProperty(), "console-user"))));

        verify(configurationDao, never()).setPropertiesToDatabase(any());
    }

    @Test
    void resettingAnEditablePropertyDeletesItsRowAndAppliesLocally() {
        when(configurationDao.getOperatorProvenance(EDITABLE)).thenReturn(Optional.empty());
        when(configurationDao.getPropertyValue(SMPPropertyEnum.SMP_CLUSTER_ENABLED)).thenReturn(Boolean.FALSE);

        service.resetProperty(EDITABLE.getProperty());

        verify(configurationDao).deletePropertyFromDatabase(EDITABLE);
        verify(configurationDao).reloadPropertiesFromDatabase();
    }

    @Test
    void resettingAnEnvironmentProvidedPropertyIsRefused() {
        // the way to give the property back to the console is to remove the variable
        when(configurationDao.getOperatorProvenance(EDITABLE))
                .thenReturn(Optional.of(new Feed(Channel.OPERATOR, "HARMONY_INSTANCE_NAME", "EnvName")));

        assertThrows(HarmonyPropertyLockedException.class, () -> service.resetProperty(EDITABLE.getProperty()));

        verify(configurationDao, never()).deletePropertyFromDatabase(any());
        verify(configurationDao, never()).reloadPropertiesFromDatabase();
    }

    @Test
    void writingASecurityMaterialPropertyIsRefusedForCustody() {
        // the row is the custody: re-encrypting the value alone leaves the store on disk opening
        // under the old password, which only surfaces at the next start
        when(configurationDao.getOperatorProvenance(CUSTODY)).thenReturn(Optional.empty());

        HarmonyPropertyCustodyException refusal = assertThrows(HarmonyPropertyCustodyException.class,
                () -> service.updatePropertyList(List.of(new PropertyRO(CUSTODY.getProperty(), "console-password"))));

        assertEquals(CUSTODY.getProperty(), refusal.getProperty());
        verify(configurationDao, never()).setPropertiesToDatabase(any());
        verify(configurationDao, never()).reloadPropertiesFromDatabase();
    }

    @Test
    void resettingASecurityMaterialPropertyIsRefusedForCustody() {
        // worse than the edit: a reset deletes the custody whole, and the boot check cannot see it
        when(configurationDao.getOperatorProvenance(CUSTODY)).thenReturn(Optional.empty());

        assertThrows(HarmonyPropertyCustodyException.class, () -> service.resetProperty(CUSTODY.getProperty()));

        verify(configurationDao, never()).deletePropertyFromDatabase(any());
        verify(configurationDao, never()).reloadPropertiesFromDatabase();
    }

    /** Re-pointing a store coordinate is the legitimate change: the edit door stays open for it. */
    @Test
    void writingAProvisionedCoordinateRowIsAllowed() {
        when(configurationDao.getOperatorProvenance(COORDINATE)).thenReturn(Optional.empty());
        when(configurationDao.getPropertyValue(SMPPropertyEnum.SMP_CLUSTER_ENABLED)).thenReturn(Boolean.FALSE);

        service.updatePropertyList(List.of(new PropertyRO(COORDINATE.getProperty(), "JKS")));

        verify(configurationDao).setPropertiesToDatabase(Map.of(COORDINATE.getProperty(), "JKS"));
    }

    /** Every provisioned row is a state pin of the installation: deleting one is never meaningful. */
    @Test
    void resettingAProvisionedCoordinateRowIsRefusedForCustody() {
        when(configurationDao.getOperatorProvenance(COORDINATE)).thenReturn(Optional.empty());

        HarmonyPropertyCustodyException refusal = assertThrows(HarmonyPropertyCustodyException.class,
                () -> service.resetProperty(COORDINATE.getProperty()));

        assertEquals(COORDINATE.getProperty(), refusal.getProperty());
        verify(configurationDao, never()).deletePropertyFromDatabase(any());
        verify(configurationDao, never()).reloadPropertiesFromDatabase();
    }

    @Test
    void resettingANameThatIsNotAPropertyIsRefused() {
        assertThrows(BadRequestException.class, () -> service.resetProperty(UNKNOWN_PROPERTY));

        verify(configurationDao, never()).deletePropertyFromDatabase(any());
        verify(configurationDao, never()).reloadPropertiesFromDatabase();
    }

    private static DBConfiguration row(String property, String value) {
        DBConfiguration configuration = new DBConfiguration();
        configuration.setProperty(property);
        configuration.setValue(value);
        return configuration;
    }
}
