package com.fabpulse.simulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fabpulse.simulator.DispatchInfo.WaitingLot;
import com.fabpulse.simulator.EquipmentEvent.Type;
import com.fabpulse.simulator.SimulatorProperties.Step;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 用 application.yml 的設定模擬一天的生產，確認正常情況下不會有批次超時或等到超過時限。 */
class ProductionScheduleTest {

	/** 與後端 fabpulse.sql 的 max_queue_minutes 相同。 */
	private static final Duration QUEUE_LIMIT = Duration.ofMinutes(10);

	private static final Set<String> LIMITED_GROUPS = Set.of("FURN", "ETCH");

	private static final Duration PERIOD = Duration.ofHours(24);

	/** 每隔這段時間由人員一次投滿 5 批。 */
	private static final Duration RELEASE_EVERY = Duration.ofMinutes(30);

	private final Map<String, WaitingLot> waiting = new HashMap<>();

	private final Map<String, Instant> startedAt = new HashMap<>();

	private final Map<String, Instant> completedAt = new HashMap<>();

	private final List<String> violations = new ArrayList<>();

	private final List<Duration> releasedCycles = new ArrayList<>();

	private Instant now = Instant.parse("2026-05-15T00:00:00Z");

	private SimulatorProperties properties;

	/** 和真正的查詢一樣，每隔一段時間才更新。 */
	private DispatchInfo info;

	@Test
	void normalProductionStaysWithinTheLimits() {
		new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
			.withUserConfiguration(Config.class)
			.run(context -> properties = context.getBean(SimulatorProperties.class));
		EquipmentSimulator simulator = simulator();
		Instant end = now.plus(PERIOD);
		Map<String, Instant> releasedAt = new HashMap<>();
		for (int tick = 0; now.isBefore(end); tick++) {
			if (tick % RELEASE_EVERY.dividedBy(properties.lots().tick()) == 0) {
				for (int i = 0; i < 5; i++) {
					String lotId = "chip-%d-%d".formatted(tick, i);
					waiting.put(lotId, new WaitingLot(1, true));
					releasedAt.put(lotId, now);
				}
			}
			if (tick % properties.dispatchInterval().dividedBy(properties.lots().tick()) == 0) {
				info = new DispatchInfo(now, Set.of(), Set.of(), Map.copyOf(waiting), Set.of(), List.of());
			}
			if (tick % properties.interval().dividedBy(properties.lots().tick()) == 0) {
				simulator.tick();
			}
			simulator.moveLots();
			now = now.plus(properties.lots().tick());
		}
		completedAt.forEach((key, at) -> {
			String lotId = key.substring(0, key.lastIndexOf(' '));
			if (key.endsWith(" " + properties.lots().route().size()) && releasedAt.containsKey(lotId)) {
				releasedCycles.add(Duration.between(releasedAt.get(lotId), at));
			}
		});

		assertThat(violations).isEmpty();
		assertThat(releasedCycles).hasSizeGreaterThan(60).allMatch(cycle -> cycle.compareTo(Duration.ofMinutes(10)) < 0);
	}

	private EquipmentSimulator simulator() {
		EventPublisher publisher = mock(EventPublisher.class);
		given(publisher.isConnected()).willReturn(true);
		willAnswer(call -> {
			record(call.getArgument(0));
			return null;
		}).given(publisher).publish(any());
		DispatchClient dispatch = mock(DispatchClient.class);
		given(dispatch.info()).willAnswer(call -> info);
		Clock clock = mock(Clock.class);
		given(clock.instant()).willAnswer(call -> now);
		return new EquipmentSimulator(properties, publisher, dispatch, clock);
	}

	private void record(EquipmentEvent event) {
		if (event.eventType() != Type.LOT_STARTED && event.eventType() != Type.LOT_COMPLETED) {
			return;
		}
		String lotId = (String) event.data().get("lotId");
		int stepNo = (int) event.data().get("stepNo");
		Step step = properties.lots().route().get(stepNo - 1);
		if (event.eventType() == Type.LOT_STARTED) {
			waiting.remove(lotId);
			startedAt.put(lotId, now);
			Instant previous = completedAt.get(lotId + " " + (stepNo - 1));
			if (LIMITED_GROUPS.contains(step.group()) && previous != null
					&& Duration.between(previous, now).compareTo(QUEUE_LIMIT) > 0) {
				violations.add("%s 第 %d 步等了 %s".formatted(lotId, stepNo, Duration.between(previous, now)));
			}
			return;
		}
		completedAt.put(lotId + " " + stepNo, now);
		if (lotId.startsWith("chip") && stepNo < properties.lots().route().size()) {
			waiting.put(lotId, new WaitingLot(stepNo + 1, true));
		}
		Duration standard = properties.lots().hourLength().multipliedBy(step.minutes()).dividedBy(60);
		if (Duration.between(startedAt.get(lotId), now).compareTo(standard) > 0) {
			violations.add("%s 第 %d 步加工超時".formatted(lotId, stepNo));
		}
	}

	@EnableConfigurationProperties(SimulatorProperties.class)
	static class Config {

	}

}
