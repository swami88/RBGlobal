package com.rbglobal.interview.backendinterview;

import java.time.LocalDateTime;

/**
 * A persisted reservation's UTC start/end window, used to detect overlaps and to scan forward
 * for the next gap of sufficient duration. Reservations for a given dock never overlap each
 * other (the service rejects any booking that would), so a list of these sorted by
 * {@code startUtc} is also non-decreasing by {@code endUtc}.
 */
record ReservationWindow(LocalDateTime startUtc, LocalDateTime endUtc) {
}
