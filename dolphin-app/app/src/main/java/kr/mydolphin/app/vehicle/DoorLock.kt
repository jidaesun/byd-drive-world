package kr.mydolphin.app.vehicle

/** 문 잠금 상태(앱에서 쓰는 값). getDoorLockStatus가 돌려주는 값과 같은 체계. */
object LockState {
    const val INVALID = 0
    const val UNLOCK = 1
    const val LOCK = 2
    fun korean(v: Int) = when (v) { LOCK -> "잠김"; UNLOCK -> "열림"; else -> "알 수 없음($v)" }
}

/** 문을 잠그거나 여는 "시도" 한 번의 결과. 명령 전후로 다시 읽은 상태를 함께 담는다. */
data class LockAttempt(
    val action: Action,
    val before: Int,
    val after: Int,
    val accepted: Boolean, // 차가 명령을 받아들였나(결과 코드 0)
    val log: List<String>,
) {
    /** 명령 후 실제 상태가 원하는 대로 바뀐 것이 확인됐을 때만 성공. */
    val confirmed get() = after == action.target
    enum class Action(val korean: String, val target: Int, val nativeCode: Int) {
        LOCK("잠그기", LockState.LOCK, 1), UNLOCK("열기", LockState.UNLOCK, 2)
    }
}

/** 문 잠금/열림. 이 인터페이스에는 문 잠금 외의 쓰기를 넣지 않는다. */
interface DoorLock {
    fun run(action: LockAttempt.Action): LockAttempt
}

/** PC·에뮬레이터 시험용. 실제로 상태를 바꿔 전후 비교를 확인할 수 있다. */
class FakeDoorLock(private val reader: FakeVehicleReader, private val worksForLock: Boolean = true) : DoorLock {
    override fun run(action: LockAttempt.Action): LockAttempt {
        val before = read()
        val accept = worksForLock || action == LockAttempt.Action.UNLOCK
        if (accept) for (a in 1..6) reader.set("dev.lock$a", action.target.toString())
        return LockAttempt(action, before, read(), accept, listOf(if (accept) "가짜: 받아들임" else "가짜: 거부"))
    }
    private fun read() = reader.snapshot().firstOrNull { it.key == "dev.lock1" }?.value?.toIntOrNull() ?: LockState.INVALID
}
