package com.rbglobal.interview.backendinterview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Isolated unit tests for {@link DockReservationService}. The JPA repositories and the
 * {@link JdbcTemplate} overlap query are mocked so these tests run without Spring context or a
 * database, and focus on the service's own decisions: dock/time validation, overlap-driven
 * conflict detection across same-day/overnight/multi-day ranges, and the exact query arguments
 * it derives for the half-open [startDateTime, endDateTime) range.
 */
@ExtendWith(MockitoExtension.class)
class DockReservationServiceTests {

    private static final long DOCK_ID = 1L;
    private static final LocalDate BOOKING_DATE = LocalDate.of(2026, 11, 13);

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

    private void givenOverlapCount(int count) {
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), any(Object[].class)))
                .thenReturn(count);
    }

    /** Same-day request on {@link #BOOKING_DATE}. */
    private CreateDockReservationRequest request(String startTime, String endTime) {
        return request(BOOKING_DATE, startTime, BOOKING_DATE, endTime);
    }

    private CreateDockReservationRequest request(
            LocalDate startDate, String startTime, LocalDate endDate, String endTime) {
        return new CreateDockReservationRequest(
                "TRUCK-42", startDate, LocalTime.parse(startTime), endDate, LocalTime.parse(endTime));
    }

    @Test
    void reservesAnAvailableDock() {
        givenDockExists();
        givenOverlapCount(0);

        DockReservationResponse response = service.reserve(DOCK_ID, request("10:00", "16:00"));

        assertThat(response.state()).isEqualTo(DockState.OCCUPIED);
        assertThat(response.dockId()).isEqualTo(DOCK_ID);
        verify(reservationRepository).save(any(DockReservation.class));
    }

    @Test
    void passesHalfOpenDateTimeBoundsToOverlapQuery() {
        givenDockExists();
        givenOverlapCount(0);

        service.reserve(DOCK_ID, request("10:00", "16:00"));

        ArgumentCaptor<Object[]> argsCaptor = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).queryForObject(anyString(), eq(Integer.class), argsCaptor.capture());
        Object[] args = argsCaptor.getValue();
        // query args: dockId, requested.endDateTime, requested.startDateTime
        // existing.start < requested.end AND existing.end > requested.start
        assertThat(args[0]).isEqualTo(DOCK_ID);
        assertThat(args[1]).isEqualTo(LocalDateTime.of(BOOKING_DATE, LocalTime.of(16, 0)));
        assertThat(args[2]).isEqualTo(LocalDateTime.of(BOOKING_DATE, LocalTime.of(10, 0)));
    }

    @Test
    void rejectsExactlyOverlappingTimeFrame() {
        givenDockExists();
        givenOverlapCount(1);

        assertThatThrownBy(() -> service.reserve(DOCK_ID, request("10:00", "16:00")))
                .isInstanceOf(DockOccupiedException.class)
                .hasMessage("Dock 1 is occupied for the requested time range");
        verify(reservationRepository, never()).save(any());
    }

    @Test
    void rejectsPartialOverlapAtStart() {
        // Existing reservation 10:00-16:00; new request 12:00-18:00 overlaps the tail end.
        givenDockExists();
        givenOverlapCount(1);

        assertThatThrownBy(() -> service.reserve(DOCK_ID, request("12:00", "18:00")))
                .isInstanceOf(DockOccupiedException.class);
    }

    @Test
    void rejectsRequestFullyContainedWithinExistingReservation() {
        // Existing reservation 10:00-16:00; new request 11:00-13:00 sits entirely inside it.
        givenDockExists();
        givenOverlapCount(1);

        assertThatThrownBy(() -> service.reserve(DOCK_ID, request("11:00", "13:00")))
                .isInstanceOf(DockOccupiedException.class);
    }

    @Test
    void rejectsRequestFullyContainingExistingReservation() {
        // Existing reservation 11:00-13:00; new request 10:00-16:00 spans the whole thing.
        givenDockExists();
        givenOverlapCount(1);

        assertThatThrownBy(() -> service.reserve(DOCK_ID, request("10:00", "16:00")))
                .isInstanceOf(DockOccupiedException.class);
    }

    @Test
    void allowsBackToBackReservationsSharingABoundary() {
        // Adjacent intervals (new start == existing end) are not conflicts.
        givenDockExists();
        givenOverlapCount(0);

        DockReservationResponse response = service.reserve(DOCK_ID, request("16:00", "18:00"));

        assertThat(response.state()).isEqualTo(DockState.OCCUPIED);
    }

    @Test
    void doesNotTreatSameTimeOnADifferentDateAsOverlapping() {
        givenDockExists();
        givenOverlapCount(0);
        LocalDate otherDate = BOOKING_DATE.plusDays(1);

        DockReservationResponse response =
                service.reserve(DOCK_ID, request(otherDate, "10:00", otherDate, "16:00"));

        assertThat(response.startDate()).isEqualTo(otherDate);
        assertThat(response.endDate()).isEqualTo(otherDate);
        assertThat(response.state()).isEqualTo(DockState.OCCUPIED);
    }

    @Test
    void allowsAnOvernightReservationThatSpansIntoTheNextDay() {
        // 22:00 on day 1 -> 02:00 on day 2 is a genuine overnight stay, now supported by
        // accepting distinct startDate/endDate values.
        givenDockExists();
        givenOverlapCount(0);
        LocalDate nextDay = BOOKING_DATE.plusDays(1);

        DockReservationResponse response =
                service.reserve(DOCK_ID, request(BOOKING_DATE, "22:00", nextDay, "02:00"));

        assertThat(response.startDate()).isEqualTo(BOOKING_DATE);
        assertThat(response.endDate()).isEqualTo(nextDay);
        assertThat(response.state()).isEqualTo(DockState.OCCUPIED);
    }

    @Test
    void passesCombinedOvernightDateTimeBoundsToOverlapQuery() {
        givenDockExists();
        givenOverlapCount(0);
        LocalDate nextDay = BOOKING_DATE.plusDays(1);

        service.reserve(DOCK_ID, request(BOOKING_DATE, "22:00", nextDay, "02:00"));

        ArgumentCaptor<Object[]> argsCaptor = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).queryForObject(anyString(), eq(Integer.class), argsCaptor.capture());
        Object[] args = argsCaptor.getValue();
        assertThat(args[1]).isEqualTo(LocalDateTime.of(nextDay, LocalTime.of(2, 0)));
        assertThat(args[2]).isEqualTo(LocalDateTime.of(BOOKING_DATE, LocalTime.of(22, 0)));
    }

    @Test
    void rejectsAReservationThatOverlapsAnExistingOvernightBooking() {
        // Existing reservation 22:00 day1 -> 02:00 day2; new request 01:00-05:00 on day2
        // overlaps its tail end.
        givenDockExists();
        givenOverlapCount(1);
        LocalDate nextDay = BOOKING_DATE.plusDays(1);

        assertThatThrownBy(() -> service.reserve(DOCK_ID, request(nextDay, "01:00", nextDay, "05:00")))
                .isInstanceOf(DockOccupiedException.class);
    }

    @Test
    void rejectsReservationThatCrossesMidnightWithoutAdvancingEndDate() {
        // 23:00 -> 01:00 on the same calendar date is invalid; an overnight stay must advance
        // endDate rather than relying on time wraparound.
        assertThatThrownBy(() -> service.reserve(DOCK_ID, request("23:00", "01:00")))
                .isInstanceOf(InvalidReservationException.class)
                .hasMessage("endDate/endTime must be after startDate/startTime");
        verify(reservationRepository, never()).save(any());
    }

    @Test
    void rejectsZeroLengthReservation() {
        assertThatThrownBy(() -> service.reserve(DOCK_ID, request("10:00", "10:00")))
                .isInstanceOf(InvalidReservationException.class)
                .hasMessage("endDate/endTime must be after startDate/startTime");
    }

    @Test
    void rejectsEndDateBeforeStartDate() {
        assertThatThrownBy(() -> service.reserve(
                        DOCK_ID, request(BOOKING_DATE, "10:00", BOOKING_DATE.minusDays(1), "16:00")))
                .isInstanceOf(InvalidReservationException.class)
                .hasMessage("endDate/endTime must be after startDate/startTime");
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
                " ", BOOKING_DATE, LocalTime.of(10, 0), BOOKING_DATE, LocalTime.of(16, 0));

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
}
