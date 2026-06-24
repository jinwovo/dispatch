package com.portfolio.dispatch.sim;

import com.portfolio.dispatch.optimize.DispatchService;
import com.portfolio.dispatch.optimize.OptimizeService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Server-side fleet simulation: after a dispatch, vehicles advance along their route polylines
 * on a sped-up clock (a scheduled tick loop interpolates positions) and the state is pushed to
 * the browser over SSE — the "live 관제맵". One active simulation (demo scope).
 */
@Service
@ConditionalOnProperty(name = "dispatch.routing.enabled", havingValue = "true")
public class SimulationService {

    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");
    private static final double PLAYBACK = 60.0; // 1 real second ≈ 60 simulated seconds

    private final DispatchService dispatch;
    private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();

    private volatile List<Veh> vehicles = new ArrayList<>();
    private volatile LocalDateTime departAt = LocalDateTime.now();
    private volatile double clockSec = 0;
    private volatile boolean running = false;
    private volatile long lastTick = 0;

    public SimulationService(DispatchService dispatch) {
        this.dispatch = dispatch;
    }

    private static final class Veh {
        int id;
        double[][] poly;
        double[] cum;
        double total;
        double progress;
        double speed; // m/s (real route speed)
    }

    public synchronized DispatchService.Result start(List<OptimizeService.PointInput> points,
                                                     LocalDateTime departAt, int vehicleCount) {
        int capacity = (int) Math.ceil((double) points.size() / vehicleCount) + 2;
        DispatchService.Result res = dispatch.dispatch(points, departAt, vehicleCount, capacity, false);

        List<Veh> vs = new ArrayList<>();
        for (DispatchService.VehiclePlan plan : res.routes()) {
            Veh v = new Veh();
            v.id = plan.vehicle();
            v.poly = plan.tour();
            v.cum = cumulative(v.poly);
            v.total = v.cum.length > 0 ? v.cum[v.cum.length - 1] : 0;
            v.speed = v.total / Math.max(1.0, plan.timeMs() / 1000.0);
            v.progress = 0;
            vs.add(v);
        }
        this.vehicles = vs;
        this.departAt = departAt;
        this.clockSec = 0;
        this.lastTick = System.currentTimeMillis();
        this.running = true;
        return res;
    }

    public synchronized void stop() {
        running = false;
    }

    public SseEmitter stream() {
        SseEmitter e = new SseEmitter(0L);
        emitters.add(e);
        e.onCompletion(() -> emitters.remove(e));
        e.onTimeout(() -> emitters.remove(e));
        e.onError(x -> emitters.remove(e));
        return e;
    }

    @Scheduled(fixedRate = 400)
    void tick() {
        if (!running) {
            return;
        }
        long now = System.currentTimeMillis();
        double dt = (now - lastTick) / 1000.0;
        lastTick = now;
        clockSec += dt * PLAYBACK;
        boolean allDone = true;
        for (Veh v : vehicles) {
            if (v.progress < v.total) {
                allDone = false;
                v.progress = Math.min(v.total, v.progress + v.speed * dt * PLAYBACK);
            }
        }
        if (allDone) {
            running = false;
        }
        broadcast();
    }

    private void broadcast() {
        Map<String, Object> state = snapshot();
        for (SseEmitter e : emitters) {
            try {
                e.send(state);
            } catch (Exception ex) {
                emitters.remove(e);
            }
        }
    }

    private Map<String, Object> snapshot() {
        List<Map<String, Object>> vs = new ArrayList<>();
        for (Veh v : vehicles) {
            double[] pos = pointAt(v);
            vs.add(Map.of("id", v.id, "lng", pos[0], "lat", pos[1],
                    "pct", v.total > 0 ? v.progress / v.total : 1.0));
        }
        return Map.of("clock", departAt.plusSeconds((long) clockSec).format(HM),
                "running", running, "vehicles", vs);
    }

    private double[] pointAt(Veh v) {
        if (v.poly.length == 0) {
            return new double[]{0, 0};
        }
        if (v.progress <= 0) {
            return v.poly[0];
        }
        if (v.progress >= v.total) {
            return v.poly[v.poly.length - 1];
        }
        int i = Arrays.binarySearch(v.cum, v.progress);
        if (i < 0) {
            i = -i - 1;
        }
        if (i <= 0) {
            return v.poly[0];
        }
        double segStart = v.cum[i - 1];
        double segEnd = v.cum[i];
        double f = segEnd > segStart ? (v.progress - segStart) / (segEnd - segStart) : 0;
        double[] a = v.poly[i - 1];
        double[] b = v.poly[i];
        return new double[]{a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f};
    }

    private static double[] cumulative(double[][] poly) {
        double[] cum = new double[poly.length];
        for (int i = 1; i < poly.length; i++) {
            cum[i] = cum[i - 1] + haversine(poly[i - 1], poly[i]);
        }
        return cum;
    }

    private static double haversine(double[] a, double[] b) {
        double r = 6371000;
        double dLat = Math.toRadians(b[1] - a[1]);
        double dLon = Math.toRadians(b[0] - a[0]);
        double s = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(a[1])) * Math.cos(Math.toRadians(b[1])) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return r * 2 * Math.atan2(Math.sqrt(s), Math.sqrt(1 - s));
    }
}
