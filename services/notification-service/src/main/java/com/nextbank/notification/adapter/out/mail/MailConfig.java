package com.nextbank.notification.adapter.out.mail;

import com.nextbank.notification.application.port.EmailSender;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSenderImpl;

@Configuration(proxyBeanMethods = false)
public class MailConfig {

    @Bean
    EmailSender emailSender(JavaMailSenderImpl mail, @Value("${nextbank.notification.from}") String from) {
        return new SmtpEmailSender(mail, from);
    }
}
