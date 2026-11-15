package com.cmpe172.rental.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

// The real MCP endpoint and its own security chain. Seed accounts use the password "password".
@SpringBootTest
@AutoConfigureMockMvc
class McpServerTest {

    private static final String LIST_TOOLS = "{\"jsonrpc\": \"2.0\", \"id\": 1, \"method\": \"tools/list\"}";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void anAccountSeesOnlyTheReadOnlyToolsAndGetsNoSession() throws Exception {
        mockMvc.perform(mcp(LIST_TOOLS).with(httpBasic("customer@example.com", "password")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.tools[*].name")
                        .value(containsInAnyOrder("listEquipment", "findAvailableSlots", "searchPolicies")))
                .andExpect(result -> assertThat(result.getRequest().getSession(false)).isNull());
    }

    @Test
    void anonymousCallsAreChallengedForBasicAuth() throws Exception {
        mockMvc.perform(mcp(LIST_TOOLS))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Basic")))
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void aWrongPasswordIsUnauthorized() throws Exception {
        mockMvc.perform(mcp(LIST_TOOLS).with(httpBasic("customer@example.com", "wrong")))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Basic")));
    }

    private static MockHttpServletRequestBuilder mcp(String json) {
        return post("/mcp").contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM).content(json);
    }
}
