package com.fabpulse.simulator;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fabpulse.simulator.EquipmentEvent.Status;
import com.fabpulse.simulator.EquipmentEvent.Type;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 讓全部設備定期回報，並依指令加入測試情境。
 *
 * <p>
 * 除了事件 ID 與時間，內容都是固定的規則，沒有隨機成分，展示時每次結果相同。排程與手動觸發會在不同執行緒，所以方法都要同步。
 */
@Component
class EquipmentSimulator {

	private static final Logger log = LoggerFactory.getLogger(EquipmentSimulator.class);

	private static final int DUPLICATES = 3;

	private static final int FLAPS = 5;

	private static final double DRIFT_PER_READING = 0.5;

	private static final Map<String, Object> VACUUM_ALARM = Map.of("alarmCode", "VACUUM_LOW", "message",
			"Vacuum pressure below threshold");

	/** 等後端的紀錄接手批次，超過這段時間還連不上就先投入新的，連上後再接手。 */
	private static final Duration RESUME_TIMEOUT = Duration.ofMinutes(1);

	private final SimulatorProperties properties;

	private final EventPublisher publisher;

	private final DispatchClient dispatchClient;

	private final Clock clock;

	private final Map<String, SimulatedEquipment> fleet = new LinkedHashMap<>();

	private final LotFlow lotFlow;

	/** 第一次回報的時間；還沒開始是 null。 */
	private Instant startedAt;

	private boolean resumed;

	private long tick;

	EquipmentSimulator(SimulatorProperties properties, EventPublisher publisher, DispatchClient dispatchClient,
			Clock clock) {
		this.properties = properties;
		this.publisher = publisher;
		this.dispatchClient = dispatchClient;
		this.clock = clock;
		properties.equipment().forEach(item -> fleet.put(item.id(), new SimulatedEquipment(item.id(), item.line())));
		this.lotFlow = new LotFlow(properties.lots(), this::reportLot, clock.instant());
		require(properties.targetEquipment());
	}

	/** Broker 中斷時不產生事件，相當於設備暫時無法回報。 */
	@Scheduled(fixedRateString = "${simulator.interval}")
	synchronized void tick() {
		if (!publisher.isConnected()) {
			return;
		}
		if (startedAt == null) {
			startedAt = clock.instant();
			fleet.values().forEach(equipment -> publish(equipment, Type.STATUS_CHANGED, Map.of()));
			trigger(properties.scenario(), properties.targetEquipment());
			return;
		}
		tick++;
		fleet.values().stream().filter(SimulatedEquipment::isConnected).forEach(this::report);
		if (tick % properties.statusChangeEvery() == 0) {
			idleNextEquipment();
		}
	}

	/** 批次的進度比設備回報更新得快，縮短後的加工時間才準。 */
	@Scheduled(fixedRateString = "${simulator.lots.tick}")
	synchronized void moveLots() {
		if (startedAt == null || !publisher.isConnected()) {
			return;
		}
		Instant now = clock.instant();
		DispatchInfo info = dispatchClient.info();
		if (!resumed) {
			if (info.isLoaded()) {
				lotFlow.resume(fleet.values(), info.inProcessLots(), now);
				resumed = true;
			}
			else if (now.isBefore(startedAt.plus(RESUME_TIMEOUT))) {
				return;
			}
		}
		lotFlow.tick(fleet.values(), info, now);
	}

	synchronized void trigger(Scenario scenario, String equipmentId) {
		SimulatedEquipment target = require(equipmentId);
		log.info("Scenario {} on {}", scenario.slug(), equipmentId);
		switch (scenario) {
			case NORMAL_OPERATION -> fleet.values().forEach(this::recover);
			case EQUIPMENT_DOWN -> stop(target);
			case EQUIPMENT_DISCONNECTED -> target.setConnected(false);
			case DUPLICATE_EVENT -> sendDuplicates(target);
			case DELAYED_EVENT -> publisher.publish(
					target.pastEvent(Type.HEARTBEAT, clock.instant().minus(properties.eventDelay()), Map.of()));
			case OUT_OF_ORDER_EVENT -> sendOutOfOrder(target);
			case RAPID_STATE_FLAPPING -> flap(target);
			case INVALID_PAYLOAD -> sendInvalidPayloads(target);
			case PROCESS_DRIFT -> target.setDrifting(true);
			case WRONG_RECIPE -> lotFlow.useWrongRecipeOn(target.id());
			case QUEUE_TIME_EXCEEDED -> lotFlow.strandNextCleanedLot();
			case PROCESS_OVERTIME -> lotFlow.delayNextTrackOut();
		}
	}

	private void report(SimulatedEquipment equipment) {
		if (tick % properties.metricEvery() == 0) {
			publish(equipment, Type.METRIC_REPORTED, metrics(equipment));
		}
		else {
			publish(equipment, Type.HEARTBEAT, Map.of());
		}
	}

	/** 運轉時溫度與壓力緩慢起伏，停止時降到固定值。 */
	private Map<String, Object> metrics(SimulatedEquipment equipment) {
		if (equipment.status() != Status.RUN) {
			return Map.of("temperature", 25.0, "pressure", 101.3);
		}
		double wave = Math.sin(tick / 10.0 + equipment.id().hashCode() % 10);
		return Map.of("temperature",
				round(65 + 3 * wave + equipment.nextTemperatureOffset(DRIFT_PER_READING)), "pressure", round(12 + wave));
	}

	/** 上一台恢復運轉，換下一台待機；停機、失聯或正在加工的設備不變。 */
	private void idleNextEquipment() {
		List<SimulatedEquipment> equipment = List.copyOf(fleet.values());
		int turn = (int) ((tick / properties.statusChangeEvery() - 1) % equipment.size());
		SimulatedEquipment next = equipment.get(turn);
		equipment.stream()
			.filter(item -> item.isConnected() && item.status() == Status.IDLE)
			.forEach(item -> changeStatus(item, Status.RUN, Map.of()));
		if (next.isConnected() && next.status() == Status.RUN && !lotFlow.isOccupied(next)) {
			changeStatus(next, Status.IDLE, Map.of());
		}
	}

	private void recover(SimulatedEquipment equipment) {
		equipment.setConnected(true);
		equipment.setDrifting(false);
		if (equipment.status() == Status.DOWN) {
			publish(equipment, Type.ALARM_CLEARED, Map.of("alarmCode", VACUUM_ALARM.get("alarmCode")));
			changeStatus(equipment, Status.RUN, Map.of());
		}
	}

	private void stop(SimulatedEquipment equipment) {
		equipment.setConnected(true);
		changeStatus(equipment, Status.DOWN, VACUUM_ALARM);
		publish(equipment, Type.ALARM_RAISED, VACUUM_ALARM);
	}

	private void sendDuplicates(SimulatedEquipment equipment) {
		EquipmentEvent event = equipment.event(Type.HEARTBEAT, clock.instant(), Map.of());
		for (int i = 0; i < DUPLICATES; i++) {
			publisher.publish(event);
		}
	}

	private void sendOutOfOrder(SimulatedEquipment equipment) {
		Instant now = clock.instant();
		equipment.changeStatus(Status.IDLE);
		EquipmentEvent older = equipment.event(Type.STATUS_CHANGED, now.minusSeconds(1), Map.of());
		equipment.changeStatus(Status.RUN);
		EquipmentEvent newer = equipment.event(Type.STATUS_CHANGED, now, Map.of());
		publisher.publish(newer);
		publisher.publish(older);
	}

	private void flap(SimulatedEquipment equipment) {
		for (int i = 0; i < FLAPS; i++) {
			changeStatus(equipment, Status.DOWN, VACUUM_ALARM);
			changeStatus(equipment, Status.RUN, Map.of());
		}
	}

	private void sendInvalidPayloads(SimulatedEquipment equipment) {
		String topic = EquipmentEvent.topic(equipment.lineId(), equipment.id());
		publisher.publishRaw(topic, "{ this is not json");
		publisher.publishRaw(topic, "{\"equipmentId\":\"%s\",\"lineId\":\"%s\"}".formatted(equipment.id(),
				equipment.lineId()));
		publisher.publishRaw(topic, "{\"eventId\":\"evt-invalid\",\"status\":\"BROKEN\"}");
		publisher.publish(new SimulatedEquipment("GHOST-99", equipment.lineId()).event(Type.HEARTBEAT, clock.instant(),
				Map.of()));
	}

	/** 待機的設備收到批次就開始運轉。 */
	private void reportLot(SimulatedEquipment equipment, Type type, Map<String, Object> data) {
		if (equipment.status() == Status.IDLE) {
			changeStatus(equipment, Status.RUN, Map.of());
		}
		publish(equipment, type, data);
	}

	private void changeStatus(SimulatedEquipment equipment, Status status, Map<String, Object> data) {
		equipment.changeStatus(status);
		publish(equipment, Type.STATUS_CHANGED, data);
	}

	private void publish(SimulatedEquipment equipment, Type type, Map<String, Object> data) {
		publisher.publish(equipment.event(type, clock.instant(), data));
	}

	private SimulatedEquipment require(String equipmentId) {
		SimulatedEquipment equipment = fleet.get(equipmentId);
		if (equipment == null) {
			throw new IllegalArgumentException("沒有模擬設備 " + equipmentId);
		}
		return equipment;
	}

	private static double round(double value) {
		return Math.round(value * 10) / 10.0;
	}

}
