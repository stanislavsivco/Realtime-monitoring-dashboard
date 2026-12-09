package com.realtime_monitoring_dashboard.backend.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.realtime_monitoring_dashboard.backend.dto.DeviceDetailsDTO;
import com.realtime_monitoring_dashboard.backend.dto.DeviceDetailsRequestDTO;
import com.realtime_monitoring_dashboard.backend.security.DeviceTokenFilter;
import com.realtime_monitoring_dashboard.backend.service.DeviceDetailsService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/devices")
@RequiredArgsConstructor
@Validated
public class DeviceDetailsController {

    private final DeviceDetailsService deviceDetailsService;

    @GetMapping("/{id}/details")
    public ResponseEntity<DeviceDetailsDTO> getDetails(@PathVariable @Positive Long id) {
        return ResponseEntity.ok(deviceDetailsService.getDetails(id));
    }

    @PutMapping("/details")
    public ResponseEntity<Void> saveDetails(@RequestBody @Valid DeviceDetailsRequestDTO request,
            @RequestAttribute(name = DeviceTokenFilter.DEVICE_ID_ATTRIBUTE, required = false) Long tokenDeviceId) {
        request.setDeviceId(DeviceTokenFilter.resolveDeviceId(tokenDeviceId, request.getDeviceId()));
        deviceDetailsService.saveDetails(request);
        return ResponseEntity.noContent().build();
    }
}
