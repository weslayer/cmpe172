package com.cmpe172.rental.repository;

import com.cmpe172.rental.dto.SlotDto;
import com.cmpe172.rental.model.Slot;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SlotRepository {

    private static final String SELECT_COLUMNS = """
            SELECT s.id, s.service_id, sv.name, sv.category, sv.asset_tag,
                   sv.provider_id, p.business_name, sv.daily_rate, s.starts_at, s.ends_at
            """;

    private static final String FROM_SLOTS = """
            FROM availability_slots s
            JOIN services sv ON sv.id = s.service_id
            JOIN providers p ON p.id = sv.provider_id
            """;

    // A slot is available when it is OPEN, still in the future, and has no BOOKED appointment.
    private static final String FROM_AVAILABLE = FROM_SLOTS + """
            WHERE s.status = 'OPEN'
              AND s.starts_at > now()
              AND NOT EXISTS (
                  SELECT 1 FROM appointments a
                  WHERE a.availability_slot_id = s.id
                    AND a.status = 'BOOKED')
            """;

    private static final RowMapper<SlotDto> MAPPER = (rs, i) -> new SlotDto(
            rs.getLong("id"),
            rs.getLong("service_id"),
            rs.getString("name"),
            rs.getString("category"),
            rs.getString("asset_tag"),
            rs.getLong("provider_id"),
            rs.getString("business_name"),
            rs.getBigDecimal("daily_rate"),
            rs.getObject("starts_at", OffsetDateTime.class),
            rs.getObject("ends_at", OffsetDateTime.class));

    private static final RowMapper<Slot> LOCKED = (rs, i) -> new Slot(
            rs.getLong("provider_id"),
            rs.getString("status"),
            rs.getObject("starts_at", OffsetDateTime.class));

    private final NamedParameterJdbcTemplate jdbc;

    public SlotRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<SlotDto> findAvailable(Long serviceId, Long providerId, LocalDate date, int page, int size) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        String sql = SELECT_COLUMNS + FROM_AVAILABLE + filters(serviceId, providerId, date, params)
                + " ORDER BY s.starts_at, s.id LIMIT :size OFFSET :offset";
        params.addValue("size", size);
        params.addValue("offset", (long) page * size);
        return jdbc.query(sql, params, MAPPER);
    }

    public long countAvailable(Long serviceId, Long providerId, LocalDate date) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        String sql = "SELECT count(*) " + FROM_AVAILABLE + filters(serviceId, providerId, date, params);
        Long n = jdbc.queryForObject(sql, params, Long.class);
        return n == null ? 0 : n;
    }

    public Optional<SlotDto> findAvailableById(long slotId) {
        return jdbc.query(SELECT_COLUMNS + FROM_AVAILABLE + " AND s.id = :id", Map.of("id", slotId), MAPPER)
                .stream().findFirst();
    }

    // Any slot, open or not.
    public Optional<Long> findServiceId(long slotId) {
        return jdbc.queryForList("SELECT service_id FROM availability_slots WHERE id = :id", Map.of("id", slotId),
                Long.class).stream().findFirst();
    }

    // Contenders for the same slot queue on this row lock; a waiter gives up after lock_timeout.
    public Optional<Slot> lock(long slotId) {
        jdbc.getJdbcTemplate().execute("SET LOCAL lock_timeout = '2s'");
        return jdbc.query("""
                SELECT sv.provider_id, s.status, s.starts_at
                FROM availability_slots s
                JOIN services sv ON sv.id = s.service_id
                WHERE s.id = :id
                FOR UPDATE OF s
                """, Map.of("id", slotId), LOCKED).stream().findFirst();
    }

    public SlotDto get(long slotId) {
        return jdbc.queryForObject(SELECT_COLUMNS + FROM_SLOTS + " WHERE s.id = :id", Map.of("id", slotId), MAPPER);
    }

    // The table's unique (service, start, end) and end-after-start checks back this up.
    public long insert(long serviceId, OffsetDateTime startsAt, OffsetDateTime endsAt) {
        return jdbc.queryForObject("""
                INSERT INTO availability_slots (service_id, starts_at, ends_at)
                VALUES (:serviceId, :startsAt, :endsAt)
                RETURNING id
                """, Map.of("serviceId", serviceId, "startsAt", startsAt, "endsAt", endsAt), Long.class);
    }

    // Removal is a soft delete so past and cancelled appointments keep their slot.
    public void block(long slotId) {
        jdbc.update("UPDATE availability_slots SET status = 'BLOCKED' WHERE id = :id", Map.of("id", slotId));
    }

    private static String filters(Long serviceId, Long providerId, LocalDate date, MapSqlParameterSource params) {
        StringBuilder sb = new StringBuilder();
        if (serviceId != null) {
            sb.append(" AND s.service_id = :serviceId");
            params.addValue("serviceId", serviceId);
        }
        if (providerId != null) {
            sb.append(" AND sv.provider_id = :providerId");
            params.addValue("providerId", providerId);
        }
        if (date != null) {
            sb.append(" AND CAST(s.starts_at AS date) = :date");
            params.addValue("date", date);
        }
        return sb.toString();
    }
}
