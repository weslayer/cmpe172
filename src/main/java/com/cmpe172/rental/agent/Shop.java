package com.cmpe172.rental.agent;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.ai.chat.model.ChatResponse;

// Shared by the agents. The model gets readable Pacific times instead of UTC instants it would have to convert.
final class Shop {

    static final ZoneId ZONE = ZoneId.of("America/Los_Angeles");

    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("EEE MMM d, yyyy h:mm a", Locale.US);

    private Shop() {
    }

    static String format(OffsetDateTime time) {
        return time.atZoneSameInstant(ZONE).format(FORMAT);
    }

    // Gemini can answer in several parts; Spring AI makes each a Generation, and content() keeps only the first.
    static String text(ChatResponse response) {
        return response.getResults().stream()
                .map(generation -> Objects.requireNonNullElse(generation.getOutput().getText(), ""))
                .collect(Collectors.joining());
    }
}
