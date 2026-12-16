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
package eu.europa.ec.edelivery.smp.config;


import eu.europa.ec.edelivery.smp.cluster.HarmonyExclusiveRun;
import eu.europa.ec.edelivery.smp.cluster.HarmonyLockRegistry;
import eu.europa.ec.edelivery.smp.cron.SMPDynamicCronTrigger;
import eu.europa.ec.edelivery.smp.data.dao.ConfigurationDao;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import eu.europa.ec.edelivery.smp.services.CredentialValidatorService;
import eu.europa.ec.edelivery.smp.services.SystemCertificateValidatorService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import static eu.europa.ec.edelivery.smp.cron.CronTriggerConfig.*;

@Configuration
@EnableScheduling
public class SMPTaskSchedulerConfig implements SchedulingConfigurer {
    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(SMPTaskSchedulerConfig.class);

    final ConfigurationDao configurationDao;
    final CredentialValidatorService credentialValidatorService;
    final SystemCertificateValidatorService systemCertificateValidatorService;
    final SMPDynamicCronTrigger refreshPropertiesTrigger;
    final SMPDynamicCronTrigger credentialsAlertTrigger;
    final SMPDynamicCronTrigger systemCertificateAlertTrigger;
    final HarmonyExclusiveRun exclusiveRun;

    ScheduledTaskRegistrar taskRegistrar;

    @Autowired
    public SMPTaskSchedulerConfig(
            ConfigurationDao configurationDao,
            CredentialValidatorService credentialValidatorService,
            SystemCertificateValidatorService systemCertificateValidatorService,
            @Qualifier(TRIGGER_BEAN_PROPERTY_REFRESH) SMPDynamicCronTrigger refreshPropertiesTrigger,
            @Qualifier(TRIGGER_BEAN_CREDENTIAL_ALERTS) SMPDynamicCronTrigger credentialsAlertTrigger,
            @Qualifier(TRIGGER_BEAN_SYSTEM_CERTIFICATES_ALERTS) SMPDynamicCronTrigger systemCertificateAlertTrigger,
            HarmonyExclusiveRun exclusiveRun
    ) {
        this.configurationDao = configurationDao;
        this.credentialValidatorService = credentialValidatorService;
        this.systemCertificateValidatorService = systemCertificateValidatorService;
        this.refreshPropertiesTrigger = refreshPropertiesTrigger;
        this.credentialsAlertTrigger = credentialsAlertTrigger;
        this.systemCertificateAlertTrigger = systemCertificateAlertTrigger;
        this.exclusiveRun = exclusiveRun;
    }

    @Bean
    public Executor taskExecutor() {
        return Executors.newSingleThreadScheduledExecutor();
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
        this.taskRegistrar = taskRegistrar;
        LOG.info("Configure cron tasks");
        this.taskRegistrar.setScheduler(taskExecutor());
        LOG.debug("Configure cron task for property refresh");
        this.taskRegistrar.addTriggerTask(
                () -> {
                    configurationDao.refreshProperties();
                },
                refreshPropertiesTrigger
        );

        LOG.debug("Configure cron task for alerts: credentials validation");
        this.taskRegistrar.addTriggerTask(
                () -> exclusiveRun.run(HarmonyLockRegistry.CREDENTIAL_EXPIRATION_ALERTS,
                        credentialValidatorService::validateCredentials),
                credentialsAlertTrigger
        );


        LOG.debug("Configure cron task for alerts: system certificates validation");
        this.taskRegistrar.addTriggerTask(
                () -> exclusiveRun.run(HarmonyLockRegistry.SYSTEM_CERTIFICATE_ALERTS,
                        systemCertificateValidatorService::validateSystemCertificates),
                systemCertificateAlertTrigger
        );
    }

    public void updateCronTasks() { //call it when you want to change chron
        synchronized (SMPTaskSchedulerConfig.class) {
            List<CronTask> crons = this.taskRegistrar.getCronTaskList();
            taskRegistrar.destroy(); //important, cleanups current scheduled tasks
            taskRegistrar.afterPropertiesSet(); //rebuild
        }
    }
}
