package io.github.rochona.deliveryworker.notification.service;

import io.github.rochona.deliveryworker.notification.exception.NonRetryableDeliveryException;
import io.github.rochona.deliveryworker.notification.exception.RetryableDeliveryException;
import jakarta.mail.internet.InternetAddress;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailAuthenticationException;

import java.net.ConnectException;
import java.net.SocketTimeoutException;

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