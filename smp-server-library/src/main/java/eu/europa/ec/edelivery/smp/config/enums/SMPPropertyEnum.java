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
package eu.europa.ec.edelivery.smp.config.enums;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static eu.europa.ec.edelivery.smp.config.enums.SMPEnumConstants.*;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyTypeEnum.*;
import static org.apache.commons.lang3.StringUtils.trimToNull;

/**
 * DomiSMP application properties
 *
 * @author Joze Rihtarsic
 * @since 4.2
 */
public enum SMPPropertyEnum {

    DEFAULT_DOMAIN("smp.domain.default", "", "Default domain code. If the domain cannot be determined from the request, the default domain is used!",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),

    OUTPUT_CONTEXT_PATH("contextPath.output", "true", "This property controls pattern of URLs produced by SMP in GET ServiceGroup responses.",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, BOOLEAN),
    ENCODED_SLASHES_ALLOWED_IN_URL("encodedSlashesAllowedInUrl", "true", "Allow encoded slashes in context path. Set to true if slashes are are part of identifiers.",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, BOOLEAN),
    HTTP_FORWARDED_HEADERS_ENABLED("smp.http.forwarded.headers.enabled", "false", "Use (value true) or remove (value false) forwarded headers! There are security considerations for forwarded headers since an application cannot know if the headers were added by a proxy, as intended, or by a malicious client.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    HTTP_HSTS_MAX_AGE("smp.http.httpStrictTransportSecurity.maxAge", "31536000", "How long(in seconds) HSTS should last in the browser's cache(default one year)",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, INTEGER),
    HTTP_HEADER_SEC_POLICY("smp.http.header.security.policy", "", "Content Security Policy (CSP) default-src 'self'; script-src 'self';  connect-src 'self'; img-src 'self'; style-src 'self' 'unsafe-inline'; frame-ancestors 'self'; form-action 'self';",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, STRING),
    // http proxy configuration
    HTTP_PROXY_HOST("smp.proxy.host", "", "The http proxy host",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),
    HTTP_NO_PROXY_HOSTS("smp.noproxy.hosts", "localhost|127.0.0.1", "list of nor proxy hosts. Ex.: localhost|127.0.0.1",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),
    HTTP_PROXY_PASSWORD("smp.proxy.password", "", "Base64 encrypted password for Proxy.",
            OPTIONAL, ENCRYPTED, NO_RESTART_NEEDED, STRING),
    HTTP_PROXY_PORT("smp.proxy.port", "80", "The http proxy port",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    HTTP_PROXY_USER("smp.proxy.user", "", "The proxy user",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),

    RESOURCE_SCH_VALIDATION_REGEXP("identifiersBehaviour.ParticipantIdentifierScheme.validationRegex", "^$|^(?!^.{26})([A-Za-z0-9]+-[A-Za-z0-9]+-[A-Za-z0-9]+)$|^urn:oasis:names:tc:ebcore:partyid-type:(iso6523|unregistered)(:.+)?$",
            "Regular expression for validating the participant schema!",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, REGEXP),
    RESOURCE_SCH_REGEXP_MSG("identifiersBehaviour.ParticipantIdentifierScheme.validationRegexMessage",
            "Participant scheme must start with:urn:oasis:names:tc:ebcore:partyid-type:(iso6523:|unregistered:) OR must be up to 25 characters long with form [domain]-[identifierArea]-[identifierType] (ex.: 'busdox-actorid-upis') and may only contain the following characters: [A-Za-z0-9].", "Error message for UI",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),
    RESOURCE_SCH_MANDATORY("identifiersBehaviour.scheme.mandatory", "true", "Scheme for participant identifier is mandatory",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    RESOURCE_SCH_EBCORE_CONCAT_WITH_DOUBLE_COLON("identifiersBehaviour.ParticipantIdentifierScheme.ebCore.ConcatWithDoubleColon", "false",
            "If true, concatenate ebCore participant identifiers using double colon",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, BOOLEAN),
    // Template identifier configuration
    RESOURCE_IDENTIFIER_TMPL_MATCH_REGEXP("identifiersBehaviour.template.match.regexp",
            "^(?i)(urn:ehealth(:.*)?|mailto(:.*)?)\\s*$", "Regular expression to detect if this is template identifiers. If the party identifier schema (or identifier it self if scheme is null ) matches the regexp. Then Identifier is processed as the template identifier. Example: ^(?i)(urn:)|(mailto:).*$",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, REGEXP),
    RESOURCE_IDENTIFIER_TMPL_SPLIT_REGEXP("identifiersBehaviour.template.split.regexp", "^\\s*(::)?(?<scheme>urn:ehealth:[a-zA-Z]{2}|mailto)::?(?<identifier>.+)$",
            "Regular expression with groups <scheme> and <identifier> for splitting the identifiers to scheme and identifier part!", OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, REGEXP),
    RESOURCE_IDENTIFIER_TMPL_CONCATENATE("identifiersBehaviour.template.concatenate", "${scheme}:${identifier}",
            "Format which defines how sheme and identifier should be concatenated in to the single string value", OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),
    RESOURCE_IDENTIFIER_TMPL_CONCATENATE_NULL_SCHEME("identifiersBehaviour.template.concatenate.null-scheme", "${identifier}",
            "Format which defines how identifier should be formated without scheme!", OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),
    RESOURCE_CASE_SENSITIVE_SCHEMES("identifiersBehaviour.caseSensitive.ParticipantIdentifierSchemes", "sensitive-participant-sc1|sensitive-participant-sc2", "Specifies schemes of participant identifiers that must be considered CASE-SENSITIVE.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, LIST_STRING),
    SUBRESOURCE_CASE_SENSITIVE_SCHEMES("identifiersBehaviour.caseSensitive.DocumentIdentifierSchemes", "casesensitive-doc-scheme1|casesensitive-doc-scheme2", "Specifies schemes of document identifiers that must be considered CASE-SENSITIVE.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, LIST_STRING),


    // SML integration!
    SML_ENABLED("bdmsl.integration.enabled", "false", "BDMSL (SML) integration ON/OFF switch",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    SML_MANAGE_MAX_COUNT("bdmsl.participants.manage.max-count", "10000", "Maximum number of participants which can be registered/unregistered in one call of register/unregister domain",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    SML_URL("bdmsl.integration.url", "http://localhost:8080/edelivery-sml", "BDMSL (SML) endpoint",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, URL),
    SML_URL_REDIRECTION_ENABLED("bdmsl.integration.url.redirection.enabled", "false", "Allow HTTP redirections (e.g. http 302, 307) when connecting to SML URL",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    SML_TLS_DISABLE_CN_CHECK("bdmsl.integration.tls.disableCNCheck", "false", "If SML Url is HTTPs - Disable CN check if needed.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    SML_TLS_SERVER_CERT_SUBJECT_REGEXP("bdmsl.integration.tls.serverSubjectRegex", "^.*$", "Regular expression for server TLS certificate subject verification  CertEx. .*CN=acc.edelivery.tech.ec.europa.eu.*.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, REGEXP),
    SML_TLS_TRUSTSTORE_USE_SYSTEM_DEFAULT("bdmsl.integration.tls.useSystemDefaultTruststore", "false", "If true use system default truststore for trusting TLS server certificate (Legacy behaviour to SMP 4.1 version), else use SMP truststore",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    SML_LOGICAL_ADDRESS("bdmsl.integration.logical.address", "http://localhost:8080/smp/", "Logical SMP endpoint which will be registered on SML when registering new domain",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, URL),
    SML_PHYSICAL_ADDRESS("bdmsl.integration.physical.address", "0.0.0.0", "Physical SMP endpoint which will be registered on SML when registering new domain.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),
    SML_CUSTOM_NAPTR_SERVICE_PARAMS("bdmsl.integration.naptr_service.map", "edelivery-oasis-cppa-3.0-cpp:meta:cppa3", "naptr service for resource type as key:value properties separated with '|'. Ex edelivery-oasis-cppa3-extension:meta:cppa3  ",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, MAP_STRING),

    // keystore truststore
    KEYSTORE_PASSWORD("smp.keystore.password", "", "Encrypted keystore (and keys) password ",
            OPTIONAL, ENCRYPTED, NO_RESTART_NEEDED, STRING),
    KEYSTORE_TYPE("smp.keystore.type", "PKCS12", "Keystore type as JKS/PKCS12",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),
    KEYSTORE_FILENAME("smp.keystore.filename", "smp-keystore.p12", "Keystore file, an absolute path or a file name under the security folder",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, PATH),
    TRUSTSTORE_TYPE("smp.truststore.type", "PKCS12", "Truststore type as JKS/PKCS12",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),
    TRUSTSTORE_PASSWORD("smp.truststore.password", "", "Encrypted truststore password ",
            OPTIONAL, ENCRYPTED, NO_RESTART_NEEDED, STRING),
    TRUSTSTORE_FILENAME("smp.truststore.filename", "smp-truststore.p12", "Truststore file, an absolute path or a file name under the security folder",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, PATH),
    CERTIFICATE_CRL_FORCE("smp.certificate.crl.force", "false", "If false then if CRL is not reachable ignore CRL validation",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    ENCRYPTION_FILENAME("encryption.key.filename", "encryptionPrivateKey.private", "Key filename to encrypt passwords",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, FILENAME),
    CERTIFICATE_ALLOWED_CERT_POLICY_OIDS("smp.certificate.validation.allowedCertificatePolicyOIDs", "", "List of certificate policy OIDs separated by | where at least one must be in the CertifictePolicy extension",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, LIST_STRING),
    CERTIFICATE_SUBJECT_REGULAR_EXPRESSION("smp.certificate.validation.subjectRegex", ".*", "Regular expression to validate subject of the certificate",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, REGEXP),
    CERTIFICATE_ALLOWED_KEY_TYPES("smp.certificate.validation.allowed.certificate.types",
            "", "Allowed user certificate types. Empty value means no restrictions, for other values see the java KeyFactory Algorithms for examples: RSA|EC|Ed25519|Ed448",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, LIST_STRING),

    SMP_PROPERTY_REFRESH_CRON("smp.property.refresh.cronJobExpression", "0 48 */1 * * *", "Property refresh cron expression (def 12 minutes to each hour). Property change is refreshed at restart!",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, CRON_EXPRESSION),
    // UI COOKIE configuration
    UI_COOKIE_SESSION_SECURE("smp.ui.session.secure", "false", "Cookie is only sent to the server when a request is made with the https: scheme (except on localhost), and therefore is more resistant to man-in-the-middle attacks.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    UI_COOKIE_SESSION_MAX_AGE("smp.ui.session.max-age", "", "Number of seconds until the cookie expires. A zero or negative number will expire the cookie immediately. Empty value will not set parameter",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    UI_COOKIE_SESSION_SITE("smp.ui.session.strict", "Lax", "Controls whether a cookie is sent with cross-origin requests, providing some protection against cross-site request forgery attacks. Possible values are: Strict, None, Lax. (Cookies with SameSite=None require a secure context/HTTPS)!!)",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),
    UI_COOKIE_SESSION_PATH("smp.ui.session.path", "", "A path that must exist in the requested URL, or the browser won't send the Cookie header.  Null/Empty value sets the authentication requests context by default. The forward slash (/) character is interpreted as a directory separator, and subdirectories will be matched as well: for Path=/docs, /docs, /docs/Web/, and /docs/Web/HTTP will all match",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),
    UI_COOKIE_SESSION_IDLE_TIMEOUT_ADMIN("smp.ui.session.idle_timeout.admin", "300", "Specifies the time, in seconds, between client requests before the SMP will invalidate session for ADMIN users (System)!",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    UI_COOKIE_SESSION_IDLE_TIMEOUT_USER("smp.ui.session.idle_timeout.user", "1800", "Specifies the time, in seconds, between client requests before the SMP will invalidate session for users (Service group, SMP Admin)",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    SMP_CLUSTER_ENABLED("smp.cluster.enabled", "false", "Define if application is set in cluster. In not cluster environment, properties are updated on setProperty.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),

    PASSWORD_POLICY_REGULAR_EXPRESSION("smp.passwordPolicy.validationRegex", "^.{15,64}$",
            "Password minimum complexity rules!",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, REGEXP),

    PASSWORD_POLICY_MESSAGE("smp.passwordPolicy.validationMessage", "Between 15 and 64 characters and at most 72 bytes in UTF-8, any characters. Must not be same as existing password",
            "The error message shown to the user in case the password does not follow the regex put in the domibus.passwordPolicy.pattern property",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),
    PASSWORD_POLICY_VALID_DAYS("smp.passwordPolicy.validDays", "90", "Number of days password is valid",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    PASSWORD_POLICY_WARNING_DAYS_BEFORE_EXPIRE("smp.passwordPolicy.warning.beforeExpiration", "15",
            "How many days before expiration should the UI warn users at login",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),

    PASSWORD_POLICY_FORCE_CHANGE_EXPIRED("smp.passwordPolicy.expired.forceChange", "true",
            "Force change password at UI login if expired",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),

    USER_LOGIN_FAIL_DELAY("smp.user.login.fail.delay", "1000",
            "Delay response in ms on invalid username or password",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),

    USER_MAX_FAILED_ATTEMPTS("smp.user.login.maximum.attempt", "5",
            "The number of sequence login attempts when the user credentials get suspended. The login attempt count as a sequence login" +
                    " if there is less time between login attempts than defined in property: smp.user.login.suspension.time!",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    USER_SUSPENSION_TIME("smp.user.login.suspension.time", "3600",
            "Time in seconds for a suspended user to be reactivated. (if 0 the user will not be reactivated)",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),

    ACCESS_TOKEN_POLICY_VALID_DAYS("smp.accessToken.validDays", "60",
            "Number of days access token is valid is valid",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ACCESS_TOKEN_MAX_FAILED_ATTEMPTS("smp.accessToken.login.maximum.attempt", "10",
            "Number of accessToken login attempt before the accessToken is deactivated",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ACCESS_TOKEN_SUSPENSION_TIME("smp.accessToken.login.suspension.time", "3600",
            "Time in seconds for a suspended accessToken to be reactivated. (if 0 the user will not be reactivated)",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ACCESS_TOKEN_FAIL_DELAY("smp.accessToken.login.fail.delay", "1000",
            "Delay in ms on invalid token id or token",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),

    // authentication
    UI_AUTHENTICATION_TYPES("smp.ui.authentication.types", "PASSWORD", "Set list of '|' separated authentication types: PASSWORD|SSO.",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, LIST_STRING),
    AUTOMATION_AUTHENTICATION_TYPES("smp.automation.authentication.types", "BASIC_TOKEN|CERTIFICATE",
            "Set list of '|' separated application-automation authentication types (Web-Service integration). Currently supported BASIC_TOKEN, CERTIFICATE, JWT: ex. BASIC_TOKEN|CERTIFICATE|JWT",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, LIST_STRING
    ),

    AUTOMATION_AUTHORIZATION_JWT_ISSUER("smp.authorization.jwt.issuer", "",
            "Validate issuer of the JWT token. If empty, no validation is done. If set, the issuer must match the value of the JWT token's 'iss' claim.",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, STRING
    ),
    AUTOMATION_AUTHORIZATION_JWT_MTLS_CERT_BOUND("smp.authorization.jwt.tls.client.certificate.bound", "false",
            "Validate OAuth 2.0 Mutual TLS Certificate Bound to Access Token cnf.x5t#S256.",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, BOOLEAN
    ),
    AUTOMATION_AUTHORIZATION_JWT_AUDIENCE("smp.authorization.jwt.audience", "",
            "Validate audience of the JWT token. If empty, no validation is done. If set, the audience must match the value of the JWT token's 'aud' claim.",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, STRING
    ),
    AUTOMATION_AUTHORIZATION_JWT_SIGNATURE_KEY("smp.authorization.jwt.key", "",
            "The base64 signature key used to verify the JWT token.",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, STRING
    ),

    AUTOMATION_AUTHORIZATION_JWT_JWKS_URI("smp.authorization.jwt.jwks.uri", "",
            "The JWKS_URI address with authorization keys.  Note: The retrieving the EdDSA key is not supported.",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, URL
    ),

    AUTOMATION_AUTHORIZATION_JWT_ISSUER_LOCATION("smp.authorization.jwt.issuer.location", "",
            "The issuer location of the JWT token, to retrieve .well-known/openid-configuration. Note: the retrieving the EdDSA key is not supported.",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, URL
    ),

    AUTOMATION_AUTHORIZATION_JWT_SIGNATURE_ALGORITHM("smp.authorization.jwt.algorithm", "RS256",
            "The signature algorithm used to verify the JWT token e.g.: RS256, HS256, ES256, PS256.",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, STRING
    ),

    EXTERNAL_TLS_AUTHENTICATION_CLIENT_CERT_HEADER_ENABLED("smp.automation.authentication.external.tls.clientCert.enabled", "false",
            "Authentication with external module as: reverse proxy. Authenticated data are send send to application using 'Client-Cert' HTTP header. Do not enable this feature " +
                    "without properly configured reverse-proxy!",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    EXTERNAL_TLS_AUTHENTICATION_CERTIFICATE_HEADER_ENABLED("smp.automation.authentication.external.tls.SSLClientCert.enabled", "false",
            "Authentication with external module as: reverse proxy. Authenticated certificate is send to application using  'SSLClientCert' HTTP header. Do not enable this feature " +
                    "without properly configured reverse-proxy!",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),

    // SSO configuration
    SSO_CAS_UI_LABEL("smp.sso.cas.ui.label", "EU Login", "The SSO service provider label.",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, STRING),
    SSO_CAS_URL("smp.sso.cas.url", "http://localhost:8080/cas/", "The SSO CAS URL endpoint",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, URL),
    SSO_CAS_URL_PATH_LOGIN("smp.sso.cas.urlPath.login", "login", "The CAS URL path for login. Complete URL is composed from parameters: ${smp.sso.cas.url}/${smp.sso.cas.urlpath.login}.",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, STRING),
    SSO_CAS_CALLBACK_URL("smp.sso.cas.callback.url", "http://localhost:8080/smp/ui/public/rest/security/cas", "The URL is the callback URL belonging to the local SMP Security System. If using RP make sure it target SMP path '/ui/public/rest/security/cas'",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, URL),
    SSO_CAS_SMP_LOGIN_URI("smp.sso.cas.smp.urlPath", "/smp/ui/public/rest/security/cas", "SMP relative path which triggers CAS authentication",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, STRING),
    SSO_CAS_SMP_USER_DATA_URL_PATH("smp.sso.cas.smp.user.data.urlPath", "userdata/myAccount.cgi", "Relative path for CAS user data. Complete URL is composed from parameters: ${smp.sso.cas.url}/${smp.sso.cas.smp.user.data.urlpath}.",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, STRING),
    SSO_CAS_TOKEN_VALIDATION_URL_PATH("smp.sso.cas.token.validation.urlPath", "laxValidate", "The CAS URL path for login. Complete URL is composed from parameters: ${smp.sso.cas.url}/${smp.sso.cas.token.validation.urlpath}.",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, STRING),
    SSO_CAS_TOKEN_VALIDATION_PARAMS("smp.sso.cas.token.validation.params", "acceptStrengths:BASIC,CLIENT_CERT|assuranceLevel:TOP", "The CAS token validation key:value properties separated with '|'.Ex: 'acceptStrengths:BASIC,CLIENT_CERT|assuranceLevel:TOP'",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, MAP_STRING),

    SSO_CAS_AUTOMATIC_REGISTRATION_ENABLED("smp.sso.cas.registration.enabled", "true", "Register user if missing in db and it was successfully authenticated by CAS",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    SSO_CAS_AUTOMATIC_REGISTRATION_CONFIRMATION("smp.sso.cas.registration.confirmation.mandatory", "false", "If true - user must be activated by system administrator. If false - user is activated automatically",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    SSO_CAS_AUTOMATIC_REGISTRATION_PROPERTY_MAPPING("smp.sso.cas.registration.mapping", "EMAIL:${email}|FULL_NAME:${firstName} ${lastName}", "The CAS property mapping to user data. Ex: 'EMAIL:${email}|FULL_NAME:${firstName} ${lastName}'",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, MAP_STRING),

    SSO_CAS_TOKEN_VALIDATION_GROUPS("smp.sso.cas.token.validation.groups", "DIGIT_SMP|DIGIT_ADMIN", "'|' separated CAS groups user must belong to.",
            OPTIONAL, NOT_ENCRYPTED, RESTART_NEEDED, LIST_STRING),

    MAIL_SERVER_HOST("mail.smtp.host", "", "Email server - configuration for submitting the emails.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),
    MAIL_SERVER_PORT("mail.smtp.port", "25", "Smtp mail port - configuration for submitting the emails.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    MAIL_SERVER_PROTOCOL("mail.smtp.protocol", "smtp", "smtp mail protocol- configuration for submitting the emails.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),
    MAIL_SERVER_USERNAME("mail.smtp.username", "", "smtp mail protocol- username for submitting the emails.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),
    MAIL_SERVER_PASSWORD("mail.smtp.password", "", "smtp mail protocol - encrypted password for submitting the emails.",
            OPTIONAL, ENCRYPTED, NO_RESTART_NEEDED, STRING),
    MAIL_SERVER_PROPERTIES("mail.smtp.properties", "", "Additional Jakarta Mail options as key:value pairs separated with '|', applied after the managed mail options, so a key named here prevails over the individual property that names it. Ex: mail.smtp.auth:true|mail.smtp.quitwait:false.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, MAP_STRING),
    MAIL_SERVER_STARTTLS_ENABLED("mail.smtp.starttls.enable", "true", "Negotiate STARTTLS on the SMTP connection when the relay offers it.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    MAIL_SERVER_STARTTLS_REQUIRED("mail.smtp.starttls.required", "true", "Refuse a relay that does not offer STARTTLS, so that no credential crosses a plain session.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    MAIL_SERVER_CONNECT_TIMEOUT("mail.smtp.connectiontimeout", "5000", "SMTP connect timeout in milliseconds.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    MAIL_SERVER_READ_TIMEOUT("mail.smtp.timeout", "5000", "SMTP socket read timeout in milliseconds.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),

    ALERT_USER_LOGIN_FAILURE_ENABLED("smp.alert.user.login_failure.enabled",
            "false", "Enable/disable the login failure alert of the authentication module.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    ALERT_USER_LOGIN_FAILURE_LEVEL("smp.alert.user.login_failure.level",
            "LOW", "Alert level for login failure. Values: {LOW, MEDIUM, HIGH}",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING,
            "^(LOW|MEDIUM|HIGH)$", "error.invalid.property.alert.user.login.failure.level"),

    ALERT_USER_SUSPENDED_ENABLED("smp.alert.user.suspended.enabled",
            "true", "Enable/disable the login suspended alert of the authentication module.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    ALERT_USER_SUSPENDED_LEVEL("smp.alert.user.suspended.level",
            "HIGH", "Alert level for login suspended. Values: {LOW, MEDIUM, HIGH}",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING,
            "^(LOW|MEDIUM|HIGH)$", "error.invalid.property.alert.user.suspended.level"),
    ALERT_USER_SUSPENDED_MOMENT("smp.alert.user.suspended.mail.moment",
            "WHEN_BLOCKED", "When should the account disabled alert be triggered. Values: AT_LOGON: An alert will submit mail for all logon attempts to suspended account, WHEN_BLOCKED: An alert will be triggered only the first time when the account got suspended.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING, "^(AT_LOGON|WHEN_BLOCKED)$", "error.invalid.property.alert.user.suspended.moment"),

    ALERT_PASSWORD_BEFORE_EXPIRATION_ENABLED("smp.alert.password.imminent_expiration.enabled",
            "true", "Enable/disable the imminent password expiration alert",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    ALERT_PASSWORD_BEFORE_EXPIRATION_PERIOD("smp.alert.password.imminent_expiration.delay_days",
            "15", "Number of days before expiration as for how long before expiration the system should send alerts.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ALERT_PASSWORD_BEFORE_EXPIRATION_INTERVAL("smp.alert.password.imminent_expiration.frequency_days",
            "5", "Interval between alerts.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ALERT_PASSWORD_BEFORE_EXPIRATION_LEVEL("smp.alert.password.imminent_expiration.level",
            "LOW", "Password imminent expiration alert level. Values: {LOW, MEDIUM, HIGH}",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING,
            "^(LOW|MEDIUM|HIGH)$", "error.invalid.property.alert.password.before.expiration.level"),

    ALERT_PASSWORD_EXPIRED_ENABLED("smp.alert.password.expired.enabled",
            "true", "Enable/disable the password expiration alert",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    ALERT_PASSWORD_EXPIRED_PERIOD("smp.alert.password.expired.delay_days",
            "30", "Number of days after expiration as for how long the system should send alerts.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ALERT_PASSWORD_EXPIRED_INTERVAL("smp.alert.password.expired.frequency_days",
            "5", "Frequency in days between alerts.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ALERT_PASSWORD_EXPIRED_LEVEL("smp.alert.password.expired.level",
            "LOW", "Password expiration alert level. Values: {LOW, MEDIUM, HIGH}",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING,
            "^(LOW|MEDIUM|HIGH)$", "error.invalid.property.alert.password.expired.level"),


    ALERT_USER_CREATED_ENABLED("smp.alert.user.created.enabled",
            "true", "Enable/disable the user creation alert",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    ALERT_USER_CREATED_LEVEL("smp.alert.user.created.level",
            "HIGH", "User creation alert level. Values: {LOW, MEDIUM, HIGH}",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING,
            "^(LOW|MEDIUM|HIGH)$", "error.invalid.property.alert.user.created.level"),

    ALERT_USER_UPDATED_ENABLED("smp.alert.user.updated.enabled",
            "true", "Enable/disable the user update alert",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    ALERT_USER_UPDATED_LEVEL("smp.alert.user.updated.level",
            "HIGH", "User update alert level. Values: {LOW, MEDIUM, HIGH}",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING,
            "^(LOW|MEDIUM|HIGH)$", "error.invalid.property.alert.user.updated.level"),

    ALERT_ACCESS_TOKEN_BEFORE_EXPIRATION_ENABLED("smp.alert.accessToken.imminent_expiration.enabled",
            "true", "Enable/disable the imminent accessToken expiration alert",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    ALERT_ACCESS_TOKEN_BEFORE_EXPIRATION_PERIOD("smp.alert.accessToken.imminent_expiration.delay_days",
            "15", "Number of days before expiration as for how long before expiration the system should send alerts.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ALERT_ACCESS_TOKEN_BEFORE_EXPIRATION_INTERVAL("smp.alert.accessToken.imminent_expiration.frequency_days",
            "5", "Frequency in days between alerts.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ALERT_ACCESS_TOKEN_BEFORE_EXPIRATION_LEVEL("smp.alert.accessToken.imminent_expiration.level",
            "LOW", "AccessToken imminent expiration alert level. Values: {LOW, MEDIUM, HIGH}",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING,
            "^(LOW|MEDIUM|HIGH)$", "error.invalid.property.alert.access.token.before.expiration.level"),

    ALERT_ACCESS_TOKEN_EXPIRED_ENABLED("smp.alert.accessToken.expired.enabled",
            "true", "Enable/disable the accessToken expiration alert",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    ALERT_ACCESS_TOKEN_EXPIRED_PERIOD("smp.alert.accessToken.expired.delay_days",
            "30", "Number of days after expiration as for how long the system should send alerts.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ALERT_ACCESS_TOKEN_EXPIRED_INTERVAL("smp.alert.accessToken.expired.frequency_days",
            "5", "Frequency in days between alerts.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ALERT_ACCESS_TOKEN_EXPIRED_LEVEL("smp.alert.accessToken.expired.level",
            "LOW", "Access Token expiration alert level. Values: {LOW, MEDIUM, HIGH}",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING,
            "^(LOW|MEDIUM|HIGH)$", "error.invalid.property.alert.access.token.expired.level"),

    ALERT_CERTIFICATE_BEFORE_EXPIRATION_ENABLED("smp.alert.certificate.imminent_expiration.enabled",
            "true", "Enable/disable the imminent certificate expiration alert",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    ALERT_CERTIFICATE_BEFORE_EXPIRATION_PERIOD("smp.alert.certificate.imminent_expiration.delay_days",
            "15", "Number of days before expiration as for how long before expiration the system should send alerts.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ALERT_CERTIFICATE_BEFORE_EXPIRATION_INTERVAL("smp.alert.certificate.imminent_expiration.frequency_days",
            "5", "Frequency in days between alerts.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ALERT_CERTIFICATE_BEFORE_EXPIRATION_LEVEL("smp.alert.certificate.imminent_expiration.level",
            "LOW", "Certificate imminent expiration alert level. Values: {LOW, MEDIUM, HIGH}",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING,
            "^(LOW|MEDIUM|HIGH)$", "error.invalid.property.alert.certificate.before.expiration.level"),

    ALERT_CERTIFICATE_EXPIRED_ENABLED("smp.alert.certificate.expired.enabled",
            "true", "Enable/disable the certificate expiration alert",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    ALERT_CERTIFICATE_EXPIRED_PERIOD("smp.alert.certificate.expired.delay_days",
            "30", "Number of days after expiration as for how long the system should send alerts.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ALERT_CERTIFICATE_EXPIRED_INTERVAL("smp.alert.certificate.expired.frequency_days",
            "5", "Frequency in days between alerts.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ALERT_CERTIFICATE_EXPIRED_LEVEL("smp.alert.certificate.expired.level",
            "LOW", "Certificate expiration alert level. Values: {LOW, MEDIUM, HIGH}",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING,
            "^(LOW|MEDIUM|HIGH)$", "error.invalid.property.alert.certificate.expired.level"),

    SMP_ALERT_CREDENTIALS_CRON("smp.alert.credentials.cronJobExpression", "0 52 4 */1 * *", "Property cron expression for triggering alert messages about credentials!",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, CRON_EXPRESSION),

    ALERT_SYSTEM_CERTIFICATE_BEFORE_EXPIRATION_ENABLED("smp.alert.system.certificate.imminent_expiration.enabled",
            "true", "Enable/disable the imminent system certificate expiration alert",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    ALERT_SYSTEM_CERTIFICATE_BEFORE_EXPIRATION_PERIOD("smp.alert.system.certificate.imminent_expiration.delay_days",
            "15", "Number of days before expiration as for how long before expiration the system should send alerts.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ALERT_SYSTEM_CERTIFICATE_BEFORE_EXPIRATION_INTERVAL("smp.alert.system.certificate.imminent_expiration.frequency_days",
            "5", "Frequency in days between alerts.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ALERT_SYSTEM_CERTIFICATE_BEFORE_EXPIRATION_LEVEL("smp.alert.system.certificate.imminent_expiration.level",
            "LOW", "System certificate imminent expiration alert level. Values: {LOW, MEDIUM, HIGH}",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING,
            "^(LOW|MEDIUM|HIGH)$", "error.invalid.property.alert.system.certificate.before.expiration.level"),

    ALERT_SYSTEM_CERTIFICATE_EXPIRED_ENABLED("smp.alert.system.certificate.expired.enabled",
            "true", "Enable/disable the system certificate expiration alert",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    ALERT_SYSTEM_CERTIFICATE_EXPIRED_PERIOD("smp.alert.system.certificate.expired.delay_days",
            "30", "Number of days after expiration as for how long the system should send alerts.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ALERT_SYSTEM_CERTIFICATE_EXPIRED_INTERVAL("smp.alert.system.certificate.expired.frequency_days",
            "5", "Frequency in days between alerts.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    ALERT_SYSTEM_CERTIFICATE_EXPIRED_LEVEL("smp.alert.system.certificate.expired.level",
            "LOW", "System certificate expiration alert level. Values: {LOW, MEDIUM, HIGH}",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING,
            "^(LOW|MEDIUM|HIGH)$", "error.invalid.property.alert.system.certificate.expired.level"),

    SMP_ALERT_SYSTEM_CERTIFICATES_CRON("smp.alert.system.certificates.cronJobExpression", "0 42 4 */1 * *", "Property cron expression for triggering alert messages about system certificates!",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, CRON_EXPRESSION),

    SMP_ALERT_BATCH_SIZE("smp.alert.credentials.batch.size", "200", "Max count of alerts generated in a batch",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),
    SMP_ALERT_MAIL_FROM("smp.alert.mail.from", "test@alert-send-mail.eu", "Alert send mail",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, EMAIL),


    SMP_INSTANCE_NAME("smp.instance.name", "Test DomiSMP Instance", "The name of the SMP instance",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),

    CREDENTIALS_RESET_URL("smp.credentials.reset_request.url", null, "If null then the reset url is created using the the proxy headers.",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, URL),

    CREDENTIALS_RESET_POLICY_VALID_DAYS("smp.credentials.reset_request.url.validMinutes", "90", "Number of minutes token is valid",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, INTEGER),

    VAULT_ENABLED("smp.vault.enabled", Boolean.FALSE.toString(),  "When using vault, encrypted data will be store in Vault instead of the database",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    VAULT_PERMISSION_WRITE_ENABLED("smp.vault.write.enabled", Boolean.TRUE.toString(), "If write enabled, the data can be updated in vault using the SMP. It also populates missing data from database when vault enabled. If disabled, the data can only be read from vault",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),

    VAULT_IMPLEMENTATION_CLASSNAME("smp.vault.implementation.classname", "", "The full class name of the Vault implementation e.g. eu.europa.ec.edelivery.vault.MyVault",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),
    VAULT_CONFIGURATION("smp.vault.configuration", "",  "The list of vault properties separated by ';' e.g.: hashicorp-vault.url:http://vault-service:8200/;hashicorp-vault.token:domisml-valut-test-token",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, MAP_STRING),
    VAULT_AUTHENTICATION_TYPE("smp.vault.authentication.type", "token",  "The authentication type. e.g. token, username. The value depends on the vault implementation",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),
    VAULT_AUTHENTICATION_VALUE("smp.vault.authentication.value", "",  "The authentication value and format depends on the vault implementation",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, STRING),

    // deprecated properties
    // property was replaced by property: smp.automation.authentication.external.tls.clientCert.enabled
    CLIENT_CERT_HEADER_ENABLED_DEPRECATED("authentication.blueCoat.enabled", "false", "Property was replaced by property: smp.automation.authentication.external.tls.clientCert.enabled",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    // No need to concatenate ebCore party id in XML responses. The value is returned as defined in the SMP document at registration time.
    PARTC_EBCOREPARTYID_CONCATENATE("identifiersBehaviour.ParticipantIdentifierScheme.ebCoreId.concatenate", "false",
            "Concatenate ebCore party id in XML responses <ParticipantIdentifier>urn:oasis:names:tc:ebcore:partyid-type:unregistered:test-ebcore-id</ParticipantIdentifier>",
            OPTIONAL, NOT_ENCRYPTED, NO_RESTART_NEEDED, BOOLEAN),
    ;

    private final String property;
    private final String defValue;
    private final String desc;
    private final Pattern valuePattern;
    private final String errorMessageCode;
    private final boolean isEncrypted;
    private final boolean isMandatory;
    private final boolean restartNeeded;
    private final SMPPropertyTypeEnum propertyType;

    SMPPropertyEnum(String property, String defValue, String desc, boolean isMandatory, boolean isEncrypted, boolean restartNeeded,
                    SMPPropertyTypeEnum propertyType, String valuePattern, String errorMessageCode) {
        this.property = property;
        this.defValue = defValue;
        this.desc = desc;
        this.isEncrypted = isEncrypted;
        this.isMandatory = isMandatory;
        this.restartNeeded = restartNeeded;
        this.propertyType = propertyType;
        this.valuePattern = Pattern.compile(valuePattern);
        this.errorMessageCode = errorMessageCode;
    }

    SMPPropertyEnum(String property, String defValue, String desc, boolean isMandatory, boolean isEncrypted, boolean restartNeeded, SMPPropertyTypeEnum propertyType) {
        this(property, defValue, desc, isMandatory, isEncrypted, restartNeeded, propertyType, propertyType.defValidationRegExp, propertyType.getErrorMessageCode());

    }

    public String getProperty() {
        return property;
    }

    public String getDefValue() {
        return defValue;
    }

    public String getDesc() {
        return desc;
    }

    public boolean isEncrypted() {
        return isEncrypted;
    }

    public boolean isRestartNeeded() {
        return restartNeeded;
    }

    public boolean isMandatory() {
        return isMandatory;
    }

    public SMPPropertyTypeEnum getPropertyType() {
        return propertyType;
    }

    public static Optional<SMPPropertyEnum> getByProperty(String key) {
        String keyTrim = trimToNull(key);
        if (keyTrim == null) {
            return Optional.empty();
        }
        return Arrays.stream(values()).filter(val -> val.getProperty().equalsIgnoreCase(keyTrim)).findAny();
    }

    public static List<SMPPropertyEnum> getRestartOnChangeProperties() {
        return Arrays.stream(values()).filter(SMPPropertyEnum::isRestartNeeded).collect(Collectors.toList());
    }

    public Pattern getValuePattern() {
        return valuePattern;
    }

    public String getErrorMessageCode() {
        return this.errorMessageCode;
    }
}


