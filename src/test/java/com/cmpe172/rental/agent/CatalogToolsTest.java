package com.cmpe172.rental.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cmpe172.rental.dto.PageResponse;
import com.cmpe172.rental.dto.SlotDto;
import com.cmpe172.rental.service.SlotService;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;

// Calls the tools the way the model does: JSON arguments in, JSON result out.
class CatalogToolsTest {

    private final SlotService slots = mock(SlotService.class);
    private final PolicyKnowledge policies = mock(PolicyKnowledge.class);
    private final ToolCallback[] tools = ToolCallbacks.from(new CatalogTools(slots, policies));

    @Test
    void findsSlotsForOneItemAndShowsPacificTimes() {
        SlotDto slot = new SlotDto(5, 2, "Honda EU2200i Generator", "Generators", "GEN-HONDA-002", 1,
                "Bay Area Equipment Rentals", new BigDecimal("45.00"),
                OffsetDateTime.parse("2027-09-08T15:00:00Z"), OffsetDateTime.parse("2027-09-09T01:00:00Z"));
        when(slots.findAvailable(2L, null, null, 0, 20)).thenReturn(new PageResponse<>(List.of(slot), 0, 20, 1));

        String result = tool("findAvailableSlots").call("{\"serviceId\": 2}");

        assertThat(result).contains("\"slotId\":5", "Wed Sep 8, 2027 8:00 AM", "Wed Sep 8, 2027 6:00 PM");
    }

    @Test
    void offersNoDateFilterToTheModel() {
        assertThat(tool("findAvailableSlots").getToolDefinition().inputSchema()).contains("serviceId")
                .doesNotContain("date");
    }

    @Test
    void theEquipmentFilterIsOptional() {
        when(slots.findAvailable(null, null, null, 0, 20)).thenReturn(new PageResponse<>(List.of(), 0, 20, 0));

        assertThat(tool("findAvailableSlots").call("{}")).isEqualTo("[]");
        verify(slots).findAvailable(null, null, null, 0, 20);
    }

    @Test
    void searchesThePolicies() {
        when(policies.search("late fee?")).thenReturn(List.of("## Returns and late fees ..."));

        assertThat(tool("searchPolicies").call("{\"question\": \"late fee?\"}")).contains("Returns and late fees");
    }

    private ToolCallback tool(String name) {
        return Arrays.stream(tools).filter(t -> t.getToolDefinition().name().equals(name)).findFirst().orElseThrow();
    }
}
