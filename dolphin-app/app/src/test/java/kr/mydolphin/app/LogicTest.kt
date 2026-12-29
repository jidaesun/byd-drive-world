package kr.mydolphin.app

import kr.mydolphin.app.probe.Frames
import kr.mydolphin.app.report.Redactor
import kr.mydolphin.app.report.Report
import kr.mydolphin.app.report.Status
import kr.mydolphin.app.vehicle.*
import kr.mydolphin.app.vehicle.Evaluator.Moment
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class LogicTest {
    private fun samples(vararg v: Any) = Samples().apply { v.forEach { add(Signals.TURN, it.toString()) } }

    @Test fun `방향지시등 값 해석`() {
        assertEquals(TurnSignal.LEFT, TurnSignal.of(2)); assertEquals(TurnSignal.LEFT, TurnSignal.of(3))
        assertEquals(TurnSignal.RIGHT, TurnSignal.of(4)); assertEquals(TurnSignal.RIGHT, TurnSignal.of(5))
        assertEquals(TurnSignal.HAZARD, TurnSignal.of(6)); assertEquals(TurnSignal.HAZARD, TurnSignal.of(7))
        assertEquals(TurnSignal.INVALID, TurnSignal.of(65535)); assertEquals(TurnSignal.INVALID, TurnSignal.of(65534))
        assertEquals(TurnSignal.OFF, TurnSignal.of(1))
    }

    @Test fun `네 가지가 모두 맞아야 됨`() {
        val ok = mapOf(
            TurnSignal.OFF to mapOf("앱" to samples(1, 1)), TurnSignal.LEFT to mapOf("앱" to samples(2, 1, 2)),
            TurnSignal.RIGHT to mapOf("앱" to samples(4, 1)), TurnSignal.HAZARD to mapOf("앱" to samples(6, 1)),
        )
        assertEquals(Status.OK, Evaluator.turn(ok).status)
        assertEquals(Status.PARTIAL, Evaluator.turn(ok - TurnSignal.HAZARD).status)
        assertEquals(Status.PARTIAL, Evaluator.turn(ok + (TurnSignal.LEFT to mapOf("앱" to samples(4)))).status)
        val dead = ok.mapValues { mapOf("앱" to samples("오류(x)", 65535)) }
        assertEquals(Status.FAIL, Evaluator.turn(dead).status)
        assertEquals(Status.NOT_RUN, Evaluator.turn(emptyMap()).status)
    }

    @Test fun `항상 꺼짐만 읽히면 됨이 아니다`() {
        val stuck = listOf(TurnSignal.OFF, TurnSignal.LEFT, TurnSignal.RIGHT, TurnSignal.HAZARD)
            .associateWith { mapOf("앱" to samples(1)) }
        assertEquals(Status.PARTIAL, Evaluator.turn(stuck).status)
    }

    private fun snap(reader: FakeVehicleReader) = reader.snapshot().map { it.copy(key = "shell:" + it.key) }

    @Test fun `문은 실제로 값이 바뀌어야 됨`() {
        val car = FakeVehicleReader(mutableMapOf("dev.door1" to "0", "dev.gear" to "1", "dev.power" to "2"))
        val closed = snap(car)
        assertEquals(Status.PARTIAL, Evaluator.door(mapOf(Moment.ALL_CLOSED to closed)).status)
        assertEquals(Status.PARTIAL, Evaluator.door(mapOf(Moment.ALL_CLOSED to closed, Moment.DRIVER_OPEN to snap(car))).status)
        car.set("dev.door1", "1")
        assertEquals(Status.OK, Evaluator.door(mapOf(Moment.ALL_CLOSED to closed, Moment.DRIVER_OPEN to snap(car))).status)
        assertEquals(Status.OK, Evaluator.gear(closed).status)
        assertEquals(Status.OK, Evaluator.power(closed).status)
    }

    @Test fun `잠금 값 0은 잘못된 값으로 본다`() {
        val car = FakeVehicleReader(mutableMapOf("dev.lock1" to "0"))
        val a = snap(car); car.set("dev.lock1", "0")
        assertEquals(Status.FAIL, Evaluator.lock(mapOf(Moment.UNLOCKED to a, Moment.LOCKED to snap(car))).status)
        car.set("dev.lock1", "1"); val u = snap(car); car.set("dev.lock1", "2")
        assertEquals(Status.OK, Evaluator.lock(mapOf(Moment.UNLOCKED to u, Moment.LOCKED to snap(car))).status)
    }

    @Test fun `기어가 P가 아니거나 값이 없으면 됨이 아니다`() {
        assertEquals(Status.PARTIAL, Evaluator.gear(snap(FakeVehicleReader(mutableMapOf("dev.gear" to "4")))).status)
        assertEquals(Status.FAIL, Evaluator.gear(snap(FakeVehicleReader(mutableMapOf("dev.gear" to "65535")))).status)
        assertEquals(Status.FAIL, Evaluator.gear(snap(FakeVehicleReader())).status)
    }

    @Test fun `shell 출력 왕복`() {
        val r = listOf(Reading("dev.gear", "기어", "1", null), Reading("dev.power", "전원 단계", null, "a|b"))
        assertEquals(r, ReadingLines.decode(r.map(ReadingLines::encode) + "WARNING: linker"))
        val s = Samples().apply { add("k", "오류(a|b)"); add("k", "2"); add("k", "2") }
        assertEquals(s.values("k"), Samples.decode(s.encode() + "S|bad").values("k"))
    }

    @Test fun `쓰기 메서드는 거부한다`() {
        for (n in listOf("setInt", "set", "sendX", "getaway", "enableDevice")) assertFalse(n, ReadOnly.isAllowed(n))
        for (s in Signals.all) if (s is Signal.DeviceGetter) assertTrue(ReadOnly.isAllowed(s.method))
        assertThrows(IllegalArgumentException::class.java) { ReadOnly.method(String::class.java, "setInt") }
    }

    @Test fun `매니페스트에 차량 쓰기 권한이 없다`() {
        val m = File("src/main/AndroidManifest.xml").readText()
        assertFalse(Regex("BYDAUTO_\\w+_SET\"").containsMatchIn(m))
    }

    @Test fun `개인 식별 값을 지운다`() {
        val c = Redactor.clean("a AA:BB:CC:11:22:33 LGXCE4CB0P0123456 356938035643809 eng.build.20250725.152222")
        assertEquals("a (주소 가림) (번호 가림) (번호 가림) eng.build.20250725.152222", c)
    }

    @Test fun `보고서에 모든 항목이 나온다`() {
        val r = Report().apply { set("adb", Status.OK, "ok"); section("s", "b") }
        val t = r.render("h")
        assertTrue(r.items.all { it.title in t }); assertTrue("- ADB 5555 접속: 됨 — ok" in t)
    }

    @Test fun `프레임 크기와 단색 판정`() {
        assertEquals(1280 to 960, Frames.sizeFor(1_843_200, 0, 0))
        assertEquals(1280 to 960, Frames.sizeFor(1_843_200, 1280, 960))
        assertEquals("HAL이 전체 크기를 알려줘도 데이터에 맞춘다", 1280 to 960, Frames.sizeFor(1_843_200, 5120, 960))
        assertNull(Frames.sizeFor(100, 1280, 960))
        assertTrue(Frames.stats(ByteArray(Frames.nv21Size(1280, 960)), 1280, 960).looksBlank)
        val img = ByteArray(Frames.nv21Size(1280, 960)) { (it % 251).toByte() }
        assertFalse(Frames.stats(img, 1280, 960).looksBlank)
    }
}

class TurnFallbackTest {
    @Test fun `장치 읽기가 막혀도 번호 읽기가 맞으면 됨`() {
        fun s(v: String) = mapOf("shell" to Samples().apply { add(Signals.TURN, "오류(x)"); add("mgr.turnFlash", v) })
        val r = mapOf(TurnSignal.OFF to s("1"), TurnSignal.LEFT to s("2"), TurnSignal.RIGHT to s("4"), TurnSignal.HAZARD to s("6"))
        assertEquals(Status.OK, Evaluator.turn(r).status)
    }
}
