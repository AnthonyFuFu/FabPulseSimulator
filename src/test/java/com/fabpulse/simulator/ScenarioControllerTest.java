package com.fabpulse.simulator;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** 同時確認 application.yml 能正確轉成設定。 */
@EnableConfigurationProperties(SimulatorProperties.class)
@WebMvcTest(ScenarioController.class)
class ScenarioControllerTest {

	private static final String URL = "/api/v1/scenarios";

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private EquipmentSimulator simulator;

	@MockitoBean
	private EventPublisher publisher;

	@BeforeEach
	void connected() {
		given(publisher.isConnected()).willReturn(true);
	}

	@Test
	void listsAllScenarios() throws Exception {
		mvc.perform(get(URL))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(12))
			.andExpect(jsonPath("$[1].name").value("equipment-down"));
	}

	@Test
	void triggersOnDefaultOrGivenEquipment() throws Exception {
		mvc.perform(post(URL + "/equipment-down")).andExpect(status().isOk());
		verify(simulator).trigger(Scenario.EQUIPMENT_DOWN, "ETCH-01");

		mvc.perform(post(URL + "/equipment-down").param("equipmentId", "CMP-01"))
			.andExpect(jsonPath("$.equipmentId").value("CMP-01"));
		verify(simulator).trigger(Scenario.EQUIPMENT_DOWN, "CMP-01");
	}

	@Test
	void unknownScenarioOrEquipmentIsNotFound() throws Exception {
		willThrow(new IllegalArgumentException("沒有模擬設備 NOPE")).given(simulator).trigger(any(), eq("NOPE"));

		mvc.perform(post(URL + "/explode")).andExpect(status().isNotFound());
		mvc.perform(post(URL + "/equipment-down").param("equipmentId", "NOPE"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.detail").value("沒有模擬設備 NOPE"));
	}

	@Test
	void reportsUnavailableBroker() throws Exception {
		given(publisher.isConnected()).willReturn(false);

		mvc.perform(post(URL + "/equipment-down")).andExpect(status().isServiceUnavailable());
		verify(simulator, never()).trigger(any(), any());
	}

}
