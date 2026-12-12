package io.github.rochona.deliveryworker.notification.service;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.mail.MailParseException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
@RequiredArgsConstructor
public class SmtpEmailSender implements EmailSender{

    private final JavaMailSender javaMailSender;

    @Override
    public void sendEmail(String recipient, String subject, String plainText, String htmlContent) {

        try {
            MimeMessage mimeMessage = javaMailSender.createMimeMessage();

            MimeMessageHelper helper = new MimeMessageHelper(
                    mimeMessage, true, StandardCharsets.UTF_8.name());

            helper.setTo(recipient);
            helper.setSubject(subject);

            if (htmlContent != null && !htmlContent.isBlank()) {
                helper.setText(
                        plainText != null ? plainText : "",
                        htmlContent
                );
            } else {
                helper.setText(plainText != null ? plainText : "", false);
            }

            javaMailSender.send(mimeMessage);

        } catch (MessagingException exception) {

            throw new MailParseException(
                    "Failed to construct email message",
                    exception
            );
        }

    }
}
