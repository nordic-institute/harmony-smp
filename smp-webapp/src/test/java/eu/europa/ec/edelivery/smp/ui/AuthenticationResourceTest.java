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
package eu.europa.ec.edelivery.smp.ui;

import eu.europa.ec.edelivery.smp.auth.SMPAuthenticationService;
import eu.europa.ec.edelivery.smp.auth.SMPAuthorizationService;
import eu.europa.ec.edelivery.smp.auth.SMPUserDetails;
import eu.europa.ec.edelivery.smp.auth.UILoginAuthenticationToken;
import eu.europa.ec.edelivery.smp.data.model.user.DBUser;
import eu.europa.ec.edelivery.smp.data.ui.LoginRO;
import eu.europa.ec.edelivery.smp.data.ui.UserRO;
import eu.europa.ec.edelivery.smp.data.ui.auth.SMPAuthority;
import eu.europa.ec.edelivery.smp.services.ConfigurationService;
import eu.europa.ec.edelivery.smp.utils.SMPCookieWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.servlet.view.RedirectView;

import java.util.Collections;

import static eu.europa.ec.edelivery.smp.utils.SMPCookieWriter.SESSION_COOKIE_NAME;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;

class AuthenticationResourceTest {

    SMPAuthenticationService authenticationService = Mockito.mock(SMPAuthenticationService.class);
    SMPAuthorizationService authorizationService = Mockito.mock(SMPAuthorizationService.class);
    ConfigurationService configurationService = Mockito.mock(ConfigurationService.class);
    SMPCookieWriter smpCookieWriter = Mockito.mock(SMPCookieWriter.class);
    CsrfTokenRepository csrfTokenRepository = Mockito.mock(CsrfTokenRepository.class);

    AuthenticationController testInstance = new AuthenticationController(authenticationService,
            authorizationService,
            configurationService,
            smpCookieWriter,
            csrfTokenRepository);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authenticateIssuesNewSessionId() {
        SMPUserDetails userDetails = new SMPUserDetails(new DBUser(), null, Collections.singletonList(SMPAuthority.S_AUTHORITY_USER));
        Mockito.doReturn(new UILoginAuthenticationToken("user", "password", userDetails))
                .when(authenticationService).authenticate("user", "password");
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        String sessionIdBeforeLogin = request.getSession(true).getId();
        // the client sends the session cookie of the existing session: only then the session is migrated
        // (SessionFixationProtectionStrategy checks isRequestedSessionIdValid(), as a servlet container does)
        request.setRequestedSessionId(sessionIdBeforeLogin);
        request.getSession().setAttribute("attributeBeforeLogin", "value");

        testInstance.authenticate(createLoginRO("user", "password"), request, response);

        HttpSession sessionAfterLogin = request.getSession(false);
        assertNotNull(sessionAfterLogin);
        assertNotEquals(sessionIdBeforeLogin, sessionAfterLogin.getId());
        assertEquals("value", sessionAfterLogin.getAttribute("attributeBeforeLogin"));
        assertNotNull(sessionAfterLogin.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY));
        Mockito.verify(smpCookieWriter).writeCookieToResponse(eq(SESSION_COOKIE_NAME), eq(sessionAfterLogin.getId()), anyBoolean(),
                any(), any(), any(), eq(request), eq(response));
    }

    @Test
    void authenticateFailureKeepsSessionAndCookies() {
        Mockito.doThrow(new BadCredentialsException("Bad credentials"))
                .when(authenticationService).authenticate("user", "wrong-password");
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        String sessionIdBeforeLogin = request.getSession(true).getId();
        LoginRO loginRO = createLoginRO("user", "wrong-password");

        assertThrows(BadCredentialsException.class, () -> testInstance.authenticate(loginRO, request, response));

        HttpSession sessionAfterFailure = request.getSession(false);
        assertNotNull(sessionAfterFailure);
        assertEquals(sessionIdBeforeLogin, sessionAfterFailure.getId());
        Mockito.verifyNoInteractions(smpCookieWriter, csrfTokenRepository);
    }

    private LoginRO createLoginRO(String username, String password) {
        LoginRO loginRO = new LoginRO();
        loginRO.setUsername(username);
        loginRO.setPassword(password);
        return loginRO;
    }

    @Test
    void logout() {
        HttpServletRequest request = Mockito.mock(HttpServletRequest.class);
        HttpServletResponse response = Mockito.mock(HttpServletResponse.class);
        Mockito.doNothing().when(authenticationService).logout(Mockito.any(), Mockito.any());
        testInstance.logout(request, response);

        Mockito.verify(authenticationService, Mockito.times(1)).logout(request, response);
    }

    @Test
    void authenticateCAS() {

        HttpServletRequest request = Mockito.mock(HttpServletRequest.class);
        HttpServletResponse response = Mockito.mock(HttpServletResponse.class);
        HttpSession  session = Mockito.mock(HttpSession.class);
        Mockito.doReturn(session).when(request).getSession(Mockito.anyBoolean());
        RedirectView result = testInstance.authenticateCAS(request, response);
        assertNotNull(result);
        assertEquals("../../../#/", result.getUrl());
    }

    @Test
    void getUser() {
        UserRO user = new UserRO();
        Mockito.doReturn(user).when(authorizationService).getLoggedUserData();
        UserRO result = testInstance.getUser();
        assertEquals(user, result);
    }

    @Test
    void recreatedSessionCookie() {
        String cookieName = SESSION_COOKIE_NAME;
        String cookieValue = "CookieValue";
        boolean sessionCookieSecure = true;
        String sessionCookiePath = "getSessionCookiePath";
        String sessionCookieSameSite = "getSessionCookieSameSite";
        Integer sessionCookieMaxAge = 12;

        HttpServletRequest request = Mockito.mock(HttpServletRequest.class);
        HttpServletResponse response = Mockito.mock(HttpServletResponse.class);
        HttpSession session = Mockito.mock(HttpSession.class);
        Mockito.doReturn(session).when(request).getSession(Mockito.anyBoolean());
        Mockito.doReturn(cookieValue).when(session).getId();
        Mockito.doReturn(sessionCookieSecure).when(configurationService).getSessionCookieSecure();
        Mockito.doReturn(sessionCookieMaxAge).when(configurationService).getSessionCookieMaxAge();
        Mockito.doReturn(sessionCookiePath).when(configurationService).getSessionCookiePath();
        Mockito.doReturn(sessionCookieSameSite).when(configurationService).getSessionCookieSameSite();


        Mockito.doNothing().when(smpCookieWriter).writeCookieToResponse(cookieName,
                cookieValue, sessionCookieSecure, sessionCookieMaxAge, sessionCookiePath, sessionCookieSameSite, request, response);

        testInstance.recreatedSessionCookie(request, response);

        Mockito.verify(smpCookieWriter, Mockito.times(1)).writeCookieToResponse(cookieName,
                cookieValue, sessionCookieSecure, sessionCookieMaxAge, sessionCookiePath, sessionCookieSameSite, request, response);
    }
}
