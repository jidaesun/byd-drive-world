package kr.mydolphin.app.report

enum class Status(val korean: String) { NOT_RUN("안 해봄"), OK("됨"), PARTIAL("일부"), FAIL("안 됨") }

/** 진단 결과. 화면 표시와 텍스트 저장에 같은 내용을 쓴다. */
class Report {
    class Item(val id: String, val title: String, var status: Status = Status.NOT_RUN, var detail: String = "")

    val items = listOf(
        Item("system", "기본 정보"), Item("adb", "ADB 5555 접속"), Item("shell", "shell 실행"),
        Item("turn", "방향지시등 읽기"), Item("camera", "카메라 1~4"),
        Item("door", "문 상태"), Item("lock", "잠금 상태"), Item("gear", "기어"), Item("power", "전원"),
        Item("rssi", "폰 신호 세기"),
        Item("doorControl", "문 잠금·열림(시도)"),
    )
    private val sections = LinkedHashMap<String, String>()

    @Synchronized fun set(id: String, status: Status, detail: String) {
        items.first { it.id == id }.let { it.status = status; it.detail = Redactor.clean(detail) }
    }

    @Synchronized fun section(title: String, body: String) { sections[title] = Redactor.clean(body.trimEnd()) }

    @Synchronized fun render(header: String): String = buildString {
        appendLine("내 돌핀 진단 결과 — $header")
        appendLine()
        appendLine("[요약]")
        for (i in items) appendLine("- ${i.title}: ${i.status.korean}${if (i.detail.isEmpty()) "" else " — ${i.detail}"}")
        for ((t, b) in sections) { appendLine(); appendLine("[$t]"); appendLine(b) }
    }
}

/** 보고서에 차대번호, IMEI, 블루투스 주소가 남지 않게 지운다. */
object Redactor {
    private val mac = Regex("\\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\\b")
    private val vin = Regex("\\b(?=[A-HJ-NPR-Z0-9]*[A-Z])(?=[A-HJ-NPR-Z0-9]*[0-9])[A-HJ-NPR-Z0-9]{17}\\b")
    private val longNumber = Regex("(?<![0-9.])[0-9]{14,}(?![0-9.])")
    fun clean(s: String) = s.replace(mac, "(주소 가림)").replace(vin, "(번호 가림)").replace(longNumber, "(번호 가림)")
}
