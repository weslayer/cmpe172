package com.cmpe172.rental.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.cmpe172.rental.dto.SlotDto;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runs against a real Postgres (local docker-compose db, or the CI service
 * container) so Liquibase applies schema.sql and seed.sql. Assertions rely on
 * the fixed seed data in seed.sql — see that file for the slot/appointment
 * layout being asserted on here.
 */
@SpringBootTest
class SlotRepositoryTest {

    @Autowired
    private SlotRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void excludesSlotsWithAnActiveAppointment() {
        List<SlotDto> slots = repository.findAvailable(1L, null, null, 0, 20);

        assertThat(slots).extracting(SlotDto::slotId).doesNotContain(1L).contains(2L, 3L);
    }

    @Test
    void findsOneSlotOnlyWhileItIsAvailable() {
        assertThat(repository.findAvailableById(2)).get().extracting(SlotDto::slotId).isEqualTo(2L);
        assertThat(repository.findAvailableById(1)).isEmpty(); // booked in the seed data
        assertThat(repository.findAvailableById(999)).isEmpty();
    }

    @Test
    void findsTheEquipmentOfAnySlotEvenWhenBooked() {
        assertThat(repository.findServiceId(1)).contains(1L); // booked in the seed data
        assertThat(repository.findServiceId(999)).isEmpty();
    }

    @Test
    void filtersByServiceAndDate() {
        List<SlotDto> slots = repository.findAvailable(1L, null, LocalDate.of(2027, 9, 6), 0, 20);

        assertThat(slots).extracting(SlotDto::slotId).containsExactly(2L);
    }

    @Test
    void filtersByProviderThroughTheOwningService() {
        List<SlotDto> slots = repository.findAvailable(null, 1L, null, 0, 20);

        assertThat(slots).hasSize(12).extracting(SlotDto::providerId).containsOnly(1L);
        assertThat(repository.findAvailable(null, 99L, null, 0, 20)).isEmpty();
    }

    @Test
    void paginatesWithLimitAndOffset() {
        List<SlotDto> firstPage = repository.findAvailable(null, 1L, null, 0, 5);
        List<SlotDto> secondPage = repository.findAvailable(null, 1L, null, 1, 5);

        assertThat(firstPage).hasSize(5);
        assertThat(secondPage).isNotEmpty();
        assertThat(firstPage).doesNotContainAnyElementsOf(secondPage);
    }

    @Test
    void countMatchesFindAvailableSizeWhenPageCoversAllResults() {
        long count = repository.countAvailable(1L, null, null);

        assertThat(count).isEqualTo(repository.findAvailable(1L, null, null, 0, 20).size());
    }

    @Test
    @Transactional
    void excludesSlotsThatAlreadyStarted() {
        Long pastSlotId = jdbc.queryForObject("""
                INSERT INTO availability_slots (service_id, starts_at, ends_at)
                VALUES (1, now() - INTERVAL '2 days', now() - INTERVAL '1 day')
                RETURNING id
                """, Long.class);

        assertThat(repository.findAvailable(1L, null, null, 0, 100))
                .extracting(SlotDto::slotId).doesNotContain(pastSlotId);
    }

    @Test
    @Transactional
    void createdSlotIsAvailableUntilBlocked() {
        OffsetDateTime start = OffsetDateTime.now().plusDays(60).withNano(0);
        long id = repository.insert(3, start, start.plusHours(6));

        assertThat(repository.get(id).serviceId()).isEqualTo(3);
        assertThat(repository.findAvailable(3L, null, null, 0, 100)).extracting(SlotDto::slotId).contains(id);

        repository.block(id);

        assertThat(repository.findAvailable(3L, null, null, 0, 100)).extracting(SlotDto::slotId).doesNotContain(id);
    }
}
