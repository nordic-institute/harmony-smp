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
package eu.europa.ec.edelivery.smp.cron;

import eu.europa.ec.edelivery.smp.config.HarmonyConfigurationResolver;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Properties;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.SMP_ALERT_CREDENTIALS_CRON;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.SMP_PROPERTY_REFRESH_CRON;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.SMP_ALERT_SYSTEM_CERTIFICATES_CRON;

/**
 * Class initialize the cron trigger beans
 *
 * @author Joze Rihtarsic
 * @since 4.2
 */
@Configuration
public class CronTriggerConfig {

    public static final String TRIGGER_BEAN_PROPERTY_REFRESH = "SMPCronTriggerPropertyRefresh";
    public static final String TRIGGER_BEAN_CREDENTIAL_ALERTS = "SMPCronTriggerCredentialsAlerts";
    public static final String TRIGGER_BEAN_SYSTEM_CERTIFICATES_ALERTS = "SMPCronTriggerSystemCertificatesAlerts";


    @Bean(TRIGGER_BEAN_PROPERTY_REFRESH)
    public SMPDynamicCronTrigger getPropertyRefreshCronTrigger() {
        return new SMPDynamicCronTrigger(initialExpression(SMP_PROPERTY_REFRESH_CRON), SMP_PROPERTY_REFRESH_CRON);
    }

    @Bean(TRIGGER_BEAN_CREDENTIAL_ALERTS)
    public SMPDynamicCronTrigger getCredentialAlertsCronTrigger() {
        return new SMPDynamicCronTrigger(initialExpression(SMP_ALERT_CREDENTIALS_CRON), SMP_ALERT_CREDENTIALS_CRON);
    }

    @Bean(TRIGGER_BEAN_SYSTEM_CERTIFICATES_ALERTS)
    public SMPDynamicCronTrigger getSystemCertificatesAlertsCronTrigger() {
        return new SMPDynamicCronTrigger(initialExpression(SMP_ALERT_SYSTEM_CERTIFICATES_CRON), SMP_ALERT_SYSTEM_CERTIFICATES_CRON);
    }

    /**
     * The expression a trigger starts with, resolved through the configuration ladder over an empty
     * store: a catalog default the deployment publishes applies from the first schedule instead of
     * waiting for the first configuration refresh to correct the factory value.
     */
    private static String initialExpression(SMPPropertyEnum property) {
        return HarmonyConfigurationResolver.effectiveRawValue(property, new Properties(),
                HarmonyProvenance.requirePublishedBootProvenance(), property.getDefValue());
    }
}
