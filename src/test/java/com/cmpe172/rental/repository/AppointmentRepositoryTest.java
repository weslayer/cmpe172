package com.cmpe172.rental.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.cmpe172.rental.dto.AppointmentDto;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

// Real Postgres, rolled back after each test. Seed: appointment 1 books slot 1 (upcoming),
// and customer 1 has a second booking on a slot that already ended.
@SpringBootTest
@Transactional
class AppointmentRepositoryTest {

    @Autowired
    private AppointmentRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void partialUniqueIndexRejectsASecondBookingForTheSameSlot() {
        assertThatThrownBy(() -> repository.insertBooked(1, 4)).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void cancellingFreesTheSlotForAnotherBooking() {
        repository.markCancelled(1);

        assertThat(repository.existsBooked(1)).isFalse();
        assertThat(repository.get(repository.insertBooked(1, 4)).status()).isEqualTo("BOOKED");
    }

    @Test
    void pastBookingReadsAsCompleted() {
        assertThat(repository.findByCustomer(1))
                .extracting(AppointmentDto::status)
                .containsExactly("COMPLETED", "BOOKED");
    }

    @Test
    void providerSeesBookingsOnTheirEquipmentWithTheCustomer() {
        assertThat(repository.findByProvider(1))
                .extracting(AppointmentDto::status, AppointmentDto::customerEmail)
                .containsExactly(tuple("COMPLETED", "customer@example.com"), tuple("BOOKED", "customer@example.com"));
        assertThat(repository.findByProvider(99)).isEmpty();
    }

    @Test
    void returnsDueAreBookedRentalsEndingWithinADayWithoutANoticeYet() {
        long dueLater = bookSlotEndingIn("2 hours");
        long dueFirst = bookSlotEndingIn("1 hour");
        bookSlotEndingIn("30 hours");
        repository.markReturnNoticeSent(bookSlotEndingIn("3 hours"));
        repository.markCancelled(bookSlotEndingIn("4 hours"));

        assertThat(repository.findReturnsDue(10)).extracting(AppointmentDto::appointmentId)
                .containsExactly(dueFirst, dueLater);
        assertThat(repository.findReturnsDue(1)).extracting(AppointmentDto::appointmentId).containsExactly(dueFirst);
    }

    private long bookSlotEndingIn(String interval) {
        long slotId = jdbc.queryForObject("""
                INSERT INTO availability_slots (service_id, starts_at, ends_at)
                VALUES (1, now() - INTERVAL '1 day', now() + CAST(? AS INTERVAL))
                RETURNING id
                """, Long.class, interval);
        return repository.insertBooked(slotId, 1);
    }
}
