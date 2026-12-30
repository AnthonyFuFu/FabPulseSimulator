package com.fabpulse.simulator;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * 向後端查詢哪些設備借出了，扮演工廠的派工系統：不把生產批次送到這些設備。
 *
 * <p>
 * 已經核准而且時間到了的也算，設備做完手上的批次就會空下來，借用的部門才能開始使用。
 */
@Component
class LoanedEquipment {

	private static final Logger log = LoggerFactory.getLogger(LoanedEquipment.class);

	private static final Duration TIMEOUT = Duration.ofSeconds(2);

	private final RestClient client;

	private final Clock clock;

	private volatile Set<String> ids = Set.of();

	private boolean reachable = true;

	LoanedEquipment(SimulatorProperties properties, Clock clock) {
		var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(TIMEOUT).build());
		requests.setReadTimeout(TIMEOUT);
		this.client = RestClient.builder().baseUrl(properties.backendUrl()).requestFactory(requests).build();
		this.clock = clock;
	}

	Set<String> ids() {
		return ids;
	}

	/** 後端無法連線時沿用上一次的結果，不影響設備回報。 */
	@Scheduled(fixedDelayString = "${simulator.interval}")
	void refresh() {
		try {
			LoanPage page = client.get()
				.uri("/api/v1/loans?status=APPROVED,IN_USE,QUALIFYING&size=100")
				.retrieve()
				.body(LoanPage.class);
			Instant now = clock.instant();
			ids = page.items()
				.stream()
				.filter(loan -> !loan.plannedStart().isAfter(now))
				.map(Loan::equipmentId)
				.collect(Collectors.toUnmodifiableSet());
			reachable = true;
		}
		catch (RestClientException exception) {
			if (reachable) {
				log.warn("Cannot read equipment loans, keeping the last result: {}", exception.getMessage());
			}
			reachable = false;
		}
	}

	record LoanPage(List<Loan> items) {

	}

	record Loan(String equipmentId, Instant plannedStart) {

	}

}
