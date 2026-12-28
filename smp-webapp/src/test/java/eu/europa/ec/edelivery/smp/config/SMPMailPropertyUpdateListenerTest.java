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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.config.properties.SMPMailPropertyUpdateListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.*;
import static org.junit.jupiter.api.Assertions.*;

class SMPMailPropertyUpdateListenerTest {

    JavaMailSenderImpl javaMailSender = Mockito.mock(JavaMailSenderImpl.class);
    SMPMailPropertyUpdateListener testInstance = new SMPMailPropertyUpdateListener(Optional.of(javaMailSender));
    private ListAppender<ILoggingEvent> emittedLog;
    private Level previousLevel;

    @BeforeEach
    void captureTheListenerLog() {
        emittedLog = new ListAppender<>();
        emittedLog.start();
        previousLevel = logger().getLevel();
        logger().setLevel(Level.DEBUG);
        logger().addAppender(emittedLog);
    }

    @AfterEach
    void releaseTheListenerLog() {
        logger().detachAppender(emittedLog);
        logger().setLevel(previousLevel);
        emittedLog.stop();
    }

    @Test
    void testUpdatePropertiesHost() {
        String testStringValue = "TestValue";
        Map<SMPPropertyEnum, Object> prop = new HashMap();
        prop.put(MAIL_SERVER_HOST, testStringValue);
        testInstance.updateProperties(prop);
        Mockito.verify(javaMailSender, Mockito.times(1)).setHost(testStringValue);
        for (String host : new String[]{null, "   "}) {
            prop.put(MAIL_SERVER_HOST, host);
            testInstance.updateProperties(prop);
            Mockito.verify(javaMailSender).setHost(host);
        }
    }

    @Test
    void testUpdatePropertiesPort() {
        Integer portValue = 1122;
        Map<SMPPropertyEnum, Object> prop = new HashMap();
        prop.put(MAIL_SERVER_PORT, portValue);
        testInstance.updateProperties(prop);
        Mockito.verify(javaMailSender, Mockito.times(1)).setPort(portValue);
    }

    @Test
    void testUpdatePropertiesProtocol() {
        String testStringValue = "TestValue";
        Map<SMPPropertyEnum, Object> prop = new HashMap();
        prop.put(MAIL_SERVER_PROTOCOL, testStringValue);
        testInstance.updateProperties(prop);
        Mockito.verify(javaMailSender, Mockito.times(1)).setProtocol(testStringValue);
    }

    @Test
    void testUpdatePropertiesUsername() {
        String testStringValue = "TestValue";
        Map<SMPPropertyEnum, Object> prop = new HashMap();
        prop.put(MAIL_SERVER_USERNAME, testStringValue);
        testInstance.updateProperties(prop);
        Mockito.verify(javaMailSender, Mockito.times(1)).setUsername(testStringValue);
        for (String username : new String[]{null, "   "}) {
            prop.put(MAIL_SERVER_USERNAME, username);
            testInstance.updateProperties(prop);
            Mockito.verify(javaMailSender).setUsername(username);
        }
    }

    @Test
    void testUpdatePropertiesPassword() {
        String testStringValue = "TestValue";
        Map<SMPPropertyEnum, Object> prop = new HashMap();
        prop.put(MAIL_SERVER_PASSWORD, testStringValue);
        testInstance.updateProperties(prop);
        Mockito.verify(javaMailSender, Mockito.times(1)).setPassword(testStringValue);
        for (String password : new String[]{null, "   "}) {
            prop.put(MAIL_SERVER_PASSWORD, password);
            testInstance.updateProperties(prop);
            Mockito.verify(javaMailSender).setPassword(password);
        }
    }

    @Test
    void testUpdatePropertiesProperties() {
        Map<String, String> properties = new HashMap();
        properties.put("testkey", "testValue");
        Map<SMPPropertyEnum, Object> prop = new HashMap();
        prop.put(MAIL_SERVER_PROPERTIES, properties);
        testInstance.updateProperties(prop);
        Mockito.verify(javaMailSender, Mockito.times(1)).setJavaMailProperties(ArgumentMatchers.any());
    }

    @Test
    void theManagedValuesLandUnderTheSmtpPrefixOnThePlainTransport() {
        Properties bag = dispatched(managed(true, false, 12345, 23456));
        assertEquals(Map.of(
                "mail.smtp.ssl.checkserveridentity", "true",
                "mail.smtps.ssl.checkserveridentity", "true",
                "mail.smtp.starttls.enable", "true",
                "mail.smtp.starttls.required", "false",
                "mail.smtp.connectiontimeout", "12345",
                "mail.smtp.timeout", "23456"), entries(bag));
    }

    @Test
    void theTimeoutsFollowTheSmtpsTransportAndNoStarttlsKeyIsPut() {
        Mockito.when(javaMailSender.getProtocol()).thenReturn("smtps");
        Properties bag = dispatched(managed(true, true, 12345, 23456));
        assertEquals(Map.of(
                "mail.smtp.ssl.checkserveridentity", "true",
                "mail.smtps.ssl.checkserveridentity", "true",
                "mail.smtps.connectiontimeout", "12345",
                "mail.smtps.timeout", "23456"), entries(bag));
    }

    @Test
    void aSenderWithoutAProtocolUsesTheSmtpPrefix() {
        Properties bag = dispatched(managed(null, null, 12345, null));
        assertEquals(Map.of(
                "mail.smtp.ssl.checkserveridentity", "true",
                "mail.smtps.ssl.checkserveridentity", "true",
                "mail.smtp.connectiontimeout", "12345"), entries(bag));
    }

    @Test
    void aSenderWithoutAProtocolFollowsTheTransportOptionOfTheAdditionalMap() {
        Map<SMPPropertyEnum, Object> prop = managed(true, true, 12345, 23456);
        prop.put(MAIL_SERVER_PROPERTIES, Map.of("mail.transport.protocol", "smtps"));
        Properties bag = dispatched(prop);
        assertEquals(Map.of(
                "mail.smtp.ssl.checkserveridentity", "true",
                "mail.smtps.ssl.checkserveridentity", "true",
                "mail.transport.protocol", "smtps",
                "mail.smtps.connectiontimeout", "12345",
                "mail.smtps.timeout", "23456"), entries(bag));
    }

    @Test
    void aNullManagedValuePutsNoKey() {
        Properties bag = dispatched(managed(null, true, null, 23456));
        assertEquals(Map.of(
                "mail.smtp.ssl.checkserveridentity", "true",
                "mail.smtps.ssl.checkserveridentity", "true",
                "mail.smtp.starttls.required", "true",
                "mail.smtp.timeout", "23456"), entries(bag));
    }

    @Test
    void theAdditionalMapIsCopiedUninterpretedAndPrevailsOnASharedKeyWhichTheInfoLineNames() {
        Map<SMPPropertyEnum, Object> prop = managed(true, true, 12345, 23456);
        Map<String, String> additional = new HashMap<>();
        additional.put("mail.smtp.quitwait", "false");
        additional.put("mail.smtp.starttls.required", "false");
        additional.put("mail.smtp.timeout", "5");
        prop.put(MAIL_SERVER_PROPERTIES, additional);
        Properties bag = dispatched(prop);
        assertEquals(Map.of(
                "mail.smtp.ssl.checkserveridentity", "true",
                "mail.smtps.ssl.checkserveridentity", "true",
                "mail.smtp.starttls.enable", "true",
                "mail.smtp.starttls.required", "false",
                "mail.smtp.connectiontimeout", "12345",
                "mail.smtp.timeout", "5",
                "mail.smtp.quitwait", "false"), entries(bag));
        assertEquals(List.of("Additional mail options override the managed keys [mail.smtp.starttls.required, mail.smtp.timeout]"),
                lines(Level.INFO));
        assertTrue(lines(Level.DEBUG).contains("Update mail sender mail properties [mail.smtp.connectiontimeout, mail.smtp.quitwait,"
                + " mail.smtp.ssl.checkserveridentity, mail.smtp.starttls.enable, mail.smtp.starttls.required,"
                + " mail.smtp.timeout, mail.smtps.ssl.checkserveridentity]"));
    }

    @Test
    void aDispatchWithoutTheAdditionalMapStillSetsTheManagedBagAndAnnouncesNoOverride() {
        Properties bag = dispatched(managed(true, false, 12345, 23456));
        assertEquals(6, bag.size());
        assertTrue(lines(Level.INFO).isEmpty());
    }

    @Test
    void noDebugLineOfADispatchCarriesAValuePassedIn() {
        Map<SMPPropertyEnum, Object> prop = managed(true, true, 12345, 23456);
        prop.put(MAIL_SERVER_HOST, "relay.example.org");
        prop.put(MAIL_SERVER_PORT, 2525);
        prop.put(MAIL_SERVER_PROTOCOL, "protocol-value-canary");
        prop.put(MAIL_SERVER_USERNAME, "mail-account");
        prop.put(MAIL_SERVER_PASSWORD, "mail-secret");
        prop.put(MAIL_SERVER_PROPERTIES, Map.of("mail.smtp.auth", "true"));
        testInstance.updateProperties(prop);
        Mockito.verify(javaMailSender).setProtocol("protocol-value-canary");
        List<String> debug = lines(Level.DEBUG);
        assertFalse(debug.isEmpty());
        for (String value : List.of("relay.example.org", "2525", "protocol-value-canary", "mail-account", "mail-secret", "12345", "23456")) {
            assertTrue(debug.stream().noneMatch(line -> line.contains(value)), "a debug line carries [" + value + "]: " + debug);
        }
    }

    @Test
    void testHandledProperties() {
        List<SMPPropertyEnum> result = testInstance.handledProperties();
        assertEquals(10, result.size());
        assertTrue(result.contains(MAIL_SERVER_HOST));
        assertTrue(result.contains(MAIL_SERVER_PORT));
        assertTrue(result.contains(MAIL_SERVER_PROTOCOL));
        assertTrue(result.contains(MAIL_SERVER_USERNAME));
        assertTrue(result.contains(MAIL_SERVER_PASSWORD));
        assertTrue(result.contains(MAIL_SERVER_PROPERTIES));
        assertTrue(result.contains(MAIL_SERVER_STARTTLS_ENABLED));
        assertTrue(result.contains(MAIL_SERVER_STARTTLS_REQUIRED));
        assertTrue(result.contains(MAIL_SERVER_CONNECT_TIMEOUT));
        assertTrue(result.contains(MAIL_SERVER_READ_TIMEOUT));
    }

    @Test
    void testHandleProperty() {
        boolean resultTrue = testInstance.handlesProperty(MAIL_SERVER_HOST);
        assertTrue(resultTrue);
        boolean resultFalse = testInstance.handlesProperty(HTTP_PROXY_HOST);
        assertFalse(resultFalse);
    }

    private static Map<SMPPropertyEnum, Object> managed(Boolean starttlsEnabled, Boolean starttlsRequired,
                                                        Integer connectTimeout, Integer readTimeout) {
        Map<SMPPropertyEnum, Object> prop = new HashMap<>();
        prop.put(MAIL_SERVER_STARTTLS_ENABLED, starttlsEnabled);
        prop.put(MAIL_SERVER_STARTTLS_REQUIRED, starttlsRequired);
        prop.put(MAIL_SERVER_CONNECT_TIMEOUT, connectTimeout);
        prop.put(MAIL_SERVER_READ_TIMEOUT, readTimeout);
        return prop;
    }

    private Properties dispatched(Map<SMPPropertyEnum, Object> prop) {
        testInstance.updateProperties(prop);
        ArgumentCaptor<Properties> bag = ArgumentCaptor.forClass(Properties.class);
        Mockito.verify(javaMailSender).setJavaMailProperties(bag.capture());
        return bag.getValue();
    }

    private static Map<String, String> entries(Properties bag) {
        Map<String, String> entries = new HashMap<>();
        bag.stringPropertyNames().forEach(name -> entries.put(name, bag.getProperty(name)));
        return entries;
    }

    private List<String> lines(Level level) {
        return emittedLog.list.stream().filter(event -> event.getLevel() == level)
                .map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static Logger logger() {
        return (Logger) LoggerFactory.getLogger(SMPMailPropertyUpdateListener.class);
    }
}
