package com.portfolio.dispatch.traffic;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Live "now" traffic from 서울 TOPIS 실시간 도로소통(TrafficInfo) keyed by 표준노드링크 link_id.
 * Loads the Seoul link master (link_id ↔ centroid) into a grid index; before each optimization
 * {@link #prefetch} warms current speeds for nearby major links (bounded — fast-fails so the app
 * stays responsive when TOPIS is slow/throttled), and {@link #currentFactor} returns the nearest
 * covered link's congestion multiplier. Uncovered points fall back to the historical pattern.
 */
@Component
@ConditionalOnProperty(name = "dispatch.traffic.topis.enabled", havingValue = "true")
public class TopisLiveTrafficSource implements LiveTrafficSource {

    private static final Logger log = LoggerFactory.getLogger(TopisLiveTrafficSource.class);
    private static final double REF_SPEED = 42.0;
    private static final double MIN_F = 1.0;
    private static final double MAX_F = 2.6;
    private static final long TTL_MS = 5 * 60 * 1000;
    private static final double CELL = 0.01;          // ~1.1 km grid cells
    private static final int NEAREST_PER_NODE = 4;    // nearest monitored links per node
    private static final int MAX_PREFETCH = 24;       // cap API calls per request (budget + latency)
    private static final long PREFETCH_DEADLINE_S = 6;
    private static final Pattern SPD = Pattern.compile("<prcs_spd>([0-9.]+)</prcs_spd>");

    @Value("${dispatch.traffic.topis.key:}")
    private String key;
    @Value("${dispatch.traffic.topis.link-master:data/nodelink/seoul-links.json}")
    private String masterPath;

    private final ObjectMapper objectMapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ExecutorService pool = Executors.newFixedThreadPool(8);
    private final Map<Long, List<Link>> grid = new HashMap<>();
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();

    private record Link(String id, double lat, double lng, int rank) { }

    private record Entry(double spd, long ts, boolean hasData) { }

    public TopisLiveTrafficSource(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    @SuppressWarnings("unchecked")
    void load() {
        if (key == null || key.isBlank()) {
            log.warn("TOPIS key empty — live traffic disabled");
            return;
        }
        Path p = Path.of(masterPath);
        if (!Files.exists(p)) {
            log.warn("link master not found at {} — live traffic disabled", masterPath);
            return;
        }
        try {
            List<Map<String, Object>> links = objectMapper.readValue(Files.newInputStream(p), List.class);
            for (Map<String, Object> m : links) {
                double lat = ((Number) m.get("lat")).doubleValue();
                double lng = ((Number) m.get("lng")).doubleValue();
                int rank = m.get("rank") == null ? 999 : ((Number) m.get("rank")).intValue();
                grid.computeIfAbsent(cell(lat, lng), k -> new ArrayList<>())
                        .add(new Link((String) m.get("id"), lat, lng, rank));
            }
            log.info("TOPIS live: loaded {} Seoul links into {} grid cells", links.size(), grid.size());
        } catch (Exception e) {
            log.warn("failed to load link master {} — live traffic disabled", masterPath, e);
        }
    }

    @PreDestroy
    void shutdown() {
        pool.shutdownNow();
    }

    private static long cell(double lat, double lng) {
        long la = (long) Math.floor(lat / CELL);
        long lo = (long) Math.floor(lng / CELL);
        return (la << 20) ^ (lo & 0xFFFFF);
    }

    private List<Link> nearby(double lat, double lng) {
        List<Link> out = new ArrayList<>();
        long la = (long) Math.floor(lat / CELL);
        long lo = (long) Math.floor(lng / CELL);
        for (long dla = -2; dla <= 2; dla++) {
            for (long dlo = -2; dlo <= 2; dlo++) {
                List<Link> c = grid.get(((la + dla) << 20) ^ ((lo + dlo) & 0xFFFFF));
                if (c != null) {
                    out.addAll(c);
                }
            }
        }
        return out;
    }

    private static double dist2(double lat, double lng, Link l) {
        double dx = lat - l.lat();
        double dy = lng - l.lng();
        return dx * dx + dy * dy;
    }

    @Override
    public void prefetch(double[][] points) {
        if (grid.isEmpty()) {
            return;
        }
        Set<String> ids = new LinkedHashSet<>();
        for (double[] pt : points) {
            nearby(pt[0], pt[1]).stream()
                    .filter(l -> l.rank() <= 106) // monitored major roads (exclude 시군도 107)
                    .sorted(Comparator.comparingInt(Link::rank).thenComparingDouble(l -> dist2(pt[0], pt[1], l)))
                    .limit(NEAREST_PER_NODE)
                    .forEach(l -> ids.add(l.id()));
        }
        long now = System.currentTimeMillis();
        List<String> toQuery = ids.stream()
                .filter(id -> {
                    Entry e = cache.get(id);
                    return e == null || now - e.ts() > TTL_MS;
                })
                .limit(MAX_PREFETCH)
                .toList();
        if (toQuery.isEmpty()) {
            return;
        }
        List<Callable<Void>> tasks = toQuery.stream().map(id -> (Callable<Void>) () -> {
            OptionalDouble s = querySpeed(id);
            cache.put(id, new Entry(s.orElse(0), System.currentTimeMillis(), s.isPresent()));
            return null;
        }).toList();
        try {
            pool.invokeAll(tasks, PREFETCH_DEADLINE_S, TimeUnit.SECONDS); // unfinished are cancelled → historical fallback
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        long hits = cache.values().stream().filter(Entry::hasData).count();
        log.info("TOPIS prefetch: tried {} links, total fresh hits = {}", toQuery.size(), hits);
    }

    private OptionalDouble querySpeed(String linkId) {
        try {
            String url = "http://openapi.seoul.go.kr:8088/" + key + "/xml/TrafficInfo/1/5/" + linkId;
            HttpResponse<String> r = http.send(
                    HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMillis(2500)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            Matcher m = SPD.matcher(r.body());
            if (m.find()) {
                double spd = Double.parseDouble(m.group(1));
                if (spd > 0) {
                    return OptionalDouble.of(spd);
                }
            }
        } catch (Exception ignored) {
            // timeout / throttle / no data → historical fallback
        }
        return OptionalDouble.empty();
    }

    @Override
    public OptionalDouble currentFactor(double lat, double lng) {
        if (grid.isEmpty()) {
            return OptionalDouble.empty();
        }
        long now = System.currentTimeMillis();
        return nearby(lat, lng).stream()
                .sorted(Comparator.comparingDouble(l -> dist2(lat, lng, l)))
                .map(l -> cache.get(l.id()))
                .filter(e -> e != null && e.hasData() && now - e.ts() <= TTL_MS)
                .findFirst()
                .map(e -> OptionalDouble.of(Math.max(MIN_F, Math.min(MAX_F, REF_SPEED / e.spd()))))
                .orElse(OptionalDouble.empty());
    }

    @Override
    public boolean hasLiveData() {
        long now = System.currentTimeMillis();
        return cache.values().stream().anyMatch(e -> e.hasData() && now - e.ts() <= TTL_MS);
    }
}
