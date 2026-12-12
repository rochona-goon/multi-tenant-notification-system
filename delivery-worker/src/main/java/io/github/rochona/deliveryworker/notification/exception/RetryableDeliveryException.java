package io.github.rochona.deliveryworker.notification.exception;

public class RetryableDeliveryException extends RuntimeException {
    public RetryableDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
