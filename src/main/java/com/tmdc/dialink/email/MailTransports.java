package com.tmdc.dialink.email;

import com.tmdc.dialink.config.DeploymentEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

/** The one {@link MailTransport} for {@code dialink.email.provider}. */
@Configuration
class MailTransports {

    private static final Logger log = LoggerFactory.getLogger(MailTransports.class);

    @Bean
    MailTransport mailTransport(EmailProperties properties, DeploymentEnvironment environment,
                                ObjectProvider<JavaMailSender> mailSender) {
        return switch (properties.provider()) {
            case NONE -> message -> log.warn("Email not sent ({}): EMAIL_PROVIDER is none", message.subject());
            case LOG -> {
                if (environment == DeploymentEnvironment.PROD) {
                    throw new IllegalStateException("EMAIL_PROVIDER=log writes links to the log; it is not allowed in prod");
                }
                yield message -> log.info("Email (EMAIL_PROVIDER=log, not sent)\nTo: {}\nSubject: {}\n\n{}",
                        message.to(), message.subject(), message.body());
            }
            case SMTP -> smtp(properties.from(), mailSender.getIfAvailable());
        };
    }

    private static MailTransport smtp(String from, JavaMailSender sender) {
        if (sender == null) {
            throw new IllegalStateException("EMAIL_PROVIDER=smtp needs SMTP_HOST (spring.mail.host)");
        }
        return message -> {
            SimpleMailMessage mail = new SimpleMailMessage();
            mail.setFrom(from);
            mail.setTo(message.to());
            mail.setSubject(message.subject());
            mail.setText(message.body());
            sender.send(mail);
        };
    }
}
