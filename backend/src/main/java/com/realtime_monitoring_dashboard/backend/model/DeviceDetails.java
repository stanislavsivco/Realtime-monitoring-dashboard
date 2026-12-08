package com.realtime_monitoring_dashboard.backend.model;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "device_details")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DeviceDetails {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "device_id", nullable = false, unique = true)
    private Device device;

    @Column(nullable = false, length = 100)
    private String osName;

    @Column(length = 100)
    private String osRelease;

    private String osVersion;

    @Column(length = 50)
    private String architecture;

    @Column(nullable = false)
    private Integer cpuLogicalCores;

    private Integer cpuPhysicalCores;

    @Column(nullable = false)
    private Long ramTotalBytes;

    @ElementCollection
    @CollectionTable(name = "device_detail_disks", joinColumns = @JoinColumn(name = "device_details_id"))
    @OrderColumn(name = "disk_order")
    @Builder.Default
    private List<DiskInfo> disks = new ArrayList<>();

    @Column(nullable = false)
    private LocalDateTime bootTime;

    @Column(length = 45)
    private String ipAddress;

    @Column(length = 32)
    private String agentVersion;

    @Column(length = 32)
    private String pythonVersion;

    @Column(nullable = false)
    private LocalDateTime updatedAt;
}
