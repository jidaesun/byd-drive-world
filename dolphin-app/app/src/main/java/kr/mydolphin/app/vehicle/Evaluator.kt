package kr.mydolphin.app.vehicle

import kr.mydolphin.app.report.Status

/** 읽은 값으로 됨/안 됨을 판정한다. 값이 읽혀도 실제 동작에 따라 바뀌지 않으면 "됨"이라 하지 않는다. */
object Evaluator {
    enum class Moment(val korean: String) {
        ALL_CLOSED("문 모두 닫힘"), DRIVER_OPEN("운전석 문 열림"), LOCKED("문 잠금"), UNLOCKED("잠금 해제")
    }

    data class Verdict(val status: Status, val detail: String)

    /** @param recorded 사용자가 켠 상태 → 그때 읽은 값들(앱/shell 각각) */
    fun turn(recorded: Map<TurnSignal, Map<String, Samples>>): Verdict {
        val needed = listOf(TurnSignal.OFF, TurnSignal.LEFT, TurnSignal.RIGHT, TurnSignal.HAZARD)
        if (recorded.isEmpty()) return Verdict(Status.NOT_RUN, "아직 기록하지 않음")
        val missing = needed.filter { it !in recorded }
        val sources = recorded.values.flatMap { it.keys }.distinct()
        // 네 상태 모두에서 같은 길(key)로 맞아야 한다. 상태마다 다른 길이 맞은 것을 섞지 않는다.
        val notes = sources.map { src ->
            src to Signals.turnFlashKeys.map { key ->
                needed.filter { it in recorded }.filterNot { want -> matches(want, recorded[want]?.get(src), key) }
            }.minByOrNull { it.size }!!
        }
        val good = notes.filter { it.second.isEmpty() }.map { it.first }
        val detail = notes.joinToString(" / ") { (src, wrong) ->
            if (wrong.isEmpty()) "$src: 예상한 값과 일치" else "$src: ${wrong.joinToString { it.korean }} 불일치"
        }
        if (missing.isNotEmpty()) return Verdict(Status.PARTIAL, "$detail (남은 기록: ${missing.joinToString { it.korean }})")
        val anyValue = recorded.values.any { m -> m.values.any { s -> s.keys().any { k -> numbers(s, k).isNotEmpty() } } }
        return Verdict(if (good.isNotEmpty()) Status.OK else if (anyValue) Status.PARTIAL else Status.FAIL, detail)
    }

    private fun numbers(s: Samples, key: String) =
        s.values(key).keys.mapNotNull { it.toIntOrNull() }.filterNot { isSentinel(it) }

    /** 깜빡임 사이 꺼짐 값은 허용하지만, 반대쪽이나 비상등 값이 섞이면 불일치로 본다. */
    fun matches(want: TurnSignal, s: Samples?, key: String): Boolean {
        val seen = numbers(s ?: return false, key).map(TurnSignal::of).toSet()
        return if (want == TurnSignal.OFF) seen == setOf(TurnSignal.OFF)
        else want in seen && (seen - want - TurnSignal.OFF).isEmpty()
    }

    /** 숫자가 아니거나 "값 없음"을 뜻하는 숫자인지. */
    fun isSentinel(v: Int) = v < 0 || v == 255 || v == 65534 || v == 65535


    /** 문 잠금/열림 시도의 판정. 실제로 상태가 바뀐 것이 확인될 때만 "됨". */
    fun lockAction(a: LockAttempt?): Verdict {
        if (a == null) return Verdict(Status.NOT_RUN, "아직 안 해봄")
        val tail = " (명령 전 ${LockState.korean(a.before)} → 후 ${LockState.korean(a.after)})"
        return when {
            a.confirmed -> Verdict(Status.OK, "${a.action.korean} 확인됨" + tail)
            a.accepted && a.after == LockState.INVALID ->
                Verdict(Status.PARTIAL, "명령은 받았지만 상태를 읽지 못해 확인 불가" + tail)
            a.accepted -> Verdict(Status.FAIL, "명령은 받았지만 ${a.action.korean} 안 됨" + tail)
            else -> Verdict(Status.FAIL, "차가 명령을 거부함" + tail)
        }
    }
    fun power(snaps: List<Reading>) = readable(snaps, Signals.POWER) { "값 $it (해외판 기준 0=끔, 1=ACC, 2=켜짐)" }

    fun gear(snaps: List<Reading>): Verdict {
        val v = readable(snaps, Signals.GEARBOX) { "값 $it (해외판 기준 1=P)" }
        return if (v.status == Status.OK && valid(snaps, Signals.GEARBOX) != setOf(1))
            Verdict(Status.PARTIAL, v.detail + " — P단인데 1이 아님") else v
    }

    fun door(snaps: Map<Moment, List<Reading>>) =
        changes(snaps, Moment.ALL_CLOSED, Moment.DRIVER_OPEN, listOf("dev.door", "mgr.door"), invalidZero = false)

    fun lock(snaps: Map<Moment, List<Reading>>) =
        changes(snaps, Moment.UNLOCKED, Moment.LOCKED, listOf("dev.lock"), invalidZero = true)

    private fun valid(snaps: List<Reading>, key: String) =
        snaps.filter { it.key.substringAfter(':') == key }
            .mapNotNull { it.value?.toIntOrNull() }.filterNot(::isSentinel).toSet()

    private fun readable(snaps: List<Reading>, key: String, text: (String) -> String): Verdict {
        val mine = snaps.filter { it.key.substringAfter(':') == key }
        if (mine.isEmpty()) return Verdict(Status.NOT_RUN, "아직 기록하지 않음")
        val ok = valid(snaps, key)
        return if (ok.isNotEmpty()) Verdict(Status.OK, text(ok.joinToString()))
        else Verdict(Status.FAIL, mine.map { it.error ?: "잘못된 값 ${it.value}" }.distinct().joinToString(" / "))
    }

    private fun changes(
        snaps: Map<Moment, List<Reading>>, a: Moment, b: Moment, prefixes: List<String>, invalidZero: Boolean,
    ): Verdict {
        fun usable(r: Reading) = r.value?.toIntOrNull()?.takeUnless { isSentinel(it) || (invalidZero && it == 0) }
        fun pick(m: Moment) = snaps[m]?.filter { r -> prefixes.any { r.key.substringAfter(':').startsWith(it) } }
        val x = pick(a); val y = pick(b)
        if (x == null && y == null) return Verdict(Status.NOT_RUN, "아직 기록하지 않음")
        if (x == null || y == null) {
            return Verdict(Status.PARTIAL, "'${(if (x == null) a else b).korean}' 상태도 기록해야 판정할 수 있음")
        }
        val before = x.associate { it.key to usable(it) }
        val changed = y.mapNotNull { r ->
            val old = before[r.key]; val new = usable(r)
            if (old != null && new != null && old != new) "${r.key} $old→$new" else null
        }
        if (changed.isNotEmpty()) return Verdict(Status.OK, "${a.korean}→${b.korean}: ${changed.joinToString()}")
        return if ((x + y).any { usable(it) != null }) Verdict(Status.PARTIAL, "값은 읽히지만 상태가 바뀌어도 그대로임")
        else Verdict(Status.FAIL, (x + y).map { it.error ?: "잘못된 값 ${it.value}" }.distinct().take(2).joinToString(" / "))
    }
}
