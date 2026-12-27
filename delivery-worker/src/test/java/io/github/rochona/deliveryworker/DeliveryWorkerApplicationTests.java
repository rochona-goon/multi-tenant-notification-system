package io.github.rochona.deliveryworker;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest(properties = "notification.rabbitmq.listener.enabled=false")
class DeliveryWorkerApplicationTests {

	@Test
	void contextLoads() {
	}

}
