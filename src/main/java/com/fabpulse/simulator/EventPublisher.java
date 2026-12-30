package com.fabpulse.simulator;

interface EventPublisher {

	boolean isConnected();

	void publish(EquipmentEvent event);

	/** 原樣送出內容，用來模擬格式錯誤的訊息。 */
	void publishRaw(String topic, String payload);

}
