package com.nextbank.notification.adapter.out.mail;

import com.nextbank.notification.application.port.EmailSender;
import com.nextbank.notification.domain.Notification;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/** Sends through SMTP (Mailpit locally). The Message-ID is derived from the notification id, so it is stable. */
class SmtpEmailSender implements EmailSender {

    private final JavaMailSenderImpl mail;
    private final String from;

    SmtpEmailSender(JavaMailSenderImpl mail, String from) {
        this.mail = mail;
        this.from = from;
    }

    @Override
    public void send(Notification n) throws EmailDeliveryException {
        try {
            MimeMessage message = new StableIdMessage(mail.getSession(), "<" + n.id() + "@nextbank>");
            message.setFrom(new InternetAddress(from));
            message.setRecipient(MimeMessage.RecipientType.TO, new InternetAddress(n.toAddress()));
            message.setSubject(n.subject(), "UTF-8");
            message.setText(n.body(), "UTF-8");
            mail.send(message);
        } catch (MessagingException | MailException e) {
            throw new EmailDeliveryException("SMTP delivery failed: " + e.getMessage(), e);
        }
    }

    /** JavaMail normally generates a random Message-ID when saving; this keeps ours. */
    private static final class StableIdMessage extends MimeMessage {
        private final String messageId;

        StableIdMessage(Session session, String messageId) {
            super(session);
            this.messageId = messageId;
        }

        @Override
        protected void updateMessageID() throws MessagingException {
            setHeader("Message-ID", messageId);
        }
    }
}
