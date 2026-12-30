package com.fabpulse.simulator;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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

	private static final String EXPOSURE_GROUP = "LITHO";

	private static final String WRONG_RECIPE = "WRONG-RECIPE";

	private final SimulatorProperties.Lots properties;

	private final Reporter reporter;

	private final MaterialSupply materials;

	private final String prefix;

	private final List<SimulatedLot> lots = new ArrayList<>();

	private int created;

	private boolean strandNextCleanedLot;

	private String wrongRecipeEquipmentId;

	LotFlow(SimulatorProperties.Lots properties, Reporter reporter, Instant startedAt) {
		this.properties = properties;
		this.reporter = reporter;
		this.prefix = PREFIX.format(startedAt);
		this.materials = new MaterialSupply(properties.materialUses(), startedAt);
		refill();
	}

	/** 停機或失聯的設備會停下手上的批次，恢復後繼續；借出的設備做完手上的批次就不再接新的。 */
	void tick(Collection<SimulatedEquipment> fleet, DispatchInfo info) {
		for (SimulatedLot lot : List.copyOf(lots)) {
			if (lot.equipment != null && canWork(lot.equipment) && --lot.remainingTicks == 0) {
				complete(lot);
			}
		}
		lots.removeIf(lot -> lot.equipment == null && info.heldLots().contains(lot.id));
		info.waitingLots().forEach(this::accept);
		refill();
		for (SimulatedLot lot : lots) {
			if (lot.equipment == null) {
				fleet.stream()
					.filter(equipment -> equipment.id().startsWith(lot.step().group() + "-") && canWork(equipment)
							&& !isOccupied(equipment) && !info.loanedEquipment().contains(equipment.id()))
					.findFirst()
					.ifPresent(equipment -> start(lot, equipment, info));
			}
		}
	}

	boolean isOccupied(SimulatedEquipment equipment) {
		return lots.stream().anyMatch(lot -> lot.equipment == equipment);
	}

	void strandNextCleanedLot() {
		strandNextCleanedLot = true;
	}

	void useWrongRecipeOn(String equipmentId) {
		wrongRecipeEquipmentId = equipmentId;
	}

	/** 依後端的紀錄接手批次；還在設備上的做完才會移動。人員投的批次排在最前面，展示時不用等。 */
	private void accept(String lotId, WaitingLot waiting) {
		SimulatedLot lot = lots.stream().filter(item -> item.id.equals(lotId)).findFirst().orElseGet(() -> {
			SimulatedLot accepted = new SimulatedLot(lotId,
					waiting.released() ? properties.releasedTicks() : properties.processingTicks());
			lots.add(waiting.released() ? 0 : lots.size(), accepted);
			return accepted;
		});
		if (lot.equipment == null) {
			lot.stepIndex = waiting.stepNo() - 1;
		}
	}

	private void refill() {
		while (lots.size() < properties.count()) {
			created++;
			lots.add(new SimulatedLot("%s-%03d".formatted(prefix, created), properties.processingTicks()));
		}
	}

	private void start(SimulatedLot lot, SimulatedEquipment equipment, DispatchInfo info) {
		lot.equipment = equipment;
		lot.remainingTicks = lot.ticksPerStep;
		lot.recipe = lot.step().recipe();
		if (equipment.id().equals(wrongRecipeEquipmentId)) {
			wrongRecipeEquipmentId = null;
			lot.recipe = WRONG_RECIPE;
		}
		lot.materialLotId = lot.step().group().equals(EXPOSURE_GROUP) ? materials.take(info.blockedMaterials()) : null;
		report(lot, Type.LOT_STARTED);
	}

	private void complete(SimulatedLot lot) {
		report(lot, Type.LOT_COMPLETED);
		boolean stranded = strandNextCleanedLot && lot.step().group().equals(CLEANING_GROUP);
		if (stranded) {
			strandNextCleanedLot = false;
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

	private static boolean canWork(SimulatedEquipment equipment) {
		return equipment.isConnected() && equipment.status() == Status.RUN;
	}

	interface Reporter {

		void report(SimulatedEquipment equipment, Type type, Map<String, Object> data);

	}

	private class SimulatedLot {

		private final String id;

		private final int ticksPerStep;

		private int stepIndex;

		/** 不在設備上時是 null。 */
		private SimulatedEquipment equipment;

		private int remainingTicks;

		private String recipe;

		/** 只有曝光會使用原料，其他步驟是 null。 */
		private String materialLotId;

		SimulatedLot(String id, int ticksPerStep) {
			this.id = id;
			this.ticksPerStep = ticksPerStep;
		}

		Step step() {
			return properties.route().get(stepIndex);
		}

	}

}
