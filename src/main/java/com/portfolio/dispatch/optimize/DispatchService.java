package com.portfolio.dispatch.optimize;

import com.graphhopper.jsprit.core.algorithm.VehicleRoutingAlgorithm;
import com.graphhopper.jsprit.core.algorithm.box.Jsprit;
import com.graphhopper.jsprit.core.problem.Location;
import com.graphhopper.jsprit.core.problem.VehicleRoutingProblem;
import com.graphhopper.jsprit.core.problem.solution.VehicleRoutingProblemSolution;
import com.graphhopper.jsprit.core.problem.solution.route.VehicleRoute;
import com.graphhopper.jsprit.core.problem.solution.route.activity.TourActivity;
import com.graphhopper.jsprit.core.problem.vehicle.VehicleImpl;
import com.graphhopper.jsprit.core.problem.vehicle.VehicleTypeImpl;
import com.graphhopper.jsprit.core.util.Solutions;
import com.graphhopper.jsprit.core.util.VehicleRoutingTransportCostsMatrix;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Multi-vehicle dispatch (CVRP) via jsprit: assigns the selected delivery points across N
 * homogeneous vehicles (capacity-limited) from the depot, minimizing total travel time on a
 * traffic-adjusted matrix (congestion evaluated at the departure time). Each vehicle gets its
 * own optimized route. (Single-vehicle time-dependent routing stays in {@link OptimizeService}.)
 */
@Service
@ConditionalOnProperty(name = "dispatch.routing.enabled", havingValue = "true")
public class DispatchService {

    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");

    private final RoutingService routing;
    private final TrafficModel traffic;
    private final DepotRepository depots;
    private final io.micrometer.core.instrument.MeterRegistry metrics;

    public DispatchService(RoutingService routing, TrafficModel traffic, DepotRepository depots,
                           io.micrometer.core.instrument.MeterRegistry metrics) {
        this.routing = routing;
        this.traffic = traffic;
        this.depots = depots;
        this.metrics = metrics;
    }

    public record VehiclePlan(int vehicle, int load, double distanceM, long timeMs,
                              List<OptimizeService.Stop> stops, double[][] tour) {
    }

    /** A vehicle's current position mid-route, used as its start location when re-dispatching. */
    public record VehicleStart(int id, double lat, double lng) {
    }

    public record Result(int vehicleCount, int served, int unassigned, int lateCount,
                         double totalDistanceM, long totalTimeMs,
                         String departAt, String trafficNote, List<VehiclePlan> routes) {
    }

    public Result dispatch(List<OptimizeService.PointInput> points, LocalDateTime departAt,
                           int vehicleCount, int capacity, boolean timeWindows) {
        long mt0 = System.nanoTime();
        Depot depot = depots.findAll().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("no depot seeded"));
        Point dp = depot.getLocation();

        int n = points.size();
        int m = n + 1; // 0 = depot
        double[] lat = new double[m];
        double[] lng = new double[m];
        lat[0] = dp.getY();
        lng[0] = dp.getX();
        for (int i = 0; i < n; i++) {
            lat[i + 1] = points.get(i).lat();
            lng[i + 1] = points.get(i).lng();
        }

        // CVRPTW delivery deadlines (sec from departure): alternate express (2h) / standard (5h)
        final long SHIFT = 6 * 3600;
        long[] winEnd = new long[m];
        for (int i = 1; i < m; i++) {
            winEnd[i] = (i % 2) == 1 ? 35 * 60 : 3 * 3600;
        }

        double[][] nodes = new double[m][2];
        for (int i = 0; i < m; i++) {
            nodes[i][0] = lat[i];
            nodes[i][1] = lng[i];
        }
        traffic.prefetch(nodes);

        // free-flow time (ms) + distance (m), parallel symmetric
        double[][] ff = new double[m][m];
        double[][] dist = new double[m][m];
        List<int[]> pairs = new ArrayList<>();
        for (int i = 0; i < m; i++) {
            for (int j = i + 1; j < m; j++) {
                pairs.add(new int[]{i, j});
            }
        }
        // sequential per request — Tomcat parallelizes across requests (see OptimizeService note)
        for (int[] p : pairs) {
            double[] c = routing.cost(lat[p[0]], lng[p[0]], lat[p[1]], lng[p[1]]);
            dist[p[0]][p[1]] = c[0];
            dist[p[1]][p[0]] = c[0];
            ff[p[0]][p[1]] = c[1];
            ff[p[1]][p[0]] = c[1];
        }

        // jsprit cost matrix — time (sec) adjusted by traffic at the departure time
        VehicleRoutingTransportCostsMatrix.Builder mb = VehicleRoutingTransportCostsMatrix.Builder.newInstance(true);
        for (int i = 0; i < m; i++) {
            for (int j = i + 1; j < m; j++) {
                double f = traffic.factor((lat[i] + lat[j]) / 2, (lng[i] + lng[j]) / 2, departAt);
                double tSec = ff[i][j] * f / 1000.0;
                mb.addTransportTime(String.valueOf(i), String.valueOf(j), tSec);
                mb.addTransportDistance(String.valueOf(i), String.valueOf(j), dist[i][j]);
            }
        }
        VehicleRoutingTransportCostsMatrix costs = mb.build();

        VehicleTypeImpl type = VehicleTypeImpl.Builder.newInstance("van")
                .addCapacityDimension(0, capacity)
                .setCostPerTransportTime(1.0)
                .setCostPerDistance(0.0001)
                .build();

        VehicleRoutingProblem.Builder vrpB = VehicleRoutingProblem.Builder.newInstance()
                .setRoutingCost(costs)
                .setFleetSize(VehicleRoutingProblem.FleetSize.FINITE);
        for (int v = 0; v < vehicleCount; v++) {
            VehicleImpl.Builder vb = VehicleImpl.Builder.newInstance("veh" + v)
                    .setStartLocation(Location.newInstance("0"))
                    .setReturnToDepot(true)
                    .setType(type);
            if (timeWindows) {
                vb.setEarliestStart(0).setLatestArrival(SHIFT);
            }
            vrpB.addVehicle(vb.build());
        }
        for (int i = 1; i < m; i++) {
            var sb = com.graphhopper.jsprit.core.problem.job.Service.Builder.newInstance("s" + i)
                    .addSizeDimension(0, 1)
                    .setLocation(Location.newInstance(String.valueOf(i)));
            if (timeWindows) {
                sb.addTimeWindow(0, winEnd[i]);
            }
            vrpB.addJob(sb.build());
        }

        VehicleRoutingProblem vrp = vrpB.build();
        VehicleRoutingAlgorithm algo = Jsprit.createAlgorithm(vrp);
        VehicleRoutingProblemSolution best = Solutions.bestOf(algo.searchSolutions());

        List<VehiclePlan> plans = new ArrayList<>();
        double totalDist = 0;
        long totalTime = 0;
        int served = 0;
        int lateCount = 0;
        int vehNo = 1;
        for (VehicleRoute route : best.getRoutes()) {
            List<Integer> order = new ArrayList<>();
            order.add(0);
            for (TourActivity a : route.getActivities()) {
                order.add(Integer.parseInt(a.getLocation().getId()));
            }
            order.add(0);
            if (order.size() <= 2) {
                continue; // unused vehicle
            }

            List<double[]> tour = new ArrayList<>();
            List<OptimizeService.Stop> stops = new ArrayList<>();
            double vDist = 0;
            LocalDateTime clock = departAt;
            int seq = 1;
            for (int k = 0; k < order.size() - 1; k++) {
                int a = order.get(k);
                int b = order.get(k + 1);
                RoutingService.RouteResult leg = routing.route(lat[a], lng[a], lat[b], lng[b]);
                double[][] cc = leg.coordinates();
                int from = (k == 0) ? 0 : 1;
                for (int q = from; q < cc.length; q++) {
                    tour.add(cc[q]);
                }
                vDist += leg.distanceMeters();
                double f = traffic.factor((lat[a] + lat[b]) / 2, (lng[a] + lng[b]) / 2, clock);
                clock = clock.plus(Duration.ofMillis((long) (ff[a][b] * f)));
                if (b != 0) {
                    String window = timeWindows ? "~" + departAt.plusSeconds(winEnd[b]).format(HM) + " 마감" : null;
                    boolean late = timeWindows && clock.isAfter(departAt.plusSeconds(winEnd[b]));
                    if (late) {
                        lateCount++;
                    }
                    stops.add(new OptimizeService.Stop(seq++, points.get(b - 1).name(), lat[b], lng[b],
                            clock.format(HM), window, late));
                }
            }
            long vTime = Duration.between(departAt, clock).toMillis();
            plans.add(new VehiclePlan(vehNo++, stops.size(), vDist, vTime, stops, tour.toArray(new double[0][])));
            totalDist += vDist;
            totalTime = Math.max(totalTime, vTime); // makespan (parallel vehicles)
            served += stops.size();
        }

        int unassigned = best.getUnassignedJobs().size();
        metrics.timer("dispatch.optimize.seconds", "mode", "cvrp")
                .record(System.nanoTime() - mt0, java.util.concurrent.TimeUnit.NANOSECONDS);
        metrics.summary("dispatch.vehicles").record(plans.size());
        metrics.summary("dispatch.stops", "mode", "cvrp").record(served);
        return new Result(plans.size(), served, unassigned, lateCount, totalDist, totalTime,
                departAt.format(HM), traffic.describe(), plans);
    }

    /**
     * Mid-route re-dispatch (dynamic VRP): re-optimizes the not-yet-visited deliveries plus any
     * new orders across the fleet, each vehicle starting from its <em>current position</em>
     * (multi-start depot in jsprit terms) and still returning to the depot. Traffic is evaluated
     * at {@code now} — the simulation clock — so a rush-hour replan weighs legs differently than
     * the original morning plan did. Vehicle ids are preserved so routes stay color-stable in the UI.
     */
    public Result redispatch(List<VehicleStart> starts, List<OptimizeService.PointInput> points,
                             LocalDateTime now, int capacity) {
        long mt0 = System.nanoTime();
        Depot depot = depots.findAll().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("no depot seeded"));
        Point dp = depot.getLocation();

        int v = starts.size();
        int n = points.size();
        int m = 1 + v + n; // 0 = depot, 1..v = vehicle current positions, v+1.. = deliveries
        double[] lat = new double[m];
        double[] lng = new double[m];
        lat[0] = dp.getY();
        lng[0] = dp.getX();
        for (int i = 0; i < v; i++) {
            lat[1 + i] = starts.get(i).lat();
            lng[1 + i] = starts.get(i).lng();
        }
        for (int j = 0; j < n; j++) {
            lat[1 + v + j] = points.get(j).lat();
            lng[1 + v + j] = points.get(j).lng();
        }

        double[][] nodes = new double[m][2];
        for (int i = 0; i < m; i++) {
            nodes[i][0] = lat[i];
            nodes[i][1] = lng[i];
        }
        traffic.prefetch(nodes);

        double[][] ff = new double[m][m];
        double[][] dist = new double[m][m];
        for (int i = 0; i < m; i++) {
            for (int j = i + 1; j < m; j++) {
                double[] c = routing.cost(lat[i], lng[i], lat[j], lng[j]);
                dist[i][j] = c[0];
                dist[j][i] = c[0];
                ff[i][j] = c[1];
                ff[j][i] = c[1];
            }
        }

        VehicleRoutingTransportCostsMatrix.Builder mb = VehicleRoutingTransportCostsMatrix.Builder.newInstance(true);
        for (int i = 0; i < m; i++) {
            for (int j = i + 1; j < m; j++) {
                double f = traffic.factor((lat[i] + lat[j]) / 2, (lng[i] + lng[j]) / 2, now);
                mb.addTransportTime(String.valueOf(i), String.valueOf(j), ff[i][j] * f / 1000.0);
                mb.addTransportDistance(String.valueOf(i), String.valueOf(j), dist[i][j]);
            }
        }

        VehicleTypeImpl type = VehicleTypeImpl.Builder.newInstance("van")
                .addCapacityDimension(0, capacity)
                .setCostPerTransportTime(1.0)
                .setCostPerDistance(0.0001)
                .build();

        VehicleRoutingProblem.Builder vrpB = VehicleRoutingProblem.Builder.newInstance()
                .setRoutingCost(mb.build())
                .setFleetSize(VehicleRoutingProblem.FleetSize.FINITE);
        for (int i = 0; i < v; i++) {
            vrpB.addVehicle(VehicleImpl.Builder.newInstance("veh" + starts.get(i).id())
                    .setStartLocation(Location.newInstance(String.valueOf(1 + i)))
                    .setEndLocation(Location.newInstance("0"))
                    .setReturnToDepot(true)
                    .setType(type)
                    .build());
        }
        for (int j = 0; j < n; j++) {
            vrpB.addJob(com.graphhopper.jsprit.core.problem.job.Service.Builder.newInstance("s" + (1 + v + j))
                    .addSizeDimension(0, 1)
                    .setLocation(Location.newInstance(String.valueOf(1 + v + j)))
                    .build());
        }

        VehicleRoutingProblem vrp = vrpB.build();
        VehicleRoutingProblemSolution best = Solutions.bestOf(Jsprit.createAlgorithm(vrp).searchSolutions());

        Map<String, VehicleRoute> byVehicle = new HashMap<>();
        for (VehicleRoute r : best.getRoutes()) {
            byVehicle.put(r.getVehicle().getId(), r);
        }

        List<VehiclePlan> plans = new ArrayList<>();
        double totalDist = 0;
        long makespan = 0;
        int served = 0;
        int active = 0;
        for (int i = 0; i < v; i++) {
            VehicleStart start = starts.get(i);
            List<Integer> order = new ArrayList<>();
            order.add(1 + i);
            VehicleRoute r = byVehicle.get("veh" + start.id());
            if (r != null) {
                for (TourActivity a : r.getActivities()) {
                    order.add(Integer.parseInt(a.getLocation().getId()));
                }
            }
            order.add(0);

            if (order.size() == 2 && dist[1 + i][0] < 30) {
                // idle at the depot with nothing assigned — parked
                double[][] parked = {{lng[1 + i], lat[1 + i]}, {lng[1 + i], lat[1 + i]}};
                plans.add(new VehiclePlan(start.id(), 0, 0, 0, List.of(), parked));
                continue;
            }

            List<double[]> tour = new ArrayList<>();
            List<OptimizeService.Stop> stops = new ArrayList<>();
            double vDist = 0;
            LocalDateTime clock = now;
            int seq = 1;
            for (int k = 0; k < order.size() - 1; k++) {
                int a = order.get(k);
                int b = order.get(k + 1);
                RoutingService.RouteResult leg = routing.route(lat[a], lng[a], lat[b], lng[b]);
                double[][] cc = leg.coordinates();
                int from = (k == 0) ? 0 : 1;
                for (int q = from; q < cc.length; q++) {
                    tour.add(cc[q]);
                }
                vDist += leg.distanceMeters();
                double f = traffic.factor((lat[a] + lat[b]) / 2, (lng[a] + lng[b]) / 2, clock);
                clock = clock.plus(Duration.ofMillis((long) (ff[a][b] * f)));
                if (b != 0) {
                    stops.add(new OptimizeService.Stop(seq++, points.get(b - 1 - v).name(), lat[b], lng[b],
                            clock.format(HM), null, false));
                }
            }
            long vTime = Duration.between(now, clock).toMillis();
            plans.add(new VehiclePlan(start.id(), stops.size(), vDist, vTime, stops, tour.toArray(new double[0][])));
            totalDist += vDist;
            makespan = Math.max(makespan, vTime);
            served += stops.size();
            if (!stops.isEmpty()) {
                active++;
            }
        }

        metrics.timer("dispatch.optimize.seconds", "mode", "redispatch")
                .record(System.nanoTime() - mt0, java.util.concurrent.TimeUnit.NANOSECONDS);
        metrics.counter("dispatch.replans").increment();
        return new Result(active, served, best.getUnassignedJobs().size(), 0, totalDist, makespan,
                now.format(HM), traffic.describe(), plans);
    }
}
