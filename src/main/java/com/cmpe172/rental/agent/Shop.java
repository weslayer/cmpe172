package com.cmpe172.rental.agent;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

// The shop's local time. The model gets readable Pacific times instead of UTC instants it would have to convert.
final class Shop {

    static final ZoneId ZONE = ZoneId.of("America/Los_Angeles");

    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("EEE MMM d, yyyy h:mm a", Locale.US);

    private Shop() {
    }

    static String format(OffsetDateTime time) {
        return time.atZoneSameInstant(ZONE).format(FORMAT);
    }
}
