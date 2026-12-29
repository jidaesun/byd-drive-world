package kr.mydolphin.app.vehicle

/** 한 항목을 읽은 결과. 값 또는 오류 중 하나만 있다. */
data class Reading(val key: String, val label: String, val value: String?, val error: String?)

/** 차량 상태 읽기. 이 인터페이스에는 쓰기 기능을 넣지 않는다. */
interface VehicleReader {
    /** 모든 항목을 한 번씩 읽는다. */
    fun snapshot(): List<Reading>

    /** 방향지시등 관련 항목만 빠르게 읽는다. */
    fun turnSignals(): List<Reading>
}

/** PC 시험용 가짜 차량. */
class FakeVehicleReader(private val values: MutableMap<String, String?> = mutableMapOf()) : VehicleReader {
    fun set(key: String, value: String?) { values[key] = value }
    override fun snapshot() = Signals.all.map(::read)
    override fun turnSignals() = Signals.turn.map(::read)
    private fun read(s: Signal) = values[s.key].let { Reading(s.key, s.label, it, if (it == null) "없음" else null) }
}
