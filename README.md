# Backend Interview — Starter

Spring Boot API for booking a finite set of numbered yard docks.

## Run it

```
./gradlew bootRun
```

- `POST http://localhost:8080/docks/{dockId}/reservations` books a dock for a truck.
- H2 in-memory database is wired up (Spring Data JPA + Hikari). Console at
  `http://localhost:8080/h2-console`, JDBC URL `jdbc:h2:mem:backendinterview`,
  user `sa`, empty password. Data resets on every restart.

## Booking a dock

```json
{
  "truckId": "TRUCK-42",
  "startDateTime": "2026-11-13T10:00:00-05:00[America/New_York]",
  "endDateTime": "2026-11-13T16:00:00-05:00[America/New_York]"
}
```

Dock IDs are numeric from `1` through `yard.dock-count` (default: `10`). A booking
returns `200 OK`. An overlapping booking for the same dock returns `409 Conflict`;
adjacent bookings are allowed. `startDateTime`/`endDateTime` may fall on different
calendar days to reserve a dock overnight or across multiple days (for example
`startDateTime=2026-11-13T22:00:00Z`, `endDateTime=2026-11-14T02:00:00Z`).

`startDateTime`/`endDateTime` are each a single ISO-8601 value that carries its own
date, 24-hour time, and time zone — either a fixed offset (e.g. `"-05:00"`) or an
offset with a bracketed IANA zone id (e.g. `"-05:00[America/New_York]"`). Both
values are converted to UTC before availability is checked, so two requests for the
same dock in different time zones that resolve to overlapping UTC instants
correctly conflict.

## Conflict suggestions

When a booking conflicts with an existing reservation, the `409 Conflict` response
body is a `DockReservationResponse` (not a separate error shape) with `state:
"OCCUPIED"`, a `message` explaining the conflict, and `suggestedStartDateTime`/
`suggestedEndDateTime` — the next time period of the same requested duration during
which the dock is free, expressed in the same time zone as the request:

```json
{
  "reservationId": null,
  "dockId": 1,
  "truckId": "TRUCK-42",
  "startDateTime": "2026-11-13T12:00:00Z",
  "endDateTime": "2026-11-13T14:00:00Z",
  "state": "OCCUPIED",
  "message": "Dock 1 is occupied for the requested time range",
  "suggestedStartDateTime": "2026-11-13T16:00:00Z",
  "suggestedEndDateTime": "2026-11-13T18:00:00Z"
}
```

On a successful booking, `message`, `suggestedStartDateTime`, and
`suggestedEndDateTime` are `null`.
