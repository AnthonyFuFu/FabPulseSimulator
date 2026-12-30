package com.fabpulse.simulator;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Set;

/** 供應光阻：一批用完固定次數，或目前這一批被停用時，換下一批。 */
class MaterialSupply {

	private static final DateTimeFormatter PREFIX = DateTimeFormatter.ofPattern("'PR-'yyMMddHHmmss").withZone(ZoneOffset.UTC);

	private final String prefix;

	private final int usesPerLot;

	private int number = 1;

	private int used;

	MaterialSupply(int usesPerLot, Instant startedAt) {
		this.prefix = PREFIX.format(startedAt);
		this.usesPerLot = usesPerLot;
	}

	String take(Set<String> blocked) {
		if (used == usesPerLot || blocked.contains(current())) {
			number++;
			used = 0;
		}
		used++;
		return current();
	}

	private String current() {
		return "%s-%03d".formatted(prefix, number);
	}

}
