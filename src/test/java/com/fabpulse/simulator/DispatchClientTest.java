package com.fabpulse.simulator;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fabpulse.simulator.DispatchInfo.InProcessLot;
import com.fabpulse.simulator.DispatchInfo.WaitingLot;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DispatchClientTest {

	private static final Instant NOW = Instant.parse("2026-05-15T10:00:00Z");

	/** 查詢條件 → 後端回傳的項目。 */
	private final Map<String, String> responses = new HashMap<>();

	private HttpServer backend;

	@BeforeEach
	void startBackend() throws Exception {
		backend = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		responses.put("status=APPROVED,IN_USE,QUALIFYING", """
				{"id":1,"equipmentId":"ETCH-03","plannedStart":"2026-05-15T09:00:00Z","status":"IN_USE"},
				{"id":2,"equipmentId":"PVD-02","plannedStart":"2026-05-15T11:00:00Z","status":"APPROVED"}
				""");
		responses.put("status=HOLD", """
				{"lotId":"LOT-1","status":"HOLD","currentStepNo":5,"reworkCount":0}
				""");
		responses.put("status=WAITING,PROCESSING", """
				{"lotId":"LOT-2","status":"WAITING","currentStepNo":4,"reworkCount":1},
				{"lotId":"LOT-3","status":"WAITING","currentStepNo":7,"reworkCount":0,"releasedBy":null},
				{"lotId":"chip","status":"WAITING","currentStepNo":1,"reworkCount":0,"releasedBy":"operator-01"},
				{"lotId":"LOT-4","status":"PROCESSING","currentStepNo":2,"reworkCount":1,"releasedBy":null,"equipmentId":"FURN-01",
				 "stepDueAt":"2026-05-15T10:01:00Z"}
				""");
		responses.put("blocked=true", """
				{"materialLotId":"PR-1","lotCount":3}
				""");
		backend.createContext("/", exchange -> {
			String items = responses.entrySet()
				.stream()
				.filter(entry -> exchange.getRequestURI().getQuery().contains(entry.getKey()))
				.map(Map.Entry::getValue)
				.findFirst()
				.orElseThrow();
			byte[] body = "{\"items\":[%s],\"page\":0}".formatted(items).getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		backend.start();
	}

	@AfterEach
	void stopBackend() {
		backend.stop(0);
	}

	@Test
	void keepsLastResultExceptWaitingLotsWhenBackendStops() {
		var client = new DispatchClient(properties(backend.getAddress().getPort()), Clock.fixed(NOW, ZoneOffset.UTC));
		assertThat(client.info()).isEqualTo(DispatchInfo.EMPTY);

		client.refresh();
		assertThat(client.info())
			.isEqualTo(new DispatchInfo(NOW, Set.of("ETCH-03"), Set.of("LOT-1"),
					Map.of("LOT-2", new WaitingLot(4, false), "chip", new WaitingLot(1, true)), Set.of("PR-1"),
					List.of(new InProcessLot("LOT-2", 4, false, null, null), new InProcessLot("LOT-3", 7, false, null, null),
							new InProcessLot("chip", 1, true, null, null),
							new InProcessLot("LOT-4", 2, false, "FURN-01", NOW.plusSeconds(60)))));

		backend.stop(0);
		client.refresh();
		assertThat(client.info())
			.isEqualTo(new DispatchInfo(NOW, Set.of("ETCH-03"), Set.of("LOT-1"), Map.of(), Set.of("PR-1"), List.of()));
	}

	private static SimulatorProperties properties(int port) {
		return new SimulatorProperties(null, "http://127.0.0.1:" + port, Duration.ofSeconds(5), Duration.ofSeconds(2), 3, 24,
				Scenario.NORMAL_OPERATION, "ETCH-01", Duration.ofMinutes(10), List.of(), null);
	}

}
