package io.github.rochona.deliveryworker.notification.service;


import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.Multipart;
import jakarta.mail.BodyPart;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;
        import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SmtpEmailSenderTest {

    @Mock
    private JavaMailSender javaMailSender;

    @InjectMocks
    private SmtpEmailSender smtpEmailSender;


    private List<String> extractTextParts(Object content) throws Exception {

        List<String> textParts = new ArrayList<>();

        if (content instanceof String text) {
            textParts.add(text);
        } else if (content instanceof Multipart multipart) {

            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart bodyPart = multipart.getBodyPart(i);

                textParts.addAll(extractTextParts(bodyPart.getContent()));
            }
        }

        return textParts;
    }

    @Test
    void shouldSendEmailWithHtmlAndPlainTextContent() throws Exception {

        MimeMessage mimeMessage = new MimeMessage(
                Session.getInstance(new Properties())
        );

        when(javaMailSender.createMimeMessage())
                .thenReturn(mimeMessage);

        smtpEmailSender.sendEmail(
                "test@example.com",
                "Test Subject",
                "Plain text message",
                "<h1>Hello</h1>"
        );

        verify(javaMailSender).send(mimeMessage);

        assertEquals("Test Subject", mimeMessage.getSubject());
        assertEquals("test@example.com", mimeMessage.getAllRecipients()[0].toString());

        List<String> textParts = extractTextParts(mimeMessage.getContent());

        assertTrue(textParts.stream().anyMatch(text -> text.contains("Plain text message")));
        assertTrue(textParts.stream().anyMatch(text -> text.contains("<h1>Hello</h1>")));

    }

    @Test
    void shouldSendPlainTextEmailWithoutHtmlContent() throws Exception {

        MimeMessage mimeMessage = new MimeMessage(Session.getInstance(new Properties()));

        when(javaMailSender.createMimeMessage())
                .thenReturn(mimeMessage);

        smtpEmailSender.sendEmail(
                "test@example.com",
                "Plain Text Subject",
                "Plain text only",
                null
        );

        verify(javaMailSender).send(mimeMessage);

        assertEquals("Plain Text Subject", mimeMessage.getSubject());

        List<String> textParts = extractTextParts(mimeMessage.getContent());

        assertTrue(textParts.stream().anyMatch(text -> text.contains("Plain text only")));
    }


    @Test
    void shouldPropagateSmtpSendingFailure() throws Exception {

        MimeMessage mimeMessage = new MimeMessage(Session.getInstance(new Properties()));

        when(javaMailSender.createMimeMessage())
                .thenReturn(mimeMessage);

        MailSendException smtpException = new MailSendException("SMTP server unavailable");

        doThrow(smtpException)
                .when(javaMailSender)
                .send(mimeMessage);

        MailSendException exception = assertThrows(
                MailSendException.class,
                () -> smtpEmailSender.sendEmail(
                        "test@example.com",
                        "Test Subject",
                        "Test message",
                        null
                )
        );

        assertEquals("SMTP server unavailable", exception.getMessage());
    }

}
