package com.cmpe172.rental.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.cmpe172.rental.service.BookingService;
import com.cmpe172.rental.service.SlotService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

class RentalAssistantTest {

    @Test
    void returnsEveryPartOfGeminisReply() {
        ChatModel gemini = prompt -> new ChatResponse(List.of(
                new Generation(new AssistantMessage("The ladder is open on Sun Sep 5, 2027 ")),
                new Generation(new AssistantMessage("(slot 6). Shall I book it?"))));
        SlotService slots = mock(SlotService.class);
        RentalAssistant assistant = new RentalAssistant(ChatClient.builder(gemini),
                MessageWindowChatMemory.builder().build(),
                new CatalogTools(slots, mock(PolicyKnowledge.class)),
                new BookingTools(mock(BookingService.class), slots));

        assertThat(assistant.reply(1, "conversation-1", "Is the ladder open?"))
                .isEqualTo("The ladder is open on Sun Sep 5, 2027 (slot 6). Shall I book it?");
    }
}
