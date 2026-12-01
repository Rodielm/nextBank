package com.nextbank.notification.application.port;

import com.nextbank.notification.domain.Notification;

public interface EmailSender {

    /** Sends one email. The notification id is used as the Message-ID so a rare duplicate is detectable. */
    void send(Notification notification) throws EmailDeliveryException;

    class EmailDeliveryException extends Exception {
        public EmailDeliveryException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
