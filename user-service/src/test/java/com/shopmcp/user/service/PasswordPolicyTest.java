package com.shopmcp.user.service;

import com.shopmcp.user.exception.WeakPasswordException;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class PasswordPolicyTest {

    private final PasswordPolicy policy = new PasswordPolicy();

    @Test
    void acceptsLetterAndDigitWithinLength() {
        StepVerifier.create(policy.check("Sunrise@2026", "asha@example.com")).verifyComplete();
    }

    @Test
    void rejectsTooShortTooLongNoDigitAndEmail() {
        StepVerifier.create(policy.check("abc123", "a@b.co")).expectError(WeakPasswordException.class).verify();
        StepVerifier.create(policy.check("a1".repeat(33), "a@b.co")).expectError(WeakPasswordException.class).verify();
        StepVerifier.create(policy.check("abcdefghij", "a@b.co")).expectError(WeakPasswordException.class).verify();
        StepVerifier.create(policy.check("ASHA1@EXAMPLE.COM", "asha1@example.com"))
                .expectError(WeakPasswordException.class).verify();
    }

    @Test
    void newPasswordMustDifferFromCurrent() {
        StepVerifier.create(policy.checkChange("Monsoon#2027", "Monsoon#2027", "asha@example.com"))
                .expectError(WeakPasswordException.class).verify();
        StepVerifier.create(policy.checkChange("Monsoon#2027", "Sunrise@2026", "asha@example.com")).verifyComplete();
    }
}
