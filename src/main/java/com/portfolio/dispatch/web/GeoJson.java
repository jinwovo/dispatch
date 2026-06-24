package com.portfolio.dispatch.web;

import java.util.List;
import java.util.Map;

/** Minimal GeoJSON building blocks for the map API (RFC 7946: coordinates are [lon, lat]). */
public final class GeoJson {

    private GeoJson() {
    }

    public record FeatureCollection(String type, List<Feature> features) {
        public static FeatureCollection of(List<Feature> features) {
            return new FeatureCollection("FeatureCollection", features);
        }
    }

    public record Feature(String type, Geometry geometry, Map<String, Object> properties) {
        public static Feature point(double lon, double lat, Map<String, Object> properties) {
            return new Feature("Feature", new Geometry("Point", new double[]{lon, lat}), properties);
        }

        public static Feature lineString(double[][] coordinates, Map<String, Object> properties) {
            return new Feature("Feature", new Geometry("LineString", coordinates), properties);
        }
    }

    /** {@code coordinates} is [lon,lat] for Point, [[lon,lat],...] for LineString. */
    public record Geometry(String type, Object coordinates) {
    }
}
