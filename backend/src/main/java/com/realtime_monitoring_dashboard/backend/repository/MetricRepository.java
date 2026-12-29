package com.realtime_monitoring_dashboard.backend.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.realtime_monitoring_dashboard.backend.dto.MetricSummaryDTO;
import com.realtime_monitoring_dashboard.backend.model.Metric;

@Repository
public interface MetricRepository extends JpaRepository<Metric, Long> {

    Optional<Metric> findTopByDeviceIdOrderByTimestampDesc(Long deviceId);

    Page<Metric> findByDeviceId(Long deviceId, Pageable pageable);

    Page<Metric> findByDeviceIdAndTimestampGreaterThanEqual(Long deviceId, LocalDateTime startDate, Pageable pageable);

    Page<Metric> findByDeviceIdAndTimestampLessThanEqual(Long deviceId, LocalDateTime endDate, Pageable pageable);

    Page<Metric> findByDeviceIdAndTimestampBetween(
        Long deviceId,
        LocalDateTime startDate,
        LocalDateTime endDate,
        Pageable pageable
    );

    @Query("SELECT new com.realtime_monitoring_dashboard.backend.dto.MetricSummaryDTO(" +
       "AVG(m.cpu), MAX(m.cpu), MIN(m.cpu), " +
       "AVG(m.ram), MAX(m.ram), MIN(m.ram), " +
       "AVG(m.disk), MAX(m.disk), MIN(m.disk), " +
       "AVG(m.latencyMs)) " +
       "FROM Metric m WHERE m.device.id = :deviceId AND m.timestamp BETWEEN :startDate AND :endDate")
    MetricSummaryDTO getMetricSummary(
        @Param("deviceId") Long deviceId,
        @Param("startDate") LocalDateTime startDate,
        @Param("endDate") LocalDateTime endDate
    );

    @Query(value = "SELECT date_bin(CAST(:bucket AS interval), m.\"timestamp\", TIMESTAMP '2000-01-01') AS \"bucketStart\", " +
       "count(*) AS \"samples\", " +
       "avg(m.cpu) AS \"avgCpu\", min(m.cpu) AS \"minCpu\", max(m.cpu) AS \"maxCpu\", " +
       "avg(m.ram) AS \"avgRam\", min(m.ram) AS \"minRam\", max(m.ram) AS \"maxRam\", " +
       "avg(m.disk) AS \"avgDisk\", min(m.disk) AS \"minDisk\", max(m.disk) AS \"maxDisk\", " +
       "avg(m.latency_ms) AS \"avgLatencyMs\", min(m.latency_ms) AS \"minLatencyMs\", max(m.latency_ms) AS \"maxLatencyMs\", " +
       "avg(m.network_in_mbps) AS \"avgNetworkInMbps\", min(m.network_in_mbps) AS \"minNetworkInMbps\", " +
       "max(m.network_in_mbps) AS \"maxNetworkInMbps\", " +
       "avg(m.network_out_mbps) AS \"avgNetworkOutMbps\", min(m.network_out_mbps) AS \"minNetworkOutMbps\", " +
       "max(m.network_out_mbps) AS \"maxNetworkOutMbps\" " +
       "FROM metrics m " +
       "WHERE m.device_id = :deviceId AND m.\"timestamp\" >= :from AND m.\"timestamp\" <= :to " +
       "GROUP BY 1 ORDER BY 1", nativeQuery = true)
    List<MetricBucketView> findAggregatedMetrics(
        @Param("deviceId") Long deviceId,
        @Param("bucket") String bucket,
        @Param("from") LocalDateTime from,
        @Param("to") LocalDateTime to
    );

    @Query(value = "SELECT " +
       "regr_count(t.disk, t.x) FILTER (WHERE t.ts >= :diskFrom) AS \"diskSamples\", " +
       "regr_slope(t.disk, t.x) FILTER (WHERE t.ts >= :diskFrom) AS \"diskSlope\", " +
       "regr_intercept(t.disk, t.x) FILTER (WHERE t.ts >= :diskFrom) AS \"diskIntercept\", " +
       "regr_r2(t.disk, t.x) FILTER (WHERE t.ts >= :diskFrom) AS \"diskR2\", " +
       "min(t.x) FILTER (WHERE t.ts >= :diskFrom) AS \"diskFirst\", " +
       "max(t.x) FILTER (WHERE t.ts >= :diskFrom) AS \"diskLast\", " +
       "regr_count(t.ram, t.x) FILTER (WHERE t.ts >= :ramFrom) AS \"ramSamples\", " +
       "regr_slope(t.ram, t.x) FILTER (WHERE t.ts >= :ramFrom) AS \"ramSlope\", " +
       "regr_intercept(t.ram, t.x) FILTER (WHERE t.ts >= :ramFrom) AS \"ramIntercept\", " +
       "regr_r2(t.ram, t.x) FILTER (WHERE t.ts >= :ramFrom) AS \"ramR2\", " +
       "min(t.x) FILTER (WHERE t.ts >= :ramFrom) AS \"ramFirst\", " +
       "max(t.x) FILTER (WHERE t.ts >= :ramFrom) AS \"ramLast\" " +
       "FROM (SELECT m.disk, m.ram, m.\"timestamp\" AS ts, " +
       "CAST(extract(epoch FROM (m.\"timestamp\" - CAST(:base AS timestamp))) AS double precision) AS x " +
       "FROM metrics m " +
       "WHERE m.device_id = :deviceId AND m.\"timestamp\" >= :base AND m.\"timestamp\" <= :now) t", nativeQuery = true)
    MetricTrendView findTrend(
        @Param("deviceId") Long deviceId,
        @Param("base") LocalDateTime base,
        @Param("diskFrom") LocalDateTime diskFrom,
        @Param("ramFrom") LocalDateTime ramFrom,
        @Param("now") LocalDateTime now
    );

    @Modifying
    @Query("DELETE FROM Metric m WHERE m.device.id = :deviceId")
    int deleteByDeviceId(@Param("deviceId") Long deviceId);

    @Query("SELECT m.id FROM Metric m WHERE m.timestamp < :cutoff ORDER BY m.id")
    List<Long> findIdsOlderThan(@Param("cutoff") LocalDateTime cutoff, Pageable pageable);

    @Transactional
    @Modifying
    @Query("DELETE FROM Metric m WHERE m.id IN :ids")
    int deleteByIdIn(@Param("ids") List<Long> ids);
}
