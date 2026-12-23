package com.shopmcp.user.support;

import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.shopmcp.user.util.Ids;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class EmulatorAuth {

    public static final String EMULATOR_HOST_VARIABLE = "FIREBASE_AUTH_EMULATOR_HOST";
    public static final String PROJECT_ID = "user-service-b2df9";
    private static final String EMULATOR_ACCESS_TOKEN = "owner";
    private static final String API_KEY = "emulator-api-key";
    private static final String ACCOUNTS_URL = "http://%s/identitytoolkit.googleapis.com/v1/accounts:%s?key=%s";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private EmulatorAuth() {
    }

    public static FirebaseApp app() {
        FirebaseOptions options = FirebaseOptions.builder()
                .setProjectId(PROJECT_ID)
                .setCredentials(GoogleCredentials.create(new AccessToken(EMULATOR_ACCESS_TOKEN, null)))
                .build();
        return FirebaseApp.initializeApp(options, "user-service-emulator-" + Ids.newId());
    }

    public static Mono<HttpResponse<String>> signInWithCustomToken(String customToken) {
        return post("signInWithCustomToken", Map.of("token", customToken, "returnSecureToken", true));
    }

    public static Mono<HttpResponse<String>> signInWithPassword(String email, String password) {
        return post("signInWithPassword", Map.of("email", email, "password", password,
                "returnSecureToken", true));
    }

    public static JsonNode idTokenClaims(HttpResponse<String> response) {
        String idToken = JSON.readTree(response.body()).get("idToken").asString();
        String payload = idToken.split("\\.")[1];
        return JSON.readTree(new String(Base64.getUrlDecoder().decode(payload), StandardCharsets.UTF_8));
    }

    private static Mono<HttpResponse<String>> post(String operation, Map<String, Object> body) {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(ACCOUNTS_URL.formatted(System.getenv(EMULATOR_HOST_VARIABLE), operation, API_KEY)))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build();
        return Mono.fromFuture(() -> HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString()));
    }
}
