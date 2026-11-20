package com.rbglobal.interview.backendinterview;

/**
 * Thrown when the requested dock/time range conflicts with an existing reservation. Carries a
 * fully-populated {@link DockReservationResponse} (state {@link DockState#OCCUPIED}, with
 * {@code suggestedStartDateTime}/{@code suggestedEndDateTime} identifying the next available
 * window of the same duration) so {@link ApiExceptionHandler} can return it as the HTTP 409
 * response body.
 */
public class DockOccupiedException extends RuntimeException {

    private final transient DockReservationResponse response;

    public DockOccupiedException(long dockId, DockReservationResponse response) {
        super("Dock " + dockId + " is occupied for the requested time range");
        this.response = response;
    }

    public DockReservationResponse getResponse() {
        return response;
    }
}
