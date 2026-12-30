package com.fabpulse.simulator;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fabpulse.simulator.DispatchInfo.InProcessLot;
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

	private Instant now = Instant.parse("2026-05-15T10:00:00Z");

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
		info = dispatch(Set.of("WET-01"), Set.of(), Map.of(), Set.of());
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
		info = dispatch(Set.of(), Set.of(FIRST), Map.of(), Set.of());
		run(flow, 8);
		// 手上的步驟做完才離開
		assertThat(reports).filteredOn(report -> report.contains(FIRST))
			.containsExactly("LOT_STARTED WET-01 " + FIRST + " 1 WET-PREOX",
					"LOT_COMPLETED WET-01 " + FIRST + " 1 WET-PREOX");

		reports.clear();
		info = dispatch(Set.of(), Set.of(), Map.of(FIRST, new WaitingLot(2, false)), Set.of());
		run(flow, 3);
		assertThat(reports).contains("LOT_STARTED FURN-01 " + FIRST + " 2 FURN-PADOX");
	}

	@Test
	void lotReworkedWhileOnEquipmentRepeatsTheStep() {
		LotFlow flow = flow(1);
		run(flow, 1);
		info = dispatch(Set.of(), Set.of(), Map.of(FIRST, new WaitingLot(1, false)), Set.of());
		run(flow, 2);

		assertThat(reports).containsExactly("LOT_STARTED WET-01 " + FIRST + " 1 WET-PREOX",
				"LOT_COMPLETED WET-01 " + FIRST + " 1 WET-PREOX", "LOT_STARTED WET-01 " + FIRST + " 1 WET-PREOX");
	}

	@Test
	void restartedSimulatorFinishesLotsFromTheLastRun() {
		LotFlow flow = flow(0);
		flow.resume(fleet(), List.of(new InProcessLot("old-1", 1, false, "WET-01", now.plus(Duration.ofMinutes(2))),
				new InProcessLot("late", 2, true, "FURN-01", now.minus(Duration.ofMinutes(5))),
				new InProcessLot("old-2", 1, false, null, null)), now);
		assertThat(flow.isOccupied(cleaner)).isTrue();

		run(flow, 1);
		// 停機期間就該出站的立刻出站
		assertThat(reports).containsExactly("LOT_COMPLETED FURN-01 late 2 FURN-PADOX");

		run(flow, 8);
		assertThat(reports).contains("LOT_COMPLETED WET-01 old-1 1 WET-PREOX", "LOT_COMPLETED FURN-01 old-1 2 FURN-PADOX",
				"LOT_COMPLETED FURN-01 old-2 2 FURN-PADOX")
			.doesNotContain("LOT_STARTED WET-01 old-1 1 WET-PREOX");
	}

	@Test
	void outdatedWaitingRecordDoesNotRepeatAStep() {
		LotFlow flow = flow(0);
		info = dispatch(Set.of(), Set.of(), Map.of("chip", new WaitingLot(1, true)), Set.of());
		Instant fetchedAt = now;
		for (int i = 0; i < 4; i++) {
			flow.tick(fleet(), new DispatchInfo(fetchedAt, Set.of(), Set.of(), info.waitingLots(), Set.of(), List.of()), now);
			now = now.plus(Duration.ofMinutes(1));
		}

		assertThat(reports).filteredOn(report -> report.contains("WET-01")).hasSize(2);
	}

	@Test
	void idleEquipmentIsUsedOnlyWhenNoOtherIsRunning() {
		SimulatedEquipment second = new SimulatedEquipment("WET-02", "LINE-04");
		cleaner.changeStatus(Status.IDLE);
		LotFlow flow = flow(2);
		flow.tick(List.of(cleaner, second), DispatchInfo.EMPTY, now);

		assertThat(reports).containsExactly("LOT_STARTED WET-02 " + FIRST + " 1 WET-PREOX",
				"LOT_STARTED WET-01 " + SECOND + " 1 WET-PREOX");
	}

	@Test
	void releasedLotGoesFirst() {
		info = dispatch(Set.of(), Set.of(), Map.of("chip", new WaitingLot(1, true)), Set.of());
		LotFlow flow = flow(2);
		run(flow, 1);
		info = DispatchInfo.EMPTY;
		run(flow, 2);

		assertThat(reports).containsExactly("LOT_STARTED WET-01 chip 1 WET-PREOX", "LOT_COMPLETED WET-01 chip 1 WET-PREOX",
				"LOT_STARTED FURN-01 chip 2 FURN-PADOX", "LOT_STARTED WET-01 " + FIRST + " 1 WET-PREOX");
	}

	@Test
	void stepsTakeTheirStandardTime() {
		LotFlow flow = lotFlow(1, List.of(new Step("WET", "WET-PREOX", 20), new Step("FURN", "FURN-PADOX", 230)));
		run(flow, 2);
		assertThat(reports).last().asString().startsWith("LOT_STARTED FURN-01");

		// 230 分鐘捨去成 3 次，在標準時間內出站
		run(flow, 2);
		assertThat(reports).hasSize(3);
		run(flow, 1);
		assertThat(reports).contains("LOT_COMPLETED FURN-01 " + FIRST + " 2 FURN-PADOX");
	}

	@Test
	void furnaceProcessesWaitingLotsTogether() {
		LotFlow flow = lotFlow(3, List.of(new Step("WET", "WET-PREOX", 60), new Step("FURN", "FURN-PADOX", 300)));
		run(flow, 7);

		// 第一批先進爐管，另外兩批等它出來後一起進去
		assertThat(reports.subList(reports.indexOf("LOT_COMPLETED FURN-01 " + FIRST + " 2 FURN-PADOX"), reports.size()))
			.containsSubsequence("LOT_STARTED FURN-01 " + SECOND + " 2 FURN-PADOX",
					"LOT_STARTED FURN-01 LOT-260515100000-003 2 FURN-PADOX");
	}

	@Test
	void cleaningWaitsWhileAnotherRecipeQueuesForTheFurnace() {
		var route = List.of(new Step("WET", "WET-PREOX", 60), new Step("FURN", "FURN-PADOX", 300),
				new Step("WET", "WET-PREGATE", 60), new Step("FURN", "FURN-GATEOX", 300));
		LotFlow flow = lotFlow(0, route);
		info = dispatch(Set.of(), Set.of(), Map.of("a", new WaitingLot(2, false)), Set.of());
		run(flow, 1);
		info = dispatch(Set.of(), Set.of(),
				Map.of("b", new WaitingLot(2, false), "c", new WaitingLot(3, false)), Set.of());
		run(flow, 4);
		assertThat(reports).noneMatch(report -> report.contains("WET-PREGATE"));

		// b 進爐管之後才開始清洗
		run(flow, 2);
		assertThat(reports).contains("LOT_STARTED FURN-01 b 2 FURN-PADOX")
			.anyMatch(report -> report.startsWith("LOT_STARTED WET-01") && report.endsWith("WET-PREGATE"));
	}

	@Test
	void delayedLotLeavesAfterTheOvertime() {
		LotFlow flow = flow(1);
		flow.delayNextTrackOut();
		run(flow, 5);
		assertThat(reports).hasSize(1);

		run(flow, 1);
		assertThat(reports).contains("LOT_COMPLETED WET-01 " + FIRST + " 1 WET-PREOX");

		// 只影響一站
		run(flow, 2);
		assertThat(reports).contains("LOT_COMPLETED FURN-01 " + FIRST + " 2 FURN-PADOX");
	}

	@Test
	void exposuresReportMaterialAndChangeItWhenUsedUpOrBlocked() {
		var route = List.of(new Step("LITHO", "LITHO-STI", 60));
		LotFlow flow = lotFlow(1, route);

		run(flow, 3);
		assertThat(materials).containsExactly("PR-260515100000-001", "PR-260515100000-001", "PR-260515100000-002");

		info = dispatch(Set.of(), Set.of(), Map.of(), Set.of("PR-260515100000-002"));
		run(flow, 1);
		assertThat(materials).last().isEqualTo("PR-260515100000-003");
	}

	private LotFlow flow(int count) {
		return lotFlow(count, List.of(new Step("WET", "WET-PREOX", 120), new Step("FURN", "FURN-PADOX", 120)));
	}

	/** 每次回報間隔 1 分鐘，標準時間的 1 小時也是 1 分鐘，所以 120 分鐘的步驟要 2 次。 */
	private LotFlow lotFlow(int count, List<Step> route) {
		var lots = new Lots(count, Duration.ofMinutes(1), Duration.ofMinutes(1), Duration.ofMinutes(3), 2, 2, route);
		return new LotFlow(lots, this::record, now);
	}

	private void run(LotFlow flow, int ticks) {
		for (int i = 0; i < ticks; i++) {
			flow.tick(fleet(), new DispatchInfo(now, info.loanedEquipment(), info.heldLots(), info.waitingLots(),
					info.blockedMaterials(), List.of()), now);
			now = now.plus(Duration.ofMinutes(1));
		}
	}

	private List<SimulatedEquipment> fleet() {
		return List.of(cleaner, furnace, scanner);
	}

	private DispatchInfo dispatch(Set<String> loaned, Set<String> held, Map<String, WaitingLot> waiting,
			Set<String> blocked) {
		return new DispatchInfo(now, loaned, held, waiting, blocked, List.of());
	}

	private void record(SimulatedEquipment equipment, Type type, Map<String, Object> data) {
		reports.add("%s %s %s %s %s".formatted(type, equipment.id(), data.get("lotId"), data.get("stepNo"),
				data.get("recipe")));
		if (type == Type.LOT_STARTED && data.containsKey("materialLotId")) {
			materials.add(data.get("materialLotId"));
		}
	}

}
