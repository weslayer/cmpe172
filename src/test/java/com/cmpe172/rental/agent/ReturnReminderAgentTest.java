package com.cmpe172.rental.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.cmpe172.rental.dto.AppointmentDto;
import com.cmpe172.rental.dto.NotificationRequest;
import com.cmpe172.rental.dto.ReturnNoticeDto;
import com.cmpe172.rental.notification.NotificationGateway;
import com.cmpe172.rental.repository.AppointmentRepository;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

// Gemini is replaced by a fake ChatModel that records each prompt and fails for a chosen customer.
class ReturnReminderAgentTest {

    private static final String NOTICE = "Hi, please return the generator by 6:00 PM.";
    private static final OffsetDateTime START = OffsetDateTime.parse("2027-09-08T15:00:00Z");
    private static final OffsetDateTime END = OffsetDateTime.parse("2027-09-09T01:00:00Z");
    private static final AppointmentDto CASEY = rental(9, "Casey Customer", "customer@example.com");
    private static final AppointmentDto JORDAN = rental(10, "Jordan Lee", "jordan@example.com");

    private final AppointmentRepository appointments = mock(AppointmentRepository.class);
    private final PolicyKnowledge policies = mock(PolicyKnowledge.class);
    private final NotificationGateway notifications = mock(NotificationGateway.class);
    private final List<String> prompts = new ArrayList<>();
    private String failFor = "nobody";
    private final ChatModel gemini = prompt -> {
        prompts.add(prompt.getContents());
        if (prompt.getContents().contains(failFor)) {
            throw new RuntimeException("Failed to generate content");
        }
        // Gemini often answers in more than one part.
        return new ChatResponse(List.of(new Generation(new AssistantMessage("Hi, please return the generator ")),
                new Generation(new AssistantMessage("by 6:00 PM."))));
    };
    private final ReturnReminderAgent agent =
            new ReturnReminderAgent(appointments, policies, notifications, ChatClient.builder(gemini));

    @BeforeEach
    void lateFeePolicy() {
        when(policies.search(anyString())).thenReturn(List.of("## Returns and late fees\nThere is a 30-minute grace period."));
        when(notifications.send(any())).thenReturn(true);
    }

    @Test
    void writesTheNoticeFromTheRentalAndPolicyThenSendsAndMarksIt() {
        when(appointments.findReturnsDue(10)).thenReturn(List.of(CASEY));

        assertThat(agent.run()).containsExactly(new ReturnNoticeDto(9, NOTICE));

        assertThat(prompts.getFirst())
                .contains("Casey", "Honda EU2200i Generator", "GEN-HONDA-002", "Wed Sep 8, 2027 6:00 PM", "30-minute grace")
                .doesNotContain("Casey Customer", "customer@example.com");
        verify(notifications).send(
                new NotificationRequest("customer@example.com", "RETURN_DUE", NOTICE, "appointment-9-RETURN_DUE"));
        verify(appointments).markReturnNoticeSent(9);
    }

    @Test
    void anUndeliveredNoticeIsNotMarkedSoTheNextRunRetries() {
        when(appointments.findReturnsDue(10)).thenReturn(List.of(CASEY));
        when(notifications.send(any())).thenReturn(false);

        assertThat(agent.run()).isEmpty();
        verify(appointments, never()).markReturnNoticeSent(anyLong());
    }

    @Test
    void aModelFailureForOneRentalDoesNotStopTheOthers() {
        when(appointments.findReturnsDue(10)).thenReturn(List.of(CASEY, JORDAN));
        failFor = "Casey";

        assertThat(agent.run()).containsExactly(new ReturnNoticeDto(10, NOTICE));
        verify(appointments, never()).markReturnNoticeSent(9);
        verify(appointments).markReturnNoticeSent(10);
    }

    @Test
    void nothingDueSpendsNoGeminiCalls() {
        when(appointments.findReturnsDue(10)).thenReturn(List.of());

        assertThat(agent.run()).isEmpty();
        assertThat(prompts).isEmpty();
        verifyNoInteractions(policies);
    }

    private static AppointmentDto rental(long id, String customer, String email) {
        return new AppointmentDto(id, "BOOKED", 42, START, END, "Honda EU2200i Generator", "GEN-HONDA-002",
                "Bay Area Equipment Rentals", customer, email);
    }
}
