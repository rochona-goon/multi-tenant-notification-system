package io.github.rochona.deliveryworker.notification.service;

import io.github.rochona.deliveryworker.notification.exception.NonRetryableDeliveryException;
import io.github.rochona.deliveryworker.notification.exception.RetryableDeliveryException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.InternetAddress;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SmtpExceptionClassifierTest {

    private SmtpExceptionClassifier classifier;

    @BeforeEach
    void setUp() {
        classifier = new SmtpExceptionClassifier();
    }


    // ---------------- Test SMTP response codes ---------------->

    @Test
    void shouldClassifySmtp450AsRetryable() throws Exception {

        SMTPAddressFailedException smtpException =
                new SMTPAddressFailedException(
                        new InternetAddress("test@example.com"),
                        "RCPT TO",
                        450,
                        "Temporary mailbox failure"
                );

        RuntimeException result =
                classifier.classify(1L, smtpException);

        assertInstanceOf(RetryableDeliveryException.class, result);
    }


    @Test
    void shouldClassifySmtp550AsNonRetryable() throws Exception {

        SMTPAddressFailedException smtpException =
                new SMTPAddressFailedException(
                        new InternetAddress("test@example.com"),
                        "RCPT TO",
                        550,
                        "Mailbox unavailable"
                );

        RuntimeException result =
                classifier.classify(1L, smtpException);

        assertInstanceOf(NonRetryableDeliveryException.class, result);
    }



    // ------------------ Test network failures -------------------->

    @Test
    void shouldClassifyConnectionRefusedAsRetryable() {

        RuntimeException result =
                classifier.classify(
                        1L,
                        new ConnectException("Connection refused")
                );

        assertInstanceOf(RetryableDeliveryException.class, result);
    }

    @Test
    void shouldClassifySocketTimeoutAsRetryable() {

        RuntimeException result =
                classifier.classify(
                        1L,
                        new SocketTimeoutException("Connection timed out")
                );

        assertInstanceOf(RetryableDeliveryException.class, result);
    }




    // ------------- Test SMTP errors wrapped by Spring's MailSendException --------------->
    // JavaMailSenderImpl reports per-message SMTP failures as MailSendException(Map),
    // which has no cause. These tests use the real Spring exception, not just the Angus ones.

    @Test
    void shouldClassifyTemporarySmtpFailureInsideMailSendExceptionAsRetryable() throws Exception {

        MailSendException mailSendException = mailSendExceptionWithSmtpCode(450);

        // Documents the Spring behaviour that the classifier has to cope with.
        assertNull(mailSendException.getCause());

        RuntimeException result =
                classifier.classify(1L, mailSendException);

        assertInstanceOf(RetryableDeliveryException.class, result);
    }

    @Test
    void shouldClassifyPermanentSmtpFailureInsideMailSendExceptionAsNonRetryable() throws Exception {

        RuntimeException result =
                classifier.classify(1L, mailSendExceptionWithSmtpCode(550));

        assertInstanceOf(NonRetryableDeliveryException.class, result);
    }

    @Test
    void shouldClassifyConnectionFailureInsideMailSendExceptionAsRetryable() {

        Map<Object, Exception> failedMessages = new LinkedHashMap<>();
        failedMessages.put(new SimpleMailMessage(), new ConnectException("Connection refused"));

        MailSendException mailSendException = new MailSendException(
                "Mail server connection failed",
                new ConnectException("Connection refused"),
                failedMessages
        );

        RuntimeException result =
                classifier.classify(1L, mailSendException);

        assertInstanceOf(RetryableDeliveryException.class, result);
    }

    @Test
    void shouldClassifyMailSendExceptionWithoutSmtpDetailsAsNonRetryable() {

        Map<Object, Exception> failedMessages = new LinkedHashMap<>();
        failedMessages.put(new SimpleMailMessage(), new IllegalStateException("Something else"));

        RuntimeException result =
                classifier.classify(1L, new MailSendException(failedMessages));

        assertInstanceOf(NonRetryableDeliveryException.class, result);
    }

    @Test
    void shouldNotLoopForeverOnCyclicCauseChain() {

        RuntimeException first = new RuntimeException("first");
        RuntimeException second = new RuntimeException("second", first);
        first.initCause(second);

        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            RuntimeException result = classifier.classify(1L, first);

            assertInstanceOf(NonRetryableDeliveryException.class, result);
        });
    }

    private MailSendException mailSendExceptionWithSmtpCode(int smtpCode) throws Exception {

        SMTPAddressFailedException addressFailure = new SMTPAddressFailedException(
                new InternetAddress("test@example.com"),
                "RCPT TO",
                smtpCode,
                "SMTP rejected the recipient"
        );

        SendFailedException sendFailure = new SendFailedException("Invalid Addresses", addressFailure);

        Map<Object, Exception> failedMessages = new LinkedHashMap<>();
        failedMessages.put(new SimpleMailMessage(), sendFailure);

        return new MailSendException(failedMessages);
    }



    // ------------- Test authentication and unknown failures --------------->

    @Test
    void shouldClassifyAuthenticationFailureAsNonRetryable() {

        RuntimeException result =
                classifier.classify(
                        1L,
                        new MailAuthenticationException("Authentication failed")
                );

        assertInstanceOf(NonRetryableDeliveryException.class, result);
    }

    @Test
    void shouldClassifyUnknownExceptionAsNonRetryable() {

        RuntimeException result =
                classifier.classify(
                        1L,
                        new RuntimeException("Unknown failure")
                );

        assertInstanceOf(NonRetryableDeliveryException.class, result);
    }

}