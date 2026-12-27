package io.github.rochona.deliveryworker.notification.service;


import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
@SpringBootTest(
        classes = SmtpEmailSenderIntegrationTest.MailTestConfiguration.class,
        properties = {
                "spring.mail.host=localhost",
                "spring.mail.port=1025",
                "spring.mail.properties.mail.smtp.auth=false",
                "spring.mail.properties.mail.smtp.starttls.enable=false",
                "notification.rabbitmq.listener.enabled=false"
        }
)
class SmtpEmailSenderIntegrationTest {

    private static final String MAILPIT_API_URL = "http://localhost:8025";
    private static final String RECIPIENT = "integration-test@example.com";



    @Autowired
    private EmailSender emailSender;

    private final RestClient mailpitClient = RestClient.create(MAILPIT_API_URL);

    @Test
    void shouldSendEmailToMailpit() {
        String subject = "Worker SMTP Integration Test - " + UUID.randomUUID();

        // 1. Send email through actual SMTP adapter
        emailSender.sendEmail(
                RECIPIENT,
                subject,
                "This is a plain-text integration test.",
                "<h1>SMTP Integration Test</h1>"
        );

        // 2. Search mailpit for this specific email
        String query = "to:" + RECIPIENT + " subject:\"" + subject + "\"";

        JsonNode response = mailpitClient.get().uri(
                uriBuilder -> uriBuilder
                        .path("/api/v1/search")
                        .queryParam("query", query)
                        .build())
                .retrieve()
                .body(JsonNode.class);


        // 3. Verify the captured email

        assertNotNull(response);
        assertTrue(response.path("total").asInt() > 0);

        JsonNode messages = response.path("messages");

        boolean matchingEmailFound = false;

        for(JsonNode message : messages){
            String actualSubject = message.path("Subject").asText();
            String actualRecipient = message.path("To")
                    .get(0)
                    .path("Address")
                    .asText();

            if(subject.equals(actualSubject) && RECIPIENT.equals(actualRecipient)){
                matchingEmailFound = true;
                break;
            }
        }

        assertTrue(matchingEmailFound, "Expected email was not found in Mailpit");
    }

    @TestConfiguration
    @ImportAutoConfiguration(
            org.springframework.boot.mail.autoconfigure.MailSenderAutoConfiguration.class
    )
    @Import(SmtpEmailSender.class)
    static class MailTestConfiguration {
    }
}

