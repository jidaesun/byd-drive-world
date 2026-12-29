package kr.mydolphin.app.probe

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import kr.mydolphin.app.vehicle.BydVehicleReader
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

/**
 * 카메라 채널 1~4에서 정지 화면을 한 장씩 얻는다.
 * 국내판에서 어떤 방법이 되는지 모르므로 세 방법을 각각 별도 프로세스로 시험한다.
 *  A: AVMCamera 생성자 + 프레임 콜백  B: JNIBMMCamera + 버퍼  C: AVMCamera + Surface
 *
 * A의 호출 순서는 Overdrive(MIT, Copyright (c) 2026 Yash Srivastava)를 참고했다. NOTICE.md 참조.
 */
class CameraProbe(private val dir: File, private val log: (String) -> Unit) {

    fun run(route: String) {
        val ids = listOf(0, 1)
        for (id in ids) {
            val saved = try {
                when (route) {
                    "A" -> callbackRoute(id)
                    "B" -> bufferRoute(id)
                    "C" -> surfaceRoute(id)
                    else -> error("모르는 방법 $route")
                }
            } catch (t: Throwable) {
                log("카메라 $id 방법 $route 실패: ${BydVehicleReader.describe(t)}")
                0
            }
            if (saved > 0) return
        }
    }

    // ---- A: 콜백 ----

    private inner class Grabber(val wanted: Int) : InvocationHandler {
        val frames = AtomicInteger()
        @Volatile var data: ByteArray? = null
        @Volatile var info = ""
        @Volatile var width = 0
        @Volatile var height = 0

        override fun invoke(proxy: Any, method: Method, args: Array<Any?>?): Any? {
            when (method.name) {
                "hashCode" -> return System.identityHashCode(proxy)
                "equals" -> return proxy === args?.getOrNull(0)
                "toString" -> return "DolphinGrabber"
            }
            try {
                accept(args.orEmpty())
            } catch (t: Throwable) {
                info = "콜백 처리 오류 " + BydVehicleReader.describe(t)
            }
            return if (method.returnType == Boolean::class.javaPrimitiveType) false else null
        }

        private fun accept(args: Array<out Any?>) {
            val payload = args.firstOrNull { it is ByteArray || it is ByteBuffer } ?: return
            // 처음 몇 장은 노출이 덜 맞을 수 있어 건너뛴다.
            if (frames.incrementAndGet() < SKIP_FRAMES || data != null) return
            val ints = args.filterIsInstance<Int>()
            info = "형식=" + args.joinToString(",") { a ->
                when (a) {
                    is ByteArray -> "byte[${a.size}]"
                    is ByteBuffer -> "ByteBuffer[${a.capacity()}]"
                    is Number -> a.toString()
                    null -> "null"
                    else -> a.javaClass.simpleName
                }
            }
            width = ints.getOrElse(0) { 0 }; height = ints.getOrElse(1) { 0 }
            data = when (payload) {
                is ByteArray -> payload.copyOf()
                is ByteBuffer -> payload.duplicate().run { clear(); ByteArray(remaining()).also { get(it) } }
                else -> null
            }
        }
    }

    private fun callbackRoute(id: Int): Int {
        val type = Class.forName("android.hardware.AVMCamera")
        val cbType = Class.forName("android.hardware.AVMCamera\$IPreviewCallback")
        val cam = open(type, id) ?: return 0
        var saved = 0
        try {
            var started = false
            for (ch in 1..4) {
                val g = Grabber(ch)
                val proxy = Proxy.newProxyInstance(cbType.classLoader, arrayOf(cbType), g)
                call(cam, "setPreviewCallback", arrayOf(cbType), proxy)
                if (!started) {
                    log("startPreview=" + call(cam, "startPreview"))
                    started = true
                }
                val t0 = System.nanoTime()
                log("채널 $ch enable=" + call(cam, "enablePreviewCallback", arrayOf(INT), ch))
                await(FRAME_WAIT_MS) { g.data != null }
                val firstMs = (System.nanoTime() - t0) / 1_000_000
                val before = g.frames.get()
                if (g.data != null) Thread.sleep(FPS_WINDOW_MS)
                val fps = (g.frames.get() - before) * 1000.0 / FPS_WINDOW_MS
                quietly { call(cam, "disablePreviewCallback", arrayOf(INT), ch) }
                val d = g.data
                if (d == null) log("채널 $ch: 프레임 없음 (${g.frames.get()}개) ${g.info}")
                else {
                    log("채널 $ch: ${g.info} 첫화면 ${firstMs}ms 약 ${"%.1f".format(fps)}fps")
                    if (save(ch, d, g.width, g.height)) saved++
                }
            }
        } finally {
            quietly { call(cam, "stopPreview") }
            quietly { call(cam, "setPreviewCallback", arrayOf(cbType), null) }
            quietly { call(cam, "close") }
        }
        return saved
    }

    // ---- B: JNIBMMCamera 직접 사용. 버퍼를 넘기고 내용이 채워지는지 본다. ----

    private fun bufferRoute(id: Int): Int {
        val type = Class.forName("android.hardware.JNIBMMCamera")
        val cam = type.getDeclaredConstructor(INT).apply { isAccessible = true }.newInstance(id)
        val grabbers = HashMap<Int, Grabber>()
        val buffers = HashMap<Int, ByteBuffer>()
        var saved = 0
        val opened = call(cam, "nativeOpen", arrayOf(INT), id)
        log("nativeOpen($id)=$opened")
        if (opened != true) return 0
        try {
            quietly { log("previewSize=" + call(cam, "nativeSetPreviewSize", arrayOf(INT, INT), W, H)) }
            val setter = type.declaredMethods.firstOrNull {
                it.name.contains("callback", true) && it.name.startsWith("set") &&
                    it.parameterTypes.size == 1 && it.parameterTypes[0].isInterface
            }
            log("콜백 등록 메서드: ${setter ?: "없음"}")
            val adder = type.declaredMethods.firstOrNull {
                it.name.contains("add", true) && it.name.contains("buffer", true) &&
                    it.parameterTypes.contains(ByteBuffer::class.java) &&
                    it.parameterTypes.all { p -> p == ByteBuffer::class.java || p == INT }
            }
            log("버퍼 등록 메서드: ${adder ?: "없음"}")
            val started = call(cam, "nativeStartPreview")
            log("nativeStartPreview=$started")
            if (started != true) return 0
            for (ch in 1..4) {
                val g = Grabber(ch).also { grabbers[ch] = it }
                if (setter != null) {
                    setter.isAccessible = true
                    val t = setter.parameterTypes[0]
                    quietly { setter.invoke(cam, Proxy.newProxyInstance(t.classLoader, arrayOf(t), g)) }
                }
                val buf = ByteBuffer.allocateDirect(Frames.nv21Size(W, H)).also { buffers[ch] = it }
                if (adder != null) quietly {
                    adder.isAccessible = true
                    var n = 0
                    val a = adder.parameterTypes.map { p ->
                        if (p == ByteBuffer::class.java) buf else listOf(ch, W, H).getOrElse(n++) { 0 }
                    }
                    log("채널 $ch 버퍼 등록=" + adder.invoke(cam, *a.toTypedArray()))
                }
                val name = if (adder != null) "nativeEnablePreviewCallbackWithBuffer" else "nativeEnablePreviewCallback"
                quietly { log("채널 $ch $name=" + call(cam, name, arrayOf(INT), ch)) }
                await(FRAME_WAIT_MS) { g.data != null || filled(buf) }
                if (g.data == null && filled(buf)) Thread.sleep(150) // 한 장이 다 채워질 시간
                quietly { call(cam, "nativeDisablePreviewCallback", arrayOf(INT), ch) }
                val d = g.data ?: if (filled(buf)) buf.duplicate().run { clear(); ByteArray(remaining()).also { get(it) } } else null
                if (d == null) log("채널 $ch: 프레임 없음")
                else {
                    log("채널 $ch: ${g.info.ifEmpty { "버퍼로 받음" }}")
                    if (save(ch, d, g.width, g.height)) saved++
                }
            }
        } finally {
            quietly { call(cam, "nativeStopPreview") }
            quietly { call(cam, "nativeClose") }
        }
        return saved
    }

    private fun filled(b: ByteBuffer): Boolean {
        val end = W * H
        for (i in 0 until end step 4099) if (b.get(i).toInt() != 0) return true
        return false
    }

    // ---- C: Surface ----

    private fun surfaceRoute(id: Int): Int {
        val type = Class.forName("android.hardware.AVMCamera")
        val cam = open(type, id) ?: return 0
        val thread = HandlerThread("cam").apply { start() }
        var saved = 0
        try {
            for (ch in 1..4) {
                val reader = ImageReader.newInstance(W, H, ImageFormat.YUV_420_888, 3)
                val count = AtomicInteger()
                val holder = arrayOfNulls<ByteArray>(1)
                var err = ""
                reader.setOnImageAvailableListener({ r ->
                    try {
                        r.acquireLatestImage()?.use { img ->
                            if (count.incrementAndGet() >= SKIP_FRAMES && holder[0] == null) holder[0] = toNv21(img)
                        }
                    } catch (t: Throwable) {
                        err = BydVehicleReader.describe(t)
                    }
                }, Handler(thread.looper))
                try {
                    val sf = arrayOf(Surface::class.java, INT)
                    log("채널 $ch addPreviewSurface=" + call(cam, "addPreviewSurface", sf, reader.surface, ch))
                    if (ch == 1) log("startPreview=" + call(cam, "startPreview"))
                    await(FRAME_WAIT_MS) { holder[0] != null }
                    val d = holder[0]
                    log("채널 $ch: 프레임 ${count.get()}개 $err")
                    if (d != null && save(ch, d, W, H)) saved++
                    quietly { call(cam, "removePreviewSurface", arrayOf(Surface::class.java), reader.surface) }
                } finally {
                    reader.setOnImageAvailableListener(null, null)
                    // 카메라가 아직 쓰고 있을 수 있으므로 reader는 프로세스가 끝날 때 함께 정리한다.
                }
            }
        } finally {
            quietly { call(cam, "stopPreview") }
            quietly { call(cam, "close") }
            thread.quitSafely()
        }
        return saved
    }

    private fun toNv21(img: Image): ByteArray {
        val w = img.width; val h = img.height
        val out = ByteArray(Frames.nv21Size(w, h))
        val (yp, up, vp) = img.planes
        for (y in 0 until h) for (x in 0 until w) out[y * w + x] = yp.buffer.get(y * yp.rowStride + x * yp.pixelStride)
        var o = w * h
        for (y in 0 until h / 2) for (x in 0 until w / 2) {
            out[o++] = vp.buffer.get(y * vp.rowStride + x * vp.pixelStride)
            out[o++] = up.buffer.get(y * up.rowStride + x * up.pixelStride)
        }
        return out
    }

    // ---- 공통 ----

    private fun open(type: Class<*>, id: Int): Any? {
        val cam = type.getDeclaredConstructor(INT).apply { isAccessible = true }.newInstance(id)
        val ok = call(cam, "open")
        log("AVMCamera($id).open=$ok")
        if (ok == true) return cam
        quietly { call(cam, "close") }
        return null
    }

    private fun save(ch: Int, data: ByteArray, w0: Int, h0: Int): Boolean {
        val (w, h) = Frames.sizeFor(data.size, w0, h0) ?: run {
            log("채널 $ch: 크기를 알 수 없음 (${data.size}바이트, ${w0}x$h0)")
            return false
        }
        val s = Frames.stats(data, w, h)
        log("채널 $ch: ${w}x$h 밝기=${s.brightness} 대비=${s.contrast} 색=${s.color}")
        if (s.looksBlank) {
            log("채널 $ch: 단색 화면이라 실패로 봄")
            return false
        }
        // 표시는 NV12지만 실제 순서는 NV21이라는 해외판 정보를 따른다. 낮에 색을 확인한다.
        val f = File(dir, "ch$ch.jpg")
        FileOutputStream(f).use { YuvImage(data, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), 85, it) }
        log("IMG|$ch|${f.path}")
        return true
    }

    private fun call(target: Any, name: String, types: Array<Class<*>> = emptyArray(), vararg args: Any?): Any? =
        target.javaClass.getDeclaredMethod(name, *types).apply { isAccessible = true }.invoke(target, *args)

    private inline fun quietly(block: () -> Unit) {
        try { block() } catch (t: Throwable) { log("  (참고) " + BydVehicleReader.describe(t)) }
    }

    private inline fun await(ms: Long, done: () -> Boolean) {
        val end = System.nanoTime() + ms * 1_000_000
        while (!done() && System.nanoTime() < end) Thread.sleep(20)
    }

    companion object {
        private val INT: Class<*> = Int::class.javaPrimitiveType!!
        private const val W = 1280
        private const val H = 960
        private const val SKIP_FRAMES = 5
        private const val FRAME_WAIT_MS = 4_000L
        private const val FPS_WINDOW_MS = 1_000L

        fun describeClasses(): List<String> =
            listOf("AVMCamera", "AVMCamera\$IPreviewCallback", "JNIBMMCamera", "BmmCameraInfo").map { n ->
                val c = runCatching { Class.forName("android.hardware.$n") }.getOrNull()
                "$n: " + (c?.declaredMethods?.map { m ->
                    m.name + "(" + m.parameterTypes.joinToString(",") { it.simpleName } + ")" + m.returnType.simpleName
                }?.sorted()?.joinToString(" ") ?: "클래스 없음")
            }
    }
}
