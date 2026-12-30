package com.fabpulse.simulator;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LoanedEquipmentTest {

	private static final Instant NOW = Instant.parse("2026-05-15T10:00:00Z");

	private HttpServer backend;

	@BeforeEach
	void startBackend() throws Exception {
		backend = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		backend.createContext("/api/v1/loans", exchange -> {
			byte[] body = """
					{"items":[{"id":1,"equipmentId":"ETCH-03","plannedStart":"2026-05-15T09:00:00Z","status":"IN_USE"},
					          {"id":2,"equipmentId":"PVD-02","plannedStart":"2026-05-15T11:00:00Z","status":"APPROVED"}],
					 "page":0,"size":100,"totalItems":2,"totalPages":1}
					""".getBytes(StandardCharsets.UTF_8);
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
	void keepsLastResultWhenBackendStops() {
		var loans = new LoanedEquipment(properties(backend.getAddress().getPort()), Clock.fixed(NOW, ZoneOffset.UTC));
		assertThat(loans.ids()).isEmpty();

		loans.refresh();
		assertThat(loans.ids()).containsExactly("ETCH-03");

		backend.stop(0);
		loans.refresh();
		assertThat(loans.ids()).containsExactly("ETCH-03");
	}

	private static SimulatorProperties properties(int port) {
		return new SimulatorProperties(null, "http://127.0.0.1:" + port, Duration.ofSeconds(5), 3, 24,
				Scenario.NORMAL_OPERATION, "ETCH-01", Duration.ofMinutes(10), List.of(), null);
	}

}
