package com.realtime_monitoring_dashboard.backend.security;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private static final Set<String> CSRF_SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    private static final Set<String> AGENT_PATHS = Set.of(
            "/api/devices/register", "/api/devices/ingest", "/api/devices/details");
    private static final Set<String> CSRF_ANONYMOUS_PATHS = Set.of("/api/auth/login", "/api/auth/register");

    private final JwtService jwtService;
    private final UserDetailsService userDetailsService;
    private final SecurityErrorWriter securityErrorWriter;
    private final AuthCookieService authCookieService;
    private final DeviceTokenService deviceTokenService;

    @Value("${frontend.origin}")
    private String frontendOrigin;

    @Value("${agent.api-key}")
    private String agentApiKey;

    @Value("${agent.legacy-key-enabled}")
    private boolean legacyAgentKeyEnabled;

    @Value("${rate-limit.login-per-minute}")
    private int loginPerMinute;

    @Value("${rate-limit.register-per-hour}")
    private int registerPerHour;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository())
                        .requireCsrfProtectionMatcher(this::requiresCsrfProtection)
                        .sessionAuthenticationStrategy((authentication, request, response) -> { }))
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(new RestAuthenticationEntryPoint(securityErrorWriter))
                        .accessDeniedHandler(new RestAccessDeniedHandler(securityErrorWriter)))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/api/auth/login", "/api/auth/register").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers("/ws/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/devices/register", "/api/devices/ingest").permitAll()
                        .requestMatchers(HttpMethod.PUT, "/api/devices/details").permitAll()
                        .anyRequest().authenticated()
                )
                .addFilterBefore(new AuthRateLimitFilter(
                                new RateLimiter(loginPerMinute, Duration.ofMinutes(1)),
                                new RateLimiter(registerPerHour, Duration.ofHours(1)),
                                securityErrorWriter),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new AgentApiKeyFilter(agentApiKey, securityErrorWriter),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new DeviceTokenFilter(deviceTokenService, agentApiKey, legacyAgentKeyEnabled,
                                securityErrorWriter),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new JwtAuthenticationFilter(jwtService, userDetailsService, authCookieService),
                        UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(parseOrigins(frontendOrigin));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    private CsrfTokenRepository csrfTokenRepository() {
        CookieCsrfTokenRepository repository = new CookieCsrfTokenRepository();
        repository.setCookiePath("/");
        repository.setCookieCustomizer(authCookieService::applyAttributes);
        return repository;
    }

    private boolean requiresCsrfProtection(HttpServletRequest request) {
        if (CSRF_SAFE_METHODS.contains(request.getMethod())) {
            return false;
        }

        String path = AgentApiKeyFilter.applicationPath(request);
        if (AGENT_PATHS.contains(path)) {
            return false;
        }

        return CSRF_ANONYMOUS_PATHS.contains(path) || authCookieService.read(request).isPresent();
    }

    public static List<String> parseOrigins(String raw) {
        if (raw == null) {
            throw new IllegalStateException("FRONTEND_ORIGIN must be set");
        }

        List<String> origins = Arrays.stream(raw.split(","))
                .map(String::trim)
                .map(origin -> origin.replaceAll("/+$", ""))
                .filter(origin -> !origin.isEmpty())
                .toList();

        if (origins.isEmpty()) {
            throw new IllegalStateException("FRONTEND_ORIGIN must contain at least one origin");
        }

        if (origins.contains("*")) {
            throw new IllegalStateException("FRONTEND_ORIGIN must not contain the wildcard '*'");
        }

        return origins;
    }
}