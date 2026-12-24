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
package eu.europa.ec.edelivery.smp.services;

import eu.europa.ec.edelivery.smp.auth.enums.SMPAutomationAuthenticationTypes;
import eu.europa.ec.edelivery.smp.auth.enums.SMPUserAuthenticationTypes;
import eu.europa.ec.edelivery.smp.config.enums.SMPDomainPropertyEnum;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyTypeEnum;
import eu.europa.ec.edelivery.smp.data.dao.ConfigurationDao;
import eu.europa.ec.edelivery.smp.data.dao.DomainConfigurationDao;
import eu.europa.ec.edelivery.smp.data.model.DBDomain;
import eu.europa.ec.edelivery.smp.data.model.DBDomainConfiguration;
import eu.europa.ec.edelivery.smp.data.ui.auth.SMPAuthority;
import eu.europa.ec.edelivery.smp.data.ui.enums.AlertLevelEnum;
import eu.europa.ec.edelivery.smp.data.ui.enums.AlertSuspensionMomentEnum;
import eu.europa.ec.edelivery.smp.exceptions.ErrorMessageArgument;
import eu.europa.ec.edelivery.smp.exceptions.ErrorMessageType;
import eu.europa.ec.edelivery.smp.exceptions.SMPRuntimeException;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import eu.europa.ec.edelivery.smp.utils.PropertyUtils;
import org.apache.commons.lang3.Strings;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;

import java.io.File;
import java.net.MalformedURLException;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.*;
import static org.apache.commons.lang3.StringUtils.isBlank;


@Service
public class ConfigurationService {

    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(ConfigurationService.class);

    private final ConfigurationDao configurationDAO;
    private final DomainConfigurationDao domainConfigurationDao;

    public ConfigurationService(ConfigurationDao configurationDAO, DomainConfigurationDao domainConfigurationDao) {
        this.configurationDAO = configurationDAO;
        this.domainConfigurationDao = domainConfigurationDao;
    }


    public String getDefaultDomainCode(){
        return configurationDAO.getPropertyValue(DEFAULT_DOMAIN);
    }


    public Pattern getParticipantIdentifierSchemeRexExp() {
        return configurationDAO.getPropertyValue(RESOURCE_SCH_VALIDATION_REGEXP);
    }

    public String getParticipantIdentifierSchemeRexExpPattern() {
        return configurationDAO.getCachedProperty(RESOURCE_SCH_VALIDATION_REGEXP);
    }

    public String getParticipantIdentifierSchemeRexExpMessage() {
        return configurationDAO.getPropertyValue(RESOURCE_SCH_REGEXP_MSG);
    }

    public boolean getParticipantIdentifierEbcoreConcatWithDoubleColon() {
        Boolean value = configurationDAO.getPropertyValue(RESOURCE_SCH_EBCORE_CONCAT_WITH_DOUBLE_COLON);
        return value != null && value;
    }

    public Pattern getPasswordPolicyRexExp() {
        return configurationDAO.getPropertyValue(PASSWORD_POLICY_REGULAR_EXPRESSION);
    }

    public String getPasswordPolicyRexExpPattern() {
        return configurationDAO.getCachedProperty(PASSWORD_POLICY_REGULAR_EXPRESSION);
    }

    public String getPasswordPolicyValidationMessage() {
        return configurationDAO.getCachedProperty(PASSWORD_POLICY_MESSAGE);
    }

    public Integer getPasswordPolicyValidDays() {
        return configurationDAO.getPropertyValue(PASSWORD_POLICY_VALID_DAYS);
    }

    public Integer getPasswordPolicyUIWarningDaysBeforeExpire() {
        return configurationDAO.getPropertyValue(PASSWORD_POLICY_WARNING_DAYS_BEFORE_EXPIRE);
    }

    public Boolean getPasswordPolicyForceChangeIfExpired() {
        return configurationDAO.getPropertyValue(PASSWORD_POLICY_FORCE_CHANGE_EXPIRED);
    }

    public Integer getAccessTokenPolicyValidDays() {
        return configurationDAO.getPropertyValue(ACCESS_TOKEN_POLICY_VALID_DAYS);
    }

    public Integer getLoginMaxAttempts() {
        return configurationDAO.getPropertyValue(USER_MAX_FAILED_ATTEMPTS);
    }

    public Integer getLoginSuspensionTimeInSeconds() {
        return configurationDAO.getPropertyValue(USER_SUSPENSION_TIME);
    }

    public Integer getLoginFailDelayInMilliSeconds() {
        Integer delay = configurationDAO.getPropertyValue(USER_LOGIN_FAIL_DELAY);
        return delay == null ? 1000 : delay;
    }

    public Integer getAccessTokenLoginMaxAttempts() {
        return configurationDAO.getPropertyValue(ACCESS_TOKEN_MAX_FAILED_ATTEMPTS);
    }

    public Integer getAccessTokenLoginSuspensionTimeInSeconds() {
        return configurationDAO.getPropertyValue(ACCESS_TOKEN_SUSPENSION_TIME);
    }

    public Integer getAccessTokenLoginFailDelayInMilliSeconds() {
        Integer delay = configurationDAO.getPropertyValue(ACCESS_TOKEN_FAIL_DELAY);
        return delay == null ? 1000 : delay;
    }

    public Integer getHttpHeaderHstsMaxAge() {
        return configurationDAO.getPropertyValue(HTTP_HSTS_MAX_AGE);
    }

    public String getHttpHeaderContentSecurityPolicy() {
        return configurationDAO.getPropertyValue(HTTP_HEADER_SEC_POLICY);
    }

    public String getHttpProxyHost() {
        return configurationDAO.getCachedProperty(HTTP_PROXY_HOST);
    }

    public String getHttpNoProxyHosts() {
        return configurationDAO.getCachedProperty(HTTP_NO_PROXY_HOSTS);
    }

    public Optional<Integer> getHttpProxyPort() {
        Integer intVal = configurationDAO.getPropertyValue(HTTP_PROXY_PORT);
        return Optional.ofNullable(intVal);
    }

    public java.net.URL getDomainSMLIntegrationUrl(DBDomain domain) {
        return getDomainConfigurationValue(domain, SMPDomainPropertyEnum.SML_URL);
    }

    public String getProxyUsername() {
        return configurationDAO.getPropertyValue(HTTP_PROXY_USER);
    }

    public String getProxyCredentialToken() {
        return configurationDAO.getPropertyValue(HTTP_PROXY_PASSWORD);
    }

    public void requireProxyCredentialsComplete() {
        String password = getProxyCredentialToken();
        if (!isBlank(getProxyUsername()) && (password == null || password.isEmpty())) {
            throw new SMPRuntimeException(ErrorMessageType.CONFIGURATION)
                    .addParam(ErrorMessageArgument.ERROR, "Missing proxy credential: " + HTTP_PROXY_PASSWORD.getProperty());
        }
    }

    public List<String> getCaseSensitiveDocumentScheme() {
        return configurationDAO.getPropertyValue(SUBRESOURCE_CASE_SENSITIVE_SCHEMES);
    }

    public List<String> getCaseSensitiveParticipantScheme() {
        return configurationDAO.getPropertyValue(RESOURCE_CASE_SENSITIVE_SCHEMES);
    }

    public boolean isMailSendingConfigurationComplete() {
        String host = configurationDAO.getCachedProperty(MAIL_SERVER_HOST);
        String from = configurationDAO.getCachedProperty(SMP_ALERT_MAIL_FROM);
        return !isBlank(host) && !isBlank(from);
    }

    public boolean getParticipantSchemeMandatory() {
        // not mandatory by default
        Boolean value = configurationDAO.getPropertyValue(RESOURCE_SCH_MANDATORY);
        return value != null && value;
    }

    public Pattern getParticipantIdentifierTmplSplitRexExp() {
        return configurationDAO.getPropertyValue(RESOURCE_IDENTIFIER_TMPL_SPLIT_REGEXP);
    }

    public Pattern getParticipantIdentifierTmplMatchRexExp() {
        return configurationDAO.getPropertyValue(RESOURCE_IDENTIFIER_TMPL_MATCH_REGEXP);
    }

    public String getParticipantIdentifierTmplConcatenate() {
        return configurationDAO.getPropertyValue(RESOURCE_IDENTIFIER_TMPL_CONCATENATE);
    }

    public String getParticipantIdentifierTmplConcatenateSchemeNull() {
        return configurationDAO.getPropertyValue(RESOURCE_IDENTIFIER_TMPL_CONCATENATE_NULL_SCHEME);
    }

    public boolean isProxyEnabled() {
        String proxyHost = configurationDAO.getCachedProperty(HTTP_PROXY_HOST);
        return !isBlank(proxyHost);
    }

    public boolean isSMLIntegrationEnabled() {
        Boolean value = configurationDAO.getPropertyValue(SML_ENABLED);
        return value != null && value;
    }

    public boolean isUrlContextEnabled() {
        Boolean value = configurationDAO.getPropertyValue(OUTPUT_CONTEXT_PATH);
        // by default is true - return false only in case is declared in configuration
        return value == null || value;
    }

    public boolean isClusterEnabled() {
        Boolean value = configurationDAO.getPropertyValue(SMP_CLUSTER_ENABLED);
        return value != null && value;
    }

    public boolean encodedSlashesAllowedInUrl() {
        Boolean value = configurationDAO.getPropertyValue(ENCODED_SLASHES_ALLOWED_IN_URL);
        // by default is true - return false only in case is declared in configuration
        return value == null || value;
    }

    public URL getDomainSMLIntegrationSMPLogicalAddress(DBDomain domain) {
        return getDomainConfigurationValue(domain, SMPDomainPropertyEnum.SML_LOGICAL_ADDRESS);
    }

    public String getDomainSMLIntegrationSMPPhysicalAddress(DBDomain domain) {
        return getDomainConfigurationValue(domain, SMPDomainPropertyEnum.SML_PHYSICAL_ADDRESS);
    }

    public boolean forceCRLValidation() {
        Boolean value = configurationDAO.getPropertyValue(CERTIFICATE_CRL_FORCE);
        // by default is not forced -> if missing is false!
        return value != null && value;
    }

    public boolean isExternalTLSAuthenticationWithClientCertHeaderEnabled() {
        Boolean value = configurationDAO.getPropertyValue(SMPPropertyEnum.EXTERNAL_TLS_AUTHENTICATION_CLIENT_CERT_HEADER_ENABLED);
        // by default is not forced -> if missing is false!
        return value != null && value;
    }

    public boolean isExternalTLSAuthenticationWithSSLClientCertHeaderEnabled() {
        Boolean value = configurationDAO.getPropertyValue(SMPPropertyEnum.EXTERNAL_TLS_AUTHENTICATION_CERTIFICATE_HEADER_ENABLED);
        // by default is not forced -> if missing is false!
        return value != null && value;
    }


    public Pattern getCertificateSubjectRegularExpression() {
        return configurationDAO.getPropertyValue(CERTIFICATE_SUBJECT_REGULAR_EXPRESSION);
    }

    public List<String> getAllowedCertificatePolicies() {
        return configurationDAO.getPropertyValue(CERTIFICATE_ALLOWED_CERT_POLICY_OIDS);
    }

    public List<String> getAllowedCertificateKeyTypes() {
        return configurationDAO.getPropertyValue(CERTIFICATE_ALLOWED_KEY_TYPES);
    }

    public String getSMLIntegrationServerCertSubjectRegExpPattern() {
        return configurationDAO.getCachedProperty(SML_TLS_SERVER_CERT_SUBJECT_REGEXP);
    }

    public boolean isURLRedirectionEnabled() {
        Boolean value = configurationDAO.getPropertyValue(SML_URL_REDIRECTION_ENABLED);
        // by default is not forced
        return value != null && value;
    }

    public Pattern getSMLIntegrationServerCertSubjectRegExp() {
        return configurationDAO.getPropertyValue(SML_TLS_SERVER_CERT_SUBJECT_REGEXP);
    }

    public boolean useSystemTruststoreForTLS() {
        Boolean value = configurationDAO.getPropertyValue(SML_TLS_TRUSTSTORE_USE_SYSTEM_DEFAULT);
        // by default is not forced
        return value != null && value;
    }

    public boolean smlDisableCNCheck() {
        Boolean value = configurationDAO.getPropertyValue(SML_TLS_DISABLE_CN_CHECK);
        // by default is not forced
        return value != null && value;
    }

    public File getLocaleFolder() {
        return configurationDAO.getLocaleFolder();
    }

    public File getTruststoreFile() {
        return configurationDAO.getPropertyValue(TRUSTSTORE_FILENAME);
    }

    public String getTruststoreType() {
        return configurationDAO.getPropertyValue(TRUSTSTORE_TYPE);
    }

    public File getKeystoreFile() {
        return configurationDAO.getPropertyValue(KEYSTORE_FILENAME);
    }

    public String getKeystoreType() {
        return configurationDAO.getPropertyValue(KEYSTORE_TYPE);
    }

    public String getTruststoreCredentialToken() {
        return configurationDAO.getPropertyValue(TRUSTSTORE_PASSWORD);
    }

    public String getKeystoreCredentialToken() {
        return configurationDAO.getPropertyValue(KEYSTORE_PASSWORD);
    }

    public boolean getSessionCookieSecure() {
        Boolean value = configurationDAO.getPropertyValue(UI_COOKIE_SESSION_SECURE);
        return value != null && value;
    }

    public Integer getSessionCookieMaxAge() {
        return configurationDAO.getPropertyValue(UI_COOKIE_SESSION_MAX_AGE);
    }

    public String getSessionCookieSameSite() {
        return configurationDAO.getPropertyValue(UI_COOKIE_SESSION_SITE);
    }

    public String getSessionCookiePath() {
        return configurationDAO.getPropertyValue(UI_COOKIE_SESSION_PATH);
    }

    public int getSessionTimeoutForRoles(Collection<? extends GrantedAuthority> authorities) {
        boolean hasAdminRole = false;
        if (authorities != null) {
            hasAdminRole = authorities.stream().anyMatch(grantedAuthority ->
                    Strings.CI.equals(grantedAuthority.getAuthority(), SMPAuthority.S_AUTHORITY_SYSTEM_ADMIN.getAuthority()));
        }
        LOG.debug("Has admin role [{}]", hasAdminRole);
        return hasAdminRole ? getSessionIdleTimeoutForAdmin(): getSessionIdleTimeoutForUser();
    }

    public Integer getSessionIdleTimeoutForAdmin() {
        return configurationDAO.getPropertyValue(UI_COOKIE_SESSION_IDLE_TIMEOUT_ADMIN);
    }

    public Integer getSessionIdleTimeoutForUser() {
        return configurationDAO.getPropertyValue(UI_COOKIE_SESSION_IDLE_TIMEOUT_USER);
    }

    public boolean isSSOEnabledForUserAuthentication() {
        List<SMPUserAuthenticationTypes> userAuthenticationTypes = getUIAuthenticationTypes();
        return userAuthenticationTypes != null && userAuthenticationTypes.contains(SMPUserAuthenticationTypes.SSO);
    }

    public String getCasUILabel() {
        return configurationDAO.getPropertyValue(SSO_CAS_UI_LABEL);
    }

    public java.net.URL getCasURL() {
        return configurationDAO.getPropertyValue(SSO_CAS_URL);
    }

    public java.net.URL getCasCallbackUrl() {
        return configurationDAO.getPropertyValue(SSO_CAS_CALLBACK_URL);
    }

    public URL getCasURLRequiredForSso() {
        return requiredForSso(SSO_CAS_URL, getCasURL());
    }

    public URL getCasCallbackURLRequiredForSso() {
        return requiredForSso(SSO_CAS_CALLBACK_URL, getCasCallbackUrl());
    }

    private <T> T requiredForSso(SMPPropertyEnum property, T value) {
        if (isSSOEnabledForUserAuthentication() && value == null) {
            throw new SMPRuntimeException(ErrorMessageType.CONFIGURATION_MISSING_PROPERTY)
                    .addParam(ErrorMessageArgument.PROPERTY_NAME, property.getProperty());
        }
        return value;
    }

    public boolean isCasAutomaticRegistrationEnabledForUserAuthentication() {
        Boolean value = configurationDAO.getPropertyValue(SSO_CAS_AUTOMATIC_REGISTRATION_ENABLED);
        return value != null && value;
    }

    public boolean isCasAutomaticRegistrationConfirmation() {
        Boolean value = configurationDAO.getPropertyValue(SSO_CAS_AUTOMATIC_REGISTRATION_CONFIRMATION);
        return value != null && value;
    }

    public Map<String, String> getCasAutomaticRegistrationDataMapping() {
        return configurationDAO.getPropertyValue(SSO_CAS_AUTOMATIC_REGISTRATION_PROPERTY_MAPPING);
    }

    public String getCasSMPLoginRelativePath() {
        return configurationDAO.getPropertyValue(SSO_CAS_SMP_LOGIN_URI);
    }

    public String getCasURLPathLogin() {
        return configurationDAO.getPropertyValue(SSO_CAS_URL_PATH_LOGIN);
    }

    public String getCasURLTokenValidation() {
        return configurationDAO.getPropertyValue(SSO_CAS_TOKEN_VALIDATION_URL_PATH);
    }

    public URL getCasUserDataURL() {
        URL casUrl = getCasURL();
        if (casUrl == null) {
            LOG.warn("Invalid CAS configuration [{}]. Can not resolve user data URL!", SSO_CAS_URL.getProperty());
            return null;
        }
        String path = configurationDAO.getPropertyValue(SSO_CAS_SMP_USER_DATA_URL_PATH);
        if (isBlank(path)) {
            LOG.warn("Invalid CAS configuration [{}]. Can not resolve user data URL!", SSO_CAS_SMP_USER_DATA_URL_PATH.getProperty());
            return null;
        } else {
            try {
                return casUrl.toURI().resolve(path).toURL();
            } catch (MalformedURLException | URISyntaxException e) {
                LOG.warn("Invalid CAS configuration [{}]. Can not resolve user data URL! Error: [{}]",
                        SSO_CAS_SMP_USER_DATA_URL_PATH.getProperty(),
                        ExceptionUtils.getRootCauseMessage(e));
            }
            return null;
        }
    }


    public Map<String, String> getCasTokenValidationParams() {
        return configurationDAO.getPropertyValue(SSO_CAS_TOKEN_VALIDATION_PARAMS);
    }

    public Map<String, String> getDomainCustomNaptrServicesMap(DBDomain domain) {
        return getDomainConfigurationValue(domain, SMPDomainPropertyEnum.SML_CUSTOM_NAPTR_SERVICE_PARAMS);
    }

    public int getManageMaxSMLRecordCount() {
        Integer intVal = configurationDAO.getPropertyValue(SML_MANAGE_MAX_COUNT);
        return intVal == null ? 10000 : intVal;
    }


    public List<String> getCasURLTokenValidationGroups() {
        return configurationDAO.getPropertyValue(SSO_CAS_TOKEN_VALIDATION_GROUPS);
    }

    public List<SMPUserAuthenticationTypes> getUIAuthenticationTypes() {
        return configurationDAO.getPropertyValue(UI_AUTHENTICATION_TYPES);
    }

    public List<SMPAutomationAuthenticationTypes> getAutomationAuthenticationTypes() {
        return configurationDAO.getPropertyValue(AUTOMATION_AUTHENTICATION_TYPES);
    }

    public String getJWTIssuer() {
        return configurationDAO.getPropertyValue(AUTOMATION_AUTHORIZATION_JWT_ISSUER);
    }

    public boolean isJwtMTLSCertificateBoundRequired() {
        Boolean value = configurationDAO.getPropertyValue(AUTOMATION_AUTHORIZATION_JWT_MTLS_CERT_BOUND);
        return value != null && value;
    }

    public String getJWTAudience() {
        return configurationDAO.getPropertyValue(AUTOMATION_AUTHORIZATION_JWT_AUDIENCE);
    }

    public String getJWTSignatureKey() {
        return configurationDAO.getPropertyValue(AUTOMATION_AUTHORIZATION_JWT_SIGNATURE_KEY);
    }

    public URL getJWTJwksUri() {
        return configurationDAO.getPropertyValue(AUTOMATION_AUTHORIZATION_JWT_JWKS_URI);
    }

    public URL getJWTIssuerLocationUri() {
        return configurationDAO.getPropertyValue(AUTOMATION_AUTHORIZATION_JWT_ISSUER_LOCATION);
    }

    public String getJWTSignatureAlgorithm() {
        return configurationDAO.getPropertyValue(AUTOMATION_AUTHORIZATION_JWT_SIGNATURE_ALGORITHM);
    }

    //-----------------------
    // before user suspended
    public Boolean getAlertUserLoginFailureEnabled() {
        return configurationDAO.getPropertyValue(ALERT_USER_LOGIN_FAILURE_ENABLED);
    }

    public AlertLevelEnum getAlertUserLoginFailureLevel() {
        String level = configurationDAO.getPropertyValue(ALERT_USER_LOGIN_FAILURE_LEVEL);
        return AlertLevelEnum.valueOf(level);
    }

    //-----------------------
    // user Created
    public Boolean getAlertUserCreatedEnabled() {
        return Boolean.TRUE.equals(configurationDAO.getPropertyValue(ALERT_USER_CREATED_ENABLED));
    }

    public AlertLevelEnum getAlertUserCreatedLevel() {
        String level = configurationDAO.getPropertyValue(ALERT_USER_CREATED_LEVEL);
        return AlertLevelEnum.valueOf(level);
    }

    //-----------------------
    // user updated
    public Boolean getAlertUserUpdatedEnabled() {
        return configurationDAO.getPropertyValue(ALERT_USER_UPDATED_ENABLED);
    }

    public AlertLevelEnum getAlertUserUpdatedLevel() {
        String level = configurationDAO.getPropertyValue(ALERT_USER_UPDATED_LEVEL);
        return AlertLevelEnum.valueOf(level);
    }

    //-----------------------
    // user suspended
    public Boolean getAlertUserSuspendedEnabled() {
        return configurationDAO.getPropertyValue(ALERT_USER_SUSPENDED_ENABLED);
    }

    public AlertLevelEnum getAlertUserSuspendedLevel() {
        String level = configurationDAO.getPropertyValue(ALERT_USER_SUSPENDED_LEVEL);
        return AlertLevelEnum.valueOf(level);
    }

    public AlertSuspensionMomentEnum getAlertBeforeUserSuspendedAlertMoment() {
        String moment = configurationDAO.getPropertyValue(ALERT_USER_SUSPENDED_MOMENT);
        return AlertSuspensionMomentEnum.valueOf(moment);
    }

    //-----------------------
    // before password expire
    public Boolean getAlertBeforeExpirePasswordEnabled() {
        return configurationDAO.getPropertyValue(ALERT_PASSWORD_BEFORE_EXPIRATION_ENABLED);
    }

    public Integer getAlertBeforeExpirePasswordPeriod() {
        return configurationDAO.getPropertyValue(ALERT_PASSWORD_BEFORE_EXPIRATION_PERIOD);
    }

    public Integer getAlertBeforeExpirePasswordInterval() {
        return configurationDAO.getPropertyValue(ALERT_PASSWORD_BEFORE_EXPIRATION_INTERVAL);
    }

    public AlertLevelEnum getAlertBeforeExpirePasswordLevel() {
        String level = configurationDAO.getPropertyValue(ALERT_PASSWORD_BEFORE_EXPIRATION_LEVEL);
        return AlertLevelEnum.valueOf(level);
    }

    // expired passwords
    public Boolean getAlertExpiredPasswordEnabled() {
        return configurationDAO.getPropertyValue(ALERT_PASSWORD_EXPIRED_ENABLED);
    }

    public Integer getAlertExpiredPasswordPeriod() {
        return configurationDAO.getPropertyValue(ALERT_PASSWORD_EXPIRED_PERIOD);
    }

    public Integer getAlertExpiredPasswordInterval() {
        return configurationDAO.getPropertyValue(ALERT_PASSWORD_EXPIRED_INTERVAL);
    }

    public AlertLevelEnum getAlertExpiredPasswordLevel() {
        String level = configurationDAO.getPropertyValue(ALERT_PASSWORD_EXPIRED_LEVEL);
        return AlertLevelEnum.valueOf(level);
    }

    //-----------------------
    // before access token expire
    public Boolean getAlertBeforeExpireAccessTokenEnabled() {
        return configurationDAO.getPropertyValue(ALERT_ACCESS_TOKEN_BEFORE_EXPIRATION_ENABLED);
    }

    public Integer getAlertBeforeExpireAccessTokenPeriod() {
        return configurationDAO.getPropertyValue(ALERT_ACCESS_TOKEN_BEFORE_EXPIRATION_PERIOD);
    }

    public Integer getAlertBeforeExpireAccessTokenInterval() {
        return configurationDAO.getPropertyValue(ALERT_ACCESS_TOKEN_BEFORE_EXPIRATION_INTERVAL);
    }

    public AlertLevelEnum getAlertBeforeExpireAccessTokenLevel() {
        String level = configurationDAO.getPropertyValue(ALERT_ACCESS_TOKEN_BEFORE_EXPIRATION_LEVEL);
        return AlertLevelEnum.valueOf(level);
    }

    // expired access token alerts
    public Boolean getAlertExpiredAccessTokenEnabled() {
        return configurationDAO.getPropertyValue(ALERT_ACCESS_TOKEN_EXPIRED_ENABLED);
    }

    public Integer getAlertExpiredAccessTokenPeriod() {
        return configurationDAO.getPropertyValue(ALERT_ACCESS_TOKEN_EXPIRED_PERIOD);
    }

    public Integer getAlertExpiredAccessTokenInterval() {
        return configurationDAO.getPropertyValue(ALERT_ACCESS_TOKEN_EXPIRED_INTERVAL);
    }

    public AlertLevelEnum getAlertExpiredAccessTokenLevel() {
        String level = configurationDAO.getPropertyValue(ALERT_ACCESS_TOKEN_EXPIRED_LEVEL);
        return AlertLevelEnum.valueOf(level);
    }

    //-----------------------
    // before certificate expire
    public Boolean getAlertBeforeExpireCertificateEnabled() {
        return configurationDAO.getPropertyValue(ALERT_CERTIFICATE_BEFORE_EXPIRATION_ENABLED);
    }

    public Integer getAlertBeforeExpireCertificatePeriod() {
        return configurationDAO.getPropertyValue(ALERT_CERTIFICATE_BEFORE_EXPIRATION_PERIOD);
    }

    public Integer getAlertBeforeExpireCertificateInterval() {
        return configurationDAO.getPropertyValue(ALERT_CERTIFICATE_BEFORE_EXPIRATION_INTERVAL);
    }

    public AlertLevelEnum getAlertBeforeExpireCertificateLevel() {
        String level = configurationDAO.getPropertyValue(ALERT_CERTIFICATE_BEFORE_EXPIRATION_LEVEL);
        return AlertLevelEnum.valueOf(level);
    }

    // expired access token alerts
    public Boolean getAlertExpiredCertificateEnabled() {
        return configurationDAO.getPropertyValue(ALERT_CERTIFICATE_EXPIRED_ENABLED);
    }

    public Integer getAlertExpiredCertificatePeriod() {
        return configurationDAO.getPropertyValue(ALERT_CERTIFICATE_EXPIRED_PERIOD);
    }

    public Integer getAlertExpiredCertificateInterval() {
        return configurationDAO.getPropertyValue(ALERT_CERTIFICATE_EXPIRED_INTERVAL);
    }

    public AlertLevelEnum getAlertExpiredCertificateLevel() {
        String level = configurationDAO.getPropertyValue(ALERT_CERTIFICATE_EXPIRED_LEVEL);
        return AlertLevelEnum.valueOf(level);
    }

    //-----------------------
    // before system certificate expire
    public Boolean getAlertBeforeExpireSystemCertificateEnabled() {
        return configurationDAO.getPropertyValue(ALERT_SYSTEM_CERTIFICATE_BEFORE_EXPIRATION_ENABLED);
    }

    public Integer getAlertBeforeExpireSystemCertificatePeriod() {
        return configurationDAO.getPropertyValue(ALERT_SYSTEM_CERTIFICATE_BEFORE_EXPIRATION_PERIOD);
    }

    public Integer getAlertBeforeExpireSystemCertificateInterval() {
        return configurationDAO.getPropertyValue(ALERT_SYSTEM_CERTIFICATE_BEFORE_EXPIRATION_INTERVAL);
    }

    public AlertLevelEnum getAlertBeforeExpireSystemCertificateLevel() {
        String level = configurationDAO.getPropertyValue(ALERT_SYSTEM_CERTIFICATE_BEFORE_EXPIRATION_LEVEL);
        return AlertLevelEnum.valueOf(level);
    }

    // expired access token alerts
    public Boolean getAlertExpiredSystemCertificateEnabled() {
        return configurationDAO.getPropertyValue(ALERT_SYSTEM_CERTIFICATE_EXPIRED_ENABLED);
    }

    public Integer getAlertExpiredSystemCertificatePeriod() {
        return configurationDAO.getPropertyValue(ALERT_SYSTEM_CERTIFICATE_EXPIRED_PERIOD);
    }

    public Integer getAlertExpiredSystemCertificateInterval() {
        return configurationDAO.getPropertyValue(ALERT_SYSTEM_CERTIFICATE_EXPIRED_INTERVAL);
    }

    public AlertLevelEnum getAlertExpiredSystemCertificateLevel() {
        String level = configurationDAO.getPropertyValue(ALERT_SYSTEM_CERTIFICATE_EXPIRED_LEVEL);
        return AlertLevelEnum.valueOf(level);
    }

    public String getSMPInstanceName() {
        return configurationDAO.getPropertyValue(SMP_INSTANCE_NAME);
    }
    // ----
    public java.net.URL getCredentialsResetUrl() {
        return configurationDAO.getPropertyValue(CREDENTIALS_RESET_URL);
    }

    public Integer getCredentialsResetPolicyValidMinutes() {
        return configurationDAO.getPropertyValue(CREDENTIALS_RESET_POLICY_VALID_DAYS);
    }

    public Integer getAlertCredentialsBatchSize() {
        return configurationDAO.getPropertyValue(SMP_ALERT_BATCH_SIZE);
    }

    public String getAlertEmailFrom() {
        return configurationDAO.getPropertyValue(SMP_ALERT_MAIL_FROM);
    }

    public String getDefaultDomainConfiguration(SMPDomainPropertyEnum property) {
        return configurationDAO.getCachedProperty(property.getPropertyEnum());
    }

    public <T>  T getDefaultDomainConfigurationValue(SMPDomainPropertyEnum property) {
        return configurationDAO.getPropertyValue(property.getPropertyEnum());
    }

    /**
     * Method returns parsed value for property from  given domain properties. If property is not found or use system default is set,
     * system default value is returned.
     *
     * @param domainProperties   domain to get configuration value
     * @param property domain property type
     * @param <T>      type of returned value
     * @return parsed value for property
     */
    public <T> T getDomainConfigurationValue(List<DBDomainConfiguration> domainProperties, SMPDomainPropertyEnum property) {

        DBDomainConfiguration domainConfiguration = domainProperties.stream()
                .filter(dc -> dc.getProperty().equals(property.getProperty()))
                .findFirst()
                .orElse(null);
        return getDomainConfigurationValue(domainConfiguration, property);
    }

    /**
     * Method returns parsed value for property from given domain. If property is not found or use system default is returned
     * @param domain the domain to get configuration value
     * @param property domain property type
     * @return parsed value for property
     * @param <T> type of returned value
     */
    public <T> T getDomainConfigurationValue(DBDomain domain, SMPDomainPropertyEnum property) {
        DBDomainConfiguration domainConfiguration  =  domainConfigurationDao.getDomainConfigurationForName(domain, property);
        return getDomainConfigurationValue(domainConfiguration, property);
    }

    public boolean hasCustomDomainConfiguration(DBDomain domain, SMPDomainPropertyEnum property) {
        DBDomainConfiguration domainConfiguration  =  domainConfigurationDao.getDomainConfigurationForName(domain, property);
        return domainConfiguration != null && !domainConfiguration.isUseSystemDefault();
    }

    public List<DBDomainConfiguration> getDomainConfigurations(DBDomain domain) {
        return domainConfigurationDao.getDomainConfiguration(domain);
    }

    /**
     * Method returns parsed value for property from given domain configuration. If property is not found or use system default is returned
     * @param domainConfiguration the domain configuration to get configuration value
     * @param property domain property type
     * @return parsed value for property
     * @param <T> type of returned value
     */
    public <T> T getDomainConfigurationValue(DBDomainConfiguration domainConfiguration, SMPDomainPropertyEnum property) {
        if (domainConfiguration == null || domainConfiguration.isUseSystemDefault()) {
            LOG.debug("Domain configuration value for property [{}] not found or use system default. Using system default value!", property);
            return getDefaultDomainConfigurationValue(property);
        }

        String value = domainConfiguration.getValue();
        SMPPropertyEnum sysPropType = getSmpPropertyEnum(property);
        return (T) PropertyUtils.parseProperty(sysPropType, value, null);

    }


    /**
     * Method returns system property for given domain properties.
     * @param property domain property type
     * @return system property enum for given domain property
     */
    private static SMPPropertyEnum getSmpPropertyEnum(SMPDomainPropertyEnum property) {
        SMPPropertyEnum sysPropType = property.getPropertyEnum();
        if (sysPropType.isEncrypted()) {
            throw new SMPRuntimeException(ErrorMessageType.DOMAIN_CONFIGURATION_ENCRYPTION_ERROR)
                    .addParam(ErrorMessageArgument.PROPERTY_NAME, property.getProperty());
        }
        if (sysPropType.getPropertyType() == SMPPropertyTypeEnum.PATH ||
                sysPropType.getPropertyType() == SMPPropertyTypeEnum.FILENAME) {
            throw new SMPRuntimeException(ErrorMessageType.DOMAIN_CONFIGURATION_PATH_ERROR)
                    .addParam(ErrorMessageArgument.PROPERTY_NAME, property.getProperty());
        }
        return sysPropType;
    }
}
