package com.realtime_monitoring_dashboard.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.jayway.jsonpath.JsonPath;
import com.realtime_monitoring_dashboard.backend.model.Role;
import com.realtime_monitoring_dashboard.backend.model.User;
import com.realtime_monitoring_dashboard.backend.repository.DeviceRepository;
import com.realtime_monitoring_dashboard.backend.repository.UserRepository;
import com.realtime_monitoring_dashboard.backend.support.PostgresTestDatabase;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "jwt.secret=cookie-auth-it-jwt-secret-that-is-long-enough",
        "agent.api-key=cookie-auth-it-agent-key-that-is-long-enough",
        "admin.password=",
        "frontend.origin=" + CookieAuthIntegrationTest.FRONTEND,
        "rate-limit.login-per-minute=1000",
        "rate-limit.register-per-hour=1000"
})
class CookieAuthIntegrationTest {

    static final String FRONTEND = "https://frontend.example.com";

    private static final String AUTH_COOKIE = AuthCookieService.COOKIE_NAME;
    private static final String CSRF_COOKIE = "XSRF-TOKEN";
    private static final String CSRF_HEADER = "X-XSRF-TOKEN";
    private static final String ADMIN = "cookie-admin";
    private static final String VIEWER = "cookie-viewer";
    private static final String PASSWORD = "password123";
    private static final AtomicInteger DEVICE_COUNTER = new AtomicInteger();

    private record Csrf(Cookie cookie, String token) {
    }

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private DeviceRepository deviceRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        userRepository.deleteAll();
        userRepository.save(User.builder().username(ADMIN).password(passwordEncoder.encode(PASSWORD)).role(Role.ADMIN).build());
        userRepository.save(User.builder().username(VIEWER).password(passwordEncoder.encode(PASSWORD)).role(Role.VIEWER).build());
    }

    private static String credentials(String username) {
        return "{\"username\": \"" + username + "\", \"password\": \"" + PASSWORD + "\"}";
    }

    private static String deviceBody() {
        return "{\"name\": \"cookie-device-" + DEVICE_COUNTER.incrementAndGet() + "\", \"type\": \"Router\", \"location\": \"Kosice\"}";
    }

    private MockHttpServletRequestBuilder loginRequest(String body) throws Exception {
        Csrf csrf = csrf();
        return post("/api/auth/login")
                .cookie(csrf.cookie())
                .header(CSRF_HEADER, csrf.token())
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MvcResult login(String username) throws Exception {
        return mockMvc.perform(loginRequest(credentials(username)))
                .andExpect(status().isOk())
                .andReturn();
    }

    private Cookie authCookie(String username) throws Exception {
        Cookie cookie = login(username).getResponse().getCookie(AUTH_COOKIE);
        assertThat(cookie).isNotNull();
        return cookie;
    }

    private Csrf csrf() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.headerName").value(CSRF_HEADER))
                .andReturn();
        Cookie cookie = result.getResponse().getCookie(CSRF_COOKIE);
        assertThat(cookie).isNotNull();
        return new Csrf(cookie, JsonPath.read(result.getResponse().getContentAsString(), "$.token"));
    }

    private static MockHttpServletRequestBuilder createDevice() {
        return post("/api/devices").contentType(MediaType.APPLICATION_JSON).content(deviceBody());
    }

    @Test
    void loginSetsHttpOnlySecureCookie() throws Exception {
        mockMvc.perform(loginRequest(credentials(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(cookie().exists(AUTH_COOKIE))
                .andExpect(cookie().httpOnly(AUTH_COOKIE, true))
                .andExpect(cookie().secure(AUTH_COOKIE, true))
                .andExpect(cookie().sameSite(AUTH_COOKIE, "Lax"))
                .andExpect(cookie().path(AUTH_COOKIE, "/"))
                .andExpect(cookie().maxAge(AUTH_COOKIE, 86_400));
    }

    @Test
    void wrongPasswordSetsNoCookie() throws Exception {
        mockMvc.perform(loginRequest("{\"username\": \"" + ADMIN + "\", \"password\": \"wrong-password\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(cookie().doesNotExist(AUTH_COOKIE));
    }

    @Test
    void loginResponseHasUserButNoToken() throws Exception {
        mockMvc.perform(loginRequest(credentials(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(ADMIN))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.token").doesNotExist());
    }

    @Test
    void loginWithoutCsrfTokenIsRejected() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON).content(credentials(ADMIN)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Missing or invalid CSRF token"))
                .andExpect(cookie().doesNotExist(AUTH_COOKIE));
    }

    @Test
    void registerWithoutCsrfTokenIsRejected() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\": \"csrf-less-user\", \"password\": \"" + PASSWORD + "\"}"))
                .andExpect(status().isForbidden());

        assertThat(userRepository.findByUsernameIgnoreCase("csrf-less-user")).isEmpty();
    }

    @Test
    void cookieAuthenticatesReadRequests() throws Exception {
        mockMvc.perform(get("/api/devices").cookie(authCookie(VIEWER)))
                .andExpect(status().isOk());
    }

    @Test
    void meReturnsCurrentUserFromCookie() throws Exception {
        mockMvc.perform(get("/api/auth/me").cookie(authCookie(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(ADMIN))
                .andExpect(jsonPath("$.role").value("ADMIN"));
    }

    @Test
    void meWithoutCredentialsReturns401() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void invalidCookieIsTreatedAsAnonymous() throws Exception {
        mockMvc.perform(get("/api/devices").cookie(new Cookie(AUTH_COOKIE, "not-a-jwt")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void cookieWithoutCsrfTokenCannotChangeData() throws Exception {
        long before = deviceRepository.count();

        mockMvc.perform(createDevice().cookie(authCookie(ADMIN)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").value("Missing or invalid CSRF token"));

        assertThat(deviceRepository.count()).isEqualTo(before);
    }

    @Test
    void cookieWithCsrfTokenCanChangeData() throws Exception {
        Csrf csrf = csrf();

        mockMvc.perform(createDevice()
                        .cookie(authCookie(ADMIN), csrf.cookie())
                        .header(CSRF_HEADER, csrf.token()))
                .andExpect(status().isCreated());
    }

    @Test
    void authenticatedReadKeepsTheCsrfCookie() throws Exception {
        Csrf csrf = csrf();

        mockMvc.perform(get("/api/devices").cookie(authCookie(ADMIN), csrf.cookie()))
                .andExpect(status().isOk())
                .andExpect(cookie().doesNotExist(CSRF_COOKIE));
    }

    @Test
    void authenticatedWriteKeepsTheCsrfCookie() throws Exception {
        Csrf csrf = csrf();

        mockMvc.perform(createDevice()
                        .cookie(authCookie(ADMIN), csrf.cookie())
                        .header(CSRF_HEADER, csrf.token()))
                .andExpect(status().isCreated())
                .andExpect(cookie().doesNotExist(CSRF_COOKIE));
    }

    @Test
    void csrfTokenMustMatchItsCookie() throws Exception {
        Csrf first = csrf();
        Csrf second = csrf();

        mockMvc.perform(createDevice()
                        .cookie(authCookie(ADMIN), first.cookie())
                        .header(CSRF_HEADER, second.token()))
                .andExpect(status().isForbidden());
    }

    @Test
    void csrfHeaderWithoutCsrfCookieIsRejected() throws Exception {
        mockMvc.perform(createDevice()
                        .cookie(authCookie(ADMIN))
                        .header(CSRF_HEADER, csrf().token()))
                .andExpect(status().isForbidden());
    }

    @Test
    void csrfCookieUsesTheSameAttributesAsTheAuthCookie() throws Exception {
        mockMvc.perform(get("/api/auth/csrf"))
                .andExpect(cookie().httpOnly(CSRF_COOKIE, true))
                .andExpect(cookie().secure(CSRF_COOKIE, true))
                .andExpect(cookie().sameSite(CSRF_COOKIE, "Lax"))
                .andExpect(cookie().path(CSRF_COOKIE, "/"));
    }

    @Test
    void viewerWithCsrfTokenIsStillForbiddenToChangeData() throws Exception {
        Csrf csrf = csrf();

        mockMvc.perform(createDevice()
                        .cookie(authCookie(VIEWER), csrf.cookie())
                        .header(CSRF_HEADER, csrf.token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("You do not have permission to perform this action"));
    }

    @Test
    void bearerHeaderIsNoLongerAccepted() throws Exception {
        String adminJwt = authCookie(ADMIN).getValue();
        long before = deviceRepository.count();

        mockMvc.perform(get("/api/devices").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(createDevice().header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isUnauthorized());

        assertThat(deviceRepository.count()).isEqualTo(before);
    }

    @Test
    void bearerHeaderNextToTheCookieIsIgnored() throws Exception {
        Csrf csrf = csrf();

        mockMvc.perform(createDevice()
                        .cookie(authCookie(ADMIN), csrf.cookie())
                        .header(CSRF_HEADER, csrf.token())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isCreated());
    }

    @Test
    void logoutWithCookieClearsItAndRevokesTheToken() throws Exception {
        Cookie cookie = authCookie(ADMIN);
        Csrf csrf = csrf();

        mockMvc.perform(post("/api/auth/logout")
                        .cookie(cookie, csrf.cookie())
                        .header(CSRF_HEADER, csrf.token()))
                .andExpect(status().isNoContent())
                .andExpect(cookie().value(AUTH_COOKIE, ""))
                .andExpect(cookie().maxAge(AUTH_COOKIE, 0));

        mockMvc.perform(get("/api/devices").cookie(cookie))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void logoutWithCookieWithoutCsrfTokenIsRejectedAndKeepsTheSession() throws Exception {
        Cookie cookie = authCookie(ADMIN);

        mockMvc.perform(post("/api/auth/logout").cookie(cookie))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/devices").cookie(cookie))
                .andExpect(status().isOk());
    }

    @Test
    void anonymousRequestsWithoutCookieStillGet401() throws Exception {
        mockMvc.perform(createDevice())
                .andExpect(status().isUnauthorized());
    }

    @Test
    void corsAllowsCredentialsForTheFrontendOrigin() throws Exception {
        mockMvc.perform(options("/api/auth/login")
                        .header(HttpHeaders.ORIGIN, FRONTEND)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
    }

    @Test
    void corsRejectsOtherOrigins() throws Exception {
        ResultActions result = mockMvc.perform(options("/api/auth/login")
                .header(HttpHeaders.ORIGIN, "https://evil.example.com")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"));

        result.andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
    }
}