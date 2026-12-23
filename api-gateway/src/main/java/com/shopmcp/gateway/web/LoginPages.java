package com.shopmcp.gateway.web;

import com.shopmcp.gateway.config.GoogleProperties;
import com.shopmcp.gateway.oauth2.AuthorizationRequest;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

@Component
public class LoginPages {

    private static final String TEMPLATE_ROOT = "templates/oauth2/";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([a-zA-Z]+)}}");
    private static final String BODY = "body";
    private static final String TITLE = "title";
    private static final String ERROR = "error";
    private static final String NOTICE = "notice";
    private static final String HEADING = "heading";
    private static final String MESSAGE = "message";
    private static final String TONE = "tone";
    private static final String ACTION = "action";

    private final String layout;
    private final String signin;
    private final String message;
    private final String googleButton;
    private final String verificationExpired;
    private final boolean googleEnabled;

    public LoginPages(GoogleProperties google) {
        this.layout = load("layout.html");
        this.signin = load("signin.html");
        this.message = load("message.html");
        this.googleButton = load("google-button.html");
        this.verificationExpired = load("verification-expired.html");
        this.googleEnabled = google.enabled();
    }

    public String signin(AuthorizationRequest request, String email, String error) {
        String body = fill(signin, Map.of(
                "clientName", text(request.clientName()),
                "requestId", text(request.id()),
                "email", text(email),
                "google", googleEnabled ? fill(googleButton,
                        Map.of("googleLink", text("/oauth2/google?request_id=" + encode(request.id())))) : "",
                ERROR, errorBlock(error)));
        return page("Sign in", body);
    }

    public String message(String heading, String text) {
        return messagePage(heading, text, ERROR, "");
    }

    public String message(String heading, String text, PageLink link) {
        return messagePage(heading, text, ERROR, linkBlock(link));
    }

    public String notice(String heading, String text) {
        return messagePage(heading, text, NOTICE, "");
    }

    public String verificationExpired(String email, String text, String error) {
        return page("Link expired", fill(verificationExpired, Map.of(
                "email", text(email),
                MESSAGE, text(text),
                ERROR, errorBlock(error))));
    }

    private String messagePage(String heading, String text, String tone, String action) {
        return page(heading, fill(message, Map.of(HEADING, text(heading), MESSAGE, text(text), TONE, tone,
                ACTION, action)));
    }

    private static String linkBlock(PageLink link) {
        return "<a class=\"button\" href=\"" + text(link.href()) + "\">" + text(link.text()) + "</a>";
    }

    private String page(String title, String body) {
        return fill(layout, Map.of(TITLE, text(title), BODY, body));
    }

    private static String errorBlock(String error) {
        return error == null ? "" : "<p class=\"error\" role=\"alert\">" + text(error) + "</p>";
    }

    private static String text(String value) {
        return value == null ? "" : HtmlUtils.htmlEscape(value, StandardCharsets.UTF_8.name());
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String fill(String template, Map<String, String> values) {
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            if (!values.containsKey(key)) {
                throw new IllegalStateException("No value for template placeholder " + key);
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(values.get(key)));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private static String load(String name) {
        try (InputStream input = new ClassPathResource(TEMPLATE_ROOT + name).getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException missing) {
            throw new UncheckedIOException("Missing login template " + name, missing);
        }
    }
}
