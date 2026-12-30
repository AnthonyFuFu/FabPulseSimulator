package com.fabpulse.simulator;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import com.hivemq.client.mqtt.mqtt5.Mqtt5Client;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class MqttEventPublisher implements EventPublisher {

	private static final Logger log = LoggerFactory.getLogger(MqttEventPublisher.class);

	private final JsonMapper jsonMapper;

	private final Mqtt5AsyncClient client;

	private volatile boolean closing;

	MqttEventPublisher(SimulatorProperties properties, JsonMapper jsonMapper) {
		this.jsonMapper = jsonMapper;
		this.client = createClient(properties.mqtt());
		client.connect();
	}

	@Override
	public boolean isConnected() {
		return client.getState().isConnected();
	}

	@Override
	public void publish(EquipmentEvent event) {
		publishRaw(event.topic(), jsonMapper.writeValueAsString(event));
	}

	@Override
	public void publishRaw(String topic, String payload) {
		client.publishWith()
			.topic(topic)
			.qos(MqttQos.AT_LEAST_ONCE)
			.payload(payload.getBytes(StandardCharsets.UTF_8))
			.send()
			.whenComplete((result, failure) -> {
				if (failure != null) {
					log.warn("Publish to {} failed: {}", topic, failure.toString());
				}
			});
	}

	@PreDestroy
	void close() {
		closing = true;
		if (isConnected()) {
			client.disconnect().orTimeout(5, TimeUnit.SECONDS).exceptionally(failure -> null).join();
		}
	}

	private Mqtt5AsyncClient createClient(SimulatorProperties.Mqtt mqtt) {
		var builder = Mqtt5Client.builder()
			.identifier("fabpulse-simulator-" + UUID.randomUUID())
			.serverHost(mqtt.host())
			.serverPort(mqtt.port())
			.automaticReconnect()
			.initialDelay(1, TimeUnit.SECONDS)
			.maxDelay(10, TimeUnit.SECONDS)
			.applyAutomaticReconnect()
			.addConnectedListener(context -> log.info("MQTT connected to {}", mqtt))
			.addDisconnectedListener(context -> {
				if (!closing) {
					log.warn("MQTT disconnected, reconnecting: {}", context.getCause().toString());
				}
			});
		if (mqtt.hasCredentials()) {
			builder.simpleAuth()
				.username(mqtt.username())
				.password(mqtt.password().getBytes(StandardCharsets.UTF_8))
				.applySimpleAuth();
		}
		return builder.buildAsync();
	}

}
