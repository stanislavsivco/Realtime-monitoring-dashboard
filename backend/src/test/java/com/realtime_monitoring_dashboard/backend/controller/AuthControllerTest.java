package com.realtime_monitoring_dashboard.backend.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import com.realtime_monitoring_dashboard.backend.dto.AuthResponseDTO;
import com.realtime_monitoring_dashboard.backend.dto.CurrentUserDTO;
import com.realtime_monitoring_dashboard.backend.dto.LoginRequestDTO;
import com.realtime_monitoring_dashboard.backend.dto.RegisterRequestDTO;
import com.realtime_monitoring_dashboard.backend.exception.AccountLockedException;
import com.realtime_monitoring_dashboard.backend.exception.GlobalExceptionHandler;
import com.realtime_monitoring_dashboard.backend.exception.RegistrationDisabledException;
import com.realtime_monitoring_dashboard.backend.exception.UsernameAlreadyExistsException;
import com.realtime_monitoring_dashboard.backend.exception.WeakPasswordException;
import com.realtime_monitoring_dashboard.backend.model.Role;
import com.realtime_monitoring_dashboard.backend.security.AuthCookieService;
import com.realtime_monitoring_dashboard.backend.service.AuthService;
import com.realtime_monitoring_dashboard.backend.service.AuthSession;

@ExtendWith(MockitoExtension.class)
class AuthControllerTest {

    private static final String COOKIE = AuthCookieService.COOKIE_NAME;

    @Mock
    private AuthService authService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        AuthController authController = new AuthController(authService, new AuthCookieService("Lax", true, 3_600_000));
        mockMvc = MockMvcBuilders.standaloneSetup(authController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(new LocalValidatorFactoryBean())
                .build();
    }

    private static AuthSession authResponse(String username) {
        return new AuthSession("jwt.token.here", AuthResponseDTO.builder()
                .username(username)
                .role(Role.VIEWER)
                .build());
    }

    private static void expectAuthCookie(ResultActions result) throws Exception {
        result.andExpect(cookie().value(COOKIE, "jwt.token.here"))
                .andExpect(cookie().httpOnly(COOKIE, true))
                .andExpect(cookie().secure(COOKIE, true))
                .andExpect(cookie().sameSite(COOKIE, "Lax"))
                .andExpect(cookie().path(COOKIE, "/"))
                .andExpect(cookie().maxAge(COOKIE, 3600));
    }

    @Test
    void registerReturns201WithUserButWithoutToken() throws Exception {
        when(authService.register(any(RegisterRequestDTO.class))).thenReturn(authResponse("john"));
        String body = """
                {"username": "john", "password": "securepass1"}
                """;

        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.token").doesNotExist())
                .andExpect(jsonPath("$.username").value("john"))
                .andExpect(jsonPath("$.role").value("VIEWER"));

        verify(authService).register(any(RegisterRequestDTO.class));
    }

    @Test
    void registerSetsHttpOnlyAuthCookie() throws Exception {
        when(authService.register(any(RegisterRequestDTO.class))).thenReturn(authResponse("john"));
        String body = """
                {"username": "john", "password": "securepass1"}
                """;

        expectAuthCookie(mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()));
    }

    @Test
    void registerWithBlankUsernameReturns400() throws Exception {
        String body = """
                {"username": "  ", "password": "securepass1"}
                """;

        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.username").exists())
                .andExpect(cookie().doesNotExist(COOKIE));

        verifyNoInteractions(authService);
    }

    @Test
    void registerWithInvalidCharactersInUsernameReturns400() throws Exception {
        String body = """
                {"username": "jo hn", "password": "securepass1"}
                """;

        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.username").exists());

        verifyNoInteractions(authService);
    }

    @Test
    void registerWithBlankPasswordReturns400() throws Exception {
        String body = """
                {"username": "john", "password": "   "}
                """;

        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.password").exists());

        verifyNoInteractions(authService);
    }

    @Test
    void registerWithPasswordTooLongReturns400() throws Exception {
        String longPassword = "a".repeat(73);
        String body = String.format("{\"username\": \"john\", \"password\": \"%s\"}", longPassword);

        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.password").exists());

        verifyNoInteractions(authService);
    }

    @Test
    void registerWithDuplicateUsernameReturns409() throws Exception {
        when(authService.register(any(RegisterRequestDTO.class)))
                .thenThrow(new UsernameAlreadyExistsException("Username 'john' is already taken"));
        String body = """
                {"username": "john", "password": "securepass1"}
                """;

        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Username 'john' is already taken"))
                .andExpect(cookie().doesNotExist(COOKIE));
    }

    @Test
    void loginReturns200WithUserButWithoutToken() throws Exception {
        when(authService.login(any(LoginRequestDTO.class))).thenReturn(authResponse("john"));
        String body = """
                {"username": "john", "password": "securepass1"}
                """;

        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("john"))
                .andExpect(jsonPath("$.role").value("VIEWER"))
                .andExpect(jsonPath("$.token").doesNotExist());

        verify(authService).login(any(LoginRequestDTO.class));
    }

    @Test
    void loginSetsHttpOnlyAuthCookie() throws Exception {
        when(authService.login(any(LoginRequestDTO.class))).thenReturn(authResponse("john"));
        String body = """
                {"username": "john", "password": "securepass1"}
                """;

        expectAuthCookie(mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()));
    }

    @Test
    void loginWithMissingFieldsReturns400() throws Exception {
        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(cookie().doesNotExist(COOKIE));

        verifyNoInteractions(authService);
    }

    @Test
    void logoutRevokesTokensOfCurrentUserAndReturns204() throws Exception {
        mockMvc.perform(post("/api/auth/logout")
                        .principal(new UsernamePasswordAuthenticationToken("john", null)))
                .andExpect(status().isNoContent());

        verify(authService).logout("john");
    }

    @Test
    void logoutClearsAuthCookie() throws Exception {
        mockMvc.perform(post("/api/auth/logout")
                        .principal(new UsernamePasswordAuthenticationToken("john", null)))
                .andExpect(status().isNoContent())
                .andExpect(cookie().value(COOKIE, ""))
                .andExpect(cookie().maxAge(COOKIE, 0))
                .andExpect(cookie().httpOnly(COOKIE, true))
                .andExpect(cookie().path(COOKIE, "/"));
    }

    @Test
    void meReturnsUsernameAndRoleOfCurrentUser() throws Exception {
        when(authService.currentUser("john")).thenReturn(new CurrentUserDTO("john", Role.ADMIN));

        mockMvc.perform(get("/api/auth/me")
                        .principal(new UsernamePasswordAuthenticationToken("john", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("john"))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.token").doesNotExist());
    }

    @Test
    void weakPasswordReturns400WithTheProblemsUnderTheField() throws Exception {
        when(authService.register(any(RegisterRequestDTO.class)))
                .thenThrow(new WeakPasswordException("password", "Password is too weak: add a digit"));

        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\": \"john\", \"password\": \"weak-password\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Password is too weak: add a digit"))
                .andExpect(jsonPath("$.fieldErrors.password").value("Password is too weak: add a digit"));
    }

    @Test
    void lockedAccountReturns429WithRetryAfter() throws Exception {
        when(authService.login(any(LoginRequestDTO.class))).thenThrow(new AccountLockedException(60));

        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\": \"john\", \"password\": \"whatever\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.message").value("Too many failed attempts for this account, try again in 60 seconds"));
    }

    @Test
    void disabledRegistrationReturns403() throws Exception {
        when(authService.register(any(RegisterRequestDTO.class))).thenThrow(new RegistrationDisabledException());

        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\": \"john\", \"password\": \"Granite-River-Lamp-42!\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Public registration is disabled, ask an administrator for an account"));
    }
}
