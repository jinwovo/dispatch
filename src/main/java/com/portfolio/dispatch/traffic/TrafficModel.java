package com.portfolio.dispatch.traffic;

import java.time.LocalDateTime;

/**
 * Congestion multiplier (&ge; 1.0) applied to free-flow travel time for a location at a
 * given time. The optimizer queries this at the <em>future</em> time a vehicle is projected
 * to traverse a leg — that is what makes the routing time-dependent (TDVRP).
 */
public interface TrafficModel {
    double factor(double lat, double lng, LocalDateTime when);

    /** Warm any live cache for the area before optimization (no-op by default). */
    default void prefetch(double[][] points) { }

    /** Human-readable description of the active traffic data (for the UI). */
    default String describe() { return "과거 시간대 패턴"; }
}
