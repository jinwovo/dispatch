package com.portfolio.dispatch.config;

import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class GeometryConfig {

    /** WGS84 — the SRID PostGIS columns and OSM coordinates use. */
    public static final int SRID_WGS84 = 4326;

    @Bean
    public GeometryFactory geometryFactory() {
        return new GeometryFactory(new PrecisionModel(), SRID_WGS84);
    }
}
