package com.realtime_monitoring_dashboard.backend.repository;

import java.time.LocalDateTime;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.realtime_monitoring_dashboard.backend.model.LoginAttempt;

public interface LoginAttemptRepository extends JpaRepository<LoginAttempt, String> {

    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = "INSERT INTO login_attempts (username_key, failed_count, last_failure_at) VALUES (:key, 1, :now) "
            + "ON CONFLICT (username_key) DO UPDATE SET "
            + "failed_count = CASE WHEN login_attempts.locked_until > :now THEN login_attempts.failed_count "
            + "ELSE login_attempts.failed_count + 1 END, "
            + "last_failure_at = CASE WHEN login_attempts.locked_until > :now THEN login_attempts.last_failure_at "
            + "ELSE :now END "
            + "RETURNING failed_count AS \"failedCount\", locked_until AS \"lockedUntil\"", nativeQuery = true)
    LoginAttemptView countAttempt(@Param("key") String key, @Param("now") LocalDateTime now);

    @Modifying
    @Transactional(propagation = Propagation.MANDATORY)
    @Query("update LoginAttempt a set a.lockedUntil = :until where a.usernameKey = :key")
    int lockUntil(@Param("key") String key, @Param("until") LocalDateTime until);

    @Modifying
    @Transactional
    @Query("delete from LoginAttempt a where a.usernameKey = :key")
    int clear(@Param("key") String key);

    @Modifying
    @Transactional
    @Query("delete from LoginAttempt a where a.lastFailureAt < :cutoff and (a.lockedUntil is null or a.lockedUntil < :now)")
    int deleteForgotten(@Param("cutoff") LocalDateTime cutoff, @Param("now") LocalDateTime now);
}
