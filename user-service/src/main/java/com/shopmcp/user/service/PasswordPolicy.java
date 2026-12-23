package com.shopmcp.user.service;

import com.shopmcp.user.exception.WeakPasswordException;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class PasswordPolicy {

    static final int MIN_LENGTH = 8;
    static final int MAX_LENGTH = 64;
    private static final Pattern LETTER = Pattern.compile("\\p{L}");
    private static final Pattern DIGIT = Pattern.compile("\\d");

    public Mono<Void> check(String password, String email) {
        return Mono.defer(() -> {
            if (password.length() < MIN_LENGTH || password.length() > MAX_LENGTH) {
                return weak("Password must be between " + MIN_LENGTH + " and " + MAX_LENGTH + " characters.");
            }
            if (!LETTER.matcher(password).find() || !DIGIT.matcher(password).find()) {
                return weak("Password must contain at least one letter and one digit.");
            }
            if (password.equalsIgnoreCase(email)) {
                return weak("Password must not be the same as the email.");
            }
            return Mono.empty();
        });
    }

    public Mono<Void> checkChange(String newPassword, String currentPassword, String email) {
        return check(newPassword, email).then(Mono.defer(() -> newPassword.equals(currentPassword)
                ? weak("New password must differ from the current password.")
                : Mono.<Void>empty()));
    }

    private static Mono<Void> weak(String detail) {
        return Mono.error(new WeakPasswordException(detail));
    }
}
