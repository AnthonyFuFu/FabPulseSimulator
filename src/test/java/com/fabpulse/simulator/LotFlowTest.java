package com.fabpulse.simulator;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fabpulse.simulator.DispatchInfo.WaitingLot;
import com.fabpulse.simulator.EquipmentEvent.Status;
import com.fabpulse.simulator.EquipmentEvent.Type;
import com.fabpulse.simulator.SimulatorProperties.Lots;
import com.fabpulse.simulator.SimulatorProperties.Step;

import org.junit.jupiter.api.Test;

class LotFlowTest {

	private static final String FIRST = "LOT-260515100000-001";

	private static final String SECOND = "LOT-260515100000-002";

	private final SimulatedEquipment cleaner = new SimulatedEquipment("WET-01", "LINE-04");

	private final SimulatedEquipment furnace = new SimulatedEquipment("FURN-01", "LINE-04");

	private final SimulatedEquipment scanner = new SimulatedEquipment("LITHO-01", "LINE-01");

	private DispatchInfo info = DispatchInfo.EMPTY;

	private final List<String> reports = new ArrayList<>();

	/** 每次開始曝光時使用的原料。 */
	private final List<Object> materials = new ArrayList<>();

	@Test
	void lotsFollowTheRouteAndShareEquipment() {
		run(flow(2), 6);

		assertThat(reports).containsSubsequence("LOT_STARTED WET-01 " + FIRST + " 1 WET-PREOX",
				"LOT_COMPLETED WET-01 " + FIRST + " 1 WET-PREOX", "LOT_STARTED WET-01 " + SECOND + " 1 WET-PREOX",
				"LOT_COMPLETED FURN-01 " + FIRST + " 2 FURN-PADOX", "LOT_STARTED FURN-01 " + SECOND + " 2 FURN-PADOX");
	}

	@Test
	void finishedLotIsReplaced() {
		run(flow(1), 6);

		assertThat(reports).last().isEqualTo("LOT_STARTED WET-01 " + SECOND + " 1 WET-PREOX");
	}

	@Test
	void stoppedEquipmentKeepsItsLotUntilRecovered() {
		LotFlow flow = flow(1);
		run(flow, 1);
		cleaner.changeStatus(Status.DOWN);
		run(flow, 10);
		assertThat(reports).hasSize(1);
		assertThat(flow.isOccupied(cleaner)).isTrue();

		cleaner.changeStatus(Status.RUN);
		run(flow, 2);
		assertThat(reports).contains("LOT_COMPLETED WET-01 " + FIRST + " 1 WET-PREOX");
	}

	@Test
	void strandedLotNeverReachesTheFurnace() {
		LotFlow flow = flow(1);
		flow.strandNextCleanedLot();
		run(flow, 8);

		assertThat(reports).noneMatch(report -> report.contains("FURN-01 " + FIRST))
			.anyMatch(report -> report.contains("FURN-01 " + SECOND));
	}

	@Test
	void onlyOneLotUsesTheWrongRecipe() {
		LotFlow flow = flow(1);
		flow.useWrongRecipeOn("WET-01");
		run(flow, 8);

		assertThat(reports).filteredOn(report -> report.endsWith("WRONG-RECIPE"))
			.containsExactly("LOT_STARTED WET-01 " + FIRST + " 1 WRONG-RECIPE",
					"LOT_COMPLETED WET-01 " + FIRST + " 1 WRONG-RECIPE");
	}

	@Test
	void loanedEquipmentFinishesItsLotButTakesNoNewOne() {
		LotFlow flow = flow(2);
		run(flow, 1);
		info = new DispatchInfo(Set.of("WET-01"), Set.of(), Map.of(), Set.of());
		run(flow, 10);

		assertThat(reports).contains("LOT_COMPLETED WET-01 " + FIRST + " 1 WET-PREOX").noneMatch(report -> report.contains(SECOND));

		info = DispatchInfo.EMPTY;
		run(flow, 1);
		assertThat(reports).last().isEqualTo("LOT_STARTED WET-01 " + SECOND + " 1 WET-PREOX");
	}

	@Test
	void heldLotLeavesAndReturnsAtTheReworkedStep() {
		LotFlow flow = flow(1);
		run(flow, 1);
		info = new DispatchInfo(Set.of(), Set.of(FIRST), Map.of(), Set.of());
		run(flow, 8);
		// 手上的步驟做完才離開
		assertThat(reports).filteredOn(report -> report.contains(FIRST))
			.containsExactly("LOT_STARTED WET-01 " + FIRST + " 1 WET-PREOX",
					"LOT_COMPLETED WET-01 " + FIRST + " 1 WET-PREOX");

		reports.clear();
		info = new DispatchInfo(Set.of(), Set.of(), Map.of(FIRST, new WaitingLot(2, false)), Set.of());
		run(flow, 3);
		assertThat(reports).contains("LOT_STARTED FURN-01 " + FIRST + " 2 FURN-PADOX");
	}

	@Test
	void lotReworkedWhileOnEquipmentRepeatsTheStep() {
		LotFlow flow = flow(1);
		run(flow, 1);
		info = new DispatchInfo(Set.of(), Set.of(), Map.of(FIRST, new WaitingLot(1, false)), Set.of());
		run(flow, 2);

		assertThat(reports).containsExactly("LOT_STARTED WET-01 " + FIRST + " 1 WET-PREOX",
				"LOT_COMPLETED WET-01 " + FIRST + " 1 WET-PREOX", "LOT_STARTED WET-01 " + FIRST + " 1 WET-PREOX");
	}

	@Test
	void releasedLotGoesFirstAndFaster() {
		info = new DispatchInfo(Set.of(), Set.of(), Map.of("chip", new WaitingLot(1, true)), Set.of());
		LotFlow flow = flow(2);
		run(flow, 1);
		info = DispatchInfo.EMPTY;
		run(flow, 2);

		assertThat(reports).containsExactly("LOT_STARTED WET-01 chip 1 WET-PREOX", "LOT_COMPLETED WET-01 chip 1 WET-PREOX",
				"LOT_STARTED FURN-01 chip 2 FURN-PADOX", "LOT_STARTED WET-01 " + FIRST + " 1 WET-PREOX",
				"LOT_COMPLETED FURN-01 chip 2 FURN-PADOX");
	}

	@Test
	void exposuresReportMaterialAndChangeItWhenUsedUpOrBlocked() {
		var route = List.of(new Step("LITHO", "LITHO-STI"));
		LotFlow flow = new LotFlow(new Lots(1, 1, 1, 2, route), this::record, Instant.parse("2026-05-15T10:00:00Z"));

		run(flow, 3);
		assertThat(materials).containsExactly("PR-260515100000-001", "PR-260515100000-001", "PR-260515100000-002");

		info = new DispatchInfo(Set.of(), Set.of(), Map.of(), Set.of("PR-260515100000-002"));
		run(flow, 1);
		assertThat(materials).last().isEqualTo("PR-260515100000-003");
	}

	private LotFlow flow(int count) {
		var route = List.of(new Step("WET", "WET-PREOX"), new Step("FURN", "FURN-PADOX"));
		return new LotFlow(new Lots(count, 2, 1, 2, route), this::record, Instant.parse("2026-05-15T10:00:00Z"));
	}

	private void run(LotFlow flow, int ticks) {
		for (int i = 0; i < ticks; i++) {
			flow.tick(List.of(cleaner, furnace, scanner), info);
		}
	}

	private void record(SimulatedEquipment equipment, Type type, Map<String, Object> data) {
		reports.add("%s %s %s %s %s".formatted(type, equipment.id(), data.get("lotId"), data.get("stepNo"),
				data.get("recipe")));
		if (type == Type.LOT_STARTED && data.containsKey("materialLotId")) {
			materials.add(data.get("materialLotId"));
		}
	}

}
