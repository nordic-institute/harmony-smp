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

package eu.europa.ec.edelivery.smp.test;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.context.annotation.PropertySources;

import java.nio.file.Path;
import java.nio.file.Paths;

import static eu.europa.ec.edelivery.smp.config.enums.SMPEnvPropertyEnum.*;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.*;

/**
 * Created by gutowpa on 11/01/2018.
 */
@Configuration
@PropertySources({
        @PropertySource(value = "classpath:config.properties", ignoreResourceNotFound = true),
        @PropertySource(value = "classpath:application.properties", ignoreResourceNotFound = true)
})
@ComponentScan(basePackages = "eu.europa.ec.edelivery.smp")
public class PropertiesTestConfig {
    // both module databases run in MySQL compatibility mode, because the deployed Harmony body
    // the fixture executes is written for the engine the platform deploys on
    static final String EMBEDDED_URL = "jdbc:h2:file:./target/DomiSmpWebDb;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=TRUE;AUTO_SERVER=TRUE;Mode=MySQL";
    static final String EMBEDDED_USERNAME = "smp";
    static final String EMBEDDED_PASS = "smp";
    static final String EMBEDDED_DRIVER = "org.h2.Driver";
    static final String EMBEDDED_DIALECT = "org.hibernate.dialect.H2Dialect";

    public static final String BUILD_FOLDER = "target";
    public static final Path SECURITY_PATH = Paths.get(BUILD_FOLDER, "keystores");

    static {
        System.setProperty(JDBC_DRIVER.getProperty(), HarmonyTestInstallation.databaseDriver());
        System.setProperty(HIBERNATE_DIALECT.getProperty(), HarmonyTestInstallation.databaseDialect());
        System.setProperty(JDBC_URL.getProperty(), HarmonyTestInstallation.databaseUrl());
        System.setProperty(JDBC_USER.getProperty(), HarmonyTestInstallation.databaseUsername());
        System.setProperty(JDBC_PASSWORD.getProperty(), HarmonyTestInstallation.databasePassword());
        // show generates sql statements
        //System.setProperty("log4j.logger.org.hibernate.SQL", "DEBUG");
        System.setProperty(DATABASE_SHOW_SQL.getProperty(), "true");
        //System.setProperty("spring.jpa.properties.hibernate.format_sql", "true");
        System.setProperty("logging.level.org.hibernate.type", "trace");

        System.setProperty(KEYSTORE_PASSWORD.getProperty(), "{DEC}{test123}");
        System.setProperty(TRUSTSTORE_PASSWORD.getProperty(), "{DEC}{test123}");
        System.setProperty(RESOURCE_SCH_MANDATORY.getProperty(), "false");

        System.setProperty(SMP_MODE_DEVELOPMENT.getProperty(), "true");
        // the deployed graph built the schema on a real engine, so Hibernate must not touch it
        System.setProperty(DATABASE_CREATE_DDL.getProperty(),
                Boolean.toString(!HarmonyTestInstallation.isWitnessSelected()));
        System.setProperty(SECURITY_FOLDER.getProperty(), SECURITY_PATH.toFile().getPath());

        // stages the provisioned install this context boots against, see
        // HarmonyTestInstallation.provision()
        HarmonyTestInstallation.provision();
    }
}
