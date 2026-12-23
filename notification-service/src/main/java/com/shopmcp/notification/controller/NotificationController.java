package com.shopmcp.notification.controller;

import com.shopmcp.notification.dto.response.MarkAllReadResponse;
import com.shopmcp.notification.dto.response.NotificationResponse;
import com.shopmcp.notification.dto.response.PageResponse;
import com.shopmcp.notification.dto.response.UnreadCountResponse;
import com.shopmcp.notification.security.CurrentUserResolver;
import com.shopmcp.notification.service.NotificationService;
import com.shopmcp.notification.validation.ValidationPatterns;
import com.shopmcp.notification.web.PageQuery;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private static final String DEFAULT_UNREAD_ONLY = "false";
    private static final String DEFAULT_PAGE = "0";
    private static final String DEFAULT_SIZE = "20";

    private final NotificationService notificationService;
    private final CurrentUserResolver currentUserResolver;

    public NotificationController(NotificationService notificationService, CurrentUserResolver currentUserResolver) {
        this.notificationService = notificationService;
        this.currentUserResolver = currentUserResolver;
    }

    @GetMapping
    public Mono<PageResponse<NotificationResponse>> list(
            @RequestParam(defaultValue = DEFAULT_UNREAD_ONLY)
            @Pattern(regexp = ValidationPatterns.BOOLEAN, message = ValidationPatterns.BOOLEAN_MESSAGE)
            String unreadOnly,
            @RequestParam(defaultValue = DEFAULT_PAGE) @Min(0) int page,
            @RequestParam(defaultValue = DEFAULT_SIZE) @Min(1) @Max(PageQuery.MAX_SIZE) int size) {
        PageQuery pageQuery = PageQuery.of(page, size);
        return currentUserResolver.currentUserId()
                .flatMap(userId -> notificationService.list(userId, Boolean.parseBoolean(unreadOnly), pageQuery));
    }

    @GetMapping("/unread-count")
    public Mono<UnreadCountResponse> unreadCount() {
        return currentUserResolver.currentUserId().flatMap(notificationService::countUnread);
    }

    @PatchMapping("/{notificationId}/read")
    public Mono<NotificationResponse> markRead(
            @PathVariable
            @Pattern(regexp = ValidationPatterns.UUID, message = ValidationPatterns.UUID_MESSAGE)
            String notificationId) {
        return currentUserResolver.currentUserId()
                .flatMap(userId -> notificationService.markRead(userId, notificationId));
    }

    @PatchMapping("/read-all")
    public Mono<MarkAllReadResponse> markAllRead() {
        return currentUserResolver.currentUserId().flatMap(notificationService::markAllRead);
    }
}
