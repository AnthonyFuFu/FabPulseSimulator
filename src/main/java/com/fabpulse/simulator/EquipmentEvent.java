package com.fabpulse.simulator;

import java.time.Instant;
import java.util.Map;

/** 送往 MQTT 的事件內容，格式見規格書第 6 節。 */
record EquipmentEvent(
		String eventId,
		String equipmentId,
		String lineId,
		Type eventType,
		Status status,
		Instant occurredAt,
		long sequence,
		Map<String, Object> data) {

	enum Type {

		HEARTBEAT, STATUS_CHANGED, ALARM_RAISED, ALARM_CLEARED, METRIC_REPORTED, LOT_STARTED, LOT_COMPLETED

	}

	enum Status {

		RUN, IDLE, DOWN

	}

	String topic() {
		return topic(lineId, equipmentId);
	}

	static String topic(String lineId, String equipmentId) {
		return "fabpulse/line/%s/equipment/%s/events".formatted(lineId, equipmentId);
	}

}
