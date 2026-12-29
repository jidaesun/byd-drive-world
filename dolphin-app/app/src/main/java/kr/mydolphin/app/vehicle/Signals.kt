package kr.mydolphin.app.vehicle

/** 읽을 항목의 정의. dev = 장치 클래스의 get 메서드, mgr = 차량 관리자(getInt)의 번호. */
sealed class Signal(val key: String, val label: String) {
    class DeviceGetter(key: String, label: String, val className: String, val method: String, val area: Int? = null) :
        Signal(key, label)
    class ManagerInt(key: String, label: String, val deviceType: Int, val featureId: Int) : Signal(key, label)
}

object Signals {
    private const val P = "android.hardware.bydauto"
    const val LIGHT = "$P.light.BYDAutoLightDevice"
    const val BODY = "$P.bodywork.BYDAutoBodyworkDevice"
    const val GEAR = "$P.gearbox.BYDAutoGearboxDevice"
    const val LOCK = "$P.doorlock.BYDAutoDoorLockDevice"
    const val OTA = "$P.ota.BYDAutoOtaDevice"

    /** 4단계(하차·키 확인) 준비용으로 읽기 메서드 이름만 조사할 클래스. */
    val inventoryClasses = listOf(
        LIGHT, BODY, GEAR, LOCK, OTA,
        "$P.power.BYDAutoPowerDevice", "$P.safetybelt.BYDAutoSafetyBeltDevice",
        "$P.panorama.BYDAutoPanoramaDevice", "$P.statistic.BYDAutoStatisticDevice",
    )

    const val TURN = "dev.turnFlash"
    /** 같은 값을 읽는 두 가지 길. 하나라도 맞으면 읽기가 되는 것으로 본다. */
    val turnFlashKeys = listOf(TURN, "mgr.turnFlash")
    const val GEARBOX = "dev.gear"
    const val POWER = "dev.power"

    private val areaNames = mapOf(
        1 to "운전석", 2 to "조수석", 3 to "뒤왼쪽", 4 to "뒤오른쪽", 5 to "보닛", 6 to "트렁크", 7 to "충전구",
    )

    val turn: List<Signal> = listOf(
        Signal.DeviceGetter(TURN, "방향지시등 상태", LIGHT, "getTurnLightFlashState"),
        Signal.ManagerInt("mgr.turnFlash", "방향지시등 상태(번호)", 1004, 0x38A0002C),
        Signal.ManagerInt("mgr.turnLeft", "왼쪽 등(번호)", 1004, 0x1330000C),
        Signal.ManagerInt("mgr.turnRight", "오른쪽 등(번호)", 1004, 0x1330000D),
    )

    val state: List<Signal> = buildList {
        add(Signal.DeviceGetter(POWER, "전원 단계", BODY, "getPowerLevel"))
        add(Signal.DeviceGetter(GEARBOX, "기어", GEAR, "getGearboxAutoModeType"))
        for ((a, n) in areaNames) add(Signal.DeviceGetter("dev.door$a", "문:$n", BODY, "getDoorState", a))
        val ids = listOf(0x29400008, 0x2940000A, 0x2940000C, 0x2940000E, 0x2940001C, 0x2940001A)
        ids.forEachIndexed { i, id ->
            add(Signal.ManagerInt("mgr.door${i + 1}", "문:${areaNames[i + 1]}(번호)", 1001, id))
        }
        for (a in 1..6) add(Signal.DeviceGetter("dev.lock$a", "잠금:${areaNames[a]}", LOCK, "getDoorLockStatus", a))
        add(Signal.DeviceGetter("dev.lockOta", "잠금:운전석(OTA)", OTA, "getLFDoorLockState"))
    }

    val all = turn + state
    fun label(key: String) = all.firstOrNull { it.key == key }?.label ?: key
}

enum class TurnSignal(val korean: String) {
    OFF("꺼짐"), LEFT("왼쪽"), RIGHT("오른쪽"), HAZARD("비상등"), INVALID("읽을 수 없음");

    companion object {
        /** 해외판 기준 해석. 국내판에서 같은지는 1단계에서 확인한다. */
        fun of(raw: Int) = when (raw) {
            2, 3 -> LEFT
            4, 5 -> RIGHT
            6, 7 -> HAZARD
            0, 1 -> OFF
            else -> INVALID
        }
    }
}
