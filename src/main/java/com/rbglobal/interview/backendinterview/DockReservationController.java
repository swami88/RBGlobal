package com.rbglobal.interview.backendinterview;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/docks")
public class DockReservationController {

    private final DockReservationService reservationService;

    public DockReservationController(DockReservationService reservationService) {
        this.reservationService = reservationService;
    }

    @PostMapping("/{dockId}/reservations")
    public ResponseEntity<DockReservationResponse> reserve(
            @PathVariable long dockId,
            @RequestBody(required = false) CreateDockReservationRequest request) {
        return ResponseEntity.ok(reservationService.reserve(dockId, request));
    }
}
