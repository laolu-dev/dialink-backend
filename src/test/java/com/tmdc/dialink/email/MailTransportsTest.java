package com.tmdc.dialink.email;

import com.tmdc.dialink.config.DeploymentEnvironment;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.javamail.JavaMailSender;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class MailTransportsTest {

    @SuppressWarnings("unchecked")
    private final ObjectProvider<JavaMailSender> noSender = mock(ObjectProvider.class);

    @Test
    void theLogProviderIsRefusedInProdBecauseItWritesLinksToTheLog() {
        assertThatThrownBy(() -> new MailTransports().mailTransport(
                new EmailProperties(EmailProperties.Provider.LOG, null), DeploymentEnvironment.PROD, noSender))
                .isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> new MailTransports().mailTransport(
                new EmailProperties(EmailProperties.Provider.LOG, null), DeploymentEnvironment.DEV, noSender))
                .doesNotThrowAnyException();
    }

    @Test
    void smtpNeedsASenderAddressAndAHost() {
        assertThatThrownBy(() -> new EmailProperties(EmailProperties.Provider.SMTP, " "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MailTransports().mailTransport(
                new EmailProperties(EmailProperties.Provider.SMTP, "Dialink <no-reply@example.com>"),
                DeploymentEnvironment.PROD, noSender))
                .isInstanceOf(IllegalStateException.class);
    }
}
