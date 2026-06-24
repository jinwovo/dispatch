package com.portfolio.dispatch.traffic;

import java.util.OptionalDouble;

/**
 * A live "now" congestion feed (ITS 국가교통정보 / 서울 TOPIS). Returns the current
 * congestion multiplier near a point, or empty if no data. Implemented by a key-gated bean;
 * when absent, {@link BlendedTrafficModel} falls back to the historical pattern.
 */
public interface LiveTrafficSource {
    OptionalDouble currentFactor(double lat, double lng);

    /** Pre-fetch current speeds for links near these points (warming the cache). */
    default void prefetch(double[][] points) { }

    /** True if the cache currently holds fresh live data. */
    default boolean hasLiveData() { return false; }
}
