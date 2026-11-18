package com.cmpe172.rental.agent;

import com.cmpe172.rental.dto.SlotDto;
import com.cmpe172.rental.service.SlotService;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

// Read-only tools that need no signed-in user; the chat agent and the MCP server share them.
@Component
public class CatalogTools {

    private static final int MAX_SLOTS = 20;

    private final SlotService slots;
    private final PolicyKnowledge policies;

    public CatalogTools(SlotService slots, PolicyKnowledge policies) {
        this.slots = slots;
        this.policies = policies;
    }

    record Equipment(long serviceId, String name, String category, String assetTag, BigDecimal dailyRate,
            String provider) {
    }

    record OpenSlot(long slotId, long serviceId, String equipment, String assetTag, BigDecimal dailyRate,
            String provider, String starts, String ends) {

        static OpenSlot of(SlotDto s) {
            return new OpenSlot(s.slotId(), s.serviceId(), s.serviceName(), s.assetTag(), s.dailyRate(),
                    s.providerName(), Shop.format(s.startsAt()), Shop.format(s.endsAt()));
        }
    }

    @Tool(description = "List the rentable equipment with its serviceId, category, asset tag and daily rate in USD.")
    public List<Equipment> listEquipment() {
        return slots.equipment(null).stream()
                .map(e -> new Equipment(e.serviceId(), e.name(), e.category(), e.assetTag(), e.dailyRate(),
                        e.providerName()))
                .toList();
    }

    // No date filter: the model passed one exact day for ranges like "early September" and wrongly found nothing.
    @Tool(description = """
            Find open rental slots that can be booked, earliest first, at most 20. Times are Pacific. Read the dates \
            in the results to answer date questions. Use listEquipment first to get the serviceId of a named piece \
            of equipment.""")
    public List<OpenSlot> findAvailableSlots(
            @ToolParam(required = false, description = "Only slots for this equipment") Long serviceId) {
        return slots.findAvailable(serviceId, null, null, 0, MAX_SLOTS).content().stream().map(OpenSlot::of).toList();
    }

    @Tool(description = """
            Search the shop's rental policies and FAQ: hours, booking, cancellation, returns and late fees, deposit, \
            payment, ID, safety, contact. Answer policy questions only from what this returns.""")
    public List<String> searchPolicies(@ToolParam(description = "The customer's question") String question) {
        return policies.search(question);
    }
}
