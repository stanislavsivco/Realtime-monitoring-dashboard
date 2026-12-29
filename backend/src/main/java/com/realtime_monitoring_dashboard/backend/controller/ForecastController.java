package com.realtime_monitoring_dashboard.backend.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.realtime_monitoring_dashboard.backend.dto.DeviceForecastDTO;
import com.realtime_monitoring_dashboard.backend.service.TrendService;

import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/devices")
@RequiredArgsConstructor
@Validated
public class ForecastController {

    private final TrendService trendService;

    @GetMapping("/{id}/forecast")
    public ResponseEntity<DeviceForecastDTO> getForecast(@PathVariable @Positive Long id) {
        return ResponseEntity.ok(trendService.getForecast(id));
    }
}
