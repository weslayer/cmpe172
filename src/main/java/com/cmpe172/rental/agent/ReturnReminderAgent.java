package com.cmpe172.rental.agent;

import com.cmpe172.rental.dto.AppointmentDto;
import com.cmpe172.rental.dto.NotificationRequest;
import com.cmpe172.rental.dto.ReturnNoticeDto;
import com.cmpe172.rental.notification.NotificationGateway;
import com.cmpe172.rental.repository.AppointmentRepository;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

// Agent 2: every hour, finds rentals due back within a day, has Gemini write each customer a return reminder grounded
// in the late-return policy, and sends it through the notification service. Nobody prompts it.
@Service
public class ReturnReminderAgent {

    private static final Logger log = LoggerFactory.getLogger(ReturnReminderAgent.class);
    // Keeps one run inside the free tier's requests-per-minute limit; the next run picks up the rest.
    private static final int MAX_PER_RUN = 10;
    private static final String TYPE = "RETURN_DUE";

    private static final String INSTRUCTIONS = """
            You write short return reminders for an equipment rental shop. Write 2 to 4 friendly sentences to the \
            customer: name the equipment and the exact return deadline, and mention the late-return rules using only \
            the policy text given. Plain text only, no subject line, no placeholders, no signature.
            """;

    private final AppointmentRepository appointments;
    private final PolicyKnowledge policies;
    private final NotificationGateway notifications;
    private final ChatClient chat;

    public ReturnReminderAgent(AppointmentRepository appointments, PolicyKnowledge policies,
            NotificationGateway notifications, ChatClient.Builder builder) {
        this.appointments = appointments;
        this.policies = policies;
        this.notifications = notifications;
        this.chat = builder.defaultSystem(INSTRUCTIONS).build();
    }

    @Scheduled(cron = "${agents.return-notices.cron:0 0 * * * *}")
    public void scheduledRun() {
        run();
    }

    // ponytail: synchronized keeps the schedule and the admin trigger from overlapping on one instance;
    // several instances would need a claim UPDATE or ShedLock.
    public synchronized List<ReturnNoticeDto> run() {
        List<AppointmentDto> due = appointments.findReturnsDue(MAX_PER_RUN);
        if (due.isEmpty()) {
            return List.of();
        }
        String latePolicy = String.join("\n\n",
                policies.search("returning equipment late, late fees and grace period"));
        List<ReturnNoticeDto> sent = new ArrayList<>();
        for (AppointmentDto rental : due) {
            try {
                String message = Shop.text(chat.prompt().user(prompt(rental, latePolicy)).call().chatResponse());
                if (notifications.send(new NotificationRequest(rental.customerEmail(), TYPE, message,
                        "appointment-" + rental.appointmentId() + "-" + TYPE))) {
                    appointments.markReturnNoticeSent(rental.appointmentId());
                    sent.add(new ReturnNoticeDto(rental.appointmentId(), message));
                }
            } catch (RuntimeException ex) {
                log.warn("Return notice for appointment {} not sent, will retry next run: {}",
                        rental.appointmentId(), ex.toString());
            }
        }
        log.info("Return-due agent sent {} of {} notices", sent.size(), due.size());
        return sent;
    }

    // Only what the reminder needs goes to Gemini: a first name, the item, and the deadline. No email address.
    private static String prompt(AppointmentDto rental, String latePolicy) {
        return """
                Customer first name: %s
                Equipment: %s (asset tag %s), from %s
                Return deadline: %s, Pacific time

                Late-return policy:
                %s
                """.formatted(rental.customerName().split(" ")[0], rental.serviceName(), rental.assetTag(),
                rental.providerName(), Shop.format(rental.endsAt()), latePolicy);
    }
}
