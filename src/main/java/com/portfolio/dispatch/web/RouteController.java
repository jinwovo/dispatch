package com.portfolio.dispatch.web;

import com.portfolio.dispatch.domain.Depot;
import com.portfolio.dispatch.repository.DepotRepository;
import com.portfolio.dispatch.routing.RoutingService;
import org.locationtech.jts.geom.Point;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Real-road route as a GeoJSON LineString (for the map) with distance/time properties. */
@RestController
@RequestMapping("/api/route")
@ConditionalOnProperty(name = "dispatch.routing.enabled", havingValue = "true")
public class RouteController {

    private final RoutingService routing;
    private final DepotRepository depots;

    public RouteController(RoutingService routing, DepotRepository depots) {
        this.routing = routing;
        this.depots = depots;
    }

    @GetMapping
    public GeoJson.Feature route(@RequestParam double fromLat, @RequestParam double fromLng,
                                 @RequestParam double toLat, @RequestParam double toLng) {
        return toFeature(routing.route(fromLat, fromLng, toLat, toLng));
    }

    @GetMapping("/from-depot")
    public GeoJson.Feature fromDepot(@RequestParam double lat, @RequestParam double lng) {
        Depot depot = depots.findAll().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("no depot seeded"));
        Point p = depot.getLocation();
        return toFeature(routing.route(p.getY(), p.getX(), lat, lng));
    }

    private GeoJson.Feature toFeature(RoutingService.RouteResult r) {
        return GeoJson.Feature.lineString(r.coordinates(), Map.of(
                "distance_m", Math.round(r.distanceMeters()),
                "time_s", r.timeMs() / 1000));
    }
}
