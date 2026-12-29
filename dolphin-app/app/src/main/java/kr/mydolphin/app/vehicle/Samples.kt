package kr.mydolphin.app.vehicle

/** 몇 초 동안 반복해서 읽은 값의 요약. */
class Samples {
    private val counts = LinkedHashMap<String, LinkedHashMap<String, Int>>()

    fun add(readings: List<Reading>) = readings.forEach { add(it.key, it.value ?: "오류(${it.error})") }
    fun add(key: String, value: String, times: Int = 1) {
        counts.getOrPut(key) { LinkedHashMap() }.merge(value, times, Int::plus)
    }

    fun values(key: String): Map<String, Int> = counts[key].orEmpty()
    fun keys(): Set<String> = counts.keys
    fun describe(key: String) = values(key).entries.joinToString(", ") { "${it.key}(${it.value}회)" }

    /** shell 프로세스에서 앱으로 넘기는 줄 형식. */
    fun encode(): List<String> = counts.flatMap { (k, m) -> m.map { (v, n) -> "S|$k|$n|$v" } }

    companion object {
        fun decode(lines: List<String>) = Samples().apply {
            for (l in lines) {
                val p = l.split("|", limit = 4)
                if (p.size == 4 && p[0] == "S") add(p[1], p[3], p[2].toIntOrNull() ?: continue)
            }
        }
    }
}

object ReadingLines {
    fun encode(r: Reading) = if (r.value != null) "R|${r.key}|V|${r.value}" else "R|${r.key}|E|${r.error}"
    fun decode(lines: List<String>): List<Reading> = lines.mapNotNull {
        val p = it.split("|", limit = 4)
        if (p.size != 4 || p[0] != "R") null
        else if (p[2] == "V") Reading(p[1], Signals.label(p[1]), p[3], null)
        else Reading(p[1], Signals.label(p[1]), null, p[3])
    }
}
