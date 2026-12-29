package com.realtime_monitoring_dashboard.backend.service;

import com.realtime_monitoring_dashboard.backend.dto.AuthResponseDTO;
import com.realtime_monitoring_dashboard.backend.dto.ChangePasswordRequestDTO;
import com.realtime_monitoring_dashboard.backend.dto.CurrentUserDTO;
import com.realtime_monitoring_dashboard.backend.dto.LoginRequestDTO;
import com.realtime_monitoring_dashboard.backend.dto.RegisterRequestDTO;
import com.realtime_monitoring_dashboard.backend.exception.InvalidPasswordChangeException;
import com.realtime_monitoring_dashboard.backend.exception.ResourceNotFoundException;
import com.realtime_monitoring_dashboard.backend.exception.UsernameAlreadyExistsException;
import com.realtime_monitoring_dashboard.backend.model.Role;
import com.realtime_monitoring_dashboard.backend.model.User;
import com.realtime_monitoring_dashboard.backend.repository.UserRepository;
import com.realtime_monitoring_dashboard.backend.security.JwtService;
import com.realtime_monitoring_dashboard.backend.security.UsernameNormalizer;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;

    public AuthSession register(RegisterRequestDTO request) {
        String username = UsernameNormalizer.normalize(request.getUsername());

        if (userRepository.existsByUsernameIgnoreCase(username)) {
            throw usernameTaken(username);
        }

        User user = User.builder()
                .username(username)
                .password(passwordEncoder.encode(request.getPassword()))
                .role(Role.VIEWER)
                .build();

        try {
            User saved = userRepository.saveAndFlush(user);
            return buildSession(saved);
        } catch (DataIntegrityViolationException ex) {
            throw usernameTaken(username);
        }
    }

    public AuthSession login(LoginRequestDTO request) {
        String username = UsernameNormalizer.normalize(request.getUsername());

        authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(username, request.getPassword()));

        User user = userRepository.findByUsernameIgnoreCase(username)
                .orElseThrow(() -> new IllegalStateException("Authenticated user not found"));

        return buildSession(user);
    }

    @Transactional
    public void logout(String username) {
        userRepository.incrementTokenVersion(username);
    }

    @Transactional
    public AuthSession changePassword(String username, ChangePasswordRequestDTO request) {
        User user = userRepository.findByUsernameForUpdate(username)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + username));

        if (!passwordEncoder.matches(request.getCurrentPassword(), user.getPassword())) {
            throw new InvalidPasswordChangeException("Current password is incorrect");
        }
        if (passwordEncoder.matches(request.getNewPassword(), user.getPassword())) {
            throw new InvalidPasswordChangeException("New password must be different from the current password");
        }

        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        user.setTokenVersion(user.getTokenVersion() + 1);
        return buildSession(user);
    }

    public CurrentUserDTO currentUser(String username) {
        User user = userRepository.findByUsernameIgnoreCase(username)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + username));
        return CurrentUserDTO.builder()
                .username(user.getUsername())
                .role(user.getRole())
                .build();
    }

    private UsernameAlreadyExistsException usernameTaken(String username) {
        return new UsernameAlreadyExistsException("Username '" + username + "' is already taken");
    }

    private AuthSession buildSession(User user) {
        String token = jwtService.generateToken(user.getUsername(), user.getRole().name(), user.getTokenVersion());
        AuthResponseDTO response = AuthResponseDTO.builder()
                .username(user.getUsername())
                .role(user.getRole())
                .build();
        return new AuthSession(token, response);
    }
}
