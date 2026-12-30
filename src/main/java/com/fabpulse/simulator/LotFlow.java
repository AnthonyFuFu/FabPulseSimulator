package com.fabpulse.simulator;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fabpulse.simulator.DispatchInfo.InProcessLot;
import com.fabpulse.simulator.DispatchInfo.WaitingLot;
import com.fabpulse.simulator.EquipmentEvent.Status;
import com.fabpulse.simulator.EquipmentEvent.Type;
import com.fabpulse.simulator.SimulatorProperties.Step;

/**
 * 讓固定數量的批次依製程流程在設備之間移動；做完或被扣留的批次離開後，補上新的一批。
 *
 * <p>
 * 人員投片與判定重工的批次會另外加入，所以批次數可能暫時超過設定。
 */
class LotFlow {

	/** 每次啟動的批次編號都不同，不會與後端之前的紀錄重複。 */
	private static final DateTimeFormatter PREFIX = DateTimeFormatter.ofPattern("'LOT-'yyMMddHHmmss").withZone(ZoneOffset.UTC);

	private static final String CLEANING_GROUP = "WET";

	private static final String FURNACE_GROUP = "FURN";

	private static final String EXPOSURE_GROUP = "LITHO";

	private static final String WRONG_RECIPE = "WRONG-RECIPE";

	/** 開始加工的訊息要一點時間才會記到後端，這段時間內查到的「等待中」是舊的。 */
	private static final Duration REPORT_DELAY = Duration.ofSeconds(2);

	private final SimulatorProperties.Lots properties;

	private final Reporter reporter;

	private final MaterialSupply materials;

	private final String prefix;

	private final List<SimulatedLot> lots = new ArrayList<>();

	/** 情境指定不能進爐管的批次，後端查到它在等待也不接手。 */
	private final Set<String> strandedLots = new HashSet<>();

	private int created;

	private boolean strandNextCleanedLot;

	private boolean delayNextTrackOut;

	private String wrongRecipeEquipmentId;

	LotFlow(SimulatorProperties.Lots properties, Reporter reporter, Instant startedAt) {
		this.properties = properties;
		this.reporter = reporter;
		this.prefix = PREFIX.format(startedAt);
		this.materials = new MaterialSupply(properties.materialUses(), startedAt);
	}

	/** 模擬器重新啟動後，接手上次還沒做完的批次；加工中的留在原本的設備，等待中的從等待的步驟繼續。 */
	void resume(Collection<SimulatedEquipment> fleet, List<InProcessLot> inProcess, Instant now) {
		for (InProcessLot item : inProcess) {
			if (lots.stream().anyMatch(lot -> lot.id.equals(item.lotId())) || item.lotId().startsWith(prefix)) {
				continue;
			}
			SimulatedLot lot = new SimulatedLot(item.lotId(), item.released());
			lot.stepIndex = item.stepNo() - 1;
			fleet.stream().filter(equipment -> equipment.id().equals(item.equipmentId())).findFirst().ifPresent(equipment -> {
				lot.equipment = equipment;
				lot.startedAt = now;
				lot.recipe = lot.step().recipe();
				lot.remainingTicks = item.dueAt() == null ? standardTicks(lot) : ticks(Duration.between(now, item.dueAt()));
			});
			lots.add(lot);
		}
	}

	/** 停機或失聯的設備會停下手上的批次，恢復後繼續；借出的設備做完手上的批次就不再接新的。 */
	void tick(Collection<SimulatedEquipment> fleet, DispatchInfo info, Instant now) {
		for (SimulatedLot lot : List.copyOf(lots)) {
			if (lot.equipment != null && canWork(lot.equipment) && --lot.remainingTicks == 0) {
				if (isDelayed(lot)) {
					delayNextTrackOut = false;
					lot.remainingTicks = ticks(properties.overtime());
				}
				else {
					complete(lot);
				}
			}
		}
		lots.removeIf(lot -> lot.equipment == null && info.heldLots().contains(lot.id));
		info.waitingLots().forEach((lotId, waiting) -> accept(lotId, waiting, info.fetchedAt()));
		refill();
		for (SimulatedLot lot : lots) {
			if (lot.equipment == null && !mustWaitForFurnace(lot)) {
				fleet.stream()
					.filter(equipment -> equipment.id().startsWith(lot.step().group() + "-") && canStart(equipment)
							&& !isOccupied(equipment) && !info.loanedEquipment().contains(equipment.id()))
					// 待機的設備也能用，但優先用運轉中的
					.min(Comparator.comparing(equipment -> equipment.status() == Status.IDLE))
					.ifPresent(equipment -> startWithBatch(lot, equipment, info, now));
			}
		}
	}

	boolean isOccupied(SimulatedEquipment equipment) {
		return lots.stream().anyMatch(lot -> lot.equipment == equipment);
	}

	void strandNextCleanedLot() {
		strandNextCleanedLot = true;
	}

	void delayNextTrackOut() {
		delayNextTrackOut = true;
	}

	void useWrongRecipeOn(String equipmentId) {
		wrongRecipeEquipmentId = equipmentId;
	}

	/** 依後端的紀錄接手批次；還在設備上的做完才會移動。人員投的批次排在最前面，展示時不用等。 */
	private void accept(String lotId, WaitingLot waiting, Instant fetchedAt) {
		if (strandedLots.contains(lotId)) {
			return;
		}
		SimulatedLot lot = lots.stream().filter(item -> item.id.equals(lotId)).findFirst().orElseGet(() -> {
			SimulatedLot accepted = new SimulatedLot(lotId, waiting.released());
			lots.add(waiting.released() ? 0 : lots.size(), accepted);
			return accepted;
		});
		boolean upToDate = lot.startedAt == null || fetchedAt.isAfter(lot.startedAt.plus(REPORT_DELAY));
		if (lot.equipment == null && upToDate) {
			lot.stepIndex = waiting.stepNo() - 1;
		}
	}

	private void refill() {
		while (lots.size() < properties.count()) {
			created++;
			lots.add(new SimulatedLot("%s-%03d".formatted(prefix, created), false));
		}
	}

	/** 展示用的情境優先選人員投的批次，方便觀察。 */
	private boolean isDelayed(SimulatedLot lot) {
		return delayNextTrackOut && (lot.released || lots.stream().noneMatch(item -> item.released));
	}

	/** 清洗後要在時限內進爐管；下一爐已經排滿，或排的是另一種配方時先不清洗，否則會等到超過時限。 */
	private boolean mustWaitForFurnace(SimulatedLot lot) {
		int furnaceIndex = lot.stepIndex + 1;
		if (!lot.step().group().equals(CLEANING_GROUP) || furnaceIndex == properties.route().size()) {
			return false;
		}
		List<Integer> nextBatch = lots.stream().filter(LotFlow::isHeadingToFurnace).map(LotFlow::furnaceIndex).toList();
		return nextBatch.size() >= properties.furnaceBatch() || nextBatch.stream().anyMatch(index -> index != furnaceIndex);
	}

	/** 正在清洗，或清洗完在等爐管。 */
	private static boolean isHeadingToFurnace(SimulatedLot lot) {
		return lot.step().group().equals(lot.equipment == null ? FURNACE_GROUP : CLEANING_GROUP);
	}

	private static int furnaceIndex(SimulatedLot lot) {
		return lot.equipment == null ? lot.stepIndex : lot.stepIndex + 1;
	}

	/** 爐管一次加工好幾批，正在等同一步的批次一起進去；其他設備一次一批。 */
	private void startWithBatch(SimulatedLot first, SimulatedEquipment equipment, DispatchInfo info,
			Instant now) {
		start(first, equipment, info, now);
		if (first.step().group().equals(FURNACE_GROUP)) {
			lots.stream()
				.filter(lot -> lot.equipment == null && lot.stepIndex == first.stepIndex)
				.limit(properties.furnaceBatch() - 1L)
				.forEach(lot -> start(lot, equipment, info, now));
		}
	}

	private void start(SimulatedLot lot, SimulatedEquipment equipment, DispatchInfo info, Instant now) {
		lot.equipment = equipment;
		lot.startedAt = now;
		lot.remainingTicks = standardTicks(lot);
		lot.recipe = lot.step().recipe();
		if (equipment.id().equals(wrongRecipeEquipmentId)) {
			wrongRecipeEquipmentId = null;
			lot.recipe = WRONG_RECIPE;
		}
		lot.materialLotId = lot.step().group().equals(EXPOSURE_GROUP) ? materials.take(info.blockedMaterials()) : null;
		report(lot, Type.LOT_STARTED);
	}

	private int standardTicks(SimulatedLot lot) {
		return ticks(properties.hourLength().multipliedBy(lot.step().minutes()).dividedBy(60));
	}

	/** 不足一次的部分捨去，正常加工才會在標準時間內出站。 */
	private int ticks(Duration duration) {
		return (int) Math.max(1, duration.dividedBy(properties.tick()));
	}

	private void complete(SimulatedLot lot) {
		report(lot, Type.LOT_COMPLETED);
		boolean stranded = strandNextCleanedLot && lot.step().group().equals(CLEANING_GROUP);
		if (stranded) {
			strandNextCleanedLot = false;
			strandedLots.add(lot.id);
		}
		lot.equipment = null;
		lot.stepIndex++;
		if (stranded || lot.recipe.equals(WRONG_RECIPE) || lot.stepIndex == properties.route().size()) {
			lots.remove(lot);
		}
	}

	private void report(SimulatedLot lot, Type type) {
		Map<String, Object> data = new HashMap<>(
				Map.of("lotId", lot.id, "stepNo", lot.stepIndex + 1, "recipe", lot.recipe));
		if (lot.materialLotId != null) {
			data.put("materialLotId", lot.materialLotId);
		}
		reporter.report(lot.equipment, type, data);
	}

	private static boolean canStart(SimulatedEquipment equipment) {
		return equipment.isConnected() && equipment.status() != Status.DOWN;
	}

	private static boolean canWork(SimulatedEquipment equipment) {
		return equipment.isConnected() && equipment.status() == Status.RUN;
	}

	interface Reporter {

		void report(SimulatedEquipment equipment, Type type, Map<String, Object> data);

	}

	private class SimulatedLot {

		private final String id;

		/** 人員投的批次。 */
		private final boolean released;

		private int stepIndex;

		/** 不在設備上時是 null。 */
		private SimulatedEquipment equipment;

		private int remainingTicks;

		/** 最近一次開始加工的時間；還沒加工過是 null。 */
		private Instant startedAt;

		private String recipe;

		/** 只有曝光會使用原料，其他步驟是 null。 */
		private String materialLotId;

		SimulatedLot(String id, boolean released) {
			this.id = id;
			this.released = released;
		}

		Step step() {
			return properties.route().get(stepIndex);
		}

	}

}
