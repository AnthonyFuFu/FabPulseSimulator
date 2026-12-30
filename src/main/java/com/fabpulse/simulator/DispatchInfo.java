package com.fabpulse.simulator;

import java.util.Map;
import java.util.Set;

/**
 * 派工時要知道的事。
 *
 * @param loanedEquipment 借出的設備，不能加工生產批次
 * @param heldLots 被扣留的批次，不能繼續加工
 * @param waitingLots 等待加工，而且要由模擬器接手的批次：人員投片的，以及判定重工的
 * @param blockedMaterials 停用的原料批號
 */
record DispatchInfo(Set<String> loanedEquipment, Set<String> heldLots, Map<String, WaitingLot> waitingLots,
		Set<String> blockedMaterials) {

	static final DispatchInfo EMPTY = new DispatchInfo(Set.of(), Set.of(), Map.of(), Set.of());

	/** 等待的步驟會隨進度改變，不能沿用舊的結果，否則會重複加工。 */
	DispatchInfo withoutWaitingLots() {
		return new DispatchInfo(loanedEquipment, heldLots, Map.of(), blockedMaterials);
	}

	/** released 是 true 代表人員投的批次。 */
	record WaitingLot(int stepNo, boolean released) {

	}

}
