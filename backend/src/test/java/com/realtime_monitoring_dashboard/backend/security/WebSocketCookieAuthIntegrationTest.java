package com.realtime_monitoring_dashboard.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.realtime_monitoring_dashboard.backend.model.Role;
import com.realtime_monitoring_dashboard.backend.model.User;
import com.realtime_monitoring_dashboard.backend.repository.UserRepository;
import com.realtime_monitoring_dashboard.backend.support.PostgresTestDatabase;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "jwt.secret=websocket-cookie-it-jwt-secret-that-is-long-enough",
        "agent.api-key=websocket-cookie-it-agent-key-that-is-long-enough",
        "admin.password=",
        "frontend.origin=" + WebSocketCookieAuthIntegrationTest.FRONTEND
})
class WebSocketCookieAuthIntegrationTest {

    static final String FRONTEND = "https://frontend.example.com";
    private static final String USERNAME = "ws-cookie-user";

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @Value("${local.server.port}")
    private int port;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JwtService jwtService;

    private WebSocketStompClient stompClient;
    private String token;

    @BeforeEach
    void setUp() {
        userRepository.deleteAll();
        userRepository.save(User.builder().username(USERNAME).password("unused").role(Role.VIEWER).build());
        token = jwtService.generateToken(USERNAME, Role.VIEWER.name(), 0);
        stompClient = new WebSocketStompClient(new StandardWebSocketClient());
    }

    @AfterEach
    void tearDown() {
        stompClient.stop();
    }

    private StompSession connect(String cookie, String authorization) throws Exception {
        WebSocketHttpHeaders handshakeHeaders = new WebSocketHttpHeaders();
        handshakeHeaders.add(HttpHeaders.ORIGIN, FRONTEND);
        if (cookie != null) {
            handshakeHeaders.add(HttpHeaders.COOKIE, cookie);
        }

        StompHeaders connectHeaders = new StompHeaders();
        if (authorization != null) {
            connectHeaders.add(HttpHeaders.AUTHORIZATION, authorization);
        }

        return stompClient.connectAsync("ws://localhost:" + port + "/ws/websocket",
                        handshakeHeaders, connectHeaders, new StompSessionHandlerAdapter() {
                        })
                .get(10, TimeUnit.SECONDS);
    }

    @Test
    void authCookieFromHandshakeAuthenticatesStompConnect() throws Exception {
        StompSession session = connect(AuthCookieService.COOKIE_NAME + "=" + token, null);

        assertThat(session.isConnected()).isTrue();
        session.disconnect();
    }

    @Test
    void bearerHeaderInConnectFrameStillWorks() throws Exception {
        StompSession session = connect(null, "Bearer " + token);

        assertThat(session.isConnected()).isTrue();
        session.disconnect();
    }

    @Test
    void connectWithoutCookieAndHeaderIsRejected() {
        assertThatThrownBy(() -> connect(null, null)).isInstanceOf(ExecutionException.class);
    }

    @Test
    void connectWithInvalidCookieIsRejected() {
        assertThatThrownBy(() -> connect(AuthCookieService.COOKIE_NAME + "=not-a-jwt", null))
                .isInstanceOf(ExecutionException.class);
    }

    @Test
    void cookieFromAnotherOriginIsRejectedOnHandshake() {
        WebSocketHttpHeaders handshakeHeaders = new WebSocketHttpHeaders();
        handshakeHeaders.add(HttpHeaders.ORIGIN, "https://evil.example.com");
        handshakeHeaders.add(HttpHeaders.COOKIE, AuthCookieService.COOKIE_NAME + "=" + token);

        assertThatThrownBy(() -> stompClient.connectAsync("ws://localhost:" + port + "/ws/websocket",
                        handshakeHeaders, new StompHeaders(), new StompSessionHandlerAdapter() {
                        })
                .get(10, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class);
    }
}
