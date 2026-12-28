package com.realtime_monitoring_dashboard.backend.repository;

import java.time.LocalDateTime;

public interface MetricBucketView {

    LocalDateTime getBucketStart();

    Long getSamples();

    Double getAvgCpu();

    Double getMinCpu();

    Double getMaxCpu();

    Double getAvgRam();

    Double getMinRam();

    Double getMaxRam();

    Double getAvgDisk();

    Double getMinDisk();

    Double getMaxDisk();

    Double getAvgLatencyMs();

    Double getMinLatencyMs();

    Double getMaxLatencyMs();

    Double getAvgNetworkInMbps();

    Double getMinNetworkInMbps();

    Double getMaxNetworkInMbps();

    Double getAvgNetworkOutMbps();

    Double getMinNetworkOutMbps();

    Double getMaxNetworkOutMbps();
}
