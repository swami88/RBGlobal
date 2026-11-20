package com.rbglobal.interview.backendinterview;

import java.time.ZonedDateTime;

/**
 * {@code suggestedStartDateTime}/{@code suggestedEndDateTime} are only populated when
 * {@code state} is {@link DockState#OCCUPIED} because the requested dock/time range conflicted
 * with an existing reservation (HTTP 409); they identify the next time period, of the same
 * requested duration, during which the dock is free. They are {@code null} on a successful
 * booking.
 */
public record DockReservationResponse(
        Long reservationId,
        long dockId,
        String truckId,
        ZonedDateTime startDateTime,
        ZonedDateTime endDateTime,
        DockState state,
        String message,
        ZonedDateTime suggestedStartDateTime,
        ZonedDateTime suggestedEndDateTime) {
}
