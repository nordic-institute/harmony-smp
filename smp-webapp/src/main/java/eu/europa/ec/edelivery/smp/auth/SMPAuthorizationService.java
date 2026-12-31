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
package eu.europa.ec.edelivery.smp.auth;

import eu.europa.ec.edelivery.smp.auth.enums.SMPUserAuthenticationTypes;
import eu.europa.ec.edelivery.smp.data.dao.CredentialDao;
import eu.europa.ec.edelivery.smp.data.dao.DomainMemberDao;
import eu.europa.ec.edelivery.smp.data.dao.GroupMemberDao;
import eu.europa.ec.edelivery.smp.data.dao.ResourceMemberDao;
import eu.europa.ec.edelivery.smp.data.dao.UserDao;
import eu.europa.ec.edelivery.smp.data.enums.MembershipRoleType;
import eu.europa.ec.edelivery.smp.data.model.user.DBCredential;
import eu.europa.ec.edelivery.smp.data.model.user.DBUser;
import eu.europa.ec.edelivery.smp.data.ui.UserRO;
import eu.europa.ec.edelivery.smp.data.ui.auth.SMPAuthority;
import eu.europa.ec.edelivery.smp.exceptions.ErrorMessageType;
import eu.europa.ec.edelivery.smp.exceptions.SMPBadCredentialsException;
import eu.europa.ec.edelivery.smp.exceptions.SMPRuntimeException;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import eu.europa.ec.edelivery.smp.services.ConfigurationService;
import eu.europa.ec.edelivery.smp.services.SMPExceptionLanguageService;
import eu.europa.ec.edelivery.smp.utils.SMPCookieWriter;
import eu.europa.ec.edelivery.smp.utils.SessionSecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.lang3.StringUtils;
import org.springframework.core.convert.ConversionService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationException;
import org.springframework.stereotype.Service;

import java.net.URL;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Optional;
import java.util.stream.Collectors;

import static eu.europa.ec.edelivery.smp.data.ui.auth.SMPAuthority.S_AUTHORITY_TOKEN_SYSTEM_ADMIN;
import static eu.europa.ec.edelivery.smp.utils.SMPCookieWriter.SESSION_COOKIE_NAME;

/**
 * @author Sebastian-Ion TINCU
 * @since 4.1
 */
@Service("smpAuthorizationService")
public class SMPAuthorizationService {
    private static final String ERR_INVALID_OR_NULL = "Invalid or Expired session! Please login again.";
    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(SMPAuthorizationService.class);

    private final UserDao userDao;
    private final DomainMemberDao domainMemberDao;
    private final GroupMemberDao groupMemberDao;
    private final ResourceMemberDao resourceMemberDao;
    private final CredentialDao credentialDao;

    private final ConversionService conversionService;
    private final ConfigurationService configurationService;
    private final SMPCookieWriter smpCookieWriter;


    public SMPAuthorizationService(UserDao userDao,
                                   DomainMemberDao domainMemberDao,
                                   GroupMemberDao groupMemberDao,
                                   ResourceMemberDao resourceMemberDao,
                                   CredentialDao credentialDao,
                                   ConversionService conversionService,
                                   ConfigurationService configurationService,
                                   SMPExceptionLanguageService smpExceptionLanguageService,
                                   SMPCookieWriter smpCookieWriter) {
        this.userDao = userDao;
        this.domainMemberDao = domainMemberDao;
        this.groupMemberDao = groupMemberDao;
        this.resourceMemberDao = resourceMemberDao;
        this.credentialDao = credentialDao;
        this.conversionService = conversionService;
        this.configurationService = configurationService;
        this.smpCookieWriter = smpCookieWriter;
    }

    public boolean isSystemAdministrator() {
        return isSMPUserMatchingAnyAuthority(S_AUTHORITY_TOKEN_SYSTEM_ADMIN);
    }

    public boolean isDomainAdministrator(String domainEncId) {
        SMPUserDetails userDetails = getAndValidateUserDetails();
        Long domainId;
        try {
            domainId = SessionSecurityUtils.decryptEntityId(domainEncId);
        } catch (SMPRuntimeException | NumberFormatException ex) {
            LOG.error("Error occurred while decrypting domain-id:[" + domainEncId + "]", ex);
            throw new SMPBadCredentialsException(ErrorMessageType.UNAUTHORIZED_INVALID_USERNAME_PASSWORD);
        }
        return domainMemberDao.isUserDomainMemberWithRole(userDetails.getUser().getId(), Collections.singletonList(domainId), MembershipRoleType.ADMIN);
    }

    public boolean isGroupAdministrator(String groupEncId) {
        SMPUserDetails userDetails = getAndValidateUserDetails();
        Long groupId = getIdFromEncryptedString(groupEncId, false);
        return groupMemberDao.isUserGroupMemberWithRole(userDetails.getUser().getId(), Collections.singletonList(groupId), MembershipRoleType.ADMIN);
    }

    public boolean isResourceAdministrator(String resourceEncId) {
        SMPUserDetails userDetails = getAndValidateUserDetails();
        Long resourceId = getIdFromEncryptedString(resourceEncId, false);
        return resourceMemberDao.isUserResourceMemberWithRole(userDetails.getUser().getId(), resourceId, MembershipRoleType.ADMIN);
    }

    public boolean isResourceReviewer(String resourceEncId) {
        SMPUserDetails userDetails = getAndValidateUserDetails();
        Long resourceId = getIdFromEncryptedString(resourceEncId, false);
        return resourceMemberDao.isUserResourceMemberWithReviewPermission(userDetails.getUser().getId(), resourceId);
    }

    public boolean isResourceMember(String resourceEncId) {
        SMPUserDetails userDetails = getAndValidateUserDetails();
        Long resourceId = getIdFromEncryptedString(resourceEncId, false);
        return resourceMemberDao.isUserResourceMember(userDetails.getUser().getId(), resourceId);
    }

    public boolean isAnyDomainAdministrator() {
        SMPUserDetails userDetails = getAndValidateUserDetails();
        return domainMemberDao.isUserAnyDomainAdministrator(userDetails.getUser().getId());
    }

    public boolean isAnyGroupAdministrator() {
        SMPUserDetails userDetails = getAndValidateUserDetails();
        return groupMemberDao.isUserGroupAdministrator(userDetails.getUser().getId());
    }

    /**
     * Returns true if logged user is administrator for any of the domain group
     *
     * @param domainEncId
     * @return true if logged user is group administrator in domain
     */
    public boolean isAnyDomainGroupAdministrator(String domainEncId) {
        SMPUserDetails userDetails = getAndValidateUserDetails();
        Long domainId = getIdFromEncryptedString(domainEncId, false);
        return groupMemberDao.isUserAnyDomainGroupResourceMemberWithRole(userDetails.getUser().getId(), domainId, MembershipRoleType.ADMIN);
    }

    /**
     * Returns true if logged user is administrator for any of the resources on group
     *
     * @param groupEncId
     * @return true if logged user is resource administrator in the group
     */
    public boolean isAnyGroupResourceAdministrator(String groupEncId) {
        SMPUserDetails userDetails = getAndValidateUserDetails();
        Long groupId = getIdFromEncryptedString(groupEncId, false);
        return resourceMemberDao.isUserAnyGroupResourceMemberWithRole(userDetails.getUser().getId(), groupId, MembershipRoleType.ADMIN);
    }

    public boolean isAnyResourceAdministrator() {
        SMPUserDetails userDetails = getAndValidateUserDetails();
        return domainMemberDao.isUserResourceAdministrator(userDetails.getUser().getId());
    }

    public boolean isSMPUserMatchingAnyAuthority(String... authorities) {
        if (authorities == null || authorities.length == 0) {
            LOG.debug("No authorities provided for SMP authorization");
            return false;
        }

        SMPUserDetails userDetails = getAndValidateUserDetails();
        boolean hasRole = Arrays.stream(authorities)
                .anyMatch(authority -> hasSessionUserRole(authority, userDetails));
        LOG.debug("User [{}] matching at least one of the provided SMP authorities {}: [{}]", userDetails.getUsername(), Arrays.toString(authorities), hasRole);
        return hasRole;
    }

    public boolean isCurrentlyLoggedIn(String userId) {
        if (userId == null || userId.isEmpty()) {
            LOG.warn("User ID is null or empty, cannot validate logged in user.");
            return false;
        }
        SMPUserDetails userDetails = getAndValidateUserDetails();
        Long entityId = getIdFromEncryptedString(userId, true);
        return entityId.equals(userDetails.getUser().getId());
    }


    private boolean hasSessionUserRole(String role, SMPUserDetails userDetails) {
        return userDetails.getAuthorities().stream().anyMatch(grantedAuthority ->
                StringUtils.equals(role, grantedAuthority.getAuthority())
        );
    }

    /**
     * Returns a user resource with password credentials removed and authorities populated for use in the front-end.
     *
     * @param userRO The user resource to sanitize for use in the front-end.
     * @return the sanitized user resource
     */
    public UserRO sanitize(UserRO userRO) {

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null) {
            userRO.setAuthorities(authentication.getAuthorities().stream().map(SMPAuthority.class::cast).collect(Collectors.toList()));
        }
        return userRO;
    }

    public SMPUserDetails getAndValidateUserDetails() {
        SMPUserDetails userDetails = SessionSecurityUtils.getSessionUserDetails();
        if (userDetails == null) {
            throw new SessionAuthenticationException(ERR_INVALID_OR_NULL);
        }
        validatePasswordNotChanged(userDetails);
        return userDetails;
    }

    private void validatePasswordNotChanged(SMPUserDetails userDetails) {
        if (userDetails == null || userDetails.getUser() == null) {
            return;
        }
        if (userDetails.isCasAuthenticated() || userDetails.isJwtAuthenticated()) {
            return;
        }
        Optional<DBCredential> credentialOpt = credentialDao.findUsernamePasswordCredentialForUserIdAndUI(userDetails.getUser().getId());
        if (credentialOpt.isEmpty()) {
            return;
        }
        OffsetDateTime currentChangedOn = credentialOpt.get().getChangedOn();
        OffsetDateTime sessionChangedOn = userDetails.getCredentialChangedOn();
        if (currentChangedOn != null && (sessionChangedOn == null || currentChangedOn.isAfter(sessionChangedOn))) {
            LOG.info(SMPLogger.SECURITY_MARKER, "Password changed for user [{}]. Invalidating session", userDetails.getUsername());
            throw new SessionAuthenticationException(ERR_INVALID_OR_NULL);
        }
    }

    public void refreshSessionCredentialChangedOn(SMPUserDetails userDetails) {
        if (userDetails == null || userDetails.getUser() == null) {
            return;
        }
        Optional<DBCredential> credentialOpt = credentialDao.findUsernamePasswordCredentialForUserIdAndUI(userDetails.getUser().getId());
        credentialOpt.map(DBCredential::getChangedOn).ifPresent(userDetails::setCredentialChangedOn);
    }

    public void keepSessionAfterCredentialChange(SMPUserDetails userDetails, HttpServletRequest request, HttpServletResponse response) {
        refreshSessionCredentialChangedOn(userDetails);
        String sessionId = request.changeSessionId();
        smpCookieWriter.writeCookieToResponse(SESSION_COOKIE_NAME,
                sessionId,
                configurationService.getSessionCookieSecure(),
                configurationService.getSessionCookieMaxAge(),
                configurationService.getSessionCookiePath(),
                configurationService.getSessionCookieSameSite(),
                request, response);
    }

    public UserRO getLoggedUserData() {
        SMPUserDetails userDetails = getAndValidateUserDetails();

        // refresh data from database!
        DBUser dbUser = userDao.find(userDetails.getUser().getId());
        if (dbUser == null || !dbUser.isActive()) {
            LOG.warn("User: [{}] with id [{}] does not exists anymore or is not active.",
                    userDetails.getUser().getId(),
                    userDetails.getUser().getUsername());
            return null;
        }
        UserRO userRO = getUserData(dbUser, userDetails.getAuthorities());
        userRO.setCasAuthenticated(userDetails.isCasAuthenticated());
        return userRO;
    }

    public UserRO getUserData(DBUser user, Collection<? extends GrantedAuthority> authorities) {
        UserRO userRO = conversionService.convert(user, UserRO.class);
        return userRO == null ? null : getUpdatedUserData(userRO, authorities);
    }

    /**
     * Method updates data with "show expire dialog" flag, forces the password change flag and
     * sanitize ui data/
     *
     * @param userRO
     * @return updated user data according to SMP configuration
     */
    public UserRO getUpdatedUserData(UserRO userRO, Collection<? extends GrantedAuthority> authorities) {
        userRO.setShowPasswordExpirationWarning(userRO.getPasswordExpireOn() != null &&
                OffsetDateTime.now().plusDays(configurationService.getPasswordPolicyUIWarningDaysBeforeExpire())
                        .isAfter(userRO.getPasswordExpireOn()));

        userRO.setForceChangePassword(userRO.isPasswordExpired() && configurationService.getPasswordPolicyForceChangeIfExpired());
        // set cas authentication data
        if (configurationService.getUIAuthenticationTypes().contains(SMPUserAuthenticationTypes.SSO)) {
            URL casUrlData = configurationService.getCasUserDataURL();
            userRO.setCasUserDataUrl(casUrlData != null ? casUrlData.toString() : null);
        }

        int sessionTimeoutForRoles = configurationService.getSessionTimeoutForRoles(authorities);
        userRO.setSessionMaxIntervalTimeoutInSeconds(sessionTimeoutForRoles);

        return sanitize(userRO);
    }

    protected Long getIdFromEncryptedString(String entityId, boolean userEntity) {
        try {
            return SessionSecurityUtils.decryptEntityId(entityId);
        } catch (SMPRuntimeException | NumberFormatException ex) {
            LOG.error("Error occurred while decrypting entity-id:[" + entityId + "]", ex);
            if (userEntity) {
                throw new SMPBadCredentialsException(ErrorMessageType.UNAUTHORIZED_UNAUTHORIZED_INVALID_USER_IDENTIFIER);
            }
            throw new SMPBadCredentialsException(ErrorMessageType.UNAUTHORIZED_UNAUTHORIZED_INVALID_IDENTIFIER);
        }
    }
}
