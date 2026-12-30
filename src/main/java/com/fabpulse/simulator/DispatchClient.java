package com.fabpulse.simulator;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.fabpulse.simulator.DispatchInfo.WaitingLot;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * 向後端查詢投片、借用、扣留、重工與停用的原料，扮演工廠的派工系統。
 *
 * <p>
 * 已經核准而且時間到了的借用也算借出，設備做完手上的批次就會空下來，借用的部門才能開始使用。
 */
@Component
class DispatchClient {

	private static final Logger log = LoggerFactory.getLogger(DispatchClient.class);

	private static final Duration TIMEOUT = Duration.ofSeconds(2);

	private final RestClient client;

	private final Clock clock;

	private volatile DispatchInfo info = DispatchInfo.EMPTY;

	private boolean reachable = true;

	DispatchClient(SimulatorProperties properties, Clock clock) {
		var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(TIMEOUT).build());
		requests.setReadTimeout(TIMEOUT);
		this.client = RestClient.builder().baseUrl(properties.backendUrl()).requestFactory(requests).build();
		this.clock = clock;
	}

	DispatchInfo info() {
		return info;
	}

	/** 後端無法連線時沿用上一次的結果，不影響設備回報。 */
	@Scheduled(fixedDelayString = "${simulator.interval}")
	void refresh() {
		try {
			info = new DispatchInfo(loanedEquipment(), heldLots(), waitingLots(), blockedMaterials());
			reachable = true;
		}
		catch (RestClientException exception) {
			info = info.withoutWaitingLots();
			if (reachable) {
				log.warn("Cannot read dispatch information, keeping the last result: {}", exception.getMessage());
			}
			reachable = false;
		}
	}

	private Set<String> loanedEquipment() {
		Instant now = clock.instant();
		return items("/api/v1/loans?status=APPROVED,IN_USE,QUALIFYING&size=100", new ParameterizedTypeReference<Page<Loan>>() {
		}).stream()
			.filter(loan -> !loan.plannedStart().isAfter(now))
			.map(Loan::equipmentId)
			.collect(Collectors.toUnmodifiableSet());
	}

	private Set<String> heldLots() {
		return lots("HOLD").stream().map(Lot::lotId).collect(Collectors.toUnmodifiableSet());
	}

	private Map<String, WaitingLot> waitingLots() {
		return lots("WAITING").stream()
			.filter(lot -> lot.reworkCount() > 0 || lot.releasedBy() != null)
			.collect(Collectors.toUnmodifiableMap(Lot::lotId,
					lot -> new WaitingLot(lot.currentStepNo(), lot.releasedBy() != null)));
	}

	private Set<String> blockedMaterials() {
		return items("/api/v1/materials?blocked=true&size=100", new ParameterizedTypeReference<Page<Material>>() {
		}).stream().map(Material::materialLotId).collect(Collectors.toUnmodifiableSet());
	}

	private List<Lot> lots(String status) {
		return items("/api/v1/lots?size=100&status=" + status, new ParameterizedTypeReference<Page<Lot>>() {
		});
	}

	private <T> List<T> items(String uri, ParameterizedTypeReference<Page<T>> type) {
		return client.get().uri(uri).retrieve().body(type).items();
	}

	record Page<T>(List<T> items) {

	}

	record Loan(String equipmentId, Instant plannedStart) {

	}

	record Lot(String lotId, int currentStepNo, int reworkCount, String releasedBy) {

	}

	record Material(String materialLotId) {

	}

}
