# Backend Interview — Starter

Spring Boot API for booking a finite set of numbered yard docks.

## Run it

```
./gradlew bootRun
```

- `POST http://localhost:8080/docks/{dockId}/reservations` books a dock for a truck.
- H2 in-memory database is wired up (Spring Data JPA + Hikari). Console at
  `http://localhost:8080/h2-console`, JDBC URL `jdbc:h2:mem:backendinterview`,
  user `sa`, empty password. Data resets on every restart

## Booking a dock

```json
{
  "truckId": "TRUCK-42",
  "bookingDate": "2026-11-13",
  "startTime": "10:00",
  "endTime": "16:00"
}
```

Dock IDs are numeric from `1` through `yard.dock-count` (default: `10`). A booking
returns `200 OK`. An overlapping booking for the same dock and date returns
`409 Conflict`; adjacent bookings are allowed.
