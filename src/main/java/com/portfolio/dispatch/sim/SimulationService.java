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
 *
 * <p>Dynamic re-dispatch (P3b): {@link #addOrder} accepts a new order mid-run, splits every
 * vehicle's plan into visited / not-yet-visited at its current position, re-optimizes the
 * remaining deliveries + the new order from where each vehicle is right now, and pushes the new
 * routes to all clients as an SSE {@code replan} event. The sim clock freezes during the solve.
 */
@Service
@ConditionalOnProperty(name = "dispatch.routing.enabled", havingValue = "true")
public class SimulationService {

    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");
    private static final double PLAYBACK = 60.0; // 1 real second ≈ 60 simulated seconds
    private static final int MAX_OPEN_ORDERS = 30; // same cap as the dispatch endpoints

    private final DispatchService dispatch;
    private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();

    private volatile List<Veh> vehicles = new ArrayList<>();
    private volatile LocalDateTime departAt = LocalDateTime.now();
    private volatile double clockSec = 0;
    private volatile boolean running = false;
    private volatile boolean replanning = false;
    private volatile long lastTick = 0;
    private volatile int replans = 0;
    private final List<Map<String, Object>> doneStops = new CopyOnWriteArrayList<>();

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
        List<StopMark> marks = List.of();
    }

    /** A planned stop pinned to its distance along the vehicle polyline (visited once progress passes it). */
    private record StopMark(String name, double lat, double lng, double cum) {
    }

    public synchronized DispatchService.Result start(List<OptimizeService.PointInput> points,
                                                     LocalDateTime departAt, int vehicleCount) {
        int capacity = (int) Math.ceil((double) points.size() / vehicleCount) + 2;
        DispatchService.Result res = dispatch.dispatch(points, departAt, vehicleCount, capacity, false);

        this.vehicles = toVehs(res.routes());
        this.departAt = departAt;
        this.clockSec = 0;
        this.replans = 0;
        this.replanning = false;
        this.doneStops.clear();
        this.lastTick = System.currentTimeMillis();
        this.running = true;
        return res;
    }

    public synchronized void stop() {
        running = false;
    }

    /**
     * P3b dynamic re-dispatch: freeze the clock, split visited vs remaining stops at each
     * vehicle's current position, then re-solve (remaining + new order) with multi-start jsprit.
     * Returns the replan summary that is also broadcast to every SSE client.
     */
    public synchronized Map<String, Object> addOrder(OptimizeService.PointInput order) {
        if (!running) {
            throw new IllegalArgumentException("라이브 시뮬레이션이 실행 중이 아닙니다");
        }
        List<DispatchService.VehicleStart> starts = new ArrayList<>();
        List<OptimizeService.PointInput> remaining = new ArrayList<>();
        List<Map<String, Object>> newlyDone = new ArrayList<>();
        for (Veh v : vehicles) {
            double[] pos = pointAt(v);
            starts.add(new DispatchService.VehicleStart(v.id, pos[1], pos[0]));
            for (StopMark s : v.marks) {
                if (s.cum() <= v.progress + 1.0) {
                    newlyDone.add(Map.of("name", s.name(), "lat", s.lat(), "lng", s.lng()));
                } else {
                    remaining.add(new OptimizeService.PointInput(s.lat(), s.lng(), s.name()));
                }
            }
        }
        if (remaining.size() >= MAX_OPEN_ORDERS) {
            throw new IllegalArgumentException("미방문 주문이 너무 많습니다 (최대 " + MAX_OPEN_ORDERS + ")");
        }
        remaining.add(order);

        replanning = true;
        broadcast(); // clients show "재배차 중…" immediately
        try {
            LocalDateTime now = departAt.plusSeconds((long) clockSec);
            long t0 = System.nanoTime();
            int capacity = (int) Math.ceil((double) remaining.size() / Math.max(1, starts.size())) + 2;
            DispatchService.Result res = dispatch.redispatch(starts, remaining, now, capacity);
            double solveSec = Math.round((System.nanoTime() - t0) / 1e7) / 100.0;

            this.vehicles = toVehs(res.routes());
            doneStops.addAll(newlyDone);
            replans++;

            int assigned = 0;
            for (DispatchService.VehiclePlan plan : res.routes()) {
                for (OptimizeService.Stop s : plan.stops()) {
                    if (Math.abs(s.lat() - order.lat()) < 1e-6 && Math.abs(s.lng() - order.lng()) < 1e-6) {
                        assigned = plan.vehicle();
                    }
                }
            }

            Map<String, Object> summary = new java.util.LinkedHashMap<>();
            summary.put("order", Map.of("name", order.name(), "lat", order.lat(), "lng", order.lng()));
            summary.put("assignedVehicle", assigned);
            summary.put("remaining", remaining.size());
            summary.put("unassigned", res.unassigned());
            summary.put("solveSec", solveSec);
            summary.put("replans", replans);
            summary.put("trafficNote", res.trafficNote());
            summary.put("routes", res.routes());
            summary.put("done", List.copyOf(doneStops));
            broadcastEvent("replan", summary);
            return summary;
        } finally {
            lastTick = System.currentTimeMillis(); // don't jump the clock over the solve time
            replanning = false;
        }
    }

    private List<Veh> toVehs(List<DispatchService.VehiclePlan> plans) {
        List<Veh> vs = new ArrayList<>();
        for (DispatchService.VehiclePlan plan : plans) {
            Veh v = new Veh();
            v.id = plan.vehicle();
            v.poly = plan.tour();
            v.cum = cumulative(v.poly);
            v.total = v.cum.length > 0 ? v.cum[v.cum.length - 1] : 0;
            v.speed = v.total / Math.max(1.0, plan.timeMs() / 1000.0);
            v.progress = 0;
            v.marks = marks(plan.stops(), v.poly, v.cum);
            vs.add(v);
        }
        return vs;
    }

    /** Pin each stop to the cumulative distance of its nearest polyline vertex. */
    private static List<StopMark> marks(List<OptimizeService.Stop> stops, double[][] poly, double[] cum) {
        List<StopMark> ms = new ArrayList<>();
        for (OptimizeService.Stop s : stops) {
            int best = 0;
            double bd = Double.MAX_VALUE;
            for (int i = 0; i < poly.length; i++) {
                double dx = poly[i][0] - s.lng();
                double dy = poly[i][1] - s.lat();
                double d = dx * dx + dy * dy;
                if (d < bd) {
                    bd = d;
                    best = i;
                }
            }
            ms.add(new StopMark(s.name(), s.lat(), s.lng(), poly.length > 0 ? cum[best] : 0));
        }
        return ms;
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
        if (!replanning) { // clock frozen while a re-dispatch solve is in flight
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

    private void broadcastEvent(String name, Object payload) {
        for (SseEmitter e : emitters) {
            try {
                e.send(SseEmitter.event().name(name)
                        .data(payload, org.springframework.http.MediaType.APPLICATION_JSON));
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
                "running", running, "replanning", replanning, "vehicles", vs);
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
