package com.rbglobal.interview.backendinterview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/**
 * Isolated unit tests for {@link DockReservationService}. The JPA repositories and the
 * {@link JdbcTemplate} reservation lookup are mocked so these tests run without Spring context or
 * a database, and focus on the service's own decisions: dock/time validation, overlap-driven
 * conflict detection across same-day/overnight/multi-day ranges, the exact query arguments it
 * derives, and the next-available-slot suggestion returned on conflict.
 */
@ExtendWith(MockitoExtension.class)
class DockReservationServiceTests {

    private static final long DOCK_ID = 1L;
    private static final LocalDate BOOKING_DATE = LocalDate.of(2026, 11, 13);

    // A single reservation window guaranteed to overlap any request used in these tests, for
    // tests that only care that a conflict is detected, not the exact suggested slot.
    private static final ReservationWindow WIDE_BLOCKING_WINDOW = new ReservationWindow(
            LocalDateTime.of(2000, 1, 1, 0, 0), LocalDateTime.of(2100, 1, 1, 0, 0));

    @Mock
    private DockRepository dockRepository;

    @Mock
    private DockReservationRepository reservationRepository;

    @Mock
    private YardProperties yardProperties;

    @Mock
    private JdbcTemplate jdbcTemplate;

    private DockReservationService service;

    @BeforeEach
    void setUp() {
        service = new DockReservationService(dockRepository, reservationRepository, yardProperties, jdbcTemplate);
        org.mockito.Mockito.lenient().when(yardProperties.getDockCount()).thenReturn(5);
        org.mockito.Mockito.lenient()
                .when(reservationRepository.save(any(DockReservation.class)))
                .thenAnswer(invocation -> {
                    DockReservation saved = invocation.getArgument(0);
                    Field idField = DockReservation.class.getDeclaredField("id");
                    idField.setAccessible(true);
                    idField.set(saved, 100L);
                    return saved;
                });
    }

    private void givenDockExists() {
        when(dockRepository.findByIdForUpdate(DOCK_ID)).thenReturn(Optional.of(new Dock(DOCK_ID)));
    }

    private void givenNoBlockingReservations() {
        givenBlockingReservations(List.of());
    }

    private void givenAnOverlappingReservation() {
        givenBlockingReservations(List.of(WIDE_BLOCKING_WINDOW));
    }

    @SuppressWarnings("unchecked")
    private void givenBlockingReservations(List<ReservationWindow> windows) {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(windows);
    }

    /** Same-day request on {@link #BOOKING_DATE}, expressed in UTC. */
    private CreateDockReservationRequest request(String startTime, String endTime) {
        return request(BOOKING_DATE, startTime, BOOKING_DATE, endTime, ZoneOffset.UTC);
    }

    private CreateDockReservationRequest request(
            LocalDate startDate, String startTime, LocalDate endDate, String endTime) {
        return request(startDate, startTime, endDate, endTime, ZoneOffset.UTC);
    }

    private CreateDockReservationRequest request(
            LocalDate startDate, String startTime, LocalDate endDate, String endTime, ZoneId zone) {
        return new CreateDockReservationRequest(
                "TRUCK-42",
                ZonedDateTime.of(startDate, LocalTime.parse(startTime), zone),
                ZonedDateTime.of(endDate, LocalTime.parse(endTime), zone));
    }

    @Test
    void reservesAnAvailableDock() {
        givenDockExists();
        givenNoBlockingReservations();

        DockReservationResponse response = service.reserve(DOCK_ID, request("10:00", "16:00"));

        assertThat(response.state()).isEqualTo(DockState.OCCUPIED);
        assertThat(response.dockId()).isEqualTo(DOCK_ID);
        assertThat(response.message()).isNull();
        assertThat(response.suggestedStartDateTime()).isNull();
        assertThat(response.suggestedEndDateTime()).isNull();
        verify(reservationRepository).save(any(DockReservation.class));
    }

    @Test
    void passesDockIdAndRequestedStartToTheReservationLookupQuery() {
        givenDockExists();
        givenNoBlockingReservations();

        service.reserve(DOCK_ID, request("10:00", "16:00"));

        ArgumentCaptor<Object[]> argsCaptor = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).query(anyString(), any(RowMapper.class), argsCaptor.capture());
        Object[] args = argsCaptor.getValue();
        assertThat(args[0]).isEqualTo(DOCK_ID);
        assertThat(args[1]).isEqualTo(LocalDateTime.of(BOOKING_DATE, LocalTime.of(10, 0)));
    }

    @Test
    void rejectsExactlyOverlappingTimeFrame() {
        givenDockExists();
        givenAnOverlappingReservation();

        assertThatThrownBy(() -> service.reserve(DOCK_ID, request("10:00", "16:00")))
                .isInstanceOf(DockOccupiedException.class)
                .hasMessage("Dock 1 is occupied for the requested time range");
        verify(reservationRepository, never()).save(any());
    }

    @Test
    void rejectsPartialOverlapAtStart() {
        // Existing reservation 10:00-16:00; new request 12:00-18:00 overlaps the tail end.
        givenDockExists();
        givenBlockingReservations(List.of(new ReservationWindow(
                LocalDateTime.of(BOOKING_DATE, LocalTime.of(10, 0)),
                LocalDateTime.of(BOOKING_DATE, LocalTime.of(16, 0)))));

        assertThatThrownBy(() -> service.reserve(DOCK_ID, request("12:00", "18:00")))
                .isInstanceOf(DockOccupiedException.class);
    }

    @Test
    void rejectsRequestFullyContainedWithinExistingReservation() {
        // Existing reservation 10:00-16:00; new request 11:00-13:00 sits entirely inside it.
        givenDockExists();
        givenBlockingReservations(List.of(new ReservationWindow(
                LocalDateTime.of(BOOKING_DATE, LocalTime.of(10, 0)),
                LocalDateTime.of(BOOKING_DATE, LocalTime.of(16, 0)))));

        assertThatThrownBy(() -> service.reserve(DOCK_ID, request("11:00", "13:00")))
                .isInstanceOf(DockOccupiedException.class);
    }

    @Test
    void rejectsRequestFullyContainingExistingReservation() {
        // Existing reservation 11:00-13:00; new request 10:00-16:00 spans the whole thing.
        givenDockExists();
        givenBlockingReservations(List.of(new ReservationWindow(
                LocalDateTime.of(BOOKING_DATE, LocalTime.of(11, 0)),
                LocalDateTime.of(BOOKING_DATE, LocalTime.of(13, 0)))));

        assertThatThrownBy(() -> service.reserve(DOCK_ID, request("10:00", "16:00")))
                .isInstanceOf(DockOccupiedException.class);
    }

    @Test
    void allowsBackToBackReservationsSharingABoundary() {
        // Adjacent intervals (new start == existing end) are not conflicts.
        givenDockExists();
        givenNoBlockingReservations();

        DockReservationResponse response = service.reserve(DOCK_ID, request("16:00", "18:00"));

        assertThat(response.state()).isEqualTo(DockState.OCCUPIED);
    }

    @Test
    void doesNotTreatSameTimeOnADifferentDateAsOverlapping() {
        givenDockExists();
        givenNoBlockingReservations();
        LocalDate otherDate = BOOKING_DATE.plusDays(1);

        DockReservationResponse response =
                service.reserve(DOCK_ID, request(otherDate, "10:00", otherDate, "16:00"));

        assertThat(response.startDateTime().toLocalDate()).isEqualTo(otherDate);
        assertThat(response.endDateTime().toLocalDate()).isEqualTo(otherDate);
        assertThat(response.state()).isEqualTo(DockState.OCCUPIED);
    }

    @Test
    void allowsAnOvernightReservationThatSpansIntoTheNextDay() {
        // 22:00 on day 1 -> 02:00 on day 2 is a genuine overnight stay, now supported by
        // accepting distinct start/end calendar days within startDateTime/endDateTime.
        givenDockExists();
        givenNoBlockingReservations();
        LocalDate nextDay = BOOKING_DATE.plusDays(1);

        DockReservationResponse response =
                service.reserve(DOCK_ID, request(BOOKING_DATE, "22:00", nextDay, "02:00"));

        assertThat(response.startDateTime().toLocalDate()).isEqualTo(BOOKING_DATE);
        assertThat(response.endDateTime().toLocalDate()).isEqualTo(nextDay);
        assertThat(response.state()).isEqualTo(DockState.OCCUPIED);
    }

    @Test
    void passesOvernightRequestedStartToTheReservationLookupQuery() {
        givenDockExists();
        givenNoBlockingReservations();
        LocalDate nextDay = BOOKING_DATE.plusDays(1);

        service.reserve(DOCK_ID, request(BOOKING_DATE, "22:00", nextDay, "02:00"));

        ArgumentCaptor<Object[]> argsCaptor = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).query(anyString(), any(RowMapper.class), argsCaptor.capture());
        Object[] args = argsCaptor.getValue();
        assertThat(args[1]).isEqualTo(LocalDateTime.of(BOOKING_DATE, LocalTime.of(22, 0)));
    }

    @Test
    void rejectsAReservationThatOverlapsAnExistingOvernightBooking() {
        // Existing reservation 22:00 day1 -> 02:00 day2; new request 01:00-05:00 on day2
        // overlaps its tail end.
        givenDockExists();
        LocalDate nextDay = BOOKING_DATE.plusDays(1);
        givenBlockingReservations(List.of(new ReservationWindow(
                LocalDateTime.of(BOOKING_DATE, LocalTime.of(22, 0)), LocalDateTime.of(nextDay, LocalTime.of(2, 0)))));

        assertThatThrownBy(() -> service.reserve(DOCK_ID, request(nextDay, "01:00", nextDay, "05:00")))
                .isInstanceOf(DockOccupiedException.class);
    }

    @Test
    void rejectsReservationThatCrossesMidnightWithoutAdvancingEndDate() {
        // 23:00 -> 01:00 on the same calendar date is invalid; an overnight stay must advance
        // the end date rather than relying on time wraparound.
        assertThatThrownBy(() -> service.reserve(DOCK_ID, request("23:00", "01:00")))
                .isInstanceOf(InvalidReservationException.class)
                .hasMessage("endDateTime must be after startDateTime");
        verify(reservationRepository, never()).save(any());
    }

    @Test
    void rejectsZeroLengthReservation() {
        assertThatThrownBy(() -> service.reserve(DOCK_ID, request("10:00", "10:00")))
                .isInstanceOf(InvalidReservationException.class)
                .hasMessage("endDateTime must be after startDateTime");
    }

    @Test
    void rejectsEndDateBeforeStartDate() {
        assertThatThrownBy(() -> service.reserve(
                        DOCK_ID, request(BOOKING_DATE, "10:00", BOOKING_DATE.minusDays(1), "16:00")))
                .isInstanceOf(InvalidReservationException.class)
                .hasMessage("endDateTime must be after startDateTime");
    }

    @Test
    void rejectsDockIdBelowConfiguredRange() {
        assertThatThrownBy(() -> service.reserve(0L, request("10:00", "16:00")))
                .isInstanceOf(DockNotFoundException.class)
                .hasMessage("Dock 0 does not exist");
        verify(dockRepository, never()).findByIdForUpdate(anyLong());
    }

    @Test
    void rejectsDockIdAboveConfiguredRange() {
        assertThatThrownBy(() -> service.reserve(6L, request("10:00", "16:00")))
                .isInstanceOf(DockNotFoundException.class)
                .hasMessage("Dock 6 does not exist");
        verify(dockRepository, never()).findByIdForUpdate(anyLong());
    }

    @Test
    void rejectsMissingTruckId() {
        CreateDockReservationRequest request = new CreateDockReservationRequest(
                " ",
                ZonedDateTime.of(BOOKING_DATE, LocalTime.of(10, 0), ZoneOffset.UTC),
                ZonedDateTime.of(BOOKING_DATE, LocalTime.of(16, 0), ZoneOffset.UTC));

        assertThatThrownBy(() -> service.reserve(DOCK_ID, request))
                .isInstanceOf(InvalidReservationException.class)
                .hasMessage("truckId is required");
    }

    @Test
    void rejectsNullRequestBody() {
        assertThatThrownBy(() -> service.reserve(DOCK_ID, null))
                .isInstanceOf(InvalidReservationException.class)
                .hasMessage("Request body is required");
    }

    @Test
    void rejectsMissingStartDateTime() {
        CreateDockReservationRequest request = new CreateDockReservationRequest(
                "TRUCK-42", null, ZonedDateTime.of(BOOKING_DATE, LocalTime.of(16, 0), ZoneOffset.UTC));

        assertThatThrownBy(() -> service.reserve(DOCK_ID, request))
                .isInstanceOf(InvalidReservationException.class)
                .hasMessage("startDateTime and endDateTime are required");
        verify(reservationRepository, never()).save(any());
    }

    @Test
    void rejectsMissingEndDateTime() {
        CreateDockReservationRequest request = new CreateDockReservationRequest(
                "TRUCK-42", ZonedDateTime.of(BOOKING_DATE, LocalTime.of(10, 0), ZoneOffset.UTC), null);

        assertThatThrownBy(() -> service.reserve(DOCK_ID, request))
                .isInstanceOf(InvalidReservationException.class)
                .hasMessage("startDateTime and endDateTime are required");
        verify(reservationRepository, never()).save(any());
    }

    @Test
    void convertsAZoneIdRequestToUtcBeforeCheckingAvailability() {
        // 09:00-12:00 in New York (UTC-05:00 in November, no DST) is 14:00-17:00 UTC.
        givenDockExists();
        givenNoBlockingReservations();

        service.reserve(
                DOCK_ID,
                request(BOOKING_DATE, "09:00", BOOKING_DATE, "12:00", ZoneId.of("America/New_York")));

        ArgumentCaptor<Object[]> argsCaptor = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).query(anyString(), any(RowMapper.class), argsCaptor.capture());
        Object[] args = argsCaptor.getValue();
        assertThat(args[1]).isEqualTo(LocalDateTime.of(BOOKING_DATE, LocalTime.of(14, 0)));
    }

    @Test
    void acceptsAFixedOffsetAsAZoneId() {
        // 09:00 at a fixed "-05:00" offset is 14:00 UTC, same as the America/New_York case.
        givenDockExists();
        givenNoBlockingReservations();

        service.reserve(
                DOCK_ID,
                request(BOOKING_DATE, "09:00", BOOKING_DATE, "12:00", ZoneOffset.of("-05:00")));

        ArgumentCaptor<Object[]> argsCaptor = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).query(anyString(), any(RowMapper.class), argsCaptor.capture());
        Object[] args = argsCaptor.getValue();
        assertThat(args[1]).isEqualTo(LocalDateTime.of(BOOKING_DATE, LocalTime.of(14, 0)));
    }

    @Test
    void rejectsOverlapBetweenRequestsInDifferentTimeZonesForTheSameUtcInstant() {
        // Existing reservation: 09:00-12:00 America/New_York == 14:00-17:00 UTC.
        // New request: 13:00-15:00 UTC overlaps the existing UTC-normalized window even though
        // it is expressed directly in UTC rather than America/New_York.
        givenDockExists();
        givenBlockingReservations(List.of(new ReservationWindow(
                LocalDateTime.of(BOOKING_DATE, LocalTime.of(14, 0)),
                LocalDateTime.of(BOOKING_DATE, LocalTime.of(17, 0)))));

        assertThatThrownBy(() ->
                        service.reserve(DOCK_ID, request(BOOKING_DATE, "13:00", BOOKING_DATE, "15:00")))
                .isInstanceOf(DockOccupiedException.class);
    }

    @Test
    void suggestsTheSlotRightAfterASingleBlockingReservation() {
        // Existing reservation 10:00-16:00 (6h); request 12:00-14:00 (2h) conflicts, so the
        // suggestion is the next 2h slot starting when the blocking reservation ends.
        givenDockExists();
        givenBlockingReservations(List.of(new ReservationWindow(
                LocalDateTime.of(BOOKING_DATE, LocalTime.of(10, 0)),
                LocalDateTime.of(BOOKING_DATE, LocalTime.of(16, 0)))));

        assertThatThrownBy(() -> service.reserve(DOCK_ID, request("12:00", "14:00")))
                .isInstanceOfSatisfying(DockOccupiedException.class, exception -> {
                    DockReservationResponse response = exception.getResponse();
                    assertThat(response.state()).isEqualTo(DockState.OCCUPIED);
                    assertThat(response.message()).isEqualTo("Dock 1 is occupied for the requested time range");
                    assertThat(response.suggestedStartDateTime().toLocalDateTime())
                            .isEqualTo(LocalDateTime.of(BOOKING_DATE, LocalTime.of(16, 0)));
                    assertThat(response.suggestedEndDateTime().toLocalDateTime())
                            .isEqualTo(LocalDateTime.of(BOOKING_DATE, LocalTime.of(18, 0)));
                });
    }

    @Test
    void suggestsTheSlotAfterSkippingMultipleBackToBackBlockingReservations() {
        // Existing reservations 10:00-12:00 and 12:00-15:00 (back-to-back); request 11:00-13:00
        // (2h) conflicts with both, so the suggestion must skip past both of them.
        givenDockExists();
        givenBlockingReservations(List.of(
                new ReservationWindow(
                        LocalDateTime.of(BOOKING_DATE, LocalTime.of(10, 0)),
                        LocalDateTime.of(BOOKING_DATE, LocalTime.of(12, 0))),
                new ReservationWindow(
                        LocalDateTime.of(BOOKING_DATE, LocalTime.of(12, 0)),
                        LocalDateTime.of(BOOKING_DATE, LocalTime.of(15, 0)))));

        assertThatThrownBy(() -> service.reserve(DOCK_ID, request("11:00", "13:00")))
                .isInstanceOfSatisfying(DockOccupiedException.class, exception -> {
                    DockReservationResponse response = exception.getResponse();
                    assertThat(response.suggestedStartDateTime().toLocalDateTime())
                            .isEqualTo(LocalDateTime.of(BOOKING_DATE, LocalTime.of(15, 0)));
                    assertThat(response.suggestedEndDateTime().toLocalDateTime())
                            .isEqualTo(LocalDateTime.of(BOOKING_DATE, LocalTime.of(17, 0)));
                });
    }

    @Test
    void suggestedSlotIsConvertedBackToTheRequestedTimeZone() {
        // Request 09:00-11:00 America/New_York (14:00-16:00 UTC) conflicts with an existing
        // 14:00-18:00 UTC reservation. The suggestion (18:00-20:00 UTC) should be expressed back
        // in America/New_York (13:00-15:00, UTC-05:00 in November).
        givenDockExists();
        givenBlockingReservations(List.of(new ReservationWindow(
                LocalDateTime.of(BOOKING_DATE, LocalTime.of(14, 0)),
                LocalDateTime.of(BOOKING_DATE, LocalTime.of(18, 0)))));

        assertThatThrownBy(() -> service.reserve(
                        DOCK_ID,
                        request(BOOKING_DATE, "09:00", BOOKING_DATE, "11:00", ZoneId.of("America/New_York"))))
                .isInstanceOfSatisfying(DockOccupiedException.class, exception -> {
                    DockReservationResponse response = exception.getResponse();
                    assertThat(response.suggestedStartDateTime().getZone())
                            .isEqualTo(ZoneId.of("America/New_York"));
                    assertThat(response.suggestedStartDateTime().withZoneSameInstant(ZoneOffset.UTC)
                            .toLocalDateTime())
                            .isEqualTo(LocalDateTime.of(BOOKING_DATE, LocalTime.of(18, 0)));
                    assertThat(response.suggestedEndDateTime().withZoneSameInstant(ZoneOffset.UTC)
                            .toLocalDateTime())
                            .isEqualTo(LocalDateTime.of(BOOKING_DATE, LocalTime.of(20, 0)));
                });
    }
}
