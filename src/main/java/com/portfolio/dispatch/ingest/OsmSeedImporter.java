package com.portfolio.dispatch.ingest;

import com.portfolio.dispatch.domain.DeliveryPoint;
import com.portfolio.dispatch.repository.DeliveryPointRepository;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Loads real Seoul delivery points harvested once from OpenStreetMap (Overpass API,
 * ODbL) into PostGIS. The harvested snapshot lives at {@code resources/seed/seoul-pois.json}
 * so seeding is reproducible and does not hit the network at runtime.
 */
@Component
public class OsmSeedImporter {

    private static final Logger log = LoggerFactory.getLogger(OsmSeedImporter.class);
    private static final String SEED = "seed/seoul-pois.json";

    private final DeliveryPointRepository repository;
    private final GeometryFactory geometryFactory;
    private final ObjectMapper objectMapper;

    public OsmSeedImporter(DeliveryPointRepository repository,
                           GeometryFactory geometryFactory,
                           ObjectMapper objectMapper) {
        this.repository = repository;
        this.geometryFactory = geometryFactory;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public int importIfEmpty() {
        long existing = repository.count();
        if (existing > 0) {
            log.info("delivery_point already has {} rows — skipping seed", existing);
            return 0;
        }
        List<DeliveryPoint> points = parseSeed();
        repository.saveAll(points);
        log.info("seeded {} delivery points from {} (OSM / ODbL)", points.size(), SEED);
        return points.size();
    }

    @SuppressWarnings("unchecked")
    private List<DeliveryPoint> parseSeed() {
        try (InputStream in = new ClassPathResource(SEED).getInputStream()) {
            Map<String, Object> root = objectMapper.readValue(in, Map.class);
            List<Map<String, Object>> elements = (List<Map<String, Object>>) root.get("elements");
            List<DeliveryPoint> out = new ArrayList<>(elements.size());
            for (Map<String, Object> el : elements) {
                Object latO = el.get("lat");
                Object lonO = el.get("lon");
                if (latO == null || lonO == null) {
                    continue;
                }
                Map<String, Object> tags = (Map<String, Object>) el.get("tags");
                if (tags == null || tags.get("name") == null) {
                    continue;
                }
                double lat = ((Number) latO).doubleValue();
                double lon = ((Number) lonO).doubleValue();
                String name = tags.get("name").toString();
                Object cat = tags.getOrDefault("shop", tags.get("amenity"));
                Point location = geometryFactory.createPoint(new Coordinate(lon, lat));
                out.add(new DeliveryPoint(name, cat == null ? null : cat.toString(), location, "osm"));
            }
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("failed to parse seed " + SEED, e);
        }
    }
}
