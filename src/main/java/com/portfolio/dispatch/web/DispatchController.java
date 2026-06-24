package com.portfolio.dispatch.web;

import com.portfolio.dispatch.optimize.DispatchService;
import com.portfolio.dispatch.optimize.OptimizeService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

/** Multi-vehicle dispatch (CVRP) — assign delivery points across N vehicles. */
@RestController
@RequestMapping("/api/dispatch")
@ConditionalOnProperty(name = "dispatch.routing.enabled", havingValue = "true")
public class DispatchController {

    private static final int MAX_POINTS = 30;
    private static final int MAX_VEHICLES = 8;

    private final DispatchService service;

    public DispatchController(DispatchService service) {
        this.service = service;
    }

    public record Request(List<OptimizeService.PointInput> points, String departAt, Integer vehicles, Integer capacity,
                          Boolean timeWindows) {
    }

    @PostMapping
    public DispatchService.Result dispatch(@RequestBody Request req) {
        List<OptimizeService.PointInput> pts = req.points();
        if (pts == null || pts.size() < 2) {
            throw new IllegalArgumentException("배송지를 2개 이상 선택하세요");
        }
        if (pts.size() > MAX_POINTS) {
            throw new IllegalArgumentException("한 번에 최대 " + MAX_POINTS + "개");
        }
        int vehicles = req.vehicles() == null ? 3 : Math.max(1, Math.min(MAX_VEHICLES, req.vehicles()));
        int capacity = req.capacity() == null
                ? (int) Math.ceil((double) pts.size() / vehicles) + 2
                : Math.max(1, req.capacity());
        LocalTime t;
        try {
            t = (req.departAt() == null || req.departAt().isBlank()) ? LocalTime.of(9, 0) : LocalTime.parse(req.departAt());
        } catch (Exception e) {
            throw new IllegalArgumentException("출발 시각 형식은 HH:mm");
        }
        return service.dispatch(pts, LocalDate.now().atTime(t), vehicles, capacity, Boolean.TRUE.equals(req.timeWindows()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> bad(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
    }
}
