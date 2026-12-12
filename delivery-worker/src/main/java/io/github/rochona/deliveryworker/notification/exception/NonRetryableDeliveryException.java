package io.github.rochona.deliveryworker.notification.exception;

public class NonRetryableDeliveryException extends RuntimeException {
    public NonRetryableDeliveryException(String message) {
        super(message);
    }

    public NonRetryableDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
