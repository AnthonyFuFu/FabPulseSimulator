package com.fabpulse.simulator;

import java.util.Arrays;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 手動觸發測試情境；只供展示與測試，不對外公開。 */
@RestController
@RequestMapping("/api/v1/scenarios")
class ScenarioController {

	private final EquipmentSimulator simulator;

	private final EventPublisher publisher;

	private final SimulatorProperties properties;

	ScenarioController(EquipmentSimulator simulator, EventPublisher publisher, SimulatorProperties properties) {
		this.simulator = simulator;
		this.publisher = publisher;
		this.properties = properties;
	}

	@GetMapping
	List<ScenarioInfo> list() {
		return Arrays.stream(Scenario.values())
			.map(scenario -> new ScenarioInfo(scenario.slug(), scenario.description()))
			.toList();
	}

	@PostMapping("/{slug}")
	TriggeredScenario trigger(@PathVariable String slug, @RequestParam(required = false) String equipmentId) {
		Scenario scenario = Scenario.fromSlug(slug)
			.orElseThrow(() -> problem(HttpStatus.NOT_FOUND, "沒有情境 " + slug));
		if (!publisher.isConnected()) {
			throw problem(HttpStatus.SERVICE_UNAVAILABLE, "還沒連上 MQTT Broker，無法送出事件。");
		}
		String target = equipmentId == null ? properties.targetEquipment() : equipmentId;
		try {
			simulator.trigger(scenario, target);
		}
		catch (IllegalArgumentException exception) {
			throw problem(HttpStatus.NOT_FOUND, exception.getMessage());
		}
		return new TriggeredScenario(scenario.slug(), scenario == Scenario.NORMAL_OPERATION ? null : target,
				scenario.description());
	}

	private static ErrorResponseException problem(HttpStatus status, String detail) {
		return new ErrorResponseException(status, ProblemDetail.forStatusAndDetail(status, detail), null);
	}

	record ScenarioInfo(String name, String description) {

	}

	/** equipmentId 為 null 表示套用到全部設備。 */
	record TriggeredScenario(String name, String equipmentId, String description) {

	}

}
