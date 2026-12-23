package com.shopmcp.notification.service;

import com.shopmcp.notification.client.UserClient;
import com.shopmcp.notification.client.email.EmailMasker;
import com.shopmcp.notification.client.email.EmailMessage;
import com.shopmcp.notification.client.email.EmailSendResult;
import com.shopmcp.notification.client.email.EmailSender;
import com.shopmcp.notification.config.EmailProperties;
import com.shopmcp.notification.config.NotificationProperties;
import com.shopmcp.notification.dto.request.SendNotificationRequest;
import com.shopmcp.notification.dto.response.NotificationAcceptedResponse;
import com.shopmcp.notification.entity.EmailLog;
import com.shopmcp.notification.entity.EmailStatus;
import com.shopmcp.notification.entity.Notification;
import com.shopmcp.notification.entity.NotificationChannel;
import com.shopmcp.notification.entity.RecipientType;
import com.shopmcp.notification.exception.DownstreamTimeoutException;
import com.shopmcp.notification.exception.DownstreamUnavailableException;
import com.shopmcp.notification.exception.ErrorCode;
import com.shopmcp.notification.exception.ShopException;
import com.shopmcp.notification.repository.EmailLogRepository;
import com.shopmcp.notification.repository.NotificationRepository;
import com.shopmcp.notification.web.CorrelationId;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.util.context.Context;

@Service
public class NotificationDispatchService {

    public static final int ACCEPTED_PER_REQUEST = 1;
    static final String METRIC_ACCEPTED = "notifications.accepted";
    static final String METRIC_CREATED = "notifications.created";
    static final String METRIC_DISPATCH_FAILED = "notifications.dispatch.failed";
    static final String METRIC_EMAILS = "emails";
    static final String TAG_TYPE = "type";
    static final String TAG_REASON = "reason";
    static final String TAG_STATUS = "status";
    static final String REASON_USER = "user";
    static final String REASON_VENDOR = "vendor";
    static final String REASON_TIMEOUT = "timeout";
    static final String REASON_INTERNAL = "internal";
    static final String REASON_IN_APP = "in_app";
    static final String REASON_EMAIL_LOG = "email_log";
    static final int MAX_ERROR_LENGTH = 500;
    private static final String REASON_SEPARATOR = ": ";
    private static final Logger log = LoggerFactory.getLogger(NotificationDispatchService.class);

    private final RecipientResolver recipientResolver;
    private final NotificationTemplateRegistry templates;
    private final NotificationRepository notificationRepository;
    private final EmailLogRepository emailLogRepository;
    private final EmailSender emailSender;
    private final PushDispatcher pushDispatcher;
    private final NotificationProperties properties;
    private final EmailProperties emailProperties;
    private final MeterRegistry meterRegistry;
    private final Clock clock;

    public NotificationDispatchService(RecipientResolver recipientResolver, NotificationTemplateRegistry templates,
                                       NotificationRepository notificationRepository,
                                       EmailLogRepository emailLogRepository, EmailSender emailSender,
                                       PushDispatcher pushDispatcher, NotificationProperties properties,
                                       EmailProperties emailProperties,
                                       MeterRegistry meterRegistry, Clock clock) {
        this.recipientResolver = recipientResolver;
        this.templates = templates;
        this.notificationRepository = notificationRepository;
        this.emailLogRepository = emailLogRepository;
        this.emailSender = emailSender;
        this.pushDispatcher = pushDispatcher;
        this.properties = properties;
        this.emailProperties = emailProperties;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
    }

    public Mono<NotificationAcceptedResponse> accept(SendNotificationRequest request) {
        return Mono.deferContextual(context -> {
            Optional<String> correlationId = CorrelationId.from(context);
            meterRegistry.counter(METRIC_ACCEPTED, TAG_TYPE, request.type().name()).increment();
            log.atInfo().setMessage("Notification accepted")
                    .addKeyValue("type", request.type())
                    .addKeyValue("recipientType", request.recipientType())
                    .log();
            process(request)
                    .timeout(properties.processingTimeout())
                    .subscribeOn(Schedulers.boundedElastic())
                    .contextWrite(correlationId.map(id -> Context.of(CorrelationId.CONTEXT_KEY, id))
                            .orElseGet(Context::empty))
                    .subscribe(result -> logCompleted(request, result),
                            error -> recordDispatchFailure(request, correlationId, error));
            return Mono.just(new NotificationAcceptedResponse(ACCEPTED_PER_REQUEST));
        });
    }

    Mono<DispatchResult> process(SendNotificationRequest request) {
        return Mono.defer(() -> {
            NotificationContent content = templates.content(request.type(), request.title(), request.message());
            return recipientResolver.resolve(request.recipientType(), request.recipientId())
                    .flatMap(recipients -> recipients.isEmpty()
                            ? unresolved(request)
                            : deliver(request, content, recipients));
        });
    }

    private Mono<DispatchResult> deliver(SendNotificationRequest request, NotificationContent content,
                                         List<Recipient> recipients) {
        return storeInApp(request, content, recipients)
                .flatMap(stored -> Mono.zip(sendEmails(request, content, recipients), pushDispatcher.push(stored))
                        .map(sent -> new DispatchResult(recipients.size(), stored.size(),
                                count(sent.getT1(), EmailStatus.SENT_MOCK), count(sent.getT1(), EmailStatus.FAILED),
                                sent.getT2().sent(), sent.getT2().failed())));
    }

    private Mono<List<Notification>> storeInApp(SendNotificationRequest request, NotificationContent content,
                                     List<Recipient> recipients) {
        if (!request.wants(NotificationChannel.IN_APP)) {
            return Mono.just(List.of());
        }
        Instant now = clock.instant();
        List<Notification> notifications = recipients.stream()
                .map(recipient -> Notification.create(recipient.userId(), request.type(), content.title(),
                        content.message(), request.referenceType(), request.referenceId(), now))
                .toList();
        return notificationRepository.saveAll(notifications)
                .doOnNext(stored -> {
                    meterRegistry.counter(METRIC_CREATED, TAG_TYPE, request.type().name()).increment(stored);
                    log.atInfo().setMessage("Notifications stored")
                            .addKeyValue("type", request.type())
                            .addKeyValue("count", stored)
                            .log();
                })
                .thenReturn(notifications)
                .onErrorResume(error -> {
                    meterRegistry.counter(METRIC_DISPATCH_FAILED, TAG_REASON, REASON_IN_APP).increment();
                    log.atWarn().setMessage("In-app notifications not stored")
                            .addKeyValue("type", request.type())
                            .addKeyValue("recipients", recipients.size())
                            .setCause(error)
                            .log();
                    return Mono.just(List.<Notification>of());
                });
    }

    private Mono<List<EmailStatus>> sendEmails(SendNotificationRequest request, NotificationContent content,
                                               List<Recipient> recipients) {
        if (!request.wants(NotificationChannel.EMAIL)) {
            return Mono.just(List.of());
        }
        return Flux.fromIterable(recipients)
                .flatMap(recipient -> sendEmail(recipient, content), properties.emailConcurrency())
                .collectList();
    }

    private Mono<EmailStatus> sendEmail(Recipient recipient, NotificationContent content) {
        return recipientResolver.withEmail(recipient)
                .flatMap(resolved -> resolved.isDisabled() ? skipDisabled(resolved) : deliverEmail(resolved, content))
                .onErrorResume(error -> recordLookupFailure(recipient, content, error));
    }

    private Mono<EmailStatus> deliverEmail(Recipient recipient, NotificationContent content) {
        EmailMessage message = templates.email(recipient, content);
        String maskedTo = recipient.hasEmail() ? EmailMasker.mask(recipient.email()) : null;
        return emailSender.send(message)
                .onErrorResume(error -> Mono.just(EmailSendResult.failed(failureReason(error, null))))
                .flatMap(result -> saveEmailLog(EmailLog.create(recipient.userId(), maskedTo, message.subject(),
                        preview(message.body()), result.status(), truncate(result.error()), clock.instant())));
    }

    private Mono<EmailStatus> recordLookupFailure(Recipient recipient, NotificationContent content, Throwable error) {
        String reason = failureReason(error, UserClient.SERVICE_NAME);
        log.atWarn().setMessage("Email recipient lookup failed")
                .addKeyValue("userId", recipient.userId())
                .addKeyValue("reason", reason)
                .log();
        return saveEmailLog(EmailLog.create(recipient.userId(), null, templates.subject(content), null,
                EmailStatus.FAILED, truncate(reason), clock.instant()));
    }

    private Mono<EmailStatus> saveEmailLog(EmailLog emailLog) {
        return emailLogRepository.save(emailLog)
                .map(EmailLog::status)
                .doOnNext(status -> meterRegistry.counter(METRIC_EMAILS, TAG_STATUS, status.name()).increment())
                .onErrorResume(error -> {
                    meterRegistry.counter(METRIC_DISPATCH_FAILED, TAG_REASON, REASON_EMAIL_LOG).increment();
                    log.atWarn().setMessage("Email log not stored")
                            .addKeyValue("userId", emailLog.userId())
                            .addKeyValue("status", emailLog.status())
                            .setCause(error)
                            .log();
                    return Mono.empty();
                });
    }

    private Mono<EmailStatus> skipDisabled(Recipient recipient) {
        log.atInfo().setMessage("Email skipped for disabled user")
                .addKeyValue("userId", recipient.userId())
                .log();
        return Mono.empty();
    }

    private Mono<DispatchResult> unresolved(SendNotificationRequest request) {
        String message = request.recipientType() == RecipientType.ADMINS
                ? "No admins to notify"
                : "Recipient not resolved";
        log.atWarn().setMessage(message)
                .addKeyValue("type", request.type())
                .addKeyValue("recipientType", request.recipientType())
                .addKeyValue("recipientId", request.recipientId())
                .log();
        return Mono.just(DispatchResult.unresolved());
    }

    private void logCompleted(SendNotificationRequest request, DispatchResult result) {
        log.atDebug().setMessage("Notification dispatched")
                .addKeyValue("type", request.type())
                .addKeyValue("recipients", result.recipients())
                .addKeyValue("stored", result.stored())
                .addKeyValue("emailsSent", result.emailsSent())
                .addKeyValue("emailsFailed", result.emailsFailed())
                .addKeyValue("pushSent", result.pushSent())
                .addKeyValue("pushFailed", result.pushFailed())
                .log();
    }

    private void recordDispatchFailure(SendNotificationRequest request, Optional<String> correlationId,
                                       Throwable error) {
        String reason = dispatchFailureReason(request.recipientType(), error);
        meterRegistry.counter(METRIC_DISPATCH_FAILED, TAG_REASON, reason).increment();
        log.atWarn().setMessage("Notification dispatch failed")
                .addKeyValue("type", request.type())
                .addKeyValue("recipientType", request.recipientType())
                .addKeyValue("reason", reason)
                .addKeyValue(CorrelationId.MDC_KEY, correlationId.orElse(null))
                .setCause(error)
                .log();
    }

    static String dispatchFailureReason(RecipientType recipientType, Throwable error) {
        if (error instanceof TimeoutException) {
            return REASON_TIMEOUT;
        }
        return switch (recipientType) {
            case VENDOR -> REASON_VENDOR;
            case ADMINS -> REASON_USER;
            case USER -> REASON_INTERNAL;
        };
    }

    static String failureReason(Throwable error, String service) {
        return switch (error) {
            case DownstreamTimeoutException timeout -> withService(timeout.getCode(), service);
            case DownstreamUnavailableException unavailable -> withService(unavailable.getCode(), service);
            case ShopException shop -> shop.getCode();
            default -> ErrorCode.INTERNAL_ERROR.name();
        };
    }

    private static String withService(String code, String service) {
        return service == null ? code : code + REASON_SEPARATOR + service;
    }

    private String preview(String body) {
        return body.length() <= emailProperties.previewLength()
                ? body
                : body.substring(0, emailProperties.previewLength());
    }

    private static String truncate(String error) {
        return error == null || error.length() <= MAX_ERROR_LENGTH ? error : error.substring(0, MAX_ERROR_LENGTH);
    }

    private static int count(List<EmailStatus> statuses, EmailStatus status) {
        return (int) statuses.stream().filter(status::equals).count();
    }
}
