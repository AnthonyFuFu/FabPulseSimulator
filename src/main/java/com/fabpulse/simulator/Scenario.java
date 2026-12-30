package com.fabpulse.simulator;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

public enum Scenario {

	NORMAL_OPERATION("全部設備恢復連線與正常運作"),
	EQUIPMENT_DOWN("指定設備停機並送出警報，直到恢復正常"),
	EQUIPMENT_DISCONNECTED("指定設備停止回報，直到恢復正常"),
	DUPLICATE_EVENT("同一個事件送出 3 次"),
	DELAYED_EVENT("送出一筆很久以前發生的事件"),
	OUT_OF_ORDER_EVENT("較新的 RUN 先送達，較舊的 IDLE 後送達"),
	RAPID_STATE_FLAPPING("短時間內在 DOWN 與 RUN 之間切換 5 次"),
	INVALID_PAYLOAD("送出 4 種無法處理的訊息"),
	PROCESS_DRIFT("指定設備的溫度逐漸升高，直到恢復正常"),
	WRONG_RECIPE("指定設備的下一個批次使用錯誤的配方"),
	QUEUE_TIME_EXCEEDED("下一個清洗完的批次不會進入爐管，等到超過時限"),
	PROCESS_OVERTIME("下一個該出站的批次多停留約 2 分鐘才出站，有人員投的批次時優先選它");

	private final String description;

	Scenario(String description) {
		this.description = description;
	}

	/** 對外使用的名稱，例如 equipment-down。 */
	public String slug() {
		return name().toLowerCase(Locale.ROOT).replace('_', '-');
	}

	public String description() {
		return description;
	}

	static Optional<Scenario> fromSlug(String slug) {
		return Arrays.stream(values()).filter(scenario -> scenario.slug().equals(slug)).findFirst();
	}

}
