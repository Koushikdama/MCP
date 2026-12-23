package com.shopmcp.notification.entity;

import com.shopmcp.notification.util.Ids;
import java.time.Instant;

public record EmailLog(String id,
                       String userId,
                       String toEmailMasked,
                       String subject,
                       String bodyPreview,
                       EmailStatus status,
                       String error,
                       Instant createdAt) {

    public static EmailLog create(String userId, String toEmailMasked, String subject, String bodyPreview,
                                  EmailStatus status, String error, Instant createdAt) {
        return new EmailLog(Ids.newId(), userId, toEmailMasked, subject, bodyPreview, status, error, createdAt);
    }
}
