package eu.europa.ec.edelivery.smp.ui.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import eu.europa.ec.edelivery.smp.data.ui.PropertyRO;
import eu.europa.ec.edelivery.smp.exceptions.HarmonyPropertyCustodyException;
import eu.europa.ec.edelivery.smp.exceptions.HarmonyPropertyLockedException;
import eu.europa.ec.edelivery.smp.services.ConfigurationService;
import eu.europa.ec.edelivery.smp.services.ui.UIPropertyService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_PASSWORD;
import static eu.europa.ec.edelivery.smp.ui.ResourceConstants.CONTEXT_PATH_INTERNAL_PROPERTY;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PropertyControllerTest {

    private static final String PROPERTY = "smp.instance.name";

    private final UIPropertyService propertyService = mock(UIPropertyService.class);
    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new PropertyController(propertyService, mock(ConfigurationService.class)))
            .build();

    @Test
    void writingAnEnvironmentProvidedPropertyAnswersAConflictWithTheLockFacts() throws Exception {
        doThrow(new HarmonyPropertyLockedException(PROPERTY, "OPERATOR", "HARMONY_INSTANCE_NAME"))
                .when(propertyService).updatePropertyList(any());

        mvc.perform(put(CONTEXT_PATH_INTERNAL_PROPERTY)
                        .contentType(APPLICATION_JSON)
                        .content(new ObjectMapper().writeValueAsString(
                                List.of(new PropertyRO(PROPERTY, "console-value")))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.property").value(PROPERTY))
                .andExpect(jsonPath("$.lockedByChannel").value("OPERATOR"))
                .andExpect(jsonPath("$.lockedByVariable").value("HARMONY_INSTANCE_NAME"));
    }

    @Test
    void resettingAnEnvironmentProvidedPropertyAnswersTheSameConflict() throws Exception {
        doThrow(new HarmonyPropertyLockedException(PROPERTY, "LEGACY", "SSL_ENABLED"))
                .when(propertyService).resetProperty(anyString());

        mvc.perform(delete(CONTEXT_PATH_INTERNAL_PROPERTY + "/" + PROPERTY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.lockedByChannel").value("LEGACY"))
                .andExpect(jsonPath("$.lockedByVariable").value("SSL_ENABLED"));
    }

    @Test
    void writingASecurityMaterialPropertyAnswersAConflictUnderItsOwnBodyField() throws Exception {
        // the same status as the lock, told apart by the field: the console renders a different
        // sentence because there is no variable to remove and no channel to explain
        doThrow(new HarmonyPropertyCustodyException(KEYSTORE_PASSWORD.getProperty()))
                .when(propertyService).updatePropertyList(any());

        mvc.perform(put(CONTEXT_PATH_INTERNAL_PROPERTY)
                        .contentType(APPLICATION_JSON)
                        .content(new ObjectMapper().writeValueAsString(
                                List.of(new PropertyRO(KEYSTORE_PASSWORD.getProperty(), "console-value")))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.propertyUnderCustody").value(KEYSTORE_PASSWORD.getProperty()))
                .andExpect(jsonPath("$.lockedByChannel").doesNotExist());
    }

    @Test
    void resettingASecurityMaterialPropertyAnswersTheSameCustodyConflict() throws Exception {
        doThrow(new HarmonyPropertyCustodyException(KEYSTORE_PASSWORD.getProperty()))
                .when(propertyService).resetProperty(anyString());

        mvc.perform(delete(CONTEXT_PATH_INTERNAL_PROPERTY + "/" + KEYSTORE_PASSWORD.getProperty()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.propertyUnderCustody").value(KEYSTORE_PASSWORD.getProperty()));
    }

    @Test
    void theConflictBodyCarriesNoRenderedMessage() throws Exception {
        doThrow(new HarmonyPropertyLockedException(PROPERTY, "RAW", "SMP_INSTANCE_NAME"))
                .when(propertyService).resetProperty(anyString());

        mvc.perform(delete(CONTEXT_PATH_INTERNAL_PROPERTY + "/" + PROPERTY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").doesNotExist())
                .andExpect(jsonPath("$.errorDescription").doesNotExist());
    }
}
