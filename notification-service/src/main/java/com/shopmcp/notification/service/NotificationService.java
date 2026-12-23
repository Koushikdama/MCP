package com.shopmcp.notification.service;

import com.shopmcp.notification.dto.response.MarkAllReadResponse;
import com.shopmcp.notification.dto.response.NotificationResponse;
import com.shopmcp.notification.dto.response.PageResponse;
import com.shopmcp.notification.dto.response.UnreadCountResponse;
import com.shopmcp.notification.exception.NotificationNotFoundException;
import com.shopmcp.notification.mapper.NotificationMapper;
import com.shopmcp.notification.repository.NotificationRepository;
import com.shopmcp.notification.web.PageQuery;
import java.time.Clock;
import java.util.List;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final Clock clock;

    public NotificationService(NotificationRepository notificationRepository, Clock clock) {
        this.notificationRepository = notificationRepository;
        this.clock = clock;
    }

    public Mono<PageResponse<NotificationResponse>> list(String userId, boolean unreadOnly, PageQuery pageQuery) {
        Mono<List<NotificationResponse>> content = notificationRepository
                .findInbox(userId, unreadOnly, pageQuery.offset(), pageQuery.size())
                .map(NotificationMapper::toResponse)
                .collectList();
        Mono<Long> total = notificationRepository.countInbox(userId, unreadOnly);
        return Mono.zip(content, total)
                .map(page -> PageResponse.of(page.getT1(), pageQuery, page.getT2()));
    }

    public Mono<UnreadCountResponse> countUnread(String userId) {
        return notificationRepository.countInbox(userId, true).map(UnreadCountResponse::new);
    }

    public Mono<NotificationResponse> markRead(String userId, String notificationId) {
        return notificationRepository.markRead(notificationId, userId, clock.instant())
                .switchIfEmpty(Mono.error(() -> new NotificationNotFoundException(notificationId)))
                .map(NotificationMapper::toResponse);
    }

    public Mono<MarkAllReadResponse> markAllRead(String userId) {
        return notificationRepository.markAllRead(userId, clock.instant()).map(MarkAllReadResponse::new);
    }
}
