package com.portfolio.dispatch.web;

import com.portfolio.dispatch.optimize.DispatchService;
import com.portfolio.dispatch.optimize.OptimizeService;
import com.portfolio.dispatch.sim.SimulationService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

/** Live fleet simulation: start a run, stream vehicle positions over SSE. */
@RestController
@RequestMapping("/api/sim")
@ConditionalOnProperty(name = "dispatch.routing.enabled", havingValue = "true")
public class SimulationController {

    private final SimulationService sim;

    public SimulationController(SimulationService sim) {
        this.sim = sim;
    }

    public record Request(List<OptimizeService.PointInput> points, String departAt, Integer vehicles) {
    }

    @PostMapping("/start")
    public DispatchService.Result start(@RequestBody Request req) {
        List<OptimizeService.PointInput> pts = req.points();
        if (pts == null || pts.size() < 2) {
            throw new IllegalArgumentException("배송지를 2개 이상 선택하세요");
        }
        if (pts.size() > 30) {
            throw new IllegalArgumentException("한 번에 최대 30개");
        }
        int vehicles = req.vehicles() == null ? 3 : Math.max(1, Math.min(8, req.vehicles()));
        LocalTime t;
        try {
            t = (req.departAt() == null || req.departAt().isBlank()) ? LocalTime.of(9, 0) : LocalTime.parse(req.departAt());
        } catch (Exception e) {
            throw new IllegalArgumentException("출발 시각 형식은 HH:mm");
        }
        return sim.start(pts, LocalDate.now().atTime(t), vehicles);
    }

    public record OrderRequest(Double lat, Double lng, String name) {
    }

    /** P3b: inject a new order into the running simulation → mid-route re-dispatch. */
    @PostMapping("/order")
    public Map<String, Object> order(@RequestBody OrderRequest req) {
        if (req.lat() == null || req.lng() == null) {
            throw new IllegalArgumentException("주문 좌표(lat/lng)가 필요합니다");
        }
        String name = (req.name() == null || req.name().isBlank()) ? "신규 주문" : req.name();
        return sim.addOrder(new OptimizeService.PointInput(req.lat(), req.lng(), name));
    }

    @PostMapping("/stop")
    public void stop() {
        sim.stop();
    }

    @GetMapping("/stream")
    public SseEmitter stream() {
        return sim.stream();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> bad(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
    }
}
