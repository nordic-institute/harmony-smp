package eu.europa.ec.edelivery.smp.data.dao;

import eu.europa.ec.edelivery.smp.config.enums.SMPDomainPropertyEnum;
import eu.europa.ec.edelivery.smp.data.model.DBDomain;
import eu.europa.ec.edelivery.smp.data.model.DBDomainConfiguration;
import eu.europa.ec.edelivery.smp.data.ui.DomainPropertyRO;
import eu.europa.ec.edelivery.smp.data.ui.auth.SMPRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class DomainConfigurationDaoRolePreservationTest extends AbstractBaseDao {

    private static final SMPDomainPropertyEnum PROTECTED = SMPDomainPropertyEnum.SML_URL;
    private static final SMPDomainPropertyEnum ORDINARY = SMPDomainPropertyEnum.RESOURCE_SCH_REGEXP_MSG;
    private static final String ADMINISTRATOR_VALUE = "https://sml.administrator.example/manage";

    @Autowired
    private DomainConfigurationDao testInstance;

    private DBDomain domain;

    @BeforeEach
    void seedEveryRowAsTheSystemAdministrator() {
        testUtilsDao.clearData();
        testUtilsDao.createDomains();
        domain = testUtilsDao.getD1();
        List<DomainPropertyRO> everyRow = Arrays.stream(SMPDomainPropertyEnum.values())
                .map(property -> row(property, property == PROTECTED ? ADMINISTRATOR_VALUE : property.getDefValue()))
                .toList();
        testInstance.updateDomainPropertiesForRole(domain, everyRow, SMPRole.SYSTEM_ADMIN);
        assertEquals(ADMINISTRATOR_VALUE, stored(PROTECTED).getValue(), "the premise: the protected row holds a custom value");
    }

    @Test
    void aSaveWithoutTheProtectedRowsLeavesThemUntouched() {
        List<DomainPropertyRO> ordinaryRowsOnly = Arrays.stream(SMPDomainPropertyEnum.values())
                .filter(property -> !property.isSystemAdminOnly())
                .map(property -> row(property, property == ORDINARY ? "changed by the user" : property.getDefValue()))
                .toList();

        testInstance.updateDomainPropertiesForRole(domain, ordinaryRowsOnly, SMPRole.USER);

        assertEquals("changed by the user", stored(ORDINARY).getValue(), "the user's own change lands");
        for (SMPDomainPropertyEnum property : SMPDomainPropertyEnum.values()) {
            if (!property.isSystemAdminOnly()) {
                continue;
            }
            DBDomainConfiguration protectedRow = stored(property);
            assertEquals(property == PROTECTED ? ADMINISTRATOR_VALUE : property.getDefValue(), protectedRow.getValue(),
                    property.getProperty());
            assertFalse(protectedRow.isUseSystemDefault(), property.getProperty() + " keeps its flag");
        }
        assertEquals(SMPDomainPropertyEnum.values().length, testInstance.getDomainConfiguration(domain).size(),
                "no row of the domain is removed");
    }

    @Test
    void aProtectedRowNamedByAnOrdinaryUserDoesNotChange() {
        testInstance.updateDomainPropertiesForRole(domain,
                List.of(row(PROTECTED, "https://sml.user.example/manage")), SMPRole.USER);

        DBDomainConfiguration protectedRow = stored(PROTECTED);
        assertEquals(ADMINISTRATOR_VALUE, protectedRow.getValue());
        assertFalse(protectedRow.isUseSystemDefault());
    }

    @Test
    void theSystemAdministratorStillUpdatesAProtectedRow() {
        testInstance.updateDomainPropertiesForRole(domain,
                List.of(row(PROTECTED, "https://sml.administrator.example/moved")), SMPRole.SYSTEM_ADMIN);

        assertEquals("https://sml.administrator.example/moved", stored(PROTECTED).getValue());
    }

    private DBDomainConfiguration stored(SMPDomainPropertyEnum property) {
        DBDomainConfiguration row = testInstance.getDomainConfigurationForName(domain, property);
        assertNotNull(row, "the domain must hold a row for " + property.getProperty());
        return row;
    }

    private static DomainPropertyRO row(SMPDomainPropertyEnum property, String value) {
        DomainPropertyRO row = new DomainPropertyRO(property.getProperty(), value);
        row.setSystemDefault(false);
        return row;
    }
}
