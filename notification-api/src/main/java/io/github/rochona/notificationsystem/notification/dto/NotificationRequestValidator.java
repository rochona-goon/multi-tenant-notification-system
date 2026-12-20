package io.github.rochona.notificationsystem.notification.dto;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import io.github.rochona.notificationsystem.notification.enums.NotificationChannel;

import java.util.EnumSet;
import java.util.Set;

public class NotificationRequestValidator
        implements ConstraintValidator<ValidNotificationRequest, NotificationRequestDTO> {

    // Channels that can actually be delivered today. SMS and PUSH exist in the
    // enum as extension points, but no worker implementation exists for them yet.
    private static final Set<NotificationChannel> SUPPORTED_CHANNELS =
            EnumSet.of(NotificationChannel.EMAIL);

    @Override
    public boolean isValid(
            NotificationRequestDTO request,
            ConstraintValidatorContext context) {

        if (request == null) {
            return true;
        }

        // A null channel is reported by @NotNull on the field itself.
        if (request.getChannel() != null
                && !SUPPORTED_CHANNELS.contains(request.getChannel())) {

            context.disableDefaultConstraintViolation();
            context.buildConstraintViolationWithTemplate(
                            "Channel " + request.getChannel() + " is not supported yet. Supported channels: "
                                    + SUPPORTED_CHANNELS)
                    .addPropertyNode("channel")
                    .addConstraintViolation();
            return false;
        }

        boolean hasTemplateId = request.getTemplateId() != null;
        boolean hasSubject = request.getSubject() != null
                && !request.getSubject().isBlank();
        boolean hasMessage = request.getMessage() != null
                && !request.getMessage().isBlank();

        boolean hasVariables = request.getVariables() != null
                && !request.getVariables().isEmpty();

        if (hasTemplateId) {
            return !hasSubject && !hasMessage;
        }

        return hasSubject && hasMessage && !hasVariables;
    }
}