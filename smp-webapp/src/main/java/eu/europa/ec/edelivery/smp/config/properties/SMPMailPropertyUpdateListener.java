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
package eu.europa.ec.edelivery.smp.config.properties;

import eu.europa.ec.edelivery.smp.config.PropertyUpdateListener;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import org.apache.commons.lang3.StringUtils;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;

import java.util.*;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.*;

/**
 * Class update mail sender configuration on property update event.
 *
 * <p>The Jakarta Mail options bag is rebuilt on every dispatch: first the managed options, the two
 * timeouts and the two STARTTLS switches from their individual properties, then the additional
 * options of {@code mail.smtp.properties} on top, so a key named there prevails over the individual
 * property that names it and the overlap is announced. The managed keys take the prefix of the
 * transport the sender uses, because Jakarta Mail reads {@code mail.smtps.*} on the implicit TLS
 * transport and {@code mail.smtp.*} on the plain one, and STARTTLS exists only on the latter.
 *
 * <p>The host, the user and the password are handed to the sender on every dispatch whatever they
 * hold, an absent one included, because the host the sender holds is what decides whether a mail
 * is sent and must never outlive the configuration that named it.
 *
 * @author Joze Rihtarsic
 * @since 4.2
 */
@Component
public class SMPMailPropertyUpdateListener implements PropertyUpdateListener {
    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(SMPMailPropertyUpdateListener.class);

    private static final String TRANSPORT_PROTOCOL_OPTION = "mail.transport.protocol";
    private static final String DEFAULT_TRANSPORT = "smtp";

    JavaMailSenderImpl mailSender;

    public SMPMailPropertyUpdateListener(Optional<JavaMailSenderImpl> mailSender) {
        this.mailSender = mailSender.isPresent()?mailSender.get():null;
    }

    @Override
    public void updateProperties(Map<SMPPropertyEnum, Object> properties) {
        if (mailSender == null) {
            LOG.warn("No mail sender bean: JavaMailSenderImpl configured!");
            return;
        }
        String host = (String) properties.get(MAIL_SERVER_HOST);
        Integer port = (Integer) properties.get(MAIL_SERVER_PORT);
        String protocol = (String) properties.get(MAIL_SERVER_PROTOCOL);
        String username = (String) properties.get(MAIL_SERVER_USERNAME);
        String password = (String) properties.get(MAIL_SERVER_PASSWORD);
        Boolean starttlsEnabled = (Boolean) properties.get(MAIL_SERVER_STARTTLS_ENABLED);
        Boolean starttlsRequired = (Boolean) properties.get(MAIL_SERVER_STARTTLS_REQUIRED);
        Integer connectTimeout = (Integer) properties.get(MAIL_SERVER_CONNECT_TIMEOUT);
        Integer readTimeout = (Integer) properties.get(MAIL_SERVER_READ_TIMEOUT);
        Map<String, String> additionalOptions = (Map<String, String>) properties.get(MAIL_SERVER_PROPERTIES);

        LOG.debug("Update mail sender property host");
        mailSender.setHost(host);
        if (port != null) {
            LOG.debug("Update mail sender property port");
            mailSender.setPort(port);
        }
        if (StringUtils.isNotBlank(protocol)) {
            LOG.debug("Update mail sender property protocol");
            mailSender.setProtocol(protocol);
        }

        mailSender.setUsername(username);
        mailSender.setPassword(password);

        Properties mailProperties = managedOptions(transportInUse(additionalOptions),
                connectTimeout, readTimeout, starttlsEnabled, starttlsRequired);
        if (additionalOptions != null) {
            List<String> overridden = additionalOptions.keySet().stream()
                    .filter(mailProperties::containsKey).sorted().toList();
            if (!overridden.isEmpty()) {
                LOG.info("Additional mail options override the managed keys [{}]", String.join(", ", overridden));
            }
            mailProperties.putAll(additionalOptions);
        }
        LOG.debug("Update mail sender mail properties [{}]", String.join(", ", new TreeSet<>(mailProperties.stringPropertyNames())));
        mailSender.setJavaMailProperties(mailProperties);
    }

    private String transportInUse(Map<String, String> additionalOptions) {
        if (mailSender.getProtocol() != null) {
            return mailSender.getProtocol();
        }
        if (additionalOptions != null && additionalOptions.get(TRANSPORT_PROTOCOL_OPTION) != null) {
            return additionalOptions.get(TRANSPORT_PROTOCOL_OPTION);
        }
        return DEFAULT_TRANSPORT;
    }

    private static Properties managedOptions(String transport, Integer connectTimeout, Integer readTimeout,
                                             Boolean starttlsEnabled, Boolean starttlsRequired) {
        Properties options = new Properties();
        options.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        options.setProperty("mail.smtps.ssl.checkserveridentity", "true");
        putWhenPresent(options, "mail." + transport + ".connectiontimeout", connectTimeout);
        putWhenPresent(options, "mail." + transport + ".timeout", readTimeout);
        if (DEFAULT_TRANSPORT.equals(transport)) {
            putWhenPresent(options, "mail.smtp.starttls.enable", starttlsEnabled);
            putWhenPresent(options, "mail.smtp.starttls.required", starttlsRequired);
        }
        return options;
    }

    private static void putWhenPresent(Properties options, String key, Object value) {
        if (value != null) {
            options.setProperty(key, String.valueOf(value));
        }
    }

    @Override
    public List<SMPPropertyEnum> handledProperties() {
        return Arrays.asList(MAIL_SERVER_HOST,
                MAIL_SERVER_PORT,
                MAIL_SERVER_PROTOCOL,
                MAIL_SERVER_USERNAME,
                MAIL_SERVER_PASSWORD,
                MAIL_SERVER_PROPERTIES,
                MAIL_SERVER_STARTTLS_ENABLED,
                MAIL_SERVER_STARTTLS_REQUIRED,
                MAIL_SERVER_CONNECT_TIMEOUT,
                MAIL_SERVER_READ_TIMEOUT);
    }
}
