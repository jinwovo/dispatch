package com.portfolio.dispatch.ingest;

import com.portfolio.dispatch.domain.Depot;
import com.portfolio.dispatch.repository.DepotRepository;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * On startup (when {@code dispatch.seed.enabled=true}): ensure a default depot exists
 * and import the OSM delivery-point snapshot if the table is empty. Idempotent.
 */
@Component
@ConditionalOnProperty(name = "dispatch.seed.enabled", havingValue = "true")
public class SeedRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(SeedRunner.class);

    private final OsmSeedImporter importer;
    private final DepotRepository depotRepository;
    private final GeometryFactory geometryFactory;

    @Value("${dispatch.seed.depot.name:강남 데포}")
    private String depotName;
    @Value("${dispatch.seed.depot.lat:37.4979}")
    private double depotLat;
    @Value("${dispatch.seed.depot.lng:127.0276}")
    private double depotLng;

    public SeedRunner(OsmSeedImporter importer,
                      DepotRepository depotRepository,
                      GeometryFactory geometryFactory) {
        this.importer = importer;
        this.depotRepository = depotRepository;
        this.geometryFactory = geometryFactory;
    }

    @Override
    public void run(String... args) {
        if (depotRepository.count() == 0) {
            Depot depot = new Depot(depotName,
                    geometryFactory.createPoint(new Coordinate(depotLng, depotLat)));
            depotRepository.save(depot);
            log.info("seeded default depot '{}' @ {},{}", depotName, depotLat, depotLng);
        }
        importer.importIfEmpty();
    }
}
