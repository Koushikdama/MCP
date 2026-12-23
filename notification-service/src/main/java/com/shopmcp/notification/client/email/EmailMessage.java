package com.shopmcp.notification.client.email;

public record EmailMessage(String from, String to, String subject, String body) {
}
