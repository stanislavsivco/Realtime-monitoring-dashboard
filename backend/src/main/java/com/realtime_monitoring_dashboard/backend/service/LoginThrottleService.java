package com.realtime_monitoring_dashboard.backend.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.realtime_monitoring_dashboard.backend.exception.AccountLockedException;
import com.realtime_monitoring_dashboard.backend.repository.LoginAttemptRepository;
import com.realtime_monitoring_dashboard.backend.repository.LoginAttemptView;
import com.realtime_monitoring_dashboard.backend.security.UsernameNormalizer;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class LoginThrottleService {

    static final int FREE_FAILURES = 4;
    static final List<Duration> LOCKS = List.of(
            Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(15), Duration.ofHours(1));
    static final Duration FORGET_AFTER = Duration.ofHours(24);

    private final LoginAttemptRepository loginAttemptRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = AccountLockedException.class)
    public void startAttempt(String username) {
        String key = key(username);
        LocalDateTime now = LocalDateTime.now();
        LoginAttemptView attempt = loginAttemptRepository.countAttempt(key, now);

        if (attempt.getLockedUntil() != null && attempt.getLockedUntil().isAfter(now)) {
            throw new AccountLockedException(secondsUntil(now, attempt.getLockedUntil()));
        }
        if (attempt.getFailedCount() > FREE_FAILURES) {
            loginAttemptRepository.lockUntil(key, now.plus(lockFor(attempt.getFailedCount())));
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void attemptSucceeded(String username) {
        loginAttemptRepository.clear(key(username));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void unlock(String username) {
        loginAttemptRepository.clear(key(username));
    }

    @Scheduled(cron = "0 15 * * * *")
    public void forgetOldFailures() {
        LocalDateTime now = LocalDateTime.now();
        loginAttemptRepository.deleteForgotten(now.minus(FORGET_AFTER), now);
    }

    static Duration lockFor(int failedCount) {
        int step = failedCount - FREE_FAILURES - 1;
        return LOCKS.get(Math.min(Math.max(step, 0), LOCKS.size() - 1));
    }

    public static String key(String username) {
        String normalized = UsernameNormalizer.normalize(username);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((normalized == null ? "" : normalized).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private static long secondsUntil(LocalDateTime now, LocalDateTime until) {
        return Math.max(1, (Duration.between(now, until).toMillis() + 999) / 1000);
    }
}
