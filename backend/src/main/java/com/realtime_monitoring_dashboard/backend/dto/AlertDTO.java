package com.realtime_monitoring_dashboard.backend.dto;

import com.realtime_monitoring_dashboard.backend.model.AlertSeverity;
import com.realtime_monitoring_dashboard.backend.model.AlertType;
import java.time.Instant;
import lombok.*;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AlertDTO {
    private Long id;
    private Long deviceId;
    private String deviceName;
    private AlertType type;
    private AlertSeverity severity;
    private String message;
    private Instant timestamp;
    private boolean acknowledged;
    private boolean resolved;
}