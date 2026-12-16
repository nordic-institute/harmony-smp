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

import eu.europa.ec.edelivery.security.PreAuthenticatedCertificatePrincipal;
import eu.europa.ec.edelivery.security.utils.SecurityUtils;
import eu.europa.ec.edelivery.smp.auth.SMPAuthenticationToken;
import eu.europa.ec.edelivery.smp.auth.SMPUserDetails;
import eu.europa.ec.edelivery.smp.auth.UILoginAuthenticationToken;
import eu.europa.ec.edelivery.smp.config.SMPEnvironmentProperties;
import eu.europa.ec.edelivery.smp.data.dao.CredentialDao;
import eu.europa.ec.edelivery.smp.data.dao.PeriodicalAlertDao;
import eu.europa.ec.edelivery.smp.data.dao.UserDao;
import eu.europa.ec.edelivery.smp.data.enums.CredentialTargetType;
import eu.europa.ec.edelivery.smp.data.enums.CredentialType;
import eu.europa.ec.edelivery.smp.data.model.user.DBCertificate;
import eu.europa.ec.edelivery.smp.data.model.user.DBCredential;
import eu.europa.ec.edelivery.smp.data.model.user.DBUser;
import eu.europa.ec.edelivery.smp.data.ui.auth.SMPAuthority;
import eu.europa.ec.edelivery.smp.data.ui.enums.AlertSuspensionMomentEnum;
import eu.europa.ec.edelivery.smp.exceptions.ErrorMessageArgument;
import eu.europa.ec.edelivery.smp.exceptions.ErrorMessageType;
import eu.europa.ec.edelivery.smp.exceptions.SMPBadCredentialsException;
import eu.europa.ec.edelivery.smp.exceptions.SMPRuntimeException;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import eu.europa.ec.edelivery.smp.logging.SMPMessageCode;
import eu.europa.ec.edelivery.smp.security.HarmonyPasswordPolicy;
import eu.europa.ec.edelivery.smp.services.ui.UITruststoreService;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.springframework.core.convert.ConversionService;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.bcrypt.BCrypt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.cert.CertificateException;
import java.security.cert.CertificateRevokedException;
import java.security.cert.X509Certificate;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static java.util.Locale.US;

/**
 * The CredentialService class is a service that provides methods for user authentication and credential management.
 * The service is intended for stateful service calls to validate credentials with audit logs, credential reset.
 *
 * @author Joze Rihtarsic
 * @since 5.0
 */
@Service
public class CredentialService {
    protected static final SMPLogger LOG = SMPLoggerFactory.getLogger(CredentialService.class);
    protected static final int RESET_TOKEN_LENGTH = 64;

    final UserDao userDao;
    final CredentialDao credentialDao;
    final ConversionService conversionService;
    final CRLVerifierService crlVerifierService;
    final UITruststoreService truststoreService;
    final ConfigurationService configurationService;
    final CredentialsAlertService alertService;
    final PeriodicalAlertDao periodicalAlertDao;
    final SMPExceptionLanguageService smpExceptionLanguageService;

    protected final BadCredentialsException badCredentialsException;
    protected final BadCredentialsException unauthorizedInvalidResetToken;
    protected final BadCredentialsException suspendedCredentialsException;

    /**
     * thread safe validator
     */
    private static final ThreadLocal<DateFormat> dateFormatLocal = ThreadLocal.withInitial(() -> new SimpleDateFormat("MMM d hh:mm:ss yyyy zzz", US));


    public CredentialService(UserDao mUserDao, CredentialDao credentialDao, ConversionService conversionService, CRLVerifierService crlVerifierService, UITruststoreService truststoreService, ConfigurationService configurationService, CredentialsAlertService alertService, PeriodicalAlertDao periodicalAlertDao, SMPExceptionLanguageService smpExceptionLanguageService) {
        this.userDao = mUserDao;
        this.credentialDao = credentialDao;
        this.conversionService = conversionService;
        this.crlVerifierService = crlVerifierService;
        this.truststoreService = truststoreService;
        this.configurationService = configurationService;
        this.alertService = alertService;
        this.periodicalAlertDao = periodicalAlertDao;
        this.smpExceptionLanguageService = smpExceptionLanguageService;

        this.badCredentialsException = new SMPBadCredentialsException(ErrorMessageType.UNAUTHORIZED_INVALID_USERNAME_PASSWORD);
        this.unauthorizedInvalidResetToken = new SMPBadCredentialsException(ErrorMessageType.UNAUTHORIZED_INVALID_RESET_TOKEN);
        this.suspendedCredentialsException = new SMPBadCredentialsException(ErrorMessageType.UNAUTHORIZED_CREDENTIAL_SUSPENDED);
    }

    @Transactional(noRollbackFor = {AuthenticationException.class, SMPRuntimeException.class, RuntimeException.class})
    public Authentication authenticateByUsernamePassword(String username, String userCredentialToken)
            throws AuthenticationException {

        long startTime = Calendar.getInstance().getTimeInMillis();
        LOG.debug("authenticateByUsernamePassword: start [{}]", username);
        DBCredential credential;
        try {
            Optional<DBCredential> dbCredential = credentialDao.findUsernamePasswordCredentialForUsernameAndUI(username);
            if (dbCredential.isEmpty() || isNotValidCredential(dbCredential.get())) {
                LOG.debug("User with username does not exists [{}], continue with next authentication provider", username);
                LOG.securityWarn(SMPMessageCode.SEC_INVALID_USER_CREDENTIALS, "Username does not exits", username);
                delayResponse(CredentialType.USERNAME_PASSWORD, startTime);
                throw this.badCredentialsException ;
            }
            credential = dbCredential.get();
        } catch (RuntimeException ex) {
            LOG.securityWarn(SMPMessageCode.SEC_USER_NOT_AUTHENTICATED, username, ExceptionUtils.getRootCause(ex), ex);
            delayResponse(CredentialType.USERNAME_PASSWORD, startTime);
            throw badCredentialsException;

        }
        validateIfCredentialIsSuspended(credential, startTime);
        DBUser user = credential.getUser();

        SMPAuthority authority = SMPAuthority.getAuthorityByApplicationRole(user.getApplicationRole());
        // the webservice authentication does not support session set the session secret is null!
        LOG.debug("authenticateByUsernamePassword: create details [{}]", username);
        SMPUserDetails userDetails = new SMPUserDetails(user,
                SecurityUtils.generatePrivateSymmetricKey(true),
                Collections.singletonList(authority));
        userDetails.setCredentialChangedOn(credential.getChangedOn());
        UILoginAuthenticationToken smpAuthenticationToken = new UILoginAuthenticationToken(username, userCredentialToken,
                userDetails);
        try {
            LOG.debug("authenticateByUsernamePassword:validate security token [{}]", username);
            if (!BCrypt.checkpw(userCredentialToken, credential.getValue())) {
                LOG.securityWarn(SMPMessageCode.SEC_INVALID_USER_CREDENTIALS, username, credential.getName(), credential.getCredentialType(), credential.getCredentialTarget());
                loginAttemptFailedAndThrowError(credential, true, startTime);
            }
            LOG.debug("authenticateByUsernamePassword: clear failed attempts for user token [{}]", username);
            credential.setSequentialLoginFailureCount(0);
            credential.setLastFailedLoginAttempt(null);
        } catch (IllegalArgumentException ex) {
            // password is not hashed
            LOG.securityWarn(SMPMessageCode.SEC_INVALID_USER_CREDENTIALS, ex, username);
            loginAttemptFailedAndThrowError(credential, true, startTime);
        }
        LOG.info("authenticateByUsernamePassword: done updating [{}]", username);
        LOG.securityInfo(SMPMessageCode.SEC_USER_AUTHENTICATED, username, user.getApplicationRole());
        return smpAuthenticationToken;
    }


    @Transactional(noRollbackFor = {AuthenticationException.class, BadCredentialsException.class, SMPRuntimeException.class})
    public Authentication authenticateByAuthenticationToken(String authenticationTokenId, String authenticationTokenValue)
            throws AuthenticationException {

        LOG.debug("Got authentication token: [{}]", authenticationTokenId);
        long startTime = Calendar.getInstance().getTimeInMillis();

        DBCredential credential;
        try {
            Optional<DBCredential> dbCredential = credentialDao.findAccessTokenCredentialForAPI(authenticationTokenId);

            if (dbCredential.isEmpty() || isNotValidCredential(dbCredential.get())) {
                LOG.securityWarn(SMPMessageCode.SEC_USER_NOT_EXISTS, authenticationTokenId);
                //https://www.owasp.org/index.php/Authentication_Cheat_Sheet
                // Do not reveal the status of an existing account. Not to use UsernameNotFoundException
                delayResponse(CredentialType.ACCESS_TOKEN, startTime);
                throw badCredentialsException;
            }
            credential = dbCredential.get();
        } catch (RuntimeException ex) {
            LOG.securityWarn(SMPMessageCode.SEC_USER_NOT_AUTHENTICATED, authenticationTokenId, ExceptionUtils.getRootCause(ex), ex);
            delayResponse(CredentialType.ACCESS_TOKEN, startTime);
            throw badCredentialsException;
        }

        validateIfCredentialIsSuspended(credential, startTime);

        DBUser user = credential.getUser();

        try {
            if (!BCrypt.checkpw(authenticationTokenValue, credential.getValue())) {
                loginAttemptFailedAndThrowError(credential, true, startTime);
            }
            credential.setSequentialLoginFailureCount(0);
            credential.setLastFailedLoginAttempt(null);
            credentialDao.update(credential);
        } catch (java.lang.IllegalArgumentException ex) {
            // password is not hashed
            loginAttemptFailedAndThrowError(credential, true, startTime);
            LOG.securityWarn(SMPMessageCode.SEC_INVALID_USER_CREDENTIALS, ex, authenticationTokenId);
        }
        SMPAuthority authority = SMPAuthority.getAuthorityByRoleName(user.getApplicationRole().apiName());
        // the webservice authentication does not support session set the session secret is null!
        SMPUserDetails userDetails = new SMPUserDetails(user, null, Collections.singletonList(authority));

        SMPAuthenticationToken smpAuthenticationToken = new SMPAuthenticationToken(authenticationTokenId,
                authenticationTokenValue,
                userDetails);

        LOG.securityInfo(SMPMessageCode.SEC_USER_AUTHENTICATED, authenticationTokenId, authority.getRole());
        return smpAuthenticationToken;
    }

    protected boolean isNotValidCredential(DBCredential credential) {
        if (!credential.isActive()) {
            LOG.debug("User credential [{}] is not active", credential);
            return true;
        }
        if (!credential.getUser().isActive()) {
            LOG.debug("User credential [{}] is not valid because user is not active", credential);
            return true;
        }

        OffsetDateTime dateTimeNow = OffsetDateTime.now();
        if (credential.getActiveFrom() != null && dateTimeNow.isBefore(credential.getActiveFrom())) {
            LOG.debug("User credential [{}] is not yet valid active from [{}]", credential, credential.getActiveFrom());
            return true;
        }

        if (credential.getExpireOn() != null && dateTimeNow.isAfter(credential.getExpireOn())) {
            LOG.debug("User credential [{}] is expired from [{}]", credential, credential.getActiveFrom());
            return true;
        }
        return false;
    }

    @Transactional(noRollbackFor = {AuthenticationException.class, BadCredentialsException.class, SMPRuntimeException.class})
    public Authentication authenticateByCertificateToken(PreAuthenticatedCertificatePrincipal principal) {
        LOG.info("authenticateByCertificateToken: [{}]", principal.getName());
        X509Certificate x509Certificate = principal.getCertificate();
        String certificateIdentifier = principal.getName();
        long startTime = Calendar.getInstance().getTimeInMillis();

        if (x509Certificate != null) {
            try {
                truststoreService.validateCertificateWithTruststore(x509Certificate);
            } catch (CertificateException e) {
                String message = "Certificate is not trusted! Error: " + ExceptionUtils.getRootCauseMessage(e);
                LOG.securityWarn(SMPMessageCode.SEC_USER_CERT_INVALID, certificateIdentifier, message
                        + " The cert chain is not in truststore or either subject regexp or allowed cert policies does not match");
                throw new SMPBadCredentialsException(ErrorMessageType.CERTIFICATE_ERROR_GENERIC).addParam(ErrorMessageArgument.ERROR, ExceptionUtils.getRootCauseMessage(e) );
            }
        }
        DBCredential credential;
        try {
            Optional<DBCredential> optCredential = credentialDao.findUserByCertificateId(certificateIdentifier, true);
            if (optCredential.isEmpty() || isNotValidCredential(optCredential.get())) {
                LOG.securityWarn(SMPMessageCode.SEC_USER_NOT_EXISTS, certificateIdentifier);
                //https://www.owasp.org/index.php/Authentication_Cheat_Sheet
                // Do not reveal the status of an existing account. Not to use UsernameNotFoundException
                delayResponse(CredentialType.CERTIFICATE, startTime);
                throw badCredentialsException;
            }
            credential = optCredential.get();
        } catch (AuthenticationException ex) {
            throw ex;

        } catch (RuntimeException ex) {
            LOG.error("Database connection error", ex);
            throw new SMPBadCredentialsException(ErrorMessageType.CERTIFICATE_ERROR_GENERIC).addParam(ErrorMessageArgument.ERROR, ExceptionUtils.getRootCauseMessage(ex) );
        }

        DBCertificate certificate = credential.getCertificate();

        // check if certificate is valid
        Date currentDate = Calendar.getInstance().getTime();
        // this is legacy code because some setups does not have truststore configured
        // validate  dates
        if (principal.getNotBefore() == null) {
            String msg = "Invalid certificate configuration: 'Not Before' value is missing!";
            LOG.securityWarn(SMPMessageCode.SEC_USER_CERT_INVALID, certificateIdentifier, msg);
            throw new AuthenticationServiceException(msg);
        }

        if (principal.getNotAfter() == null) {
            String msg = "Invalid certificate configuration: 'Not After' value is missing!";
            LOG.securityWarn(SMPMessageCode.SEC_USER_CERT_INVALID, certificateIdentifier, msg);
            throw new AuthenticationServiceException(msg);
        }

        if (principal.getNotAfter().before(currentDate)) {
            String msg = "Invalid certificate:  Not After: " + dateFormatLocal.get().format(principal.getNotAfter());
            LOG.securityWarn(SMPMessageCode.SEC_USER_CERT_INVALID, certificateIdentifier, msg);
            throw new AuthenticationServiceException(msg);
        }

        // check if issuer or subject are in trusted list
        if (!(truststoreService.isSubjectOnTrustedList(principal.getSubjectOriginalDN())
                || truststoreService.isSubjectOnTrustedList(principal.getIssuerDN()))) {
            String msg = "Non of the Certificate: '" + principal.getSubjectOriginalDN() + "'" +
                    " or issuer: '" + principal.getIssuerDN() + "' are trusted!";
            LOG.securityWarn(SMPMessageCode.SEC_USER_CERT_INVALID, certificateIdentifier, msg);
            throw new AuthenticationServiceException(msg);
        }

        validateCertificatePolicyMatchLegacy(certificateIdentifier, principal.getPolicyOids());
        // Check crl list
        String url = certificate.getCrlUrl();
        if (!StringUtils.isBlank(url)) {
            try {
                crlVerifierService.verifyCertificateCRLs(certificate.getSerialNumber(), url);
            } catch (CertificateRevokedException ex) {
                String msg = "Certificate: '" + principal.getSubjectOriginalDN() + "'" +
                        ", issuer: '" + principal.getIssuerDN() + "' is revoked!";
                LOG.securityWarn(SMPMessageCode.SEC_USER_CERT_INVALID, certificateIdentifier, msg);
                throw new AuthenticationServiceException(msg);
            } catch (Throwable th) {
                String msg = "Error occurred while validating CRL for certificate!";
                LOG.error(SMPLogger.SECURITY_MARKER, msg + "Err: " + ExceptionUtils.getRootCauseMessage(th), th);
                throw new AuthenticationServiceException(msg);
            }
        }
        DBUser user = credential.getUser();
        SMPAuthority authority = SMPAuthority.getAuthorityByRoleName(user.getApplicationRole().apiName());
        // the webservice authentication does not support session set the session secret is null!
        SMPUserDetails userDetails = new SMPUserDetails(user, null, Collections.singletonList(authority));

        SMPAuthenticationToken smpAuthenticationToken = new SMPAuthenticationToken(principal,
                certificateIdentifier,
                userDetails);

        LOG.securityInfo(SMPMessageCode.SEC_USER_AUTHENTICATED, principal, authority.getRole());
        return smpAuthenticationToken;
    }

    @Transactional(noRollbackFor = {AuthenticationException.class, BadCredentialsException.class, SMPRuntimeException.class})
    public Authentication authenticateByJwtTokenToken(PreAuthenticatedCertificatePrincipal principal) {
        return null;
    }

    /**
     * Method retrieves user credentials by username. First it validates if credentials have already active reset token
     * and if not it creates new one.
     *
     * @param username of the user for which the reset token is requested
     */
    @Transactional
    public void requestResetUsername(String username) {
        LOG.debug("requestResetUsername [{}]", username);
        // retrieve user Optional credentials by username
        Optional<DBCredential> optCredential = getActiveCredentialsForUsernameToReset(username, true);
        if (optCredential.isEmpty()) {
            LOG.info("Skip generating reset token for username [{}]. User is not active!", username);
            return;
        }
        DBCredential dbCredential = optCredential.get();
        generateResetTokenAndSubmitMail(dbCredential);
    }

    /**
     * Method validates if the reset token is valid (exists and is not expired)
     * and updates the password.
     *
     * @param username of the user
     * @param resetToken active reset token
     * @param newPassword new password
     * @throws AuthenticationServiceException if the reset token is invalid
     */
    @Transactional
    public void resetUsernamePassword(String username, String resetToken, String newPassword) {
        LOG.debug("resetUsernamePassword [{}]", username);
        // retrieve user Optional credentials by username
        Optional<DBCredential> optCredential = getActiveCredentialsForUsernameToReset(username, false);
        if (optCredential.isEmpty()) {
            LOG.warn("User [{}] does not have active reset token!", username);
            throw unauthorizedInvalidResetToken;
        }
        DBCredential dbCredential = optCredential.get();
        if (!resetToken.equals(dbCredential.getResetToken())) {
            LOG.warn("User [{}] reset token does not match the active reset token!", username);
            throw unauthorizedInvalidResetToken;
        }

        HarmonyPasswordPolicy policy = new HarmonyPasswordPolicy(configurationService.getPasswordPolicyRexExp());
        if (policy.violation(newPassword).isPresent()) {
            LOG.info(SMPLogger.SECURITY_MARKER, "Change/set password failed because it does not match password policy!: [{}]", username);
            throw new SMPRuntimeException(ErrorMessageType.UNAUTHORIZED_USER_CHANGE_INVALID_NEW_CREDENTIAL)
                    .addParam(ErrorMessageArgument.VALIDATION_MESSAGE, configurationService.getPasswordPolicyValidationMessage());
        }

        if (StringUtils.isNotBlank(dbCredential.getValue()) && BCrypt.checkpw(newPassword, dbCredential.getValue())) {
            LOG.info(SMPLogger.SECURITY_MARKER, "Change/set password failed because 'new' password match the old password for user: [{}]", username);
            throw new SMPRuntimeException(ErrorMessageType.UNAUTHORIZED_USER_CHANGE_INVALID_NEW_CREDENTIAL)
                    .addParam(ErrorMessageArgument.VALIDATION_MESSAGE, configurationService.getPasswordPolicyValidationMessage());
        }

        OffsetDateTime now = OffsetDateTime.now();
        dbCredential.setValue(BCrypt.hashpw(newPassword, BCrypt.gensalt()));

        dbCredential.setSequentialLoginFailureCount(0);
        dbCredential.setLastFailedLoginAttempt(null);
        dbCredential.setChangedOn(now);
        int validDays = configurationService.getPasswordPolicyValidDays();
        dbCredential.setExpireOn(validDays == 0 ? null : now.plusDays(validDays));
        dbCredential.setChangeRequired(false);

        dbCredential.setResetToken(null);
        dbCredential.setResetExpireOn(null);

        // submit mail with reset token
        alertService.alertCredentialChanged(dbCredential);
        periodicalAlertDao.updateAlertSentForUserCredentials(dbCredential, null);
    }


    /**
     * Method gets User password credential entity for active user and validates
     * resent token exists and if active.
     *
     * @param username of the user
     * @return Optional of DBCredential: if the user has active credentials and active else empty is returned
     */
    private Optional<DBCredential> getActiveCredentialsForUsernameToReset(String username, boolean toGenerateResetToken) {

        Optional<DBCredential> optCredential = credentialDao.findUsernamePasswordCredentialForUsernameAndUI(username);
        DBCredential dbCredential;
        if (optCredential.isEmpty()) {
            Optional<DBUser> optUser = userDao.findUserByUsername(username);
            if (optUser.isEmpty()) {
                LOG.info("User [{}] does not exist. Skip reset password request!", username);
                return Optional.empty();
            }
            DBUser user = optUser.get();
            LOG.info("User [{}] does not have username/password credentials. Create new credentials!", username);
            dbCredential = createCredentialsForUser(user.getId(),
                    CredentialType.USERNAME_PASSWORD,
                    CredentialTargetType.UI);
            // persist new credential
            credentialDao.persist(dbCredential);
            optCredential = Optional.of(dbCredential);
        } else {
            dbCredential = optCredential.get();
        }

        if (!dbCredential.getUser().isActive() || !dbCredential.isActive()) {
            LOG.info("User [{}] or credentials are not active. Skip reset password request!", username);
            return Optional.empty();
        }

        // When toGenerateResetToken check if the user has already active reset token
        boolean hasValidResetToken = hasValidResetToken(dbCredential);
        if (toGenerateResetToken && hasValidResetToken) {
            LOG.warn("User [{}] has already active reset token. Generate new reset token!", username);
        }
        // If action is reset then check if the user has active reset token
        if (!toGenerateResetToken && !hasValidResetToken) {
            LOG.securityWarn(SMPMessageCode.SEC_RESET_TOKEN_INVALID, dbCredential.getName(), CredentialType.USERNAME_PASSWORD);
            throw unauthorizedInvalidResetToken;
        }

        return optCredential;
    }


    /**
     * Method creates Username/passwords credentials for the user with given userId.
     * The method must be called inside active transactions.
     *
     * @param userID               to change/create username-password credentials
     * @param credentialType       the credential type
     * @param credentialTargetType the credential target
     */
    public DBCredential createCredentialsForUser(Long userID, CredentialType credentialType, CredentialTargetType credentialTargetType) {

        DBUser dbUserToUpdate = userDao.find(userID);
        if (dbUserToUpdate == null) {
            LOG.error("Can not create user password credentials, because user [{}] does not exist!", userID);
            throw new SMPRuntimeException(ErrorMessageType.INVALID_REQUEST_CREATE_USER_CREDENTIALS);
        }
        DBCredential credential = new DBCredential();
        credential.setUser(dbUserToUpdate);
        credential.setName(dbUserToUpdate.getUsername());
        credential.setCredentialType(credentialType);
        credential.setCredentialTarget(credentialTargetType);
        return credential;
    }


    public void validatePasswordResetToken(String resetToken){
        Optional<DBCredential> optCredential = credentialDao.findCredentialForUsernamePasswordTypeAndResetToken(resetToken);
        if (optCredential.isEmpty()) {
            LOG.securityWarn(SMPMessageCode.SEC_RESET_TOKEN_NOT_EXISTS, resetToken, CredentialType.USERNAME_PASSWORD);
            throw unauthorizedInvalidResetToken;
        }
        DBCredential dbCredential = optCredential.get();
        if (!hasValidResetToken(dbCredential)) {
            LOG.securityWarn(SMPMessageCode.SEC_RESET_TOKEN_INVALID, dbCredential.getName(), CredentialType.USERNAME_PASSWORD);
            throw unauthorizedInvalidResetToken;
        }
    }

    /**
     * Method validates if the user has valid reset token. The token is valid if it is not empty
     * and the expiry date is after the current date.
     * @param dbCredential the credential for which the reset token is validated
     * @return true if the reset token is valid, else false
     */
    private boolean hasValidResetToken(DBCredential dbCredential) {
        return StringUtils.isNotBlank(dbCredential.getResetToken())
                && dbCredential.getResetExpireOn() != null
                && dbCredential.getResetExpireOn().isAfter(OffsetDateTime.now());
    }

    /**
     * Method generates reset token and submit mail with reset token. The method must be invoked from a transactional
     * parent method.
     *
     * @param dbCredential credential for which the reset token is generated.
     */
    private void generateResetTokenAndSubmitMail(DBCredential dbCredential) {
        boolean isDevMode = SMPEnvironmentProperties.getInstance().isSMPStartupInDevMode();
        dbCredential.setResetToken(SecurityUtils.generateAuthenticationTokenIdentifier(isDevMode, RESET_TOKEN_LENGTH));
        dbCredential.setResetExpireOn(OffsetDateTime.now().plusMinutes(configurationService.getCredentialsResetPolicyValidMinutes()));
        // submit mail with reset token
        LOG.debug("Generate reset token for user [{}] with email [{}]", dbCredential.getName(), dbCredential.getUser().getEmailAddress());
        alertService.alertCredentialRequestReset(dbCredential);
    }

    /**
     * Method validates if the certificate contains one of allowed Certificate policy. At the moment it does not validates
     * the whole chain. Because in some configuration cases does not use the truststore
     *
     * @param certificateId certificate id to be validated
     * @param certPolicyList certificate policy list
     * @throws AuthenticationServiceException if the certificate does not contain any of the allowed certificate policies
     */
    protected void validateCertificatePolicyMatchLegacy(String certificateId, List<String> certPolicyList) throws AuthenticationServiceException {

        // allowed list
        List<String> allowedCertificatePolicyOIDList = configurationService.getAllowedCertificatePolicies();
        if (allowedCertificatePolicyOIDList == null || allowedCertificatePolicyOIDList.isEmpty()) {
            LOG.debug("Certificate policy is not configured. Skip Certificate policy validation!");
            return;
        }
        // certificate list
        if (certPolicyList.isEmpty()) {
            String excMessage = String.format("Certificate [%s] does not have CertificatePolicy extension.", certificateId);
            throw new AuthenticationServiceException(excMessage);
        }

        Optional<String> result = certPolicyList.stream().filter(allowedCertificatePolicyOIDList::contains).findFirst();
        if (result.isPresent()) {
            LOG.debug("Certificate [{}] is trusted with certificate policy [{}]", certificateId, result.get());
            return;
        }
        String excMessage = String.format("Certificate policy verification failed. Certificate [%s] does not contain any of the mandatory policy: [%s]", certificateId, allowedCertificatePolicyOIDList);
        throw new AuthenticationServiceException(excMessage);
    }


    public void delayResponse(CredentialType credentialType, long startTime) {
        int delayInMS = getLoginFailDelayInMilliSeconds(credentialType) - (int) (Calendar.getInstance().getTimeInMillis() - startTime);
        if (delayInMS > 0) {
            try {
                LOG.debug("Delay response for [{}] ms to mask password/username login failures!", delayInMS);
                Thread.sleep(delayInMS);
            } catch (InterruptedException ie) {
                LOG.debug("Thread interrupted during sleep.", ie);
                Thread.currentThread().interrupt();
            }
        }
    }

    protected void loginAttemptFailedAndThrowError(DBCredential credential, boolean notYetSuspended, long startTime) {

        CredentialType credentialType = credential.getCredentialType();
        credential.setSequentialLoginFailureCount(credential.getSequentialLoginFailureCount() != null ? credential.getSequentialLoginFailureCount() + 1 : 1);
        credential.setLastFailedLoginAttempt(OffsetDateTime.now());
        credentialDao.update(credential);
        String username = credential.getUser().getUsername();
        LOG.securityWarn(SMPMessageCode.SEC_INVALID_USER_CREDENTIALS, username,
                credential.getName(),
                credential.getCredentialType(),
                credential.getCredentialTarget());

        boolean isUserSuspended = credential.getSequentialLoginFailureCount() >= getLoginMaxAttempts(credentialType);
        if (isUserSuspended) {
            LOG.info("User [{}] failed sequential attempt exceeded the max allowed attempts [{}]!", username, getLoginMaxAttempts(credentialType));
            // at notYetSuspended alert is sent for all settings AT_LOGON, WHEN_BLOCKED
            if (notYetSuspended ||
                    getAlertBeforeUserSuspendedAlertMoment() == AlertSuspensionMomentEnum.AT_LOGON) {
                alertService.alertCredentialsSuspended(credential);
            }
        } else {
            // always invoke the method. The method handles the smp.alert.user.login_failure.enabled
            alertService.alertCredentialVerificationFailed(credential);
        }
        delayResponse(credentialType, startTime);
        if (isUserSuspended) {
            throw suspendedCredentialsException;
        } else {
            throw badCredentialsException;
        }

    }

    /**
     * Method tests if user account Suspended
     *
     * @param credential the credential to be validated
     * @param startTime the start time of the authentication attempt, used for delay response
     */
    protected void validateIfCredentialIsSuspended(DBCredential credential, long startTime) {

        String username = credential.getUser().getUsername();
        CredentialType credentialType = credential.getCredentialType();

        if (credential.getSequentialLoginFailureCount() == null
                || credential.getSequentialLoginFailureCount() < 0) {
            LOG.trace("User [{}] has no previous failed attempts for credential [{}:{}]", username, credentialType, credential.getName());
            return;
        }

        Integer maxLoginAttempts = getLoginMaxAttempts(credentialType);
        if (maxLoginAttempts == null || maxLoginAttempts < 0) {
            LOG.warn("Max login attempts is not set for credentialType [{}]!", credentialType);
            return;
        }

        if (credential.getLastFailedLoginAttempt() == null) {
            LOG.warn("User [{}] has failed attempts [{}] for credential [{}:{}] but null last Failed login attempt date!", username, credential.getLastFailedLoginAttempt(), credentialType, credential.getName());
            return;
        }
        // check if the last failed attempt is already expired. If yes just clear the attempts
        Integer logSuspension = getLoginSuspensionTimeInSeconds(credentialType);
        if (logSuspension != null && logSuspension > 0
                && ChronoUnit.SECONDS.between(credential.getLastFailedLoginAttempt(), OffsetDateTime.now()) > logSuspension) {
            LOG.warn("User [{}] for credential [{}:{}] suspension is expired! Clear failed login attempts and last failed login attempt", credential.getName(), credentialType, credential.getName());
            credential.setLastFailedLoginAttempt(null);
            credential.setSequentialLoginFailureCount(0);
            credentialDao.update(credential);
            return;
        }

        if (credential.getSequentialLoginFailureCount() < maxLoginAttempts) {
            LOG.debug("User [{}] for credential [{}:{}]  failed login attempt [{}]! did not reach the max failed attempts [{}]", username, credentialType, credential.getName(), credential.getSequentialLoginFailureCount(), maxLoginAttempts);
            return;
        }
        LOG.securityWarn(SMPMessageCode.SEC_USER_SUSPENDED, credential.getName());
        loginAttemptFailedAndThrowError(credential, false, startTime);
    }

    protected Integer getLoginMaxAttempts(CredentialType credentialType) {
        return switch (credentialType) {
            case USERNAME_PASSWORD -> configurationService.getLoginMaxAttempts();
            case ACCESS_TOKEN, CERTIFICATE -> configurationService.getAccessTokenLoginMaxAttempts();
            default -> {
                LOG.debug("Unknown credential type [{}] - return max attempts for username password!", credentialType);
                yield configurationService.getLoginMaxAttempts();
            }
        };
    }

    protected Integer getLoginSuspensionTimeInSeconds(CredentialType credentialType) {
        return switch (credentialType) {
            case USERNAME_PASSWORD -> configurationService.getLoginSuspensionTimeInSeconds();
            case ACCESS_TOKEN, CERTIFICATE -> configurationService.getAccessTokenLoginSuspensionTimeInSeconds();
            default -> {
                LOG.debug("Unknown credential type [{}] - return LoginSuspensionTimeInSeconds for username password!", credentialType);
                yield configurationService.getLoginSuspensionTimeInSeconds();
            }
        };
    }

    protected AlertSuspensionMomentEnum getAlertBeforeUserSuspendedAlertMoment() {
        // the same for all credential types
        return configurationService.getAlertBeforeUserSuspendedAlertMoment();
    }

    protected Integer getLoginFailDelayInMilliSeconds(CredentialType credentialType) {
        // the same for all credential types
        return switch (credentialType) {
            case USERNAME_PASSWORD -> configurationService.getLoginFailDelayInMilliSeconds();
            case ACCESS_TOKEN, CERTIFICATE -> configurationService.getAccessTokenLoginFailDelayInMilliSeconds();
            default -> {
                LOG.debug("Unknown credential type [{}] - return LoginFailDelayInMilliSeconds for username password!", credentialType);
                yield configurationService.getLoginFailDelayInMilliSeconds();
            }
        };
    }
}
