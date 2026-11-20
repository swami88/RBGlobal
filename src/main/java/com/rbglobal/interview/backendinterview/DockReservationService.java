package com.rbglobal.interview.backendinterview;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DockReservationService {

    private static final String RESERVATIONS_ENDING_AFTER_SQL = """
            SELECT start_utc, end_utc FROM dock_reservations
            WHERE dock_id = ? AND end_utc > ?
            ORDER BY start_utc ASC
            """;

    private final DockRepository dockRepository;
    private final DockReservationRepository reservationRepository;
    private final YardProperties yardProperties;
    private final JdbcTemplate jdbcTemplate;

    public DockReservationService(
            DockRepository dockRepository,
            DockReservationRepository reservationRepository,
            YardProperties yardProperties,
            JdbcTemplate jdbcTemplate) {
        this.dockRepository = dockRepository;
        this.reservationRepository = reservationRepository;
        this.yardProperties = yardProperties;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public DockReservationResponse reserve(long dockId, CreateDockReservationRequest request) {
        validateDockId(dockId);
        validateRequest(request);
        dockRepository.findByIdForUpdate(dockId).orElseThrow(() -> new DockNotFoundException(dockId));

        LocalDateTime startUtc = toUtc(request.startDateTime());
        LocalDateTime endUtc = toUtc(request.endDateTime());

        List<ReservationWindow> blockingReservations = findReservationsEndingAfter(dockId, startUtc);
        if (overlaps(blockingReservations, startUtc, endUtc)) {
            throw new DockOccupiedException(
                    dockId, conflictResponse(dockId, request, startUtc, endUtc, blockingReservations));
        }

        DockReservation reservation = reservationRepository.save(
                new DockReservation(dockId, request.truckId().trim(), startUtc, endUtc));

        return new DockReservationResponse(
                reservation.getId(),
                dockId,
                request.truckId().trim(),
                request.startDateTime(),
                request.endDateTime(),
                DockState.OCCUPIED,
                null,
                null,
                null);
    }

    private DockReservationResponse conflictResponse(
            long dockId,
            CreateDockReservationRequest request,
            LocalDateTime startUtc,
            LocalDateTime endUtc,
            List<ReservationWindow> blockingReservations) {
        ReservationWindow suggestion = nextAvailableSlot(startUtc, endUtc, blockingReservations);

        ZoneId zone = request.startDateTime().getZone();
        ZonedDateTime suggestedStart = suggestion.startUtc().atZone(ZoneOffset.UTC).withZoneSameInstant(zone);
        ZonedDateTime suggestedEnd = suggestion.endUtc().atZone(ZoneOffset.UTC).withZoneSameInstant(zone);

        return new DockReservationResponse(
                null,
                dockId,
                request.truckId().trim(),
                request.startDateTime(),
                request.endDateTime(),
                DockState.OCCUPIED,
                "Dock " + dockId + " is occupied for the requested time range",
                suggestedStart,
                suggestedEnd);
    }

    // Converts the caller's date/time/zone to the equivalent UTC wall-clock date/time.
    // Availability is always checked in UTC so requests from different time zones for the same
    // physical dock are compared on a common timeline.
    private static LocalDateTime toUtc(ZonedDateTime dateTime) {
        return dateTime.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    // Reservations for a dock never overlap each other (this service rejects any booking that
    // would), so fetching every reservation that hasn't ended yet as of the requested start,
    // ordered by start_utc, gives both the overlap answer and everything needed to scan forward
    // for the next free gap.
    private List<ReservationWindow> findReservationsEndingAfter(long dockId, LocalDateTime fromUtc) {
        return jdbcTemplate.query(
                RESERVATIONS_ENDING_AFTER_SQL,
                (rs, rowNum) -> new ReservationWindow(
                        rs.getObject("start_utc", LocalDateTime.class),
                        rs.getObject("end_utc", LocalDateTime.class)),
                dockId, fromUtc);
    }

    // Two half-open UTC ranges [start, end) overlap when one starts before the other ends.
    private static boolean overlaps(List<ReservationWindow> reservations, LocalDateTime startUtc, LocalDateTime endUtc) {
        return reservations.stream().anyMatch(window -> window.startUtc().isBefore(endUtc) && window.endUtc().isAfter(startUtc));
    }

    // Scans forward from the requested start, in order, for the first gap at least as long as
    // the requested duration. Because reservations for a dock never overlap, advancing past each
    // blocking reservation in start_utc order is sufficient; no need to re-sort by end_utc.
    private static ReservationWindow nextAvailableSlot(
            LocalDateTime startUtc, LocalDateTime endUtc, List<ReservationWindow> reservations) {
        Duration duration = Duration.between(startUtc, endUtc);
        LocalDateTime candidateStart = startUtc;
        for (ReservationWindow window : reservations) {
            if (!window.startUtc().isBefore(candidateStart.plus(duration))) {
                break;
            }
            if (window.endUtc().isAfter(candidateStart)) {
                candidateStart = window.endUtc();
            }
        }
        return new ReservationWindow(candidateStart, candidateStart.plus(duration));
    }

    private void validateDockId(long dockId) {
        if (dockId < 1 || dockId > yardProperties.getDockCount()) {
            throw new DockNotFoundException(dockId);
        }
    }

    private void validateRequest(CreateDockReservationRequest request) {
        if (request == null) {
            throw new InvalidReservationException("Request body is required");
        }
        if (request.truckId() == null || request.truckId().isBlank()) {
            throw new InvalidReservationException("truckId is required");
        }
        if (request.startDateTime() == null || request.endDateTime() == null) {
            throw new InvalidReservationException("startDateTime and endDateTime are required");
        }
        if (!request.endDateTime().isAfter(request.startDateTime())) {
            throw new InvalidReservationException("endDateTime must be after startDateTime");
        }
    }
}
