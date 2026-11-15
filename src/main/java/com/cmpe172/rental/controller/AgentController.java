package com.cmpe172.rental.controller;

import com.cmpe172.rental.agent.RentalAssistant;
import com.cmpe172.rental.agent.ReturnReminderAgent;
import com.cmpe172.rental.dto.ChatReply;
import com.cmpe172.rental.dto.ChatRequest;
import com.cmpe172.rental.dto.ReturnNoticeDto;
import com.cmpe172.rental.model.AuthenticatedUser;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class AgentController {

    private final RentalAssistant assistant;
    private final ReturnReminderAgent returnReminders;

    public AgentController(RentalAssistant assistant, ReturnReminderAgent returnReminders) {
        this.assistant = assistant;
        this.returnReminders = returnReminders;
    }

    // Customer-only (see SecurityConfig). One conversation per login session.
    @PostMapping("/assistant/chat")
    public ChatReply chat(@AuthenticationPrincipal AuthenticatedUser user, HttpSession session,
            @Valid @RequestBody ChatRequest request) {
        return new ChatReply(assistant.reply(user.getId(), session.getId(), request.message()));
    }

    // Admin-only. Runs the hourly return-due agent now and returns the notices it sent.
    @PostMapping("/admin/return-notices")
    public List<ReturnNoticeDto> runReturnNotices() {
        return returnReminders.run();
    }
}
