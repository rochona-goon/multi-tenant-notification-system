package io.github.rochona.deliveryworker.notification.enums;

public enum AttemptStartStatus {
    STARTED,
    ALREADY_PROCESSING,
    ALREADY_COMPLETED,
    RETRIES_EXHAUSTED,
    NOT_FOUND
}