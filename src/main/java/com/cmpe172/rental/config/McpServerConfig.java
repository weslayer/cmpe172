package com.cmpe172.rental.config;

import com.cmpe172.rental.agent.CatalogTools;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class McpServerConfig {

    // Read-only tools only. Booking stays in the chat, where the confirm step and the signed-in customer are.
    @Bean
    ToolCallbackProvider mcpTools(CatalogTools catalog) {
        return MethodToolCallbackProvider.builder().toolObjects(catalog).build();
    }
}
