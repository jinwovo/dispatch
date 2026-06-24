package com.portfolio.dispatch.web;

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

/** POST delivery points (+ departure time) → time-dependent optimized multi-stop route. */
@RestController
@RequestMapping("/api/optimize")
@ConditionalOnProperty(name = "dispatch.routing.enabled", havingValue = "true")
public class OptimizeController {

    private static final int MAX_POINTS = 30;

    private final OptimizeService service;

    public OptimizeController(OptimizeService service) {
        this.service = service;
    }

    /** {@code departAt} is "HH:mm" (today); defaults to 09:00. */
    public record Request(List<OptimizeService.PointInput> points, String departAt) {
    }

    @PostMapping
    public OptimizeService.Result optimize(@RequestBody Request req) {
        List<OptimizeService.PointInput> pts = req.points();
        if (pts == null || pts.size() < 2) {
            throw new IllegalArgumentException("배송지를 2개 이상 선택하세요");
        }
        if (pts.size() > MAX_POINTS) {
            throw new IllegalArgumentException("한 번에 최대 " + MAX_POINTS + "개까지 (" + pts.size() + "개 선택됨)");
        }
        LocalTime t;
        try {
            t = (req.departAt() == null || req.departAt().isBlank()) ? LocalTime.of(9, 0) : LocalTime.parse(req.departAt());
        } catch (Exception e) {
            throw new IllegalArgumentException("출발 시각 형식은 HH:mm");
        }
        return service.optimize(pts, LocalDate.now().atTime(t));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
    }
}
