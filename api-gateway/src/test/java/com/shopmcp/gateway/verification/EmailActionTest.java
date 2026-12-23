package com.shopmcp.gateway.verification;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.gateway.support.AuthBackend;
import com.shopmcp.gateway.support.AuthTestBase;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.util.UriComponentsBuilder;

class EmailActionTest extends AuthTestBase {

    private static final String OOB_CODE = "oob-code-1";
    private static final String CONTINUE_URL_PATTERN = "$[?(@.continueUrl =~ "
            + "/http:\\/\\/localhost:8080\\/oauth2\\/email-action\\?issued=\\d+&sig=[A-Za-z0-9_-]+/)]";

    @Autowired
    private EmailLinkSigner signer;

    @LocalServerPort
    private int port;

    @Test
    void freshLinkVerifiesTheEmail() {
        AuthBackend.actionCodeChecked(backend, "VERIFY_EMAIL");
        AuthBackend.actionCodeApplied(backend);

        open(signer.continueUrl(AuthBackend.EMAIL))
                .expectStatus().isOk()
                .expectBody(String.class).value(body -> assertThat(body)
                        .contains("Your email address is verified. You can sign in now."));
        backend.verify(postRequestedFor(urlPathEqualTo(AuthBackend.APPLY_ACTION_CODE_PATH))
                .withRequestBody(equalToJson("{\"oobCode\":\"" + OOB_CODE + "\"}")));
    }

    @Test
    void linkOlderThanTheTtlOffersANewOne() {
        String continueUrl = signer.continueUrl(AuthBackend.EMAIL);
        clock.advance(signer.linkTtl().plus(Duration.ofMinutes(1)));
        AuthBackend.actionCodeChecked(backend, "VERIFY_EMAIL");

        open(continueUrl)
                .expectStatus().isEqualTo(410)
                .expectBody(String.class).value(body -> assertThat(body)
                        .contains("This verification link has expired.")
                        .contains("action=\"/oauth2/email-action/resend\"")
                        .contains("value=\"" + AuthBackend.EMAIL + "\""));
        backend.verify(0, postRequestedFor(urlPathEqualTo(AuthBackend.APPLY_ACTION_CODE_PATH)));
    }

    @Test
    void linkStillWorksJustBeforeItExpires() {
        String continueUrl = signer.continueUrl(AuthBackend.EMAIL);
        clock.advance(signer.linkTtl().minus(Duration.ofMinutes(1)));
        AuthBackend.actionCodeChecked(backend, "VERIFY_EMAIL");
        AuthBackend.actionCodeApplied(backend);

        open(continueUrl).expectStatus().isOk();
    }

    @Test
    void editedSendTimeIsRejected() {
        String continueUrl = signer.continueUrl(AuthBackend.EMAIL);
        long issued = Long.parseLong(continueUrl.replaceFirst(".*issued=(\\d+).*", "$1"));
        String edited = continueUrl.replace("issued=" + issued, "issued=" + (issued + 60));
        AuthBackend.actionCodeChecked(backend, "VERIFY_EMAIL");

        open(edited)
                .expectStatus().isBadRequest()
                .expectBody(String.class).value(body -> assertThat(body).contains("not valid"));
        backend.verify(0, postRequestedFor(urlPathEqualTo(AuthBackend.APPLY_ACTION_CODE_PATH)));
    }

    @Test
    void linkSignedForAnotherEmailIsRejected() {
        AuthBackend.actionCodeChecked(backend, "VERIFY_EMAIL");

        open(signer.continueUrl("someone-else@example.com"))
                .expectStatus().isBadRequest();
        backend.verify(0, postRequestedFor(urlPathEqualTo(AuthBackend.APPLY_ACTION_CODE_PATH)));
    }

    @Test
    void linkWithoutContinueUrlIsRejected() {
        AuthBackend.actionCodeChecked(backend, "VERIFY_EMAIL");

        webTestClient.get().uri("/oauth2/email-action?mode=verifyEmail&oobCode=" + OOB_CODE).exchange()
                .expectStatus().isBadRequest();
        backend.verify(0, postRequestedFor(urlPathEqualTo(AuthBackend.APPLY_ACTION_CODE_PATH)));
    }

    @Test
    void codeFirebaseConsidersExpiredOffersANewLink() {
        AuthBackend.actionCodeRejected(backend, AuthBackend.CHECK_ACTION_CODE_PATH, "EXPIRED_OOB_CODE");

        open(signer.continueUrl(AuthBackend.EMAIL))
                .expectStatus().isEqualTo(410)
                .expectBody(String.class).value(body -> assertThat(body).contains("Send a new link"));
    }

    @Test
    void usedLinkIsNotValid() {
        AuthBackend.actionCodeRejected(backend, AuthBackend.CHECK_ACTION_CODE_PATH, "INVALID_OOB_CODE");

        open(signer.continueUrl(AuthBackend.EMAIL))
                .expectStatus().isBadRequest()
                .expectBody(String.class).value(body -> assertThat(body).contains("already used"));
    }

    @Test
    void otherEmailActionsAreNotHandled() {
        webTestClient.get().uri("/oauth2/email-action?mode=resetPassword&oobCode=" + OOB_CODE).exchange()
                .expectStatus().isBadRequest();
        backend.verify(0, postRequestedFor(urlPathEqualTo(AuthBackend.CHECK_ACTION_CODE_PATH)));
    }

    @Test
    void resendSendsANewSignedLink() {
        AuthBackend.firebaseAccepts(backend, "id-token-1");
        AuthBackend.verificationEmailSent(backend);

        resend(AuthBackend.EMAIL, "Secret#2024")
                .expectStatus().isOk()
                .expectBody(String.class).value(body -> assertThat(body)
                        .contains("We sent a new verification link to " + AuthBackend.EMAIL
                                + ". It works for 24 hours."));
        backend.verify(postRequestedFor(urlPathEqualTo(AuthBackend.SEND_OOB_CODE_PATH))
                .withRequestBody(matchingJsonPath("$.requestType", equalTo("VERIFY_EMAIL")))
                .withRequestBody(matchingJsonPath(CONTINUE_URL_PATTERN)));
    }

    @Test
    void resendWithAWrongPasswordShowsTheFormAgain() {
        AuthBackend.firebaseRejects(backend, "INVALID_LOGIN_CREDENTIALS");

        resend(AuthBackend.EMAIL, "Wrong#2024")
                .expectStatus().isBadRequest()
                .expectBody(String.class).value(body -> assertThat(body)
                        .contains("The email or password is incorrect.").contains("Send a new link"));
        backend.verify(0, postRequestedFor(urlPathEqualTo(AuthBackend.SEND_OOB_CODE_PATH)));
    }

    @Test
    void signupEmailCarriesASignedLink() {
        AuthBackend.accountCreated(backend);
        AuthBackend.firebaseAccepts(backend, "id-token-1");
        AuthBackend.verificationEmailSent(backend);

        webTestClient.post().uri("/api/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"firstName\":\"Asha\",\"lastName\":\"Rao\",\"email\":\"asha@example.com\","
                        + "\"password\":\"Secret#2024\"}")
                .exchange()
                .expectStatus().isCreated();
        backend.verify(postRequestedFor(urlPathEqualTo(AuthBackend.SEND_OOB_CODE_PATH))
                .withRequestBody(matchingJsonPath(CONTINUE_URL_PATTERN)));
    }

    private WebTestClient.ResponseSpec open(String continueUrl) {
        String uri = UriComponentsBuilder.fromPath(EmailLinkSigner.ACTION_PATH)
                .queryParam("mode", "verifyEmail")
                .queryParam("oobCode", OOB_CODE)
                .queryParam("continueUrl", "{continueUrl}")
                .encode().buildAndExpand(continueUrl).toUriString();
        return webTestClient.get().uri(URI.create("http://localhost:" + port + uri)).exchange();
    }

    private WebTestClient.ResponseSpec resend(String email, String password) {
        return webTestClient.post().uri("/oauth2/email-action/resend")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("email", email).with("password", password))
                .exchange();
    }
}
