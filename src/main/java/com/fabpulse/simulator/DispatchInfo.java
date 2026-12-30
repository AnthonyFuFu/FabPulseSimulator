package com.fabpulse.simulator;

import java.util.Map;
import java.util.Set;

/**
 * 派工時要知道的事。
 *
 * @param loanedEquipment 借出的設備，不能加工生產批次
 * @param heldLots 被扣留的批次，不能繼續加工
 * @param reworkSteps 判定重工、正在等待的批次，以及要從第幾步重做
 * @param blockedMaterials 停用的原料批號
 */
record DispatchInfo(Set<String> loanedEquipment, Set<String> heldLots, Map<String, Integer> reworkSteps,
		Set<String> blockedMaterials) {

	static final DispatchInfo EMPTY = new DispatchInfo(Set.of(), Set.of(), Map.of(), Set.of());

	/** 等待重工的步驟會隨進度改變，不能沿用舊的結果，否則會重複曝光。 */
	DispatchInfo withoutReworks() {
		return new DispatchInfo(loanedEquipment, heldLots, Map.of(), blockedMaterials);
	}

}
