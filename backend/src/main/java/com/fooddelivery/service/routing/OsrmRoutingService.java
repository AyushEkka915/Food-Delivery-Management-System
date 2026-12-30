package com.fooddelivery.service.routing;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Internal routing adapter. Lifecycle services should treat routing failure as optional data failure. */
@Service
public class OsrmRoutingService {
    private final RestClient client;

    @Autowired
    public OsrmRoutingService(RestClient.Builder builder,
            @Value("${mealista.routing.osrm-base-url:https://router.project-osrm.org}") String baseUrl,
            @Value("${mealista.routing.connect-timeout:2s}") Duration connectTimeout,
            @Value("${mealista.routing.read-timeout:4s}") Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(readTimeout);
        this.client = builder.clone().baseUrl(baseUrl).requestFactory(requestFactory).build();
    }

    /** Package-private seam for MockRestServiceServer tests; production uses the timeout-configured constructor. */
    OsrmRoutingService(RestClient.Builder builder, String baseUrl) {
        this.client = builder.clone().baseUrl(baseUrl).build();
    }

    public RoadRoute route(GeoPoint origin, GeoPoint destination) {
        if (origin == null || destination == null) {
            throw new IllegalArgumentException("Origin and destination coordinates are required");
        }
        String coordinates = origin.longitude().toPlainString() + "," + origin.latitude().toPlainString()
                + ";" + destination.longitude().toPlainString() + "," + destination.latitude().toPlainString();
        try {
            JsonNode body = client.get()
                    .uri(uri -> uri.path("/route/v1/driving/{coordinates}")
                            .queryParam("overview", "full")
                            .queryParam("geometries", "geojson")
                            .queryParam("steps", "false")
                            .build(coordinates))
                    .retrieve().body(JsonNode.class);
            return parse(body);
        } catch (RestClientException | IllegalArgumentException exception) {
            if (exception instanceof IllegalArgumentException illegal
                    && illegal.getMessage() != null && illegal.getMessage().startsWith("OSRM")) throw illegal;
            throw new RoutingUnavailableException("Road routing is temporarily unavailable", exception);
        }
    }

    static RoadRoute parse(JsonNode body) {
        if (body == null || !"Ok".equals(body.path("code").asText())) {
            throw new RoutingUnavailableException("OSRM returned no usable route");
        }
        JsonNode routes = body.path("routes");
        if (!routes.isArray() || routes.isEmpty()) throw new RoutingUnavailableException("OSRM returned no route");
        JsonNode route = routes.get(0);
        double distance = route.path("distance").asDouble(Double.NaN);
        double duration = route.path("duration").asDouble(Double.NaN);
        JsonNode geometry = route.path("geometry");
        JsonNode points = geometry.path("coordinates");
        if (!Double.isFinite(distance) || distance <= 0 || !Double.isFinite(duration) || duration <= 0
                || !"LineString".equals(geometry.path("type").asText()) || !points.isArray() || points.size() < 2) {
            throw new RoutingUnavailableException("OSRM returned an invalid route response");
        }
        List<List<Double>> coordinates = new ArrayList<>(points.size());
        for (JsonNode point : points) {
            if (!point.isArray() || point.size() < 2 || !point.get(0).isNumber() || !point.get(1).isNumber()) {
                throw new RoutingUnavailableException("OSRM returned invalid route geometry");
            }
            double lon = point.get(0).asDouble();
            double lat = point.get(1).asDouble();
            if (!Double.isFinite(lon) || !Double.isFinite(lat) || lon < -180 || lon > 180 || lat < -90 || lat > 90) {
                throw new RoutingUnavailableException("OSRM returned out-of-range route geometry");
            }
            coordinates.add(List.of(lon, lat));
        }
        return new RoadRoute(distance, duration, java.util.Map.of("type", "LineString", "coordinates", coordinates));
    }
}
