package com.fabpulse.simulator;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 派工時要知道的事。
 *
 * @param fetchedAt 開始查詢的時間；還沒查到過是 null
 * @param loanedEquipment 借出的設備，不能加工生產批次
 * @param heldLots 被扣留的批次，不能繼續加工
 * @param waitingLots 等待加工，而且要由模擬器接手的批次：人員投片的，以及判定重工的
 * @param blockedMaterials 停用的原料批號
 * @param inProcessLots 全部還在產線上的批次，模擬器剛啟動時用來接手
 */
record DispatchInfo(Instant fetchedAt, Set<String> loanedEquipment, Set<String> heldLots,
		Map<String, WaitingLot> waitingLots, Set<String> blockedMaterials, List<InProcessLot> inProcessLots) {

	static final DispatchInfo EMPTY = new DispatchInfo(null, Set.of(), Set.of(), Map.of(), Set.of(), List.of());

	boolean isLoaded() {
		return fetchedAt != null;
	}

	/** 等待的步驟會隨進度改變，不能沿用舊的結果，否則會重複加工。 */
	DispatchInfo withoutWaitingLots() {
		return new DispatchInfo(fetchedAt, loanedEquipment, heldLots, Map.of(), blockedMaterials, List.of());
	}

	/** released 是 true 代表人員投的批次。 */
	record WaitingLot(int stepNo, boolean released) {

	}

	/** equipmentId 與 dueAt（應該出站的時間）只有加工中才有，等待中是 null。 */
	record InProcessLot(String lotId, int stepNo, boolean released, String equipmentId, Instant dueAt) {

	}

}
