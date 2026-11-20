package com.rbglobal.interview.backendinterview;

import java.time.LocalDateTime;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Stores the reservation window as combined start/end timestamps, already converted to UTC,
 * rather than the caller's local date/time/zone values. This lets overnight, multi-day, and
 * cross-timezone reservations be compared with a single UTC range check instead of per-day or
 * per-timezone logic.
 */
@Entity
@Table(name = "dock_reservations")
public class DockReservation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private long dockId;
    private String truckId;
    private LocalDateTime startUtc;
    private LocalDateTime endUtc;

    protected DockReservation() {
    }

    public DockReservation(long dockId, String truckId, LocalDateTime startUtc, LocalDateTime endUtc) {
        this.dockId = dockId;
        this.truckId = truckId;
        this.startUtc = startUtc;
        this.endUtc = endUtc;
    }

    public Long getId() {
        return id;
    }
}
