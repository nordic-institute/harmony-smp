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
package eu.europa.ec.edelivery.smp.auth.cas;

import eu.europa.ec.edelivery.smp.services.ConfigurationService;
import eu.europa.ec.edelivery.smp.utils.SmpUrlBuilder;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.cas.ServiceProperties;
import org.springframework.security.cas.authentication.CasAuthenticationProvider;
import org.springframework.security.cas.web.CasAuthenticationFilter;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static eu.europa.ec.edelivery.smp.config.SMPSecurityConstants.SMP_SECURITY_PATH_CAS_AUTHENTICATE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

class SMPCasConfigurerTest {
    ConfigurationService mockConfigService = Mockito.mock(ConfigurationService.class);
    SmpUrlBuilder mockSmpUrlBuilder = Mockito.mock(SmpUrlBuilder.class);

    SMPCasConfigurer testInstance = new SMPCasConfigurer(mockSmpUrlBuilder, mockConfigService);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }


    @Test
    void ecasServiceTicketValidator() throws MalformedURLException {
        String casUrl = "http://cas-server.local/cas";
        String tokenValidator = "laxValidate";

        doReturn(true).when(mockConfigService).isSSOEnabledForUserAuthentication();
        doReturn(new URL(casUrl)).when(mockConfigService).getCasURLRequiredForSso();
        doReturn(tokenValidator).when(mockConfigService).getCasURLTokenValidation();

        SMPCas20ServiceTicketValidator result = testInstance.ecasServiceTicketValidator();
        assertNotNull(result);
        assertEquals(tokenValidator, result.getUrlSuffix());
    }

    @Test
    void disabledSsoCreatesNeitherPropertiesNorFilter() {
        assertNull(testInstance.serviceProperties());
        assertNull(testInstance.casAuthenticationFilter(null, null));
    }

    @Test
    void servicePropertiesUseTheExactCallbackAndPassContainerValidation() throws Exception {
        doReturn(true).when(mockConfigService).isSSOEnabledForUserAuthentication();
        doReturn(new URL("http://callback.local/smp")).when(mockConfigService).getCasCallbackURLRequiredForSso();
        ServiceProperties properties = testInstance.serviceProperties();
        assertEquals("http://callback.local/smp", properties.getService());
        properties.afterPropertiesSet();
    }

    @Test
    void absentValidationParametersKeepOnlyUserDetails() {
        doReturn(null).when(mockConfigService).getCasTokenValidationParams();
        doReturn(null).when(mockConfigService).getCasURLTokenValidationGroups();
        assertEquals(Map.of("userDetails", "true"), testInstance.getCustomParameters());
    }

    @Test
    void getCustomParameters() {
        Map<String, String> testMap = new HashMap<>();
        testMap.put("key1", "val1");
        testMap.put("key2", "val2");
        List<String> groups = Arrays.asList("list1", "list2");
        doReturn(testMap).when(mockConfigService).getCasTokenValidationParams();
        doReturn(groups).when(mockConfigService).getCasURLTokenValidationGroups();

        Map<String, String> result = testInstance.getCustomParameters();

        assertEquals(4, result.size());
        assertEquals("true", result.get("userDetails"));
        assertEquals(String.join(",", groups), result.get("groups"));
        assertEquals("val1", result.get("key1"));
        assertEquals("val2", result.get("key2"));
    }

    @Test
    void casAuthenticationProvider() {
        ServiceProperties serviceProperties = mock(ServiceProperties.class);
        SMPCas20ServiceTicketValidator smpCas20ServiceTicketValidator = mock(SMPCas20ServiceTicketValidator.class);
        SMPCasUserService smpCasUserService = mock(SMPCasUserService.class);
        doReturn(true).when(mockConfigService).isSSOEnabledForUserAuthentication();
        CasAuthenticationProvider provider = testInstance.casAuthenticationProvider(serviceProperties, smpCas20ServiceTicketValidator, smpCasUserService);
        assertNotNull(provider);

    }

    @Test
    void casAuthenticationFilterChangesSessionIdOnLogin() throws Exception {
        ServiceProperties serviceProperties = new ServiceProperties();
        serviceProperties.setAuthenticateAllArtifacts(true);
        AuthenticationManager authenticationManager = mock(AuthenticationManager.class);
        doReturn(new TestingAuthenticationToken("cas_user", "ST-1", "ROLE_USER")).when(authenticationManager).authenticate(any());
        doReturn(true).when(mockConfigService).isSSOEnabledForUserAuthentication();
        CasAuthenticationFilter filter = testInstance.casAuthenticationFilter(authenticationManager, serviceProperties);

        // the browser returns from the CAS server with the session it had before the login
        MockHttpServletRequest request = new MockHttpServletRequest("GET", SMP_SECURITY_PATH_CAS_AUTHENTICATE);
        request.setParameter(ServiceProperties.DEFAULT_CAS_ARTIFACT_PARAMETER, "ST-1");
        request.setRequestedSessionIdValid(true);
        HttpSession sessionBeforeLogin = request.getSession(true);
        sessionBeforeLogin.setAttribute("attributeBeforeLogin", "value");
        String sessionIdBeforeLogin = sessionBeforeLogin.getId();
        MockFilterChain filterChain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), filterChain);

        HttpSession sessionAfterLogin = request.getSession(false);
        assertNotNull(sessionAfterLogin);
        assertNotEquals(sessionIdBeforeLogin, sessionAfterLogin.getId());
        assertEquals("value", sessionAfterLogin.getAttribute("attributeBeforeLogin"));
        assertNotNull(sessionAfterLogin.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY));
        // the request continues to the controller which redirects the user to the UI
        assertNotNull(filterChain.getRequest());
    }

}
