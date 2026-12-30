package com.fooddelivery.service.routing;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.math.BigDecimal;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class OsrmRoutingServiceTest {
    private static final String ROUTE = """
            {"code":"Ok","routes":[{"distance":4210.5,"duration":913.2,
            "geometry":{"type":"LineString","coordinates":[[77.1,28.6],[77.2,28.7]]}}]}
            """;

    @Test
    void parsesOsrmDistanceDurationAndGeoJsonCoordinates() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/route/v1/driving/")))
                .andRespond(withSuccess(ROUTE, MediaType.APPLICATION_JSON));
        RoadRoute route = service(builder).route(point("28.6", "77.1"), point("28.7", "77.2"));
        assertEquals(4210.5, route.distanceMeters());
        assertEquals(913.2, route.durationSeconds());
        assertEquals("LineString", route.geometry().get("type"));
        @SuppressWarnings("unchecked")
        java.util.List<java.util.List<Double>> coordinates = (java.util.List<java.util.List<Double>>) route.geometry().get("coordinates");
        assertEquals(java.util.List.of(77.1, 28.6), coordinates.get(0));
        server.verify();
    }

    @Test
    void rejectsInvalidOsrmPayloadWithoutFabricatingRoute() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/route/v1/driving/")))
                .andRespond(withSuccess("{\"code\":\"NoRoute\",\"routes\":[]}", MediaType.APPLICATION_JSON));
        assertThrows(RoutingUnavailableException.class,
                () -> service(builder).route(point("28.6", "77.1"), point("28.7", "77.2")));
        server.verify();
    }

    @Test
    void mapsTransportTimeoutOrConnectionFailureToSafeUnavailable() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/route/v1/driving/")))
                .andRespond(withException(new IOException("simulated timeout")));
        RoutingUnavailableException error = assertThrows(RoutingUnavailableException.class,
                () -> service(builder).route(point("28.6", "77.1"), point("28.7", "77.2")));
        assertEquals("Road routing is temporarily unavailable", error.getMessage());
        server.verify();
    }

    @Test
    void missingOrOutOfRangePointsAreRejectedBeforeHttpCall() {
        assertThrows(IllegalArgumentException.class, () -> new GeoPoint(null, BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class, () -> point("91", "77"));
        assertThrows(IllegalArgumentException.class, () -> point("28", "181"));
        assertThrows(IllegalArgumentException.class, () -> service(RestClient.builder()).route(null, point("28", "77")));
    }

    private static OsrmRoutingService service(RestClient.Builder builder) {
        return new OsrmRoutingService(builder, "http://osrm.test");
    }
    private static GeoPoint point(String latitude, String longitude) {
        return new GeoPoint(new BigDecimal(latitude), new BigDecimal(longitude));
    }
}
