package io.github.rochona.deliveryworker.notification.service;

import io.github.rochona.deliveryworker.notification.enums.AttemptStartStatus;
import io.github.rochona.deliveryworker.notification.enums.DeliveryOutcomeStatus;
import io.github.rochona.deliveryworker.notification.enums.NotificationChannel;
import io.github.rochona.deliveryworker.notification.enums.NotificationStatus;
import io.github.rochona.deliveryworker.notification.exception.NonRetryableDeliveryException;
import io.github.rochona.deliveryworker.notification.model.AttemptStartResult;
import io.github.rochona.deliveryworker.notification.model.Notification;
import io.github.rochona.deliveryworker.notification.repository.NotificationRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Optional;


@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationDeliveryServiceImpl implements NotificationDeliveryService{

    private final NotificationRepository notificationRepository;
    private final NotificationDeliveryStateService notificationDeliveryStateService;
    private final SmtpExceptionClassifier smtpExceptionClassifier;
    private final EmailSender emailSender;

    @Override
    public DeliveryOutcomeStatus deliver(Long notificationId) {

        Optional<Notification> notificationOpt = notificationRepository.findById(notificationId);

        if(notificationOpt.isEmpty())
            return DeliveryOutcomeStatus.NOT_FOUND;

        Notification notification = notificationOpt.get();


        // Guard against duplicate or unnecessary delivery.
        if (notification.getStatus() == NotificationStatus.SUPPRESSED
                || notification.getStatus() == NotificationStatus.SENT) {
            log.info("Skipping notification {} because its status is {}",
                    notificationId, notification.getStatus());

            return DeliveryOutcomeStatus.ALREADY_COMPLETED;
        }

        if (notification.getChannel() != NotificationChannel.EMAIL) {
            throw new NonRetryableDeliveryException(
                    "Unsupported notification channel: " + notification.getChannel());
        }


        AttemptStartResult attemptStartResult =
                notificationDeliveryStateService.startAttempt(notificationId);

        if (attemptStartResult.status() == AttemptStartStatus.NOT_FOUND) {
            log.info("Notification {} was deleted before delivery started", notificationId);

            return DeliveryOutcomeStatus.NOT_FOUND;
        }

        if (attemptStartResult.status() == AttemptStartStatus.ALREADY_PROCESSING) {
            log.info("Skipping notification {} because another worker is processing it", notificationId);

            return DeliveryOutcomeStatus.ALREADY_PROCESSING;
        }

        if (attemptStartResult.status() == AttemptStartStatus.ALREADY_COMPLETED) {
            log.info("Skipping notification {} because delivery is already completed", notificationId);

            return DeliveryOutcomeStatus.ALREADY_COMPLETED;
        }

        if (attemptStartResult.status() == AttemptStartStatus.RETRIES_EXHAUSTED) {
            throw new NonRetryableDeliveryException(
                    "Maximum delivery attempts exhausted for notification: " + notificationId);
        }


        Long attemptId = attemptStartResult.attemptId();


        try {
            String plainText = notification.getMessage();
            String htmlContent = notification.getHtmlMessage();

            emailSender.sendEmail(notification.getRecipient(), notification.getSubject(), plainText, htmlContent);


        } catch (Exception exception) {

            boolean markAsFailed = notificationDeliveryStateService.markAsFailed(
                    attemptId,
                    exception.getMessage() != null ? exception.getMessage() : exception.getClass().getSimpleName()
            );

            if(!markAsFailed){
                return DeliveryOutcomeStatus.STALE_ATTEMPT;
            }

            throw smtpExceptionClassifier.classify(notificationId, exception);
        }

        notificationDeliveryStateService.markAsSuccessful(notificationId, attemptId);

        log.info("Email successfully sent for notification: {}", notificationId);

        return DeliveryOutcomeStatus.DELIVERED;

    }

}
