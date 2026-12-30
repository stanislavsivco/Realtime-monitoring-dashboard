package com.realtime_monitoring_dashboard.backend.service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.realtime_monitoring_dashboard.backend.dto.AlertDTO;
import com.realtime_monitoring_dashboard.backend.exception.ResourceNotFoundException;
import com.realtime_monitoring_dashboard.backend.model.Alert;
import com.realtime_monitoring_dashboard.backend.model.AlertSeverity;
import com.realtime_monitoring_dashboard.backend.model.AlertType;
import com.realtime_monitoring_dashboard.backend.model.Device;
import com.realtime_monitoring_dashboard.backend.repository.AlertRepository;
import com.realtime_monitoring_dashboard.backend.repository.DeviceRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AlertService {

    static final int MAX_MESSAGE_LENGTH = 255;
    static final List<AlertType> STATUS_ALERT_TYPES = List.of(AlertType.LOAD, AlertType.OFFLINE);

    private final AlertRepository alertRepository;
    private final DeviceRepository deviceRepository;
    private final SimpMessagingTemplate messagingTemplate;

    public void createAlert(Device device, AlertType type, AlertSeverity severity, String message) {
        if (alertRepository.existsByDeviceIdAndTypeAndSeverityAndResolvedFalse(device.getId(), type, severity)) {
            return;
        }

        Alert alert = Alert.builder()
                .device(device)
                .type(type)
                .severity(severity)
                .message(truncate(message))
                .timestamp(LocalDateTime.now())
                .resolved(false)
                .build();
        AlertDTO dto = mapToDTO(alertRepository.save(alert));
        messagingTemplate.convertAndSend("/topic/alerts", dto);
    }

    @Transactional
    public AlertDTO acknowledgeAlert(Long alertId) {
        Alert alert = alertRepository.findById(alertId)
                .orElseThrow(() -> new ResourceNotFoundException("Alert with ID " + alertId + " does not exist"));
        alert.setAcknowledged(true);
        AlertDTO dto = mapToDTO(alertRepository.save(alert));
        messagingTemplate.convertAndSend("/topic/alerts", dto);
        return dto;
    }

    @Transactional
    public AlertDTO resolveAlert(Long alertId) {
        Alert alert = alertRepository.findById(alertId)
                .orElseThrow(() -> new ResourceNotFoundException("Alert with ID " + alertId + " does not exist"));
        alert.setResolved(true);
        AlertDTO dto = mapToDTO(alertRepository.save(alert));
        messagingTemplate.convertAndSend("/topic/alerts", dto);
        return dto;
    }

    @Transactional
    public void resolveActiveAlertsForDevice(Device device) {
        resolve(alertRepository.findByDeviceIdAndResolvedFalseAndTypeIn(device.getId(), STATUS_ALERT_TYPES));
    }

    @Transactional
    public void resolveActiveAlerts(Device device, AlertType type) {
        resolve(alertRepository.findByDeviceIdAndResolvedFalseAndTypeIn(device.getId(), List.of(type)));
    }

    private void resolve(List<Alert> activeAlerts) {
        for (Alert alert : activeAlerts) {
            alert.setResolved(true);
            AlertDTO dto = mapToDTO(alertRepository.save(alert));
            messagingTemplate.convertAndSend("/topic/alerts", dto);
        }
    }

    public Page<AlertDTO> getAlertsPaged(Boolean resolved, AlertSeverity severity, Long deviceId, Pageable pageable) {
        if (deviceId != null && !deviceRepository.existsById(deviceId)) {
            throw new ResourceNotFoundException("Device with ID " + deviceId + " does not exist");
        }
        return alertRepository.findAlertsFiltered(resolved, severity, deviceId, pageable)
                .map(this::mapToDTO);
    }

    private static String truncate(String message) {
        if (message.length() <= MAX_MESSAGE_LENGTH) {
            return message;
        }
        return message.substring(0, MAX_MESSAGE_LENGTH - 3) + "...";
    }

    private AlertDTO mapToDTO(Alert alert) {
        return AlertDTO.builder()
                .id(alert.getId())
                .deviceId(alert.getDevice().getId())
                .deviceName(alert.getDevice().getName())
                .type(alert.getType())
                .severity(alert.getSeverity())
                .message(alert.getMessage())
                .timestamp(alert.getTimestamp().atZone(ZoneId.systemDefault()).toInstant())
                .acknowledged(alert.isAcknowledged())
                .resolved(alert.isResolved())
                .build();
    }
}
