package kr.mydolphin.app.probe

import android.content.Context
import android.os.Looper
import kr.mydolphin.app.vehicle.BydVehicleReader
import kr.mydolphin.app.vehicle.ReadOnly
import kr.mydolphin.app.vehicle.ReadingLines
import kr.mydolphin.app.vehicle.Samples
import kr.mydolphin.app.vehicle.Signals
import java.io.File
import kotlin.system.exitProcess

/**
 * ADB shell 권한(uid 2000)으로 app_process가 실행하는 일회성 보조 프로그램.
 * 결과를 표준출력으로만 내보내고 바로 끝난다. 통신 포트를 열지 않고, 차량에 쓰지 않는다.
 */
object ProbeMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val code = try {
            when (args.getOrNull(0)) {
                "state" -> reader().snapshot().forEach { println(ReadingLines.encode(it)) }
                "turn" -> watchTurn(args[1].toLong())
                "inventory" -> inventory()
                "camera" -> camera(args[1], File(args[2]))
                else -> println("모르는 명령")
            }
            0
        } catch (t: Throwable) {
            println("오류: " + BydVehicleReader.describe(t))
            1
        }
        println(DONE)
        System.out.flush()
        exitProcess(code) // 카메라·바인더 스레드가 남아 있어도 확실히 끝낸다
    }

    const val DONE = "PROBE_DONE"

    private fun reader() = BydVehicleReader(systemContext())

    private fun systemContext(): Context {
        if (Looper.getMainLooper() == null) @Suppress("DEPRECATION") Looper.prepareMainLooper()
        val at = Class.forName("android.app.ActivityThread")
        val thread = at.getMethod("systemMain").invoke(null)
        return at.getMethod("getSystemContext").invoke(thread) as Context
    }

    private fun watchTurn(ms: Long) {
        val r = reader()
        val s = Samples()
        val end = System.nanoTime() + ms * 1_000_000
        while (System.nanoTime() < end) {
            s.add(r.turnSignals())
            Thread.sleep(50)
        }
        s.encode().forEach(::println)
    }

    /** 국내판에 실제로 있는 읽기 메서드 이름을 조사한다. 호출은 하지 않는다. */
    private fun inventory() {
        for (name in Signals.inventoryClasses) {
            val c = runCatching { Class.forName(name) }.getOrNull()
            println("${name.substringAfterLast('.')}: " + (c?.let { getters(it) } ?: "클래스 없음"))
        }
        CameraProbe.describeClasses().forEach(::println)
    }

    private fun getters(c: Class<*>) = c.declaredMethods
        .filter { ReadOnly.isAllowed(it.name) }
        .map { m -> m.name + "(" + m.parameterTypes.joinToString(",") { it.simpleName } + ")" }
        .distinct().sorted().joinToString(" ")

    private fun camera(route: String, dir: File) {
        // 후진 카메라가 항상 우선이므로 R단이면 카메라를 건드리지 않는다.
        val r = reader()
        val gear = r.read(Signals.all.first { it.key == Signals.GEARBOX })
        println("기어 값: ${gear.value ?: gear.error}")
        if (gear.value == "2") {
            println("후진 중이라 카메라 시험을 하지 않음")
            return
        }
        check(dir.isDirectory || dir.mkdirs()) { "폴더를 만들 수 없음: $dir" }
        CameraProbe(dir, ::println).run(route)
    }
}
