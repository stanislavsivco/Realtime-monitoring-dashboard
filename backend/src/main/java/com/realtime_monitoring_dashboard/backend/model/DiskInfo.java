package com.realtime_monitoring_dashboard.backend.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Embeddable
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DiskInfo {

    @Column(nullable = false)
    private String mountpoint;

    @Column(nullable = false)
    private Long totalBytes;
}
