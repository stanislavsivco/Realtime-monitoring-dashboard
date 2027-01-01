package com.realtime_monitoring_dashboard.backend.security;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import com.realtime_monitoring_dashboard.backend.exception.WeakPasswordException;

@Component
public class PasswordPolicy {

    static final int MIN_LENGTH = 12;
    static final int MAX_BYTES = 72;
    static final String COMMON_PASSWORDS = "security/common-passwords.txt";
    private static final int MIN_USERNAME_LENGTH = 3;
    private static final int MIN_WORD_LENGTH = 4;
    private static final Set<String> PROJECT_WORDS = Set.of(
            "realtime", "monitoring", "dashboard", "telekom", "admin", "administrator", "viewer", "password");
    private static final Map<Character, Character> LEET = Map.of(
            '0', 'o', '1', 'i', '3', 'e', '4', 'a', '5', 's', '7', 't', '@', 'a', '$', 's', '!', 'i');

    private final Set<String> commonPasswords;

    public PasswordPolicy() {
        this.commonPasswords = load(COMMON_PASSWORDS);
    }

    public void check(String field, String username, String password) {
        List<String> problems = problems(username, password);
        if (!problems.isEmpty()) {
            throw new WeakPasswordException(field, "Password is too weak: " + String.join(", ", problems));
        }
    }

    public List<String> problems(String username, String password) {
        String value = password == null ? "" : password;
        List<String> problems = new ArrayList<>();
        if (value.length() < MIN_LENGTH) {
            problems.add("use at least " + MIN_LENGTH + " characters");
        }
        if (value.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            problems.add("use at most " + MAX_BYTES + " bytes");
        }
        if (value.codePoints().noneMatch(Character::isLowerCase)) {
            problems.add("add a lowercase letter");
        }
        if (value.codePoints().noneMatch(Character::isUpperCase)) {
            problems.add("add an uppercase letter");
        }
        if (value.codePoints().noneMatch(Character::isDigit)) {
            problems.add("add a digit");
        }
        if (value.codePoints().allMatch(Character::isLetterOrDigit)) {
            problems.add("add a special character");
        }
        if (containsUsername(username, value)) {
            problems.add("do not use your username");
        }
        if (isCommon(value)) {
            problems.add("do not use a common or leaked password");
        }
        return problems;
    }

    boolean isCommon(String password) {
        String lower = password.toLowerCase(Locale.ROOT);
        Set<String> candidates = new LinkedHashSet<>();
        candidates.add(lower);
        candidates.add(trimNonLetters(lower));
        candidates.add(deLeet(trimNonLetters(lower)));
        candidates.add(trimNonLetters(deLeet(lower)));
        return candidates.stream()
                .filter(candidate -> candidate.length() >= MIN_WORD_LENGTH)
                .anyMatch(candidate -> commonPasswords.contains(candidate) || PROJECT_WORDS.contains(candidate));
    }

    private static boolean containsUsername(String username, String password) {
        String normalized = UsernameNormalizer.normalize(username);
        return normalized != null && normalized.length() >= MIN_USERNAME_LENGTH
                && password.toLowerCase(Locale.ROOT).contains(normalized);
    }

    private static String trimNonLetters(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && !Character.isLetter(value.charAt(start))) {
            start++;
        }
        while (end > start && !Character.isLetter(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    private static String deLeet(String value) {
        StringBuilder result = new StringBuilder(value.length());
        for (char c : value.toCharArray()) {
            result.append(LEET.getOrDefault(c, c));
        }
        return result.toString();
    }

    private static Set<String> load(String path) {
        Set<String> passwords = new HashSet<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new ClassPathResource(path).getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String password = line.trim().toLowerCase(Locale.ROOT);
                if (!password.isEmpty()) {
                    passwords.add(password);
                }
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot read the list of common passwords " + path, ex);
        }
        if (passwords.isEmpty()) {
            throw new IllegalStateException("The list of common passwords " + path + " is empty");
        }
        return Set.copyOf(passwords);
    }
}
