package com.rbglobal.interview.backendinterview;

import java.time.ZonedDateTime;

/**
 * {@code startDateTime}/{@code endDateTime} each carry a date, a 24-hour time, and a time zone
 * (an IANA zone id such as {@code "America/New_York"} or a fixed offset such as
 * {@code "-05:00"}) in a single ISO-8601 value, for example
 * {@code "2026-11-13T22:00:00-05:00[America/New_York]"} or {@code "2026-11-14T02:00:00Z"}. They
 * may fall on different calendar days, allowing reservations that span midnight or multiple
 * days. A time zone is required on both values so every request can be unambiguously converted
 * to UTC before checking dock availability.
 */
public record CreateDockReservationRequest(
        String truckId,
        ZonedDateTime startDateTime,
        ZonedDateTime endDateTime) {
}
