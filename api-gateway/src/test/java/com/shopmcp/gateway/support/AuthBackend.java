package com.shopmcp.gateway.support;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

public final class AuthBackend {

    public static final String SIGN_IN_PATH = "/v1/accounts:signInWithPassword";
    public static final String TOKEN_PATH = "/v1/token";
    public static final String ACCOUNTS_PATH = "/internal/auth/accounts";
    public static final String SESSIONS_PATH = "/internal/auth/sessions";
    public static final String FEDERATED_SESSIONS_PATH = "/internal/auth/federated-sessions";
    public static final String SEND_OOB_CODE_PATH = "/v1/accounts:sendOobCode";
    public static final String CUSTOM_TOKEN_PATH = "/v1/accounts:signInWithCustomToken";
    public static final String CHECK_ACTION_CODE_PATH = "/v1/accounts:resetPassword";
    public static final String SESSION_STATUS_PATHS = "/internal/auth/users/[^/]+/session-status";
    public static final String APPLY_ACTION_CODE_PATH = "/v1/accounts:update";
    public static final String USER_ID = "4f0c8d5e-1b2a-4c3d-9e8f-001122334455";
    public static final String EMAIL = "asha@example.com";
    public static final String USER_JSON = "{\"id\":\"" + USER_ID + "\",\"email\":\"asha@example.com\","
            + "\"firstName\":\"Asha\",\"lastName\":\"Rao\",\"roles\":[\"USER\"],\"permissions\":[]}";

    private AuthBackend() {
    }

    public static void firebaseAccepts(WireMockServer server, String idToken) {
        server.stubFor(post(urlPathEqualTo(SIGN_IN_PATH)).willReturn(json(200, "{\"localId\":\"" + USER_ID
                + "\",\"email\":\"asha@example.com\",\"idToken\":\"" + idToken
                + "\",\"refreshToken\":\"refresh-1\",\"expiresIn\":\"3600\"}")));
    }

    public static void firebaseRejects(WireMockServer server, String code) {
        server.stubFor(post(urlPathEqualTo(SIGN_IN_PATH)).willReturn(json(400,
                "{\"error\":{\"code\":400,\"message\":\"" + code + "\"}}")));
    }

    public static void firebaseRefreshes(WireMockServer server, String idToken) {
        server.stubFor(post(urlPathEqualTo(TOKEN_PATH)).willReturn(json(200, "{\"id_token\":\"" + idToken
                + "\",\"refresh_token\":\"refresh-2\",\"expires_in\":\"3600\",\"user_id\":\"" + USER_ID + "\"}")));
    }

    public static void sessionEstablished(WireMockServer server, boolean claimsChanged) {
        server.stubFor(post(urlEqualTo(SESSIONS_PATH)).willReturn(json(200,
                "{\"user\":" + USER_JSON + ",\"claimsChanged\":" + claimsChanged + "}")));
    }

    public static void sessionRejected(WireMockServer server, int status, String code) {
        server.stubFor(post(urlEqualTo(SESSIONS_PATH)).willReturn(problem(status, code)));
    }

    public static void accountCreated(WireMockServer server) {
        server.stubFor(post(urlEqualTo(ACCOUNTS_PATH)).willReturn(json(201, "{\"id\":\"" + USER_ID
                + "\",\"email\":\"asha@example.com\",\"firstName\":\"Asha\",\"status\":\"ACTIVE\","
                + "\"roles\":[\"USER\"],\"permissions\":[]}")));
    }

    public static void accountRejected(WireMockServer server, int status, String code) {
        server.stubFor(post(urlEqualTo(ACCOUNTS_PATH)).withRequestBody(containing("email"))
                .willReturn(problem(status, code)));
    }

    public static void verificationEmailSent(WireMockServer server) {
        server.stubFor(post(urlPathEqualTo(SEND_OOB_CODE_PATH)).willReturn(json(200,
                "{\"kind\":\"identitytoolkit#GetOobConfirmationCodeResponse\",\"email\":\"asha@example.com\"}")));
    }

    public static void actionCodeChecked(WireMockServer server, String requestType) {
        server.stubFor(post(urlPathEqualTo(CHECK_ACTION_CODE_PATH)).willReturn(json(200,
                "{\"kind\":\"identitytoolkit#ResetPasswordResponse\",\"requestType\":\"" + requestType
                        + "\",\"email\":\"" + EMAIL + "\"}")));
    }

    public static void actionCodeRejected(WireMockServer server, String path, String code) {
        server.stubFor(post(urlPathEqualTo(path)).willReturn(json(400,
                "{\"error\":{\"code\":400,\"message\":\"" + code + "\"}}")));
    }

    public static void actionCodeApplied(WireMockServer server) {
        server.stubFor(post(urlPathEqualTo(APPLY_ACTION_CODE_PATH)).willReturn(json(200,
                "{\"kind\":\"identitytoolkit#SetAccountInfoResponse\",\"emailVerified\":true}")));
    }

    public static void sessionStatus(WireMockServer server, long tokensValidAfter, boolean disabled) {
        server.stubFor(get(urlPathMatching(SESSION_STATUS_PATHS)).willReturn(json(200,
                "{\"tokensValidAfter\":" + tokensValidAfter + ",\"disabled\":" + disabled + "}")));
    }

    public static void sessionStatusRejected(WireMockServer server, int status, String code) {
        server.stubFor(get(urlPathMatching(SESSION_STATUS_PATHS)).willReturn(problem(status, code)));
    }

    public static void federatedSession(WireMockServer server, boolean created) {
        server.stubFor(post(urlEqualTo(FEDERATED_SESSIONS_PATH)).willReturn(json(200,
                "{\"customToken\":\"custom-token-1\",\"user\":" + USER_JSON + ",\"created\":" + created + "}")));
    }

    public static void federatedSessionRejected(WireMockServer server, int status, String code) {
        server.stubFor(post(urlEqualTo(FEDERATED_SESSIONS_PATH)).willReturn(problem(status, code)));
    }

    public static void customTokenAccepted(WireMockServer server, String idToken) {
        server.stubFor(post(urlPathEqualTo(CUSTOM_TOKEN_PATH)).willReturn(json(200, "{\"idToken\":\"" + idToken
                + "\",\"refreshToken\":\"refresh-g\",\"expiresIn\":\"3600\",\"isNewUser\":false}")));
    }

    public static ResponseDefinitionBuilder problem(int status, String code) {
        return aResponse().withStatus(status)
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE)
                .withBody("{\"code\":\"" + code + "\",\"title\":\"" + code + "\",\"detail\":\"Detail for "
                        + code + ".\",\"status\":" + status + "}");
    }

    private static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse().withStatus(status)
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody(body);
    }
}
