package kr.mydolphin.app.vehicle

import android.content.Context

/**
 * 문 잠금/열림을 공식 경로로만 시도한다.
 *  - BYDAutoDoorLockDevice.setDoorLockStatus(area, state)  (BYDAUTO_DOOR_LOCK_SET 권한)
 *  - 안 되면 차량 관리자 setInt로 문서에 나온 "4도어" 쓰기(열기만)
 * 남이 분석한 키-포브 신호(setBuffer 프레임)는 쓰지 않는다.
 * 명령을 받아들여도 실제로 잠겼는지는 상태를 다시 읽어 확인한다.
 * Looper가 있는 전용 스레드에서만 부른다.
 */
class BydDoorLock(private val context: Context) : DoorLock {

    /** 쓰기로 부를 수 있는 메서드는 이 셋뿐. 다른 차량 쓰기가 섞이는 것을 막는다. */
    private val allowedWrites = setOf("setDoorLockStatus", "setInt")

    override fun run(action: LockAttempt.Action): LockAttempt {
        val log = ArrayList<String>()
        val before = readLock(log)
        // 이미 원하는 상태면 명령을 보내지 않는다.
        if (before == action.target) {
            log += "이미 ${LockState.korean(before)} 상태라 명령을 보내지 않음"
            return LockAttempt(action, before, before, true, log)
        }
        val accepted = attempt(action, log)
        Thread.sleep(1200) // 차가 반영할 시간
        val after = readLock(log)
        return LockAttempt(action, before, after, accepted, log)
    }

    /** 문서에 나온 공식 쓰기들을 차례로, 받아들일 때까지만 시도한다. 마구 반복하지 않는다. */
    private fun attempt(action: LockAttempt.Action, log: MutableList<String>): Boolean {
        // 1) 전용 장치의 setDoorLockStatus(area, state). area 0=전체, 1=운전석 두 가지만.
        for (area in intArrayOf(0, 1)) {
            val r = typedSet(action.nativeCode, area, log)
            if (r == 0) { log += "setDoorLockStatus(area=$area) 받아들임"; return true }
        }
        // 2) 열기는 관리자 4도어 쓰기(값 1=열림)가 공개 자료에 있어 보조로만 시도.
        if (action == LockAttempt.Action.UNLOCK) {
            val r = managerSet(1001, FOUR_DOOR_SET, 1, log)
            if (r == 0) { log += "관리자 4도어 열기 받아들임"; return true }
        }
        log += "차가 명령을 받아들이지 않음"
        return false
    }

    private fun typedSet(state: Int, area: Int, log: MutableList<String>): Int? = try {
        val d = Class.forName(Signals.LOCK).getMethod("getInstance", Context::class.java).invoke(null, context)
            ?: error("장치 없음")
        val name = "setDoorLockStatus"
        require(name in allowedWrites)
        val int = Int::class.javaPrimitiveType!!
        val m = d.javaClass.getMethod(name, int, int)
        (m.invoke(d, area, state) as? Number)?.toInt() ?: 0
    } catch (t: Throwable) { log += "setDoorLockStatus 실패: " + BydVehicleReader.describe(t); null }

    private fun managerSet(dev: Int, fid: Int, value: Int, log: MutableList<String>): Int? = try {
        val mgr = context.getSystemService("auto") ?: error("차량 관리자 없음")
        require("setInt" in allowedWrites)
        val int = Int::class.javaPrimitiveType!!
        (mgr.javaClass.getMethod("setInt", int, int, int).invoke(mgr, dev, fid, value) as? Number)?.toInt() ?: 0
    } catch (t: Throwable) { log += "관리자 쓰기 실패: " + BydVehicleReader.describe(t); null }

    /** 운전석 문 잠금 상태를 읽는다. 전용 장치가 0(알 수 없음)이면 OTA 경로도 본다. */
    private fun readLock(log: MutableList<String>): Int {
        val reader = BydVehicleReader(context)
        for (key in listOf("dev.lock1", "dev.lockOta")) {
            val r = Signals.all.firstOrNull { it.key == key }?.let(reader::read) ?: continue
            val v = r.value?.toIntOrNull()
            if (v == LockState.LOCK || v == LockState.UNLOCK) return v
            if (r.error != null) log += "${r.label} 읽기 실패: ${r.error}"
        }
        return LockState.INVALID
    }

    companion object {
        /** 공개 자료의 Bodywork 4도어 쓰기 id. 값 1 = 열림. */
        private const val FOUR_DOOR_SET = 1276141590
    }
}
