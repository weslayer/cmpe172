package com.cmpe172.rental.agent;

import com.cmpe172.rental.dto.AppointmentDto;
import com.cmpe172.rental.dto.SlotDto;
import com.cmpe172.rental.service.BookingService;
import com.cmpe172.rental.service.ConflictException;
import com.cmpe172.rental.service.ForbiddenException;
import com.cmpe172.rental.service.NotFoundException;
import com.cmpe172.rental.service.SlotService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

// Tools that act as the signed-in customer. The customer id comes from the ToolContext the server builds from the
// session, never from the model, and writes only go through BookingService, so the row lock and ownership checks hold.
// Writes take two turns: the first call only proposes; the next turn may confirm exactly that proposal.
@Component
public class BookingTools {

    private static final Logger log = LoggerFactory.getLogger(BookingTools.class);
    private static final int MAX_ALTERNATIVES = 10;

    static final String CUSTOMER_ID = "customerId";
    static final String CONVERSATION_ID = "conversationId";
    static final String CONFIRMABLE = "confirmable";

    private final BookingService bookings;
    private final SlotService slots;
    // Conversation id -> the write proposed in its latest turn, e.g. "book 42".
    private final Map<String, String> proposals = new ConcurrentHashMap<>();

    public BookingTools(BookingService bookings, SlotService slots) {
        this.bookings = bookings;
        this.slots = slots;
    }

    record Rental(long appointmentId, String status, String equipment, String assetTag, String provider,
            String starts, String ends) {
    }

    // Called once at the start of each turn, so a proposal can only be confirmed in the turn right after it was shown.
    String takeProposal(String conversationId) {
        String proposal = proposals.remove(conversationId);
        return proposal == null ? "" : proposal;
    }

    @Tool(description = "List the signed-in customer's rentals, past and upcoming, with their appointmentId.")
    public List<Rental> myRentals(ToolContext context) {
        return bookings.customerAppointments(customerId(context)).stream()
                .map(a -> new Rental(a.appointmentId(), a.status(), a.serviceName(), a.assetTag(), a.providerName(),
                        Shop.format(a.startsAt()), Shop.format(a.endsAt())))
                .toList();
    }

    @Tool(description = """
            Book an open slot for the signed-in customer. The first call books nothing and returns a summary to show \
            the user. Call it again with the same slotId only after the user confirms.""")
    public String bookSlot(@ToolParam(description = "The slot to book") long slotId, ToolContext context) {
        String action = "book " + slotId;
        if (confirmed(action, context)) {
            try {
                AppointmentDto booked = bookings.book(customerId(context), slotId);
                return "Booked: appointment %d, %s (%s), %s to %s.".formatted(booked.appointmentId(),
                        booked.serviceName(), booked.assetTag(), Shop.format(booked.startsAt()),
                        Shop.format(booked.endsAt()));
            } catch (ConflictException | NotFoundException | ForbiddenException ex) {
                return withAlternatives("Not done: " + ex.getMessage(), slotId);
            }
        }
        Optional<SlotDto> open = slots.availableSlot(slotId);
        if (open.isEmpty()) {
            return withAlternatives("Slot " + slotId + " is not available (already booked, in the past, or unknown)",
                    slotId);
        }
        SlotDto slot = open.get();
        return propose(action, context, "book slot %d, %s (%s) from %s, %s to %s, $%s per day".formatted(slotId,
                slot.serviceName(), slot.assetTag(), slot.providerName(), Shop.format(slot.startsAt()),
                Shop.format(slot.endsAt()), slot.dailyRate()));
    }

    @Tool(description = """
            Cancel one of the signed-in customer's upcoming rentals. The first call cancels nothing and returns a \
            summary to show the user. Call it again with the same appointmentId only after the user confirms.""")
    public String cancelRental(@ToolParam(description = "The appointment to cancel") long appointmentId,
            ToolContext context) {
        String action = "cancel " + appointmentId;
        if (confirmed(action, context)) {
            try {
                AppointmentDto cancelled = bookings.cancel(customerId(context), appointmentId);
                return "Cancelled: appointment %d, %s starting %s.".formatted(cancelled.appointmentId(),
                        cancelled.serviceName(), Shop.format(cancelled.startsAt()));
            } catch (ConflictException | NotFoundException | ForbiddenException ex) {
                return "Not done: " + ex.getMessage() + ".";
            }
        }
        Optional<AppointmentDto> mine = bookings.customerAppointments(customerId(context)).stream()
                .filter(a -> a.appointmentId() == appointmentId)
                .findFirst();
        if (mine.isEmpty()) {
            return "The customer has no rental with appointmentId " + appointmentId + ".";
        }
        AppointmentDto rental = mine.get();
        if (!"BOOKED".equals(rental.status())) {
            return "Appointment " + appointmentId + " is " + rental.status() + " and cannot be cancelled.";
        }
        return propose(action, context, "cancel appointment %d, %s (%s) from %s to %s".formatted(appointmentId,
                rental.serviceName(), rental.assetTag(), Shop.format(rental.startsAt()), Shop.format(rental.endsAt())));
    }

    // Single use: confirming clears it, so a repeated call in the same turn proposes again instead of writing twice.
    @SuppressWarnings("unchecked")
    private static boolean confirmed(String action, ToolContext context) {
        AtomicReference<String> confirmable = (AtomicReference<String>) context.getContext().get(CONFIRMABLE);
        String pending = confirmable.get();
        return pending.equals(action) && confirmable.compareAndSet(pending, ""); // compareAndSet is by reference
    }

    // Live testing showed the model often skipped a second call to look alternatives up, so the refusal carries them.
    private String withAlternatives(String refusal, long slotId) {
        List<CatalogTools.OpenSlot> open = slots.alternativesTo(slotId, MAX_ALTERNATIVES).stream()
                .map(CatalogTools.OpenSlot::of)
                .toList();
        return open.isEmpty() ? refusal + ". There are no open slots to offer right now."
                : refusal + ". Offer the customer only these open slots instead: " + open;
    }

    private String propose(String action, ToolContext context, String summary) {
        proposals.put((String) context.getContext().get(CONVERSATION_ID), action);
        log.info("Assistant proposed to {} for customer {}; waiting for confirmation", action, customerId(context));
        return "NOT DONE YET. Show the user this summary and ask them to confirm: " + summary + ".";
    }

    private static long customerId(ToolContext context) {
        return (Long) context.getContext().get(CUSTOMER_ID);
    }
}
