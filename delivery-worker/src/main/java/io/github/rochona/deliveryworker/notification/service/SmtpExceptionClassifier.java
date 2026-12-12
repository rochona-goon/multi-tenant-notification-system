package io.github.rochona.deliveryworker.notification.service;

import io.github.rochona.deliveryworker.notification.exception.NonRetryableDeliveryException;
import io.github.rochona.deliveryworker.notification.exception.RetryableDeliveryException;

import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.stereotype.Component;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

@Component
public class SmtpExceptionClassifier {

    public RuntimeException classify(Long notificationId, Throwable exception) {

        if (hasCause(exception, MailAuthenticationException.class)) {
            return new NonRetryableDeliveryException(
                    "SMTP authentication failed for notification: " + notificationId,
                    exception
            );
        }

        Integer smtpResponseCode = findSmtpResponseCode(exception);

        if (smtpResponseCode != null) {

            if (smtpResponseCode >= 400 && smtpResponseCode < 500) {
                return new RetryableDeliveryException(
                        "Temporary SMTP failure. Response code: " + smtpResponseCode,
                        exception
                );
            }

            return new NonRetryableDeliveryException(
                    "Permanent SMTP failure. Response code: " + smtpResponseCode,
                    exception
            );
        }

        if (hasCause(exception, ConnectException.class)
                || hasCause(exception, SocketTimeoutException.class)) {

            return new RetryableDeliveryException(
                    "Temporary SMTP network failure for notification: " + notificationId,
                    exception
            );
        }

        return new NonRetryableDeliveryException(
                "Unclassified email delivery failure for notification: " + notificationId,
                exception
        );
    }

    private Integer findSmtpResponseCode(Throwable exception) {

        Throwable current = exception;

        while (current != null) {

            if (current instanceof SMTPAddressFailedException smtpException) {
                return smtpException.getReturnCode();
            }

            if (current instanceof SMTPSendFailedException smtpException) {
                return smtpException.getReturnCode();
            }

            current = current.getCause();
        }

        return null;
    }

    private boolean hasCause(
            Throwable exception,
            Class<? extends Throwable> exceptionType
    ) {

        Throwable current = exception;

        while (current != null) {

            if (exceptionType.isInstance(current)) {
                return true;
            }

            current = current.getCause();
        }

        return false;
    }
}
