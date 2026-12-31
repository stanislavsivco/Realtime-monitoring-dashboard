package com.realtime_monitoring_dashboard.backend.config;

import java.util.List;

import com.realtime_monitoring_dashboard.backend.model.Role;
import com.realtime_monitoring_dashboard.backend.model.User;
import com.realtime_monitoring_dashboard.backend.repository.UserRepository;
import com.realtime_monitoring_dashboard.backend.security.PasswordPolicy;
import com.realtime_monitoring_dashboard.backend.security.UsernameNormalizer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class AdminSeeder implements CommandLineRunner {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;

    @Value("${admin.username:admin}")
    private String adminUsername;

    @Value("${admin.password:}")
    private String adminPassword;

    @Override
    public void run(String... args) {
        if (userRepository.existsByRole(Role.ADMIN)) {
            return;
        }

        if (adminPassword == null || adminPassword.isBlank()) {
            log.warn("No ADMIN exists and ADMIN_PASSWORD is not set. Skipping admin creation.");
            return;
        }

        String username = UsernameNormalizer.normalize(adminUsername);
        if (username == null || username.isBlank()) {
            log.warn("No ADMIN exists and ADMIN_USERNAME is blank. Skipping admin creation.");
            return;
        }

        List<String> problems = passwordPolicy.problems(username, adminPassword);
        if (!problems.isEmpty()) {
            throw new IllegalStateException("ADMIN_PASSWORD is too weak: " + String.join(", ", problems));
        }

        if (userRepository.existsByUsernameIgnoreCase(username)) {
            log.warn("No ADMIN exists, but username '{}' is already taken by another user. Skipping admin creation.", username);
            return;
        }

        User admin = User.builder()
                .username(username)
                .password(passwordEncoder.encode(adminPassword))
                .role(Role.ADMIN)
                .build();

        userRepository.save(admin);
        log.info("Initial admin '{}' created.", username);
    }
}
