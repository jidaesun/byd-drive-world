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

    @Test fun `안전 관련 차량 쓰기 권한은 없고 문 잠금만 쓰기다`() {
        val m = File("src/main/AndroidManifest.xml").readText()
        // 방향지시등·조향·제동·전조등 등은 쓰기(SET/COMMON) 선언이 없어야 한다.
        for (p in listOf("LIGHT", "SIGNAL", "ADAS", "SPEED", "GEARBOX", "BODYWORK", "ENGINE", "POWER"))
            assertFalse(p, Regex("BYDAUTO_${p}\\w*_(SET|COMMON)\"").containsMatchIn(m))
        // 쓰기로 허용된 BYDAUTO SET 권한은 문 잠금 하나뿐이어야 한다.
        assertEquals(listOf("BYDAUTO_DOOR_LOCK_SET"), Regex("BYDAUTO_\\w+_SET").findAll(m).map { it.value }.toList())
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

class DoorLockTest {
    private fun car(v: Int) = FakeVehicleReader(mutableMapOf("dev.lock1" to v.toString()))
    @Test fun `열기 확인되면 됨`() {
        val a = FakeDoorLock(car(LockState.LOCK)).run(LockAttempt.Action.UNLOCK)
        assertTrue(a.accepted); assertTrue(a.confirmed)
        assertEquals(Status.OK, Evaluator.lockAction(a).status)
        assertEquals(LockState.LOCK, a.before); assertEquals(LockState.UNLOCK, a.after)
    }
    @Test fun `명령은 받아도 상태가 안 바뀌면 안 됨`() {
        // 잠그기는 거부하는 가짜: 상태가 안 바뀜
        val a = FakeDoorLock(car(LockState.UNLOCK), worksForLock = false).run(LockAttempt.Action.LOCK)
        assertFalse(a.confirmed); assertEquals(Status.FAIL, Evaluator.lockAction(a).status)
    }
    @Test fun `상태를 못 읽으면 일부`() {
        val a = LockAttempt(LockAttempt.Action.LOCK, LockState.INVALID, LockState.INVALID, true, listOf())
        assertEquals(Status.PARTIAL, Evaluator.lockAction(a).status)
    }
    @Test fun `안 해봤으면 NOT_RUN`() { assertEquals(Status.NOT_RUN, Evaluator.lockAction(null).status) }
}
