package com.rbglobal.interview.backendinterview;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest(properties = "yard.dock-count=2")
class DockReservationControllerTests {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private DockReservationRepository reservationRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        reservationRepository.deleteAll();
    }

    @Test
    void reservesAnAvailableDock() throws Exception {
        mockMvc.perform(reservation(1, "TRUCK-42", "2026-11-13T10:00:00Z", "2026-11-13T16:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dockId").value(1))
                .andExpect(jsonPath("$.truckId").value("TRUCK-42"))
                .andExpect(jsonPath("$.state").value("OCCUPIED"));
    }

    @Test
    void rejectsAnOverlappingReservation() throws Exception {
        mockMvc.perform(reservation(1, "TRUCK-42", "2026-11-13T10:00:00Z", "2026-11-13T16:00:00Z"))
                .andExpect(status().isOk());

        mockMvc.perform(reservation(1, "TRUCK-43", "2026-11-13T12:00:00Z", "2026-11-13T14:00:00Z"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Dock 1 is occupied for the requested time range"))
                .andExpect(jsonPath("$.state").value("OCCUPIED"))
                .andExpect(jsonPath("$.suggestedStartDateTime").value(containsString("2026-11-13T16:00:00")))
                .andExpect(jsonPath("$.suggestedEndDateTime").value(containsString("2026-11-13T18:00:00")));
    }

    @Test
    void allowsAdjacentReservations() throws Exception {
        mockMvc.perform(reservation(1, "TRUCK-42", "2026-11-13T10:00:00Z", "2026-11-13T16:00:00Z"))
                .andExpect(status().isOk());

        mockMvc.perform(reservation(1, "TRUCK-43", "2026-11-13T16:00:00Z", "2026-11-13T18:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("OCCUPIED"));
    }

    @Test
    void allowsAnOvernightReservationThatSpansMidnight() throws Exception {
        mockMvc.perform(reservation(1, "TRUCK-42", "2026-11-13T22:00:00Z", "2026-11-14T02:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.startDateTime").value(containsString("2026-11-13")))
                .andExpect(jsonPath("$.endDateTime").value(containsString("2026-11-14")))
                .andExpect(jsonPath("$.state").value("OCCUPIED"));
    }

    @Test
    void rejectsAReservationOverlappingAnOvernightBooking() throws Exception {
        mockMvc.perform(reservation(1, "TRUCK-42", "2026-11-13T22:00:00Z", "2026-11-14T02:00:00Z"))
                .andExpect(status().isOk());

        mockMvc.perform(reservation(1, "TRUCK-43", "2026-11-14T01:00:00Z", "2026-11-14T05:00:00Z"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Dock 1 is occupied for the requested time range"));
    }

    @Test
    void rejectsInvalidTimeRange() throws Exception {
        mockMvc.perform(reservation(1, "TRUCK-42", "2026-11-13T16:00:00Z", "2026-11-13T10:00:00Z"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("endDateTime must be after startDateTime"));
    }

    @Test
    void rejectsDockOutsideConfiguredRange() throws Exception {
        mockMvc.perform(reservation(3, "TRUCK-42", "2026-11-13T10:00:00Z", "2026-11-13T16:00:00Z"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Dock 3 does not exist"));
    }

    @Test
    void rejectsAMissingStartDateTime() throws Exception {
        mockMvc.perform(post("/docks/{dockId}/reservations", 1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "truckId": "TRUCK-42",
                                  "startDateTime": null,
                                  "endDateTime": "2026-11-13T16:00:00Z"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("startDateTime and endDateTime are required"));
    }

    @Test
    void rejectsADateTimeWithoutATimeZone() throws Exception {
        mockMvc.perform(post("/docks/{dockId}/reservations", 1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "truckId": "TRUCK-42",
                                  "startDateTime": "2026-11-13T10:00:00",
                                  "endDateTime": "2026-11-13T16:00:00Z"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message")
                        .value("Request must use ISO-8601 date and 24-hour time values"));
    }

    @Test
    void rejectsOverlapAcrossDifferentTimeZonesForTheSameUtcInstant() throws Exception {
        // 09:00 in New York (UTC-05:00) is 14:00 UTC; 13:00-15:00 UTC overlaps it even though
        // the reservations are expressed in different local time zones.
        mockMvc.perform(reservation(
                        1, "TRUCK-42", "2026-11-13T09:00:00-05:00[America/New_York]",
                        "2026-11-13T12:00:00-05:00[America/New_York]"))
                .andExpect(status().isOk());

        mockMvc.perform(reservation(1, "TRUCK-43", "2026-11-13T13:00:00Z", "2026-11-13T15:00:00Z"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Dock 1 is occupied for the requested time range"));
    }

    @Test
    void suggestsTheNextAvailableSlotForARequestMadeInANonUtcTimeZone() throws Exception {
        // Existing reservation 09:00-12:00 America/New_York == 14:00-17:00 UTC. A conflicting
        // 2h request made in America/New_York should get a suggestion for the next free 2h
        // window, 17:00-19:00 UTC (12:00-14:00 America/New_York) -- the same UTC instant
        // regardless of how the response serializes the zone.
        mockMvc.perform(reservation(
                        1, "TRUCK-42", "2026-11-13T09:00:00-05:00[America/New_York]",
                        "2026-11-13T12:00:00-05:00[America/New_York]"))
                .andExpect(status().isOk());

        mockMvc.perform(reservation(
                        1, "TRUCK-43", "2026-11-13T10:00:00-05:00[America/New_York]",
                        "2026-11-13T12:00:00-05:00[America/New_York]"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.suggestedStartDateTime").value(containsString("2026-11-13T17:00:00")))
                .andExpect(jsonPath("$.suggestedEndDateTime").value(containsString("2026-11-13T19:00:00")));
    }

    private static MockHttpServletRequestBuilder reservation(
            long dockId, String truckId, String startDateTime, String endDateTime) {
        return post("/docks/{dockId}/reservations", dockId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                          "truckId": "%s",
                          "startDateTime": "%s",
                          "endDateTime": "%s"
                        }
                        """.formatted(truckId, startDateTime, endDateTime));
    }
}
