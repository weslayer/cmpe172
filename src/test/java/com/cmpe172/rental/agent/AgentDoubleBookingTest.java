package com.cmpe172.rental.agent;

import static com.cmpe172.rental.agent.BookingTools.CONFIRMABLE;
import static com.cmpe172.rental.agent.BookingTools.CONVERSATION_ID;
import static com.cmpe172.rental.agent.BookingTools.CUSTOMER_ID;
import static org.assertj.core.api.Assertions.assertThat;

import com.cmpe172.rental.notification.NotificationGateway;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

// The agent's book tool goes through BookingService's transaction, so two customers confirming the same slot at once
// through the agent still get exactly one booking. The tool is invoked the way Gemini invokes it: by name, with JSON.
@SpringBootTest
class AgentDoubleBookingTest {

    @Autowired
    private BookingTools bookingTools;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private NotificationGateway notifications;

    private long slotId;

    @BeforeEach
    void createSlot() {
        slotId = jdbc.queryForObject("""
                INSERT INTO availability_slots (service_id, starts_at, ends_at)
                VALUES (1, now() + INTERVAL '30 days', now() + INTERVAL '31 days')
                RETURNING id
                """, Long.class);
    }

    @AfterEach
    void removeSlot() {
        jdbc.update("DELETE FROM appointments WHERE availability_slot_id = ?", slotId);
        jdbc.update("DELETE FROM availability_slots WHERE id = ?", slotId);
    }

    @Test
    void twoCustomersConfirmingTheSameSlotThroughTheAgentGetOneBooking() throws Exception {
        ToolCallback bookSlot = Arrays.stream(ToolCallbacks.from(bookingTools))
                .filter(tool -> tool.getToolDefinition().name().equals("bookSlot"))
                .findFirst().orElseThrow();
        String arguments = "{\"slotId\": " + slotId + "}";
        long[] customers = {1, 4};

        // Turn 1 in each customer's conversation: the agent proposes the slot and books nothing.
        for (long customer : customers) {
            assertThat(bookSlot.call(arguments, turn(customer))).contains("NOT DONE YET");
        }

        // Turn 2: both customers say yes at the same moment.
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Future<String>> confirmations = new ArrayList<>();
        for (long customer : customers) {
            ToolContext confirmation = turn(customer);
            confirmations.add(pool.submit(() -> {
                go.await();
                return bookSlot.call(arguments, confirmation);
            }));
        }
        go.countDown();
        List<String> results = new ArrayList<>();
        for (Future<String> confirmation : confirmations) {
            results.add(confirmation.get(10, TimeUnit.SECONDS));
        }
        pool.shutdown();

        assertThat(results).filteredOn(result -> result.contains("Booked: appointment")).hasSize(1);
        assertThat(results).filteredOn(result -> result.contains("Not done: Slot " + slotId + " is already booked"))
                .hasSize(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM appointments WHERE availability_slot_id = ? AND status = 'BOOKED'",
                Integer.class, slotId)).isEqualTo(1);
    }

    // One chat turn in this customer's conversation, set up the way RentalAssistant does it.
    private ToolContext turn(long customerId) {
        String conversation = "conversation-" + customerId;
        return new ToolContext(Map.of(CUSTOMER_ID, customerId, CONVERSATION_ID, conversation,
                CONFIRMABLE, new AtomicReference<>(bookingTools.takeProposal(conversation))));
    }
}
