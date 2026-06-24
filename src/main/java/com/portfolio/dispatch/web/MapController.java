package com.portfolio.dispatch.web;

import com.portfolio.dispatch.repository.DeliveryPointRepository;
import com.portfolio.dispatch.repository.DepotRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Serves depots and delivery points as GeoJSON for the map UI. */
@RestController
@RequestMapping("/api")
public class MapController {

    private final DeliveryPointRepository deliveryPoints;
    private final DepotRepository depots;

    public MapController(DeliveryPointRepository deliveryPoints, DepotRepository depots) {
        this.deliveryPoints = deliveryPoints;
        this.depots = depots;
    }

    @GetMapping("/delivery-points")
    public GeoJson.FeatureCollection deliveryPoints(@RequestParam(required = false) Integer limit) {
        Stream<com.portfolio.dispatch.domain.DeliveryPoint> stream = deliveryPoints.findAll().stream();
        if (limit != null) {
            stream = stream.limit(limit);
        }
        List<GeoJson.Feature> features = stream
                .map(dp -> GeoJson.Feature.point(dp.getLocation().getX(), dp.getLocation().getY(),
                        Map.of("id", dp.getId().toString(),
                                "name", dp.getName(),
                                "category", dp.getCategory() == null ? "" : dp.getCategory())))
                .toList();
        return GeoJson.FeatureCollection.of(features);
    }

    @GetMapping("/delivery-points/near")
    public GeoJson.FeatureCollection near(@RequestParam double lat,
                                          @RequestParam double lng,
                                          @RequestParam(defaultValue = "10") int limit) {
        List<GeoJson.Feature> features = deliveryPoints.findNearest(lng, lat, limit).stream()
                .map(dp -> GeoJson.Feature.point(dp.getLocation().getX(), dp.getLocation().getY(),
                        Map.of("name", dp.getName(),
                                "category", dp.getCategory() == null ? "" : dp.getCategory())))
                .toList();
        return GeoJson.FeatureCollection.of(features);
    }

    @GetMapping("/depots")
    public GeoJson.FeatureCollection depots() {
        List<GeoJson.Feature> features = depots.findAll().stream()
                .map(d -> GeoJson.Feature.point(d.getLocation().getX(), d.getLocation().getY(),
                        Map.of("name", d.getName())))
                .toList();
        return GeoJson.FeatureCollection.of(features);
    }

    @GetMapping("/stats")
    public Map<String, Object> stats() {
        return Map.of(
                "deliveryPoints", deliveryPoints.count(),
                "depots", depots.count());
    }
}
