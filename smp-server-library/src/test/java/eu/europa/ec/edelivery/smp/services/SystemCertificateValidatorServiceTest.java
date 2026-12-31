/*-
 * #START_LICENSE#
 * smp-server-library
 * %%
 * Copyright (C) 2017 - 2025 European Commission | eDelivery | DomiSMP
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
package eu.europa.ec.edelivery.smp.services;

import eu.europa.ec.edelivery.smp.data.dao.DomainDao;
import eu.europa.ec.edelivery.smp.data.dao.PeriodicalAlertDao;
import eu.europa.ec.edelivery.smp.data.dao.UserDao;
import eu.europa.ec.edelivery.smp.data.enums.AlertScope;
import eu.europa.ec.edelivery.smp.data.enums.ApplicationRoleType;
import eu.europa.ec.edelivery.smp.data.model.DBDomain;
import eu.europa.ec.edelivery.smp.data.model.user.DBUser;
import eu.europa.ec.edelivery.smp.services.ui.UIKeystoreService;
import eu.europa.ec.edelivery.smp.services.ui.UITruststoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;

import static eu.europa.ec.edelivery.smp.data.enums.AlertScope.SYSTEM_KEYSTORE;
import static org.mockito.ArgumentMatchers.*;

@ExtendWith(MockitoExtension.class)
class SystemCertificateValidatorServiceTest {

    @Mock
    ConfigurationService configurationService;

    @Mock
    UIKeystoreService uiKeystoreService;

    @Mock
    UserDao userDao;

    @Mock
    DomainDao domainDao;

    @Mock
    SystemCertificateAlertService alertService;

    @Mock
    PeriodicalAlertDao periodicalAlertDao;

    SystemCertificateValidatorService systemCertificateValidatorService;

    @Mock
    DBUser systemAdmin;

    @BeforeEach
    public void setup() {
        systemCertificateValidatorService = new SystemCertificateValidatorService(configurationService, uiKeystoreService, domainDao, userDao, alertService, periodicalAlertDao);
    }

    @Test
    void validateSystemCertificates_ValidationsDisabled() {
        Mockito.when(configurationService.getAlertBeforeExpireSystemCertificateEnabled()).thenReturn(Boolean.FALSE);
        Mockito.when(configurationService.getAlertExpiredSystemCertificateEnabled()).thenReturn(Boolean.FALSE);

        systemCertificateValidatorService.validateSystemCertificates();

        Mockito.verify(userDao, Mockito.never()).findUsersByApplicationRoles(EnumSet.of(ApplicationRoleType.SYSTEM_ADMIN));
    }

    @Test
    void validateSystemCertificates_ValidateBeforeExpiration() {
        Mockito.when(configurationService.getAlertBeforeExpireSystemCertificateEnabled()).thenReturn(Boolean.TRUE);
        Mockito.when(configurationService.getAlertExpiredSystemCertificateEnabled()).thenReturn(Boolean.FALSE);
        Mockito.when(userDao.findUsersByApplicationRoles(EnumSet.of(ApplicationRoleType.SYSTEM_ADMIN))).thenReturn(List.of(systemAdmin));
        Mockito.when(configurationService.getAlertBeforeExpireSystemCertificatePeriod()).thenReturn(10);
        Mockito.when(configurationService.getAlertBeforeExpireSystemCertificateInterval()).thenReturn(10);

        final OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        Map<String, OffsetDateTime> aboutToExpireCertificates = new HashMap<>();
        aboutToExpireCertificates.put("expiringInNineDays", now.plusDays(9));
        aboutToExpireCertificates.put("expiringInFiveDays", now.plusDays(5));
        aboutToExpireCertificates.put("expiringInTwoDays", now.plusDays(2));
        aboutToExpireCertificates.put("expiringTomorrow", now.plusDays(1));
        Mockito.when(uiKeystoreService.getAboutToExpireCertificateAliases(10)).thenReturn(aboutToExpireCertificates);

        List<DBDomain.DBDomainExpiringCertificateMapping> certificateMappings = new ArrayList<>();
        final String unexpiringCertificateAlias = "unexpiring";
        certificateMappings.add(new DBDomain.DBDomainExpiringCertificateMapping("domain1", "expiringInNineDays", unexpiringCertificateAlias, true, false));
        certificateMappings.add(new DBDomain.DBDomainExpiringCertificateMapping("domain1", unexpiringCertificateAlias, "expiringInFiveDays", false, true));
        certificateMappings.add(new DBDomain.DBDomainExpiringCertificateMapping("domain2", "expiringInTwoDays", "expiringTomorrow", true, true));
        Mockito.when(domainDao.getDomainsWithExpiringCertificates(Set.of("expiringInNineDays", "expiringInFiveDays", "expiringInTwoDays", "expiringTomorrow"))).thenReturn(certificateMappings);

        Mockito.when(periodicalAlertDao.isSystemCertificateReadyForBeforeExpireAlerts(eq("expiringInNineDays"), eq(SYSTEM_KEYSTORE), any(OffsetDateTime.class))).thenReturn(true);
        Mockito.when(periodicalAlertDao.isSystemCertificateReadyForBeforeExpireAlerts(eq("expiringInFiveDays"), eq(SYSTEM_KEYSTORE), any(OffsetDateTime.class))).thenReturn(false);
        Mockito.when(periodicalAlertDao.isSystemCertificateReadyForBeforeExpireAlerts(eq("expiringInTwoDays"), eq(SYSTEM_KEYSTORE), any(OffsetDateTime.class))).thenReturn(true);
        Mockito.when(periodicalAlertDao.isSystemCertificateReadyForBeforeExpireAlerts(eq("expiringTomorrow"), eq(SYSTEM_KEYSTORE), any(OffsetDateTime.class))).thenReturn(true);

        systemCertificateValidatorService.validateSystemCertificates();

        Mockito.verify(alertService).alertBeforeSigningCertificateExpire(systemAdmin, "domain1", "expiringInNineDays", now.plusDays(9));
        Mockito.verify(alertService).alertBeforeSigningCertificateExpire(systemAdmin, "domain2", "expiringInTwoDays", now.plusDays(2));
        Mockito.verify(alertService).alertBeforeSmlIntegrationCertificateExpire(systemAdmin, "domain2", "expiringTomorrow", now.plusDays(1));
    }

    @Test
    void imminentSelectionKeepsItsAlertClassWhenTheCertificateExpiresBeforeEmission() {
        OffsetDateTime expired = OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(1);
        Mockito.when(configurationService.getAlertBeforeExpireSystemCertificateEnabled()).thenReturn(true);
        Mockito.when(configurationService.getAlertExpiredSystemCertificateEnabled()).thenReturn(false);
        Mockito.when(configurationService.getAlertBeforeExpireSystemCertificatePeriod()).thenReturn(10);
        Mockito.when(uiKeystoreService.getAboutToExpireCertificateAliases(10)).thenReturn(Map.of("crossing", expired));
        Mockito.when(userDao.findUsersByApplicationRoles(EnumSet.of(ApplicationRoleType.SYSTEM_ADMIN)))
                .thenReturn(List.of(systemAdmin));
        Mockito.when(domainDao.getDomainsWithExpiringCertificates(Set.of("crossing")))
                .thenReturn(List.of(new DBDomain.DBDomainExpiringCertificateMapping(
                        "domain", "crossing", "crossing", true, true)));
        Mockito.lenient().when(periodicalAlertDao.isSystemCertificateReadyForExpiredAlerts(
                eq("crossing"), eq(SYSTEM_KEYSTORE), eq(expired), any())).thenReturn(true);
        Mockito.lenient().when(periodicalAlertDao.isSystemCertificateReadyForBeforeExpireAlerts(
                eq("crossing"), eq(SYSTEM_KEYSTORE), any())).thenReturn(true);

        systemCertificateValidatorService.validateSystemCertificates();

        Mockito.verify(alertService).alertBeforeSigningCertificateExpire(systemAdmin, "domain", "crossing", expired);
        Mockito.verify(alertService).alertBeforeSmlIntegrationCertificateExpire(systemAdmin, "domain", "crossing", expired);
        Mockito.verify(alertService, Mockito.never()).alertSigningCertificateExpired(any(), any(), any(), any());
        Mockito.verify(alertService, Mockito.never()).alertSmlIntegrationCertificateExpired(any(), any(), any(), any());
    }

    @Test
    void validateSystemCertificates_ValidateExpired() {
        Mockito.when(configurationService.getAlertBeforeExpireSystemCertificateEnabled()).thenReturn(Boolean.FALSE);
        Mockito.when(configurationService.getAlertExpiredSystemCertificateEnabled()).thenReturn(Boolean.TRUE);
        Mockito.when(userDao.findUsersByApplicationRoles(EnumSet.of(ApplicationRoleType.SYSTEM_ADMIN))).thenReturn(List.of(systemAdmin));
        Mockito.when(configurationService.getAlertExpiredSystemCertificateInterval()).thenReturn(10);

        final OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        Map<String, OffsetDateTime> expiredCertificates = new HashMap<>();
        expiredCertificates.put("expiredForNineDays", now.minusDays(9));
        expiredCertificates.put("expiredForFiveDays", now.minusDays(5));
        expiredCertificates.put("expiredForTwoDays", now.minusDays(2));
        expiredCertificates.put("expiredYesterday", now.minusDays(1));
        Mockito.when(uiKeystoreService.getExpiredCertificateAliases()).thenReturn(expiredCertificates);

        List<DBDomain.DBDomainExpiringCertificateMapping> certificateMappings = new ArrayList<>();
        final String unexpiredCertificateAlias = "unexpired";
        certificateMappings.add(new DBDomain.DBDomainExpiringCertificateMapping("domain1", "expiredForNineDays", unexpiredCertificateAlias, true, false));
        certificateMappings.add(new DBDomain.DBDomainExpiringCertificateMapping("domain1", unexpiredCertificateAlias, "expiredForFiveDays", false, true));
        certificateMappings.add(new DBDomain.DBDomainExpiringCertificateMapping("domain2", "expiredForTwoDays", "expiredYesterday", true, true));
        Mockito.when(domainDao.getDomainsWithExpiringCertificates(Set.of("expiredForNineDays", "expiredForFiveDays", "expiredForTwoDays", "expiredYesterday"))).thenReturn(certificateMappings);

        Mockito.when(periodicalAlertDao.isSystemCertificateReadyForExpiredAlerts(eq("expiredForNineDays"), eq(SYSTEM_KEYSTORE), eq(now.minusDays(9)), any(OffsetDateTime.class))).thenReturn(false);
        Mockito.when(periodicalAlertDao.isSystemCertificateReadyForExpiredAlerts(eq("expiredForFiveDays"), eq(SYSTEM_KEYSTORE), eq(now.minusDays(5)), any(OffsetDateTime.class))).thenReturn(true);
        Mockito.when(periodicalAlertDao.isSystemCertificateReadyForExpiredAlerts(eq("expiredForTwoDays"), eq(SYSTEM_KEYSTORE), eq(now.minusDays(2)), any(OffsetDateTime.class))).thenReturn(true);
        Mockito.when(periodicalAlertDao.isSystemCertificateReadyForExpiredAlerts(eq("expiredYesterday"), eq(SYSTEM_KEYSTORE), eq(now.minusDays(1)), any(OffsetDateTime.class))).thenReturn(true);

        systemCertificateValidatorService.validateSystemCertificates();

        Mockito.verify(alertService).alertSmlIntegrationCertificateExpired(systemAdmin, "domain1", "expiredForFiveDays", now.minusDays(5));
        Mockito.verify(alertService).alertSigningCertificateExpired(systemAdmin, "domain2", "expiredForTwoDays", now.minusDays(2));
        Mockito.verify(alertService).alertSmlIntegrationCertificateExpired(systemAdmin, "domain2", "expiredYesterday", now.minusDays(1));
    }
}
