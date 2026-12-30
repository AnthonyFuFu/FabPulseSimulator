package com.fabpulse.simulator;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.fabpulse.simulator.EquipmentEvent.Status;
import com.fabpulse.simulator.EquipmentEvent.Type;

/** 一台模擬設備目前的狀態，並負責產生它的事件。 */
class SimulatedEquipment {

	private final String id;

	private final String lineId;

	private Status status = Status.RUN;

	private boolean connected = true;

	/** 逐漸偏移時，溫度比正常高多少。 */
	private double temperatureOffset;

	private boolean drifting;

	private long lastSequence;

	SimulatedEquipment(String id, String lineId) {
		this.id = id;
		this.lineId = lineId;
	}

	String id() {
		return id;
	}

	String lineId() {
		return lineId;
	}

	Status status() {
		return status;
	}

	void changeStatus(Status status) {
		this.status = status;
	}

	boolean isConnected() {
		return connected;
	}

	void setConnected(boolean connected) {
		this.connected = connected;
	}

	void setDrifting(boolean drifting) {
		this.drifting = drifting;
		temperatureOffset = 0;
	}

	/** 每次讀取感測數值時呼叫，偏移中的設備每次多升高一點。 */
	double nextTemperatureOffset(double step) {
		if (drifting) {
			temperatureOffset += step;
		}
		return temperatureOffset;
	}

	EquipmentEvent event(Type type, Instant occurredAt, Map<String, Object> data) {
		return newEvent(type, occurredAt, nextSequence(occurredAt), data);
	}

	/** 早就發生、現在才送達的事件；序號也是當時的，不影響之後的序號。 */
	EquipmentEvent pastEvent(Type type, Instant occurredAt, Map<String, Object> data) {
		return newEvent(type, occurredAt, occurredAt.toEpochMilli(), data);
	}

	private EquipmentEvent newEvent(Type type, Instant occurredAt, long sequence, Map<String, Object> data) {
		return new EquipmentEvent("evt-" + UUID.randomUUID(), id, lineId, type, status, occurredAt, sequence, data);
	}

	/** 以時間為基準再遞增，模擬器重新啟動後序號仍會比之前大，不必另外保存。 */
	private long nextSequence(Instant occurredAt) {
		lastSequence = Math.max(lastSequence + 1, occurredAt.toEpochMilli());
		return lastSequence;
	}

}
