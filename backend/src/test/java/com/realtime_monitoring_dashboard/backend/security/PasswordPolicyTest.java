package com.realtime_monitoring_dashboard.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.realtime_monitoring_dashboard.backend.exception.WeakPasswordException;

class PasswordPolicyTest {

    private static final PasswordPolicy POLICY = new PasswordPolicy();

    @ParameterizedTest
    @ValueSource(strings = {"Granite-River-Lamp-42!", "Quiet Harbor 47 Bell", "Žltý-Kôň-Skáče-2026", "Correct?Horse9Battery"})
    void strongPasswordsPass(String password) {
        assertThat(POLICY.problems("peter", password)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Short-1a!|use at least 12 characters",
            "GRANITE-RIVER-42!|add a lowercase letter",
            "granite-river-42!|add an uppercase letter",
            "Granite-River-Lamp!|add a digit",
            "GraniteRiverLamp42|add a special character"
    })
    void eachMissingRuleIsNamed(String password, String problem) {
        assertThat(POLICY.problems("peter", password)).containsExactly(problem);
    }

    @Test
    void emptyPasswordListsEveryRule() {
        assertThat(POLICY.problems("peter", null)).contains(
                "use at least 12 characters", "add a lowercase letter", "add an uppercase letter",
                "add a digit", "add a special character");
    }

    @Test
    void passwordOverSeventyTwoBytesIsRejectedEvenIfItHasFewerCharacters() {
        String password = "Č" + "č".repeat(38) + "1!";

        assertThat(password.length()).isLessThanOrEqualTo(72);
        assertThat(POLICY.problems("peter", password)).contains("use at most 72 bytes");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Peter-River-Lamp-42!", "my-PETER-password-2026!"})
    void passwordMustNotContainTheUsername(String password) {
        assertThat(POLICY.problems("Peter", password)).contains("do not use your username");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Password123!", "P@ssw0rd2026!", "Qwerty123456!", "!!Football2026", "Monitoring2026!", "Dashboard#2026", "Telekom2026!!", "Iloveyou12345!"})
    void commonAndProjectPasswordsAreRejectedWithTypicalTweaks(String password) {
        assertThat(POLICY.problems("someone", password)).contains("do not use a common or leaked password");
    }

    @Test
    void longPhraseWithACommonWordInsideIsStillAllowed() {
        assertThat(POLICY.problems("someone", "My-Dragon-Eats-Tacos-77")).isEmpty();
    }

    @Test
    void checkThrowsWithTheFieldNameAndAllProblems() {
        assertThatThrownBy(() -> POLICY.check("newPassword", "peter", "password"))
                .isInstanceOf(WeakPasswordException.class)
                .hasMessageStartingWith("Password is too weak: ")
                .hasMessageContaining("add a digit")
                .hasMessageContaining("do not use a common or leaked password")
                .extracting("field").isEqualTo("newPassword");
    }
}
