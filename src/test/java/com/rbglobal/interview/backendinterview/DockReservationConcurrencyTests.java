package com.rbglobal.interview.backendinterview;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Exercises {@link DockReservationService} under real concurrent load against the H2 database
 * (not mocks), to prove the {@code PESSIMISTIC_WRITE} row lock in {@link DockRepository}
 * actually serializes overlap checks for the same dock. Without that lock, concurrent requests
 * could each read "no overlap" before either commits, double-booking the dock.
 */
@SpringBootTest(properties = "yard.dock-count=3")
class DockReservationConcurrencyTests {

    @Autowired
    private DockReservationService reservationService;

    @Autowired
    private DockReservationRepository reservationRepository;

    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        reservationRepository.deleteAll();
        executor = Executors.newFixedThreadPool(8);
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void onlyOneOfManyConcurrentOverlappingRequestsForTheSameDockSucceeds() throws Exception {
        int attempts = 8;
        long dockId = 1L;
        LocalDate date = LocalDate.of(2026, 11, 20);

        List<Boolean> outcomes = runConcurrently(attempts, index -> reservationService.reserve(
                dockId,
                new CreateDockReservationRequest(
                        "TRUCK-" + index,
                        ZonedDateTime.of(date, LocalTime.of(10, 0), ZoneOffset.UTC),
                        ZonedDateTime.of(date, LocalTime.of(16, 0), ZoneOffset.UTC))));

        long successes = outcomes.stream().filter(Boolean::booleanValue).count();
        assertThat(successes).isEqualTo(1);
        assertThat(reservationRepository.count()).isEqualTo(1);
    }

    @Test
    void onlyOneOfManyConcurrentRequestsForOverlappingButNotIdenticalWindowsSucceeds() throws Exception {
        // Each request shifts the window by a few minutes so none is byte-for-byte identical,
        // but every pair still overlaps [10:00, 16:00)-ish, so still only one may win.
        int attempts = 6;
        long dockId = 1L;
        LocalDate date = LocalDate.of(2026, 11, 21);

        List<Boolean> outcomes = runConcurrently(attempts, index -> reservationService.reserve(
                dockId,
                new CreateDockReservationRequest(
                        "TRUCK-" + index,
                        ZonedDateTime.of(date, LocalTime.of(10, index), ZoneOffset.UTC),
                        ZonedDateTime.of(date, LocalTime.of(16, index), ZoneOffset.UTC))));

        long successes = outcomes.stream().filter(Boolean::booleanValue).count();
        assertThat(successes).isEqualTo(1);
        assertThat(reservationRepository.count()).isEqualTo(1);
    }

    @Test
    void concurrentRequestsForDifferentDocksAllSucceed() throws Exception {
        int attempts = 3;
        LocalDate date = LocalDate.of(2026, 11, 22);

        List<Boolean> outcomes = runConcurrently(attempts, index -> reservationService.reserve(
                index + 1L,
                new CreateDockReservationRequest(
                        "TRUCK-" + index,
                        ZonedDateTime.of(date, LocalTime.of(10, 0), ZoneOffset.UTC),
                        ZonedDateTime.of(date, LocalTime.of(16, 0), ZoneOffset.UTC))));

        assertThat(outcomes).allMatch(Boolean::booleanValue);
        assertThat(reservationRepository.count()).isEqualTo(attempts);
    }

    @Test
    void concurrentRequestsForNonOverlappingWindowsOnTheSameDockAllSucceed() throws Exception {
        int attempts = 4;
        long dockId = 1L;
        LocalDate date = LocalDate.of(2026, 11, 23);

        // Non-overlapping, back-to-back two-hour windows starting at 08:00.
        List<Boolean> outcomes = runConcurrently(attempts, index -> reservationService.reserve(
                dockId,
                new CreateDockReservationRequest(
                        "TRUCK-" + index,
                        ZonedDateTime.of(date, LocalTime.of(8 + index * 2, 0), ZoneOffset.UTC),
                        ZonedDateTime.of(date, LocalTime.of(10 + index * 2, 0), ZoneOffset.UTC))));

        assertThat(outcomes).allMatch(Boolean::booleanValue);
        assertThat(reservationRepository.count()).isEqualTo(attempts);
    }

    /**
     * Starts {@code attempts} tasks, releases them simultaneously via a latch, and returns
     * whether each succeeded ({@code true}) or failed with {@link DockOccupiedException}
     * ({@code false}). Any other exception (including timeouts) fails the test.
     */
    private List<Boolean> runConcurrently(int attempts, ReservationAttempt attempt) throws Exception {
        CountDownLatch ready = new CountDownLatch(attempts);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> futures = new ArrayList<>();

        for (int i = 0; i < attempts; i++) {
            int index = i;
            futures.add(executor.submit(() -> {
                ready.countDown();
                start.await();
                try {
                    attempt.run(index);
                    return true;
                } catch (DockOccupiedException e) {
                    return false;
                }
            }));
        }

        ready.await(10, TimeUnit.SECONDS);
        start.countDown();

        List<Boolean> outcomes = new ArrayList<>();
        for (Future<Boolean> future : futures) {
            outcomes.add(future.get(10, TimeUnit.SECONDS));
        }
        return outcomes;
    }

    @FunctionalInterface
    private interface ReservationAttempt {
        void run(int index) throws Exception;
    }
}
