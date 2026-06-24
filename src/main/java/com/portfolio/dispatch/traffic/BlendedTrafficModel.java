package com.portfolio.dispatch.traffic;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.OptionalDouble;

/**
 * Blends live "now" traffic with the historical time-of-day prediction. Near-term legs lean
 * on live data; the live weight decays to 0 over ~60 min, after which the historical pattern
 * takes over. When no live feed is configured (no API key), this is historical-only.
 */
@Component
@Primary
public class BlendedTrafficModel implements TrafficModel {

    private static final double MAX_LIVE_WEIGHT = 0.85;
    private static final long LIVE_HORIZON_MIN = 60;

    private final SeoulHistoricalTraffic historical;
    private final ObjectProvider<LiveTrafficSource> live;

    public BlendedTrafficModel(SeoulHistoricalTraffic historical, ObjectProvider<LiveTrafficSource> live) {
        this.historical = historical;
        this.live = live;
    }

    @Override
    public double factor(double lat, double lng, LocalDateTime when) {
        double hist = historical.factor(lat, lng, when);
        LiveTrafficSource src = live.getIfAvailable();
        if (src == null) {
            return hist;
        }
        OptionalDouble cur = src.currentFactor(lat, lng);
        if (cur.isEmpty()) {
            return hist;
        }
        long horizonMin = Duration.between(LocalDateTime.now(), when).toMinutes();
        if (horizonMin <= 0) {
            return cur.getAsDouble();
        }
        if (horizonMin >= LIVE_HORIZON_MIN) {
            return hist;
        }
        double w = MAX_LIVE_WEIGHT * (1.0 - (double) horizonMin / LIVE_HORIZON_MIN);
        return w * cur.getAsDouble() + (1 - w) * hist;
    }

    @Override
    public void prefetch(double[][] points) {
        LiveTrafficSource src = live.getIfAvailable();
        if (src != null) {
            src.prefetch(points);
        }
    }

    @Override
    public String describe() {
        LiveTrafficSource src = live.getIfAvailable();
        return (src != null && src.hasLiveData()) ? "실시간(TOPIS) + 과거 패턴" : "과거 시간대 패턴";
    }
}
