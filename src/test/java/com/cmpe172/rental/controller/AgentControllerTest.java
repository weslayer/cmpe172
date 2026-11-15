package com.cmpe172.rental.controller;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cmpe172.rental.agent.RentalAssistant;
import com.cmpe172.rental.agent.ReturnReminderAgent;
import com.cmpe172.rental.config.SecurityConfig;
import com.cmpe172.rental.dto.ReturnNoticeDto;
import com.cmpe172.rental.model.AuthenticatedUser;
import com.cmpe172.rental.repository.UserRepository;
import com.google.genai.errors.ClientException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(AgentController.class)
@Import(SecurityConfig.class)
class AgentControllerTest {

    private static final AuthenticatedUser CUSTOMER =
            new AuthenticatedUser(1, "customer@example.com", "x", "Casey Customer", "CUSTOMER", null);
    private static final AuthenticatedUser PROVIDER =
            new AuthenticatedUser(2, "provider@example.com", "x", "Pat Provider", "PROVIDER", 1L);
    private static final AuthenticatedUser ADMIN =
            new AuthenticatedUser(3, "admin@example.com", "x", "Avery Admin", "ADMIN", null);

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RentalAssistant assistant;

    @MockitoBean
    private ReturnReminderAgent returnReminders;

    @MockitoBean
    private UserRepository users;

    @Test
    void customerChatsAsThemselvesInTheirSessionsConversation() throws Exception {
        MockHttpSession session = new MockHttpSession();
        when(assistant.reply(1, session.getId(), "hi")).thenReturn("Hello! How can I help?");

        mockMvc.perform(chat("{\"message\": \"hi\"}").session(session).with(user(CUSTOMER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").value("Hello! How can I help?"));
    }

    @Test
    void anonymousChatIsUnauthorized() throws Exception {
        mockMvc.perform(chat("{\"message\": \"hi\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void providerCannotUseTheCustomerAssistant() throws Exception {
        mockMvc.perform(chat("{\"message\": \"hi\"}").with(user(PROVIDER)))
                .andExpect(status().isForbidden());
    }

    @Test
    void blankMessageIsBadRequest() throws Exception {
        mockMvc.perform(chat("{\"message\": \" \"}").with(user(CUSTOMER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("message: must not be blank"));
    }

    @Test
    void geminiFailureIsServiceUnavailable() throws Exception {
        MockHttpSession session = new MockHttpSession();
        when(assistant.reply(1, session.getId(), "hi")).thenThrow(new RuntimeException("Failed to generate content",
                new ClientException(400, "INVALID_ARGUMENT", "API key not valid")));

        mockMvc.perform(chat("{\"message\": \"hi\"}").session(session).with(user(CUSTOMER)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("The assistant is unavailable right now, please try again later"));
    }

    @Test
    void adminRunsTheReturnDueAgentAndSeesTheNoticesSent() throws Exception {
        when(returnReminders.run()).thenReturn(List.of(new ReturnNoticeDto(9, "Please return the generator by 6 PM.")));

        mockMvc.perform(post("/api/admin/return-notices").with(csrf()).with(user(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].appointmentId").value(9))
                .andExpect(jsonPath("$[0].message").value("Please return the generator by 6 PM."));
    }

    @Test
    void onlyAnAdminCanRunTheReturnDueAgent() throws Exception {
        mockMvc.perform(post("/api/admin/return-notices").with(csrf()).with(user(CUSTOMER)))
                .andExpect(status().isForbidden());
        verify(returnReminders, never()).run();
    }

    private static MockHttpServletRequestBuilder chat(String json) {
        return post("/api/assistant/chat").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json);
    }
}
