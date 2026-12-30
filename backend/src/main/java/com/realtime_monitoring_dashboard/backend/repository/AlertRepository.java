package com.realtime_monitoring_dashboard.backend.repository;

import java.util.Collection;
import java.util.List;

import com.realtime_monitoring_dashboard.backend.model.Alert;
import com.realtime_monitoring_dashboard.backend.model.AlertSeverity;
import com.realtime_monitoring_dashboard.backend.model.AlertType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;


@Repository
public interface AlertRepository extends JpaRepository<Alert, Long> {

    List<Alert> findByDeviceIdAndResolvedFalse(Long deviceId);

    List<Alert> findByDeviceIdAndResolvedFalseAndTypeIn(Long deviceId, Collection<AlertType> types);

    boolean existsByDeviceIdAndTypeAndSeverityAndResolvedFalse(Long deviceId, AlertType type, AlertSeverity severity);

    @EntityGraph(attributePaths = "device")
    @Query ("SELECT a FROM Alert a WHERE " +
    "(:resolved IS NULL OR a.resolved = :resolved) AND " +
    "(:severity IS NULL OR a.severity = :severity) AND " +
    "(:deviceId IS NULL OR a.device.id = :deviceId)")
    Page<Alert> findAlertsFiltered(
    @Param ("resolved") Boolean resolved,
    @Param ("severity") AlertSeverity severity,
    @Param ("deviceId") Long deviceId,
    Pageable pageable
    );

    @Modifying
    @Query("DELETE FROM Alert a WHERE a.device.id = :deviceId")
    int deleteByDeviceId(@Param("deviceId") Long deviceId);
}
