package io.github.rochona.deliveryworker.notification.service;

import io.github.rochona.deliveryworker.notification.enums.DeliveryOutcomeStatus;

public interface NotificationDeliveryService {
    DeliveryOutcomeStatus deliver(Long notificationId);
}
