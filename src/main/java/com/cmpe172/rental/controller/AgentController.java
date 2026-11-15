package com.cmpe172.rental.controller;

import com.cmpe172.rental.agent.RentalAssistant;
import com.cmpe172.rental.dto.ChatReply;
import com.cmpe172.rental.dto.ChatRequest;
import com.cmpe172.rental.model.AuthenticatedUser;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class AgentController {

    private final RentalAssistant assistant;

    public AgentController(RentalAssistant assistant) {
        this.assistant = assistant;
    }

    // Customer-only (see SecurityConfig). One conversation per login session.
    @PostMapping("/assistant/chat")
    public ChatReply chat(@AuthenticationPrincipal AuthenticatedUser user, HttpSession session,
            @Valid @RequestBody ChatRequest request) {
        return new ChatReply(assistant.reply(user.getId(), session.getId(), request.message()));
    }
}
