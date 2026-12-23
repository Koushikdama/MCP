package com.shopmcp.notification.client.email;

import com.shopmcp.notification.entity.EmailStatus;

public record EmailSendResult(EmailStatus status, String error) {

    public static EmailSendResult sentMock() {
        return new EmailSendResult(EmailStatus.SENT_MOCK, null);
    }

    public static EmailSendResult failed(String error) {
        return new EmailSendResult(EmailStatus.FAILED, error);
    }
}
