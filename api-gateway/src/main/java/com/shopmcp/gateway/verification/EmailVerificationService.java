package com.shopmcp.gateway.verification;

import com.shopmcp.gateway.client.IdentityToolkitClient;
import com.shopmcp.gateway.client.dto.ActionCodeResponse;
import com.shopmcp.gateway.client.dto.SendOobCodeRequest;
import com.shopmcp.gateway.exception.ErrorCode;
import com.shopmcp.gateway.exception.ShopException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class EmailVerificationService {

    public static final String VERIFY_EMAIL_MODE = "verifyEmail";
    private static final Logger log = LoggerFactory.getLogger(EmailVerificationService.class);
    private static final String UNKNOWN_EMAIL = "";

    private final IdentityToolkitClient identityToolkit;
    private final EmailLinkSigner linkSigner;

    public EmailVerificationService(IdentityToolkitClient identityToolkit, EmailLinkSigner linkSigner) {
        this.identityToolkit = identityToolkit;
        this.linkSigner = linkSigner;
    }

    public Mono<VerificationOutcome> verify(String mode, String oobCode, String continueUrl) {
        if (!VERIFY_EMAIL_MODE.equals(mode) || oobCode == null || oobCode.isBlank()) {
            return Mono.just(new VerificationOutcome.Invalid());
        }
        return identityToolkit.checkActionCode(oobCode)
                .flatMap(code -> decide(code, oobCode, continueUrl))
                .onErrorResume(ShopException.class, EmailVerificationService::fromError);
    }

    private Mono<VerificationOutcome> decide(ActionCodeResponse code, String oobCode, String continueUrl) {
        if (!SendOobCodeRequest.VERIFY_EMAIL.equals(code.requestType())) {
            return Mono.just(new VerificationOutcome.Invalid());
        }
        return switch (linkSigner.check(code.email(), continueUrl)) {
            case VALID -> identityToolkit.applyActionCode(oobCode)
                    .doOnSuccess(done -> log.atInfo().setMessage("Email verified").log())
                    .thenReturn(new VerificationOutcome.Verified(code.email()));
            case EXPIRED -> Mono.just(new VerificationOutcome.Expired(code.email()));
            case INVALID -> Mono.just(new VerificationOutcome.Invalid());
        };
    }

    private static Mono<VerificationOutcome> fromError(ShopException error) {
        if (ErrorCode.VERIFICATION_LINK_EXPIRED.name().equals(error.getCode())) {
            return Mono.just(new VerificationOutcome.Expired(UNKNOWN_EMAIL));
        }
        if (ErrorCode.VERIFICATION_LINK_INVALID.name().equals(error.getCode())) {
            return Mono.just(new VerificationOutcome.Invalid());
        }
        return Mono.error(error);
    }
}
