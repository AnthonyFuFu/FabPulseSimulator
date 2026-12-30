package com.fabpulse.simulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import com.fabpulse.simulator.EquipmentEvent.Status;
import com.fabpulse.simulator.EquipmentEvent.Type;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EquipmentSimulatorTest {

	private static final Instant NOW = Instant.parse("2026-05-15T10:00:00Z");

	private final RecordingPublisher publisher = new RecordingPublisher();

	private final EquipmentSimulator simulator = simulator(Scenario.NORMAL_OPERATION);

	@BeforeEach
	void start() {
		simulator.tick();
	}

	@Test
	void announcesEveryEquipmentOnStart() {
		assertThat(publisher.events).extracting(EquipmentEvent::equipmentId).containsExactly("ETCH-01", "CVD-01");
		assertThat(publisher.events).extracting(EquipmentEvent::eventType).containsOnly(Type.STATUS_CHANGED);
	}

	@Test
	void reportsHeartbeatsMetricsAndGoesIdle() {
		publisher.events.clear();
		for (int i = 0; i < 4; i++) {
			simulator.tick();
		}

		assertThat(ofEquipment("ETCH-01")).extracting(EquipmentEvent::eventType)
			.containsExactly(Type.HEARTBEAT, Type.METRIC_REPORTED, Type.HEARTBEAT, Type.METRIC_REPORTED,
					Type.STATUS_CHANGED);
		assertThat(ofEquipment("ETCH-01").getLast().status()).isEqualTo(Status.IDLE);
		assertThat(ofEquipment("ETCH-01")).extracting(EquipmentEvent::sequence).isSorted().doesNotHaveDuplicates();
	}

	@Test
	void onlyOneEquipmentIsIdleAtATime() {
		for (int i = 0; i < 8; i++) {
			simulator.tick();
		}

		assertThat(ofEquipment("ETCH-01").getLast().status()).isEqualTo(Status.RUN);
		assertThat(ofEquipment("CVD-01").getLast().status()).isEqualTo(Status.IDLE);
	}

	@Test
	void doesNothingWhileBrokerIsUnavailable() {
		publisher.events.clear();
		publisher.connected = false;

		simulator.tick();

		assertThat(publisher.events).isEmpty();
	}

	@Test
	void downEquipmentStaysDownUntilNormalOperation() {
		trigger(Scenario.EQUIPMENT_DOWN);
		assertThat(publisher.events).extracting(EquipmentEvent::eventType)
			.containsExactly(Type.STATUS_CHANGED, Type.ALARM_RAISED);
		assertThat(publisher.events).extracting(EquipmentEvent::status).containsOnly(Status.DOWN);

		for (int i = 0; i < 8; i++) {
			simulator.tick();
		}
		assertThat(ofEquipment("ETCH-01").getLast().status()).isEqualTo(Status.DOWN);

		trigger(Scenario.NORMAL_OPERATION);
		assertThat(publisher.events).extracting(EquipmentEvent::eventType)
			.containsExactly(Type.ALARM_CLEARED, Type.STATUS_CHANGED);
		assertThat(publisher.events.getLast().status()).isEqualTo(Status.RUN);
	}

	@Test
	void disconnectedEquipmentStopsReportingWhileOthersContinue() {
		trigger(Scenario.EQUIPMENT_DISCONNECTED);
		simulator.tick();
		assertThat(publisher.events).extracting(EquipmentEvent::equipmentId).containsExactly("CVD-01");

		trigger(Scenario.NORMAL_OPERATION);
		simulator.tick();
		assertThat(ofEquipment("ETCH-01")).isNotEmpty();
	}

	@Test
	void duplicateEventsShareTheSameId() {
		trigger(Scenario.DUPLICATE_EVENT);

		assertThat(publisher.events).hasSize(3);
		assertThat(publisher.events).extracting(EquipmentEvent::eventId).containsOnly(publisher.events.getFirst().eventId());
	}

	@Test
	void delayedEventHappenedInThePast() {
		trigger(Scenario.DELAYED_EVENT);

		assertThat(publisher.events).singleElement()
			.satisfies(event -> assertThat(event.occurredAt()).isEqualTo(NOW.minus(Duration.ofMinutes(10))));
	}

	@Test
	void outOfOrderSendsNewerEventFirst() {
		trigger(Scenario.OUT_OF_ORDER_EVENT);

		EquipmentEvent first = publisher.events.getFirst();
		EquipmentEvent second = publisher.events.getLast();
		assertThat(first.sequence()).isGreaterThan(second.sequence());
		assertThat(first.occurredAt()).isAfter(second.occurredAt());
		assertThat(first.status()).isEqualTo(Status.RUN);
		assertThat(second.status()).isEqualTo(Status.IDLE);
	}

	@Test
	void flappingEndsInRun() {
		trigger(Scenario.RAPID_STATE_FLAPPING);

		assertThat(publisher.events).hasSize(10);
		assertThat(publisher.events.getLast().status()).isEqualTo(Status.RUN);
	}

	@Test
	void invalidPayloadsIncludeUnregisteredEquipment() {
		trigger(Scenario.INVALID_PAYLOAD);

		assertThat(publisher.rawPayloads).hasSize(3);
		assertThat(publisher.events).extracting(EquipmentEvent::equipmentId).containsExactly("GHOST-99");
	}

	@Test
	void driftRaisesTemperatureUntilNormalOperation() {
		trigger(Scenario.PROCESS_DRIFT);
		for (int i = 0; i < 80; i++) {
			simulator.tick();
		}
		assertThat(temperatures()).anyMatch(value -> value > 72);

		trigger(Scenario.NORMAL_OPERATION);
		for (int i = 0; i < 40; i++) {
			simulator.tick();
		}
		assertThat(temperatures()).allMatch(value -> value <= 68);
	}

	@Test
	void rejectsUnknownEquipment() {
		assertThatThrownBy(() -> simulator.trigger(Scenario.EQUIPMENT_DOWN, "NOPE"))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void runsConfiguredScenarioOnStart() {
		publisher.events.clear();

		simulator(Scenario.EQUIPMENT_DOWN).tick();

		assertThat(ofEquipment("ETCH-01").getLast().eventType()).isEqualTo(Type.ALARM_RAISED);
	}

	private void trigger(Scenario scenario) {
		publisher.events.clear();
		simulator.trigger(scenario, "ETCH-01");
	}

	private List<Double> temperatures() {
		return ofEquipment("ETCH-01").stream()
			.filter(event -> event.eventType() == Type.METRIC_REPORTED)
			.map(event -> (Double) event.data().get("temperature"))
			.toList();
	}

	private List<EquipmentEvent> ofEquipment(String id) {
		return publisher.events.stream().filter(event -> event.equipmentId().equals(id)).toList();
	}

	private EquipmentSimulator simulator(Scenario scenario) {
		var properties = new SimulatorProperties(new SimulatorProperties.Mqtt("localhost", 1883, "", ""),
				"http://localhost:8080", Duration.ofSeconds(5), Duration.ofSeconds(2), 2, 4, scenario, "ETCH-01", Duration.ofMinutes(10),
				List.of(new SimulatorProperties.Equipment("ETCH-01", "LINE-01"),
						new SimulatorProperties.Equipment("CVD-01", "LINE-01")),
				new SimulatorProperties.Lots(0, Duration.ofSeconds(1), Duration.ofMinutes(1), Duration.ofMinutes(2), 6, 1, List.of(new SimulatorProperties.Step("ETCH", "ETCH-STI", 116))));
		Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
		return new EquipmentSimulator(properties, publisher, new DispatchClient(properties, clock), clock);
	}

	private static class RecordingPublisher implements EventPublisher {

		private final List<EquipmentEvent> events = new ArrayList<>();

		private final List<String> rawPayloads = new ArrayList<>();

		private boolean connected = true;

		@Override
		public boolean isConnected() {
			return connected;
		}

		@Override
		public void publish(EquipmentEvent event) {
			events.add(event);
		}

		@Override
		public void publishRaw(String topic, String payload) {
			rawPayloads.add(payload);
		}

	}

}
