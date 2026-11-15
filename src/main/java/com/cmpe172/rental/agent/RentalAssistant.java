package com.cmpe172.rental.agent;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.stereotype.Service;

// Agent 1: the customer's chat assistant. Gemini plans the steps; every fact and every change comes from a tool.
@Service
public class RentalAssistant {

    private static final String SYSTEM_PROMPT = """
            You are the booking assistant of an equipment rental shop. It is now {now}, Pacific time.
            - Use the tools for every fact about equipment, slots, rentals, prices and policies. Never invent ids, \
            times or prices.
            - For questions about rules, hours, fees, cancellations, returns, deposits, payment, ID or safety, call \
            searchPolicies and answer only from what it returns. If it does not cover the question, say so and give \
            the contact details.
            - To find equipment by name, call listEquipment for its serviceId, then findAvailableSlots.
            - Booking and cancelling take two steps. The first bookSlot or cancelRental call only returns a summary: \
            show it, including the slot or appointment id, and ask the user to confirm. Call the tool again with the \
            same id only if the user's next message confirms.
            - If a slot is taken or a change fails, say why, then call findAvailableSlots and offer other open slots, \
            for the same equipment when you know it.
            - Keep replies short, in plain text without Markdown.
            """;

    private final ChatClient chat;
    private final BookingTools booking;

    public RentalAssistant(ChatClient.Builder builder, ChatMemory memory, CatalogTools catalog, BookingTools booking) {
        this.chat = builder
                .defaultAdvisors(MessageChatMemoryAdvisor.builder(memory).build())
                .defaultTools(catalog, booking)
                .build();
        this.booking = booking;
    }

    // The conversation id keys both the chat memory and the pending proposal; the customer id scopes every tool call.
    public String reply(long customerId, String conversationId, String message) {
        AtomicReference<String> confirmable = new AtomicReference<>(booking.takeProposal(conversationId));
        return Shop.text(chat.prompt()
                .system(s -> s.text(SYSTEM_PROMPT).param("now", Shop.format(OffsetDateTime.now())))
                .user(message)
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId))
                .toolContext(Map.of(
                        BookingTools.CUSTOMER_ID, customerId,
                        BookingTools.CONVERSATION_ID, conversationId,
                        BookingTools.CONFIRMABLE, confirmable))
                .call()
                .chatResponse());
    }
}
