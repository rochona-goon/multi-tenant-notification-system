package io.github.rochona.deliveryworker.notification.service;

import io.github.rochona.deliveryworker.notification.exception.NonRetryableDeliveryException;
import io.github.rochona.deliveryworker.notification.exception.RetryableDeliveryException;

import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.stereotype.Component;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

@Component
public class SmtpExceptionClassifier {

    public RuntimeException classify(Long notificationId, Throwable exception) {

        // Spring's JavaMailSenderImpl wraps per-message SMTP errors in a MailSendException
        // that has no cause, so they are collected explicitly here.
        List<Throwable> failures = collectFailures(exception);

        if (hasCause(failures, MailAuthenticationException.class)) {
            return new NonRetryableDeliveryException(
                    "SMTP authentication failed for notification: " + notificationId,
                    exception
            );
        }

        Integer smtpResponseCode = findSmtpResponseCode(failures);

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

        if (hasCause(failures, ConnectException.class)
                || hasCause(failures, SocketTimeoutException.class)) {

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

    private Integer findSmtpResponseCode(List<Throwable> failures) {

        for (Throwable failure : failures) {

            if (failure instanceof SMTPAddressFailedException smtpException) {
                return smtpException.getReturnCode();
            }

            if (failure instanceof SMTPSendFailedException smtpException) {
                return smtpException.getReturnCode();
            }
        }

        return null;
    }

    private boolean hasCause(List<Throwable> failures, Class<? extends Throwable> exceptionType) {

        return failures.stream().anyMatch(exceptionType::isInstance);
    }

    /**
     * Flattens an exception into every throwable that may explain the failure: the cause
     * chain, plus the per-message exceptions held by any MailSendException.
     */
    private List<Throwable> collectFailures(Throwable root) {

        List<Throwable> failures = new ArrayList<>();
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());

        collectFailures(root, failures, visited);

        return failures;
    }

    private void collectFailures(Throwable start, List<Throwable> failures, Set<Throwable> visited) {

        Throwable current = start;

        // "visited" protects against cyclic cause chains.
        while (current != null && visited.add(current)) {

            failures.add(current);

            if (current instanceof MailSendException mailSendException) {
                for (Exception failedMessage : mailSendException.getFailedMessages().values()) {
                    collectFailures(failedMessage, failures, visited);
                }
            }

            current = current.getCause();
        }
    }
}