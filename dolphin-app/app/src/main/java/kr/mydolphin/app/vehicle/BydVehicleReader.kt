package kr.mydolphin.app.vehicle

import android.content.Context
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/** 이름이 get/is로 시작하는 메서드만 부른다. 차량에 쓰는 호출이 섞이는 것을 막는 안전장치. */
object ReadOnly {
    private val allowed = Regex("^(get|is)[A-Z].*")
    fun isAllowed(name: String) = allowed.matches(name)

    fun method(type: Class<*>, name: String, vararg params: Class<*>): Method {
        require(isAllowed(name)) { "읽기 메서드가 아님: $name" }
        return type.getMethod(name, *params)
    }
}

/**
 * 실제 차량 읽기. 앱 프로세스와 shell 프로세스 양쪽에서 같은 코드를 쓴다.
 * Looper가 있는 스레드에서만 부른다.
 */
class BydVehicleReader(private val context: Context) : VehicleReader {
    private val devices = HashMap<String, Result<Any>>()
    private val methods = HashMap<String, Result<Method>>()

    private val manager: Result<Any> by lazy {
        runCatching { context.getSystemService("auto") ?: error("차량 관리자(auto) 없음") }
    }

    override fun snapshot() = Signals.all.map(::read)
    override fun turnSignals() = Signals.turn.map(::read)

    fun read(s: Signal): Reading = try {
        val v = when (s) {
            is Signal.DeviceGetter -> {
                val d = device(s.className)
                val int = Int::class.javaPrimitiveType!!
                val m = methods.getOrPut(s.className + s.method) {
                    runCatching {
                        if (s.area == null) ReadOnly.method(d.javaClass, s.method)
                        else ReadOnly.method(d.javaClass, s.method, int)
                    }
                }.getOrThrow()
                if (s.area == null) m.invoke(d) else m.invoke(d, s.area)
            }
            is Signal.ManagerInt -> {
                val mgr = manager.getOrThrow()
                val int = Int::class.javaPrimitiveType!!
                methods.getOrPut("mgr") { runCatching { ReadOnly.method(mgr.javaClass, "getInt", int, int) } }
                    .getOrThrow().invoke(mgr, s.deviceType, s.featureId)
            }
        }
        Reading(s.key, s.label, v.toString(), null)
    } catch (t: Throwable) {
        Reading(s.key, s.label, null, describe(t))
    }

    private fun device(className: String): Any = devices.getOrPut(className) {
        runCatching {
            Class.forName(className).getMethod("getInstance", Context::class.java).invoke(null, context)
                ?: error("getInstance가 null")
        }
    }.getOrThrow()

    companion object {
        fun describe(t: Throwable): String {
            var c = t
            while (c is InvocationTargetException && c.targetException != null) c = c.targetException
            return (c.javaClass.simpleName + ": " + (c.message ?: "")).replace('\n', ' ').take(140)
        }
    }
}
