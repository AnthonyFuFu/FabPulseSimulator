package com.fabpulse.simulator;

import java.time.Duration;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("simulator")
public record SimulatorProperties(
		@NotNull @Valid Mqtt mqtt,
		@NotBlank String backendUrl,
		@NotNull Duration interval,
		@NotNull Duration dispatchInterval,
		@Min(1) int metricEvery,
		@Min(1) int statusChangeEvery,
		@NotNull Scenario scenario,
		@NotBlank String targetEquipment,
		@NotNull Duration eventDelay,
		@NotEmpty List<@Valid Equipment> equipment,
		@NotNull @Valid Lots lots) {

	public record Equipment(@NotBlank String id, @NotBlank String line) {

	}

	/**
	 * count 是同時在生產的批次數，tick 是多久更新一次批次的進度，hourLength 是標準時間的 1 小時在這裡代表多久，overtime 是超時情境多停留的時間，
	 * furnaceBatch 是爐管一次最多加工幾批，materialUses 是一批光阻可以曝光幾次。
	 */
	public record Lots(@Min(0) int count, @NotNull Duration tick, @NotNull Duration hourLength, @NotNull Duration overtime,
			@Min(1) int furnaceBatch, @Min(1) int materialUses, @NotEmpty List<@Valid Step> route) {

	}

	/** minutes 是真實工廠加工一批的標準時間。 */
	public record Step(@NotBlank String group, @NotBlank String recipe, @Min(1) int minutes) {

	}

	public record Mqtt(@NotBlank String host, @Min(1) @Max(65_535) int port, String username, String password) {

		boolean hasCredentials() {
			return StringUtils.hasText(username);
		}

		/** record 預設的 toString 會印出密碼。 */
		@Override
		public String toString() {
			return host + ":" + port;
		}

	}

}
