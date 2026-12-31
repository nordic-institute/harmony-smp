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
package eu.europa.ec.edelivery.smp.data.dao;

import eu.europa.ec.edelivery.smp.config.SMPDatabaseConfig;
import eu.europa.ec.edelivery.smp.services.ConfigurationService;
import eu.europa.ec.edelivery.smp.services.SMPExceptionLanguageService;
import eu.europa.ec.edelivery.smp.services.SMPLanguageResourceService;
import org.apache.commons.io.FileUtils;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import java.io.IOException;
import java.nio.file.Path;

import static eu.europa.ec.edelivery.smp.config.enums.SMPEnvPropertyEnum.*;

/**
 * @author Joze Rihtarsic
 * @since 4.1
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = {SMPDatabaseConfig.class,
        AlertDao.class,
        ResourceDao.class,
        SubresourceDao.class,
        DomainDao.class,
        DomainConfigurationDao.class,
        UserDao.class,
        CredentialDao.class,
        ConfigurationDao.class,
        SMPExceptionLanguageService.class,
        SMPLanguageResourceService.class,
        ConfigurationService.class}
)
@DirtiesContext
@Sql(scripts = {"classpath:cleanup-database.sql",
        "classpath:basic_conf_data-h2.sql"},
        executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
public abstract class AbstractBaseDao {

    @Autowired
    protected TestUtilsDao testUtilsDao;

    static {
        System.setProperty(JDBC_DRIVER.getProperty(), HarmonyTestInstallation.databaseDriver());
        System.setProperty(HIBERNATE_DIALECT.getProperty(), HarmonyTestInstallation.databaseDialect());
        System.setProperty(JDBC_URL.getProperty(), HarmonyTestInstallation.databaseUrl());
        System.setProperty(JDBC_USER.getProperty(), HarmonyTestInstallation.databaseUsername());
        System.setProperty(JDBC_PASSWORD.getProperty(), HarmonyTestInstallation.databasePassword());
        System.setProperty(SMP_MODE_DEVELOPMENT.getProperty(), "true");
        System.setProperty(DATABASE_SHOW_SQL.getProperty(), "true");
        // the deployed graph built the schema on a real engine, so Hibernate must not touch it
        System.setProperty(DATABASE_CREATE_DDL.getProperty(),
                Boolean.toString(!HarmonyTestInstallation.isWitnessSelected()));
        System.setProperty(SECURITY_FOLDER.getProperty(), HarmonyTestInstallation.SECURITY_FOLDER.toFile().getPath());

        // stages the provisioned install this context boots against, see
        // HarmonyTestInstallation.provision()
        HarmonyTestInstallation.provision();
    }

    protected Path resourceDirectory = HarmonyTestInstallation.FIXTURE_FOLDER;

    protected void resetKeystore() throws IOException {
        FileUtils.deleteDirectory(HarmonyTestInstallation.SECURITY_FOLDER.toFile());
        FileUtils.copyDirectory(resourceDirectory.toFile(), HarmonyTestInstallation.SECURITY_FOLDER.toFile());
    }

}
