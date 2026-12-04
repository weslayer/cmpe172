package com.cmpe172.rental.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.cmpe172.rental.dto.AppointmentDto;
import com.cmpe172.rental.dto.SlotDto;
import com.cmpe172.rental.notification.NotificationGateway;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

// Real Postgres and Redis. Each test starts from an empty cache and a fresh slot on equipment 1 (provider 1).
@SpringBootTest
class SlotCacheIntegrationTest {

    @Autowired
    private SlotService slots;

    @Autowired
    private BookingService bookings;

    @Autowired
    private CacheManager caches;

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
        caches.getCache(SlotService.OPEN_SLOTS).clear();
    }

    @AfterEach
    void removeSlot() {
        jdbc.update("DELETE FROM appointments WHERE availability_slot_id = ?", slotId);
        jdbc.update("DELETE FROM availability_slots WHERE id = ?", slotId);
        caches.getCache(SlotService.OPEN_SLOTS).clear();
    }

    @Test
    void aRepeatedListingIsServedFromRedis() {
        assertThat(openSlotIds()).contains(slotId);
        // Bypasses the services, so nothing evicts: the next read can only still see the slot if it came from Redis.
        jdbc.update("UPDATE availability_slots SET status = 'BLOCKED' WHERE id = ?", slotId);
        assertThat(openSlotIds()).contains(slotId);
    }

    @Test
    void bookingAndCancellingEvictTheListing() {
        assertThat(openSlotIds()).contains(slotId);

        AppointmentDto booked = bookings.book(1, slotId);
        assertThat(openSlotIds()).doesNotContain(slotId);

        bookings.cancel(1, booked.appointmentId());
        assertThat(openSlotIds()).contains(slotId);
    }

    @Test
    void removingASlotEvictsTheListing() {
        assertThat(openSlotIds()).contains(slotId);
        slots.removeSlot(1, slotId);
        assertThat(openSlotIds()).doesNotContain(slotId);
    }

    private List<Long> openSlotIds() {
        return slots.findAvailable(1L, null, null, 0, 100).content().stream().map(SlotDto::slotId).toList();
    }
}
