package com.portfolio.dispatch.optimize;

import com.portfolio.dispatch.domain.Depot;
import com.portfolio.dispatch.repository.DepotRepository;
import com.portfolio.dispatch.routing.RoutingService;
import com.portfolio.dispatch.traffic.TrafficModel;
import org.locationtech.jts.geom.Point;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Time-dependent multi-stop optimization (TDVRP, single vehicle). Builds a free-flow
 * travel-time matrix (GraphHopper), then runs schedule-aware nearest-neighbor + 2-opt:
 * each candidate order is scored by <em>simulating</em> the route from the departure time,
 * charging every leg the congestion it will face at the projected clock when the vehicle
 * actually drives it ({@link TrafficModel}).
 */
@Service
@ConditionalOnProperty(name = "dispatch.routing.enabled", havingValue = "true")
public class OptimizeService {

    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");

    private final RoutingService routing;
    private final TrafficModel traffic;
    private final DepotRepository depots;
    private final io.micrometer.core.instrument.MeterRegistry metrics;

    public OptimizeService(RoutingService routing, TrafficModel traffic, DepotRepository depots,
                           io.micrometer.core.instrument.MeterRegistry metrics) {
        this.routing = routing;
        this.traffic = traffic;
        this.depots = depots;
        this.metrics = metrics;
    }

    public record PointInput(double lat, double lng, String name) {
    }

    public record Stop(int seq, String name, double lat, double lng, String eta, String window, boolean late) {
    }

    public record Result(double totalDistanceM, long totalTimeMs, int stopCount, double improvementPct,
                         String departAt, String returnAt, String trafficNote, double[][] tour, List<Stop> stops) {
    }

    public Result optimize(List<PointInput> points, LocalDateTime departAt) {
        long mt0 = System.nanoTime();
        Depot depot = depots.findAll().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("no depot seeded"));
        Point dp = depot.getLocation();

        int n = points.size();
        int m = n + 1; // node 0 = depot
        double[] lat = new double[m];
        double[] lng = new double[m];
        lat[0] = dp.getY();
        lng[0] = dp.getX();
        for (int i = 0; i < n; i++) {
            lat[i + 1] = points.get(i).lat();
            lng[i + 1] = points.get(i).lng();
        }

        // warm live traffic cache for this area (no-op when live disabled)
        double[][] nodes = new double[m][2];
        for (int i = 0; i < m; i++) {
            nodes[i][0] = lat[i];
            nodes[i][1] = lng[i];
        }
        traffic.prefetch(nodes);

        // free-flow time (ms) + distance (m) matrices — parallel, symmetric
        double[][] ff = new double[m][m];
        double[][] dist = new double[m][m];
        List<int[]> pairs = new ArrayList<>();
        for (int i = 0; i < m; i++) {
            for (int j = i + 1; j < m; j++) {
                pairs.add(new int[]{i, j});
            }
        }
        // sequential per request (1 thread) — Tomcat parallelizes across requests; avoids
        // common ForkJoinPool starvation that made concurrent requests time out under load (k6)
        for (int[] p : pairs) {
            double[] c = routing.cost(lat[p[0]], lng[p[0]], lat[p[1]], lng[p[1]]);
            dist[p[0]][p[1]] = c[0];
            dist[p[1]][p[0]] = c[0];
            ff[p[0]][p[1]] = c[1];
            ff[p[1]][p[0]] = c[1];
        }

        int[] order = solveTimeDependent(ff, lat, lng, departAt);

        // improvement vs the naive (as-selected) order, both scored time-dependently
        int[] naive = new int[m + 1];
        for (int i = 0; i < m; i++) {
            naive[i] = i;
        }
        naive[m] = 0;
        double naiveDur = simulate(naive, ff, lat, lng, departAt);
        double optDur = simulate(order, ff, lat, lng, departAt);
        double improvementPct = naiveDur > 0 ? (naiveDur - optDur) * 100.0 / naiveDur : 0;

        // stitch road polyline, accumulate real distance, compute per-stop ETA
        List<double[]> tour = new ArrayList<>();
        List<Stop> stops = new ArrayList<>();
        double totalDist = 0;
        LocalDateTime clock = departAt;
        int seq = 1;
        for (int i = 0; i < order.length - 1; i++) {
            int a = order[i];
            int b = order[i + 1];
            RoutingService.RouteResult leg = routing.route(lat[a], lng[a], lat[b], lng[b]);
            double[][] cc = leg.coordinates();
            int from = (i == 0) ? 0 : 1; // skip vertex shared with previous leg
            for (int k = from; k < cc.length; k++) {
                tour.add(cc[k]);
            }
            totalDist += leg.distanceMeters();
            double f = traffic.factor((lat[a] + lat[b]) / 2, (lng[a] + lng[b]) / 2, clock);
            clock = clock.plus(Duration.ofMillis((long) (ff[a][b] * f)));
            if (b != 0) {
                stops.add(new Stop(seq++, points.get(b - 1).name(), lat[b], lng[b], clock.format(HM), null, false));
            }
        }
        long totalMs = Duration.between(departAt, clock).toMillis();

        metrics.timer("dispatch.optimize.seconds", "mode", "tdvrp")
                .record(System.nanoTime() - mt0, java.util.concurrent.TimeUnit.NANOSECONDS);
        metrics.summary("dispatch.stops", "mode", "tdvrp").record(n);
        return new Result(totalDist, totalMs, n, Math.round(improvementPct * 10) / 10.0,
                departAt.format(HM), clock.format(HM), traffic.describe(), tour.toArray(new double[0][]), stops);
    }

    /** Total route duration (ms) when departing at {@code departAt}, traffic charged per leg-clock. */
    private double simulate(int[] order, double[][] ff, double[] lat, double[] lng, LocalDateTime departAt) {
        LocalDateTime clock = departAt;
        double total = 0;
        for (int i = 0; i < order.length - 1; i++) {
            int a = order[i];
            int b = order[i + 1];
            double f = traffic.factor((lat[a] + lat[b]) / 2, (lng[a] + lng[b]) / 2, clock);
            double legMs = ff[a][b] * f;
            total += legMs;
            clock = clock.plus(Duration.ofMillis((long) legMs));
        }
        return total;
    }

    private int[] solveTimeDependent(double[][] ff, double[] lat, double[] lng, LocalDateTime departAt) {
        int n = ff.length;
        int[] tour = new int[n + 1];
        boolean[] visited = new boolean[n];

        // nearest-neighbor (free-flow) construction
        tour[0] = 0;
        visited[0] = true;
        int cur = 0;
        for (int k = 1; k < n; k++) {
            int best = -1;
            double bd = Double.MAX_VALUE;
            for (int j = 0; j < n; j++) {
                if (!visited[j] && ff[cur][j] < bd) {
                    bd = ff[cur][j];
                    best = j;
                }
            }
            tour[k] = best;
            visited[best] = true;
            cur = best;
        }
        tour[n] = 0;

        // 2-opt minimizing time-dependent duration (re-simulate per candidate move)
        double best = simulate(tour, ff, lat, lng, departAt);
        boolean improved = true;
        while (improved) {
            improved = false;
            for (int i = 1; i < n - 1; i++) {
                for (int k = i + 1; k < n; k++) {
                    reverse(tour, i, k);
                    double d = simulate(tour, ff, lat, lng, departAt);
                    if (d < best - 1e-3) {
                        best = d;
                        improved = true;
                    } else {
                        reverse(tour, i, k); // revert
                    }
                }
            }
        }
        return tour;
    }

    private static void reverse(int[] a, int i, int k) {
        while (i < k) {
            int t = a[i];
            a[i] = a[k];
            a[k] = t;
            i++;
            k--;
        }
    }
}
