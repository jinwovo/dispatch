package com.portfolio.dispatch.traffic;

import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.LocalDateTime;

/**
 * Historical time-of-day congestion for Seoul by district (구) and hour. Calibrated to the
 * pattern of 서울 구별·시간대별 통행속도 통계 (data.seoul.go.kr): downtown 구 are slower,
 * morning (~08) and evening (~18) peaks dip hardest, weekends are flatter.
 *
 * <p>This is the PREDICTION backbone — to estimate the congestion a leg will face at the
 * future time the vehicle arrives there. (Exact per-구 values / live feed plug in via a key.)
 */
@Component
public class SeoulHistoricalTraffic implements TrafficModel {

    private static final double REF_SPEED = 42.0; // free-flow reference (km/h) → factor ≈ 1.0
    private static final double MIN_F = 1.0;
    private static final double MAX_F = 2.6;

    // 25 자치구: centroid lat, lng, off-peak base speed (km/h)
    private static final double[][] GU = {
        {37.573, 126.979, 23}, {37.564, 126.997, 21}, {37.532, 126.990, 24}, {37.563, 127.037, 26},
        {37.538, 127.082, 27}, {37.574, 127.040, 26}, {37.606, 127.093, 29}, {37.589, 127.017, 26},
        {37.640, 127.012, 29}, {37.668, 127.047, 31}, {37.654, 127.056, 31}, {37.603, 126.929, 28},
        {37.579, 126.937, 26}, {37.566, 126.901, 25}, {37.517, 126.866, 29}, {37.551, 126.850, 30},
        {37.495, 126.858, 28}, {37.457, 126.895, 29}, {37.526, 126.896, 26}, {37.512, 126.939, 26},
        {37.478, 126.951, 27}, {37.484, 127.033, 24}, {37.517, 127.047, 23}, {37.514, 127.106, 27},
        {37.530, 127.124, 28},
    };

    // hourly speed multiplier vs the district off-peak base (rush dips at 08 and 18)
    private static final double[] HOUR = {
        1.12, 1.14, 1.15, 1.15, 1.12, 1.05, 0.98, 0.78, 0.62, 0.70, 0.88, 0.94,
        0.90, 0.92, 0.94, 0.90, 0.82, 0.68, 0.58, 0.70, 0.84, 0.92, 1.00, 1.08,
    };

    @Override
    public double factor(double lat, double lng, LocalDateTime when) {
        double base = nearestGuBaseSpeed(lat, lng);
        double m = HOUR[when.getHour()];
        if (isWeekend(when)) {
            m = 0.5 * m + 0.5; // weekend peaks roughly half as severe
        }
        double speed = base * m;
        return Math.max(MIN_F, Math.min(MAX_F, REF_SPEED / speed));
    }

    private static boolean isWeekend(LocalDateTime t) {
        DayOfWeek d = t.getDayOfWeek();
        return d == DayOfWeek.SATURDAY || d == DayOfWeek.SUNDAY;
    }

    private static double nearestGuBaseSpeed(double lat, double lng) {
        double best = Double.MAX_VALUE;
        double speed = 24;
        for (double[] g : GU) {
            double dx = lat - g[0];
            double dy = lng - g[1];
            double d = dx * dx + dy * dy;
            if (d < best) {
                best = d;
                speed = g[2];
            }
        }
        return speed;
    }
}
