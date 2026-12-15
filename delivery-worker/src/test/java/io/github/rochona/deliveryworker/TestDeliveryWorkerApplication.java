package io.github.rochona.deliveryworker;

import org.springframework.boot.SpringApplication;

public class TestDeliveryWorkerApplication {

	public static void main(String[] args) {
		SpringApplication.from(DeliveryWorkerApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
