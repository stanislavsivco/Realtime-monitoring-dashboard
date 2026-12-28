package com.realtime_monitoring_dashboard.backend.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.realtime_monitoring_dashboard.backend.model.Device;

import jakarta.persistence.LockModeType;

public interface DeviceRepository extends JpaRepository<Device, Long> {
    Optional<Device> findByName(String name);

    @Transactional(propagation = Propagation.MANDATORY)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from Device d where d.id = :id")
    Optional<Device> findByIdForUpdate(@Param("id") Long id);

    Optional<Device> findByMachineIdHash(String machineIdHash);

    boolean existsByName(String name);

    boolean existsByNameAndIdNot(String name, Long id);

    List<Device> findBySimulatedTrue();

    @Query("select d.id from Device d where d.deviceTokenHash = :hash")
    Optional<Long> findIdByDeviceTokenHash(@Param("hash") String hash);

    @Transactional
    @Modifying
    @Query("update Device d set d.deviceTokenHash = :hash, d.tokenIssuedAt = :issuedAt "
            + "where d.id = :id and d.deviceTokenHash is null")
    int claimDeviceToken(@Param("id") Long id, @Param("hash") String hash, @Param("issuedAt") LocalDateTime issuedAt);

    @Transactional
    @Modifying
    @Query("update Device d set d.deviceTokenHash = null, d.tokenIssuedAt = null where d.id = :id")
    int clearDeviceToken(@Param("id") Long id);
}
