package com.portfolio.dispatch.routing;

import com.graphhopper.GHRequest;
import com.graphhopper.GHResponse;
import com.graphhopper.GraphHopper;
import com.graphhopper.ResponsePath;
import com.graphhopper.config.Profile;
import com.graphhopper.util.GHUtility;
import com.graphhopper.util.PointList;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Real-road routing over the OSM South Korea extract via embedded GraphHopper (all-JVM).
 * First start imports the routing graph (minutes); after that it loads the cache in seconds.
 */
@Service
@ConditionalOnProperty(name = "dispatch.routing.enabled", havingValue = "true")
public class RoutingService {

    private static final Logger log = LoggerFactory.getLogger(RoutingService.class);
    private static final String PROFILE = "car";

    @Value("${dispatch.routing.osm-file:data/osm/south-korea.osm.pbf}")
    private String osmFile;
    @Value("${dispatch.routing.cache-dir:data/graph-cache}")
    private String cacheDir;

    private GraphHopper hopper;

    @PostConstruct
    void init() {
        long t0 = System.nanoTime();
        log.info("GraphHopper: import/load graph from {} (cache {}) — first run takes minutes", osmFile, cacheDir);
        GraphHopper gh = new GraphHopper();
        gh.setOSMFile(osmFile);
        gh.setGraphHopperLocation(cacheDir);
        gh.setEncodedValuesString("car_access, car_average_speed");
        gh.setProfiles(new Profile(PROFILE).setCustomModel(GHUtility.loadCustomModelFromJar("car.json")));
        gh.importOrLoad();
        this.hopper = gh;
        log.info("GraphHopper ready in {}s", (System.nanoTime() - t0) / 1_000_000_000);
    }

    /** Fastest-road route between two WGS84 points. */
    public RouteResult route(double fromLat, double fromLon, double toLat, double toLon) {
        GHResponse rsp = hopper.route(new GHRequest(fromLat, fromLon, toLat, toLon).setProfile(PROFILE));
        if (rsp.hasErrors()) {
            throw new IllegalStateException("routing failed: " + rsp.getErrors());
        }
        ResponsePath path = rsp.getBest();
        PointList pl = path.getPoints();
        double[][] coords = new double[pl.size()][];
        for (int i = 0; i < pl.size(); i++) {
            coords[i] = new double[]{pl.getLon(i), pl.getLat(i)};
        }
        return new RouteResult(path.getDistance(), path.getTime(), coords);
    }

    /** Distance (m) and time (ms) only — for the optimization cost matrix (no geometry). */
    public double[] cost(double fromLat, double fromLon, double toLat, double toLon) {
        GHResponse rsp = hopper.route(new GHRequest(fromLat, fromLon, toLat, toLon).setProfile(PROFILE));
        if (rsp.hasErrors()) {
            throw new IllegalStateException("routing failed: " + rsp.getErrors());
        }
        ResponsePath p = rsp.getBest();
        return new double[]{p.getDistance(), p.getTime()};
    }

    @PreDestroy
    void close() {
        if (hopper != null) {
            hopper.close();
        }
    }

    /** distanceMeters, travel time (ms), and the road polyline as [lon,lat] pairs. */
    public record RouteResult(double distanceMeters, long timeMs, double[][] coordinates) {
    }
}
