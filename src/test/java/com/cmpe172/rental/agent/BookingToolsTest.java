package com.cmpe172.rental.agent;

import static com.cmpe172.rental.agent.BookingTools.CONFIRMABLE;
import static com.cmpe172.rental.agent.BookingTools.CONVERSATION_ID;
import static com.cmpe172.rental.agent.BookingTools.CUSTOMER_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cmpe172.rental.dto.AppointmentDto;
import com.cmpe172.rental.dto.SlotDto;
import com.cmpe172.rental.service.BookingService;
import com.cmpe172.rental.service.ConflictException;
import com.cmpe172.rental.service.SlotService;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;

// The confirm-before-write gate: a write only happens in the turn right after its summary was shown.
class BookingToolsTest {

    private static final OffsetDateTime START = OffsetDateTime.parse("2027-09-08T15:00:00Z");
    private static final OffsetDateTime END = OffsetDateTime.parse("2027-09-09T01:00:00Z");
    private static final SlotDto SLOT = new SlotDto(42, 2, "Honda EU2200i Generator", "Generators", "GEN-HONDA-002",
            1, "Bay Area Equipment Rentals", new BigDecimal("45.00"), START, END);
    private static final SlotDto OTHER_SLOT = new SlotDto(43, 2, "Honda EU2200i Generator", "Generators",
            "GEN-HONDA-002", 1, "Bay Area Equipment Rentals", new BigDecimal("45.00"), START, END);
    private static final AppointmentDto RENTAL = new AppointmentDto(9, "BOOKED", 42, START, END,
            "Honda EU2200i Generator", "GEN-HONDA-002", "Bay Area Equipment Rentals", "Casey Customer",
            "customer@example.com");

    private final BookingService bookings = mock(BookingService.class);
    private final SlotService slots = mock(SlotService.class);
    private final BookingTools tools = new BookingTools(bookings, slots);

    @BeforeEach
    void slot42IsOpen() {
        when(slots.availableSlot(42)).thenReturn(Optional.of(SLOT));
    }

    @Test
    void theFirstCallOnlyProposes() {
        assertThat(tools.bookSlot(42, turn())).startsWith("NOT DONE YET").contains("slot 42", "Honda EU2200i Generator");

        verify(bookings, never()).book(anyLong(), anyLong());
    }

    @Test
    void callingAgainInTheSameTurnStillOnlyProposes() {
        ToolContext sameTurn = turn();
        tools.bookSlot(42, sameTurn);

        assertThat(tools.bookSlot(42, sameTurn)).startsWith("NOT DONE YET");
        verify(bookings, never()).book(anyLong(), anyLong());
    }

    @Test
    void theNextTurnBooksOnceAsTheSignedInCustomer() {
        tools.bookSlot(42, turn());
        when(bookings.book(1, 42)).thenReturn(RENTAL);
        ToolContext confirmation = turn();

        assertThat(tools.bookSlot(42, confirmation)).startsWith("Booked: appointment 9");
        assertThat(tools.bookSlot(42, confirmation)).startsWith("NOT DONE YET"); // a repeat in that turn can't book twice
        verify(bookings, times(1)).book(1, 42);
    }

    @Test
    void aProposalLastsOnlyOneTurn() {
        tools.bookSlot(42, turn());
        turn(); // the user replied with something else

        assertThat(tools.bookSlot(42, turn())).startsWith("NOT DONE YET");
        verify(bookings, never()).book(anyLong(), anyLong());
    }

    @Test
    void confirmingADifferentSlotProposesThatSlotInstead() {
        when(slots.availableSlot(43)).thenReturn(Optional.of(SLOT));
        tools.bookSlot(42, turn());

        assertThat(tools.bookSlot(43, turn())).startsWith("NOT DONE YET");
        verify(bookings, never()).book(anyLong(), anyLong());
    }

    @Test
    void aTakenSlotIsReportedWithRealAlternativesInsteadOfProposed() {
        when(slots.availableSlot(42)).thenReturn(Optional.empty());
        when(slots.alternativesTo(42, 10)).thenReturn(List.of(OTHER_SLOT));

        assertThat(tools.bookSlot(42, turn())).contains("not available", "slotId=43", "Wed Sep 8, 2027 8:00 AM");
        assertThat(tools.bookSlot(42, turn())).contains("not available", "slotId=43");
        verify(bookings, never()).book(anyLong(), anyLong());
    }

    @Test
    void aTakenSlotWithNothingElseOpenSaysSo() {
        when(slots.availableSlot(42)).thenReturn(Optional.empty());

        assertThat(tools.bookSlot(42, turn())).contains("not available", "no open slots to offer");
    }

    @Test
    void aConflictAtConfirmationGoesBackToTheModelWithAlternatives() {
        tools.bookSlot(42, turn());
        when(bookings.book(1, 42)).thenThrow(new ConflictException("Slot 42 is already booked"));
        when(slots.alternativesTo(42, 10)).thenReturn(List.of(OTHER_SLOT));

        assertThat(tools.bookSlot(42, turn())).startsWith("Not done: Slot 42 is already booked").contains("slotId=43");
    }

    @Test
    void cancellingTakesTwoTurnsAndOnlyForTheCustomersOwnRental() {
        when(bookings.customerAppointments(1)).thenReturn(List.of(RENTAL));
        when(bookings.cancel(1, 9)).thenReturn(RENTAL);

        assertThat(tools.cancelRental(77, turn())).contains("no rental with appointmentId 77");
        assertThat(tools.cancelRental(9, turn())).startsWith("NOT DONE YET");
        assertThat(tools.cancelRental(9, turn())).startsWith("Cancelled: appointment 9");
        verify(bookings, times(1)).cancel(1, 9);
    }

    // One chat turn for customer 1, set up the way RentalAssistant does it.
    private ToolContext turn() {
        return new ToolContext(Map.of(CUSTOMER_ID, 1L, CONVERSATION_ID, "conversation-1",
                CONFIRMABLE, new AtomicReference<>(tools.takeProposal("conversation-1"))));
    }
}
