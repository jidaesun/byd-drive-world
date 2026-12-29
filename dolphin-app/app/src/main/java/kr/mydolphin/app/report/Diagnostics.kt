package kr.mydolphin.app.report

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Point
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.WindowManager
import kr.mydolphin.app.adb.AdbClient
import kr.mydolphin.app.adb.AdbKey
import kr.mydolphin.app.probe.ProbeMain
import kr.mydolphin.app.vehicle.BydDoorLock
import kr.mydolphin.app.vehicle.BydVehicleReader
import kr.mydolphin.app.vehicle.LockAttempt
import kr.mydolphin.app.vehicle.Evaluator
import kr.mydolphin.app.vehicle.Evaluator.Moment
import kr.mydolphin.app.vehicle.Reading
import kr.mydolphin.app.vehicle.ReadingLines
import kr.mydolphin.app.vehicle.Samples
import kr.mydolphin.app.vehicle.Signals
import kr.mydolphin.app.vehicle.TurnSignal
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** 진단 순서를 실행하고 보고서를 채운다. 화면 코드와 분리되어 있으며, 작업 스레드 하나에서만 부른다. */
class Diagnostics(context: Context) {
    private val app = context.applicationContext
    val report = Report()
    val imageDir = File(app.filesDir, "camera").apply { mkdirs() }

    private val adb by lazy { AdbClient(AdbKey.loadOrCreate(File(app.filesDir, "adb_key"))) }
    private val carThread = HandlerThread("car").apply { start() }
    private val carHandler = Handler(carThread.looper)
    private val car by lazy { BydVehicleReader(app) }
    private val doorLock by lazy { BydDoorLock(app) }
    var lastLock: LockAttempt? = null
        private set

    private val turnRecords = LinkedHashMap<TurnSignal, Map<String, Samples>>()
    private val moments = LinkedHashMap<Moment, List<Reading>>()
    @Volatile var shellReady = false
        private set

    /** 차량 API는 Looper가 있는 전용 스레드에서만 부르고, 응답이 없으면 포기한다. */
    private fun <T> onCar(timeoutMs: Long, block: () -> T): T {
        val task = FutureTask(Callable(block))
        carHandler.post(task)
        return task.get(timeoutMs, TimeUnit.MILLISECONDS)
    }

    // ---- 기본 정보 ----

    fun systemInfo() {
        val size = Point()
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(size)
        val dm = app.resources.displayMetrics
        val lines = listOf(
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.joinToString()}",
            "제조사/모델: ${Build.MANUFACTURER} / ${Build.MODEL} / ${Build.DEVICE}",
            "빌드: ${Build.DISPLAY}",
            "지문: ${Build.FINGERPRINT}",
            "보안 패치: ${Build.VERSION.SECURITY_PATCH}",
            "화면: ${size.x}x${size.y}, 밀도 ${dm.densityDpi}dpi (배율 ${dm.density})",
        )
        report.section("기본 정보", lines.joinToString("\n"))
        report.set("system", Status.OK, "API ${Build.VERSION.SDK_INT}, ${size.x}x${size.y}, ${dm.densityDpi}dpi")
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        report.section("앱 권한", info.requestedPermissions.orEmpty().mapIndexed { i, p ->
            val ok = info.requestedPermissionsFlags!![i] and android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
            "${p.substringAfterLast('.')}: ${if (ok) "허용" else "없음"}"
        }.joinToString("\n"))
    }

    // ---- ADB ----

    fun connectAdb(progress: (String) -> Unit) {
        shellReady = false
        try {
            progress("127.0.0.1:5555 접속 중…")
            val banner = adb.connect { progress("차 화면에 허용 창이 뜨면 '항상 허용'을 체크하고 [허용]을 누르세요. (60초 안에)") }
            report.set("adb", Status.OK, "포트 5555 접속됨")
            report.section("ADB 응답", banner.take(300))
        } catch (e: Exception) {
            val why = when (e) {
                is java.net.ConnectException -> "5555 포트가 닫혀 있음 — 차의 무선 ADB 설정이 꺼져 있는 것으로 보임"
                else -> BydVehicleReader.describe(e)
            }
            report.set("adb", Status.FAIL, why)
            report.set("shell", Status.FAIL, "ADB 접속이 안 되어 시험하지 못함")
            return
        }
        try {
            progress("shell 확인 중…")
            val id = shell("id")
            if ("uid=2000" in id) {
                shellReady = true
                report.set("shell", Status.OK, id.trim().take(60))
            } else report.set("shell", Status.PARTIAL, "예상과 다른 권한: ${id.trim().take(100)}")
            val props = shell("getprop").lines().filter { PROP_FILTER.containsMatchIn(it) }
            report.section("시스템 속성(버전 관련)", props.joinToString("\n"))
            report.section(
                "카메라 파일",
                shell("ls -l /system/framework/bmmcamera.jar /system/lib64/libbmmcamera_jni.so; grep -i camera /system/etc/public.libraries.txt"),
            )
            progress("읽기 기능 목록 조사 중…")
            report.section("부록: 국내판 읽기 메서드", probe("inventory", timeoutS = 15).joinToString("\n"))
        } catch (e: Exception) {
            if (!shellReady) report.set("shell", Status.FAIL, BydVehicleReader.describe(e))
            else report.section("shell 조사 오류", BydVehicleReader.describe(e))
        }
    }

    private fun shell(cmd: String, timeoutMs: Long = 10_000): String {
        if (!adb.isConnected) adb.connect()
        return String(adb.exec("$cmd 2>&1", timeoutMs))
    }

    private fun probe(vararg args: String, timeoutS: Int): List<String> {
        val apk = app.applicationInfo.sourceDir
        val cmd = "CLASSPATH='$apk':/system/framework/bmmcamera.jar timeout $timeoutS app_process /system/bin " +
            "--nice-name=dolphin_diag ${ProbeMain::class.java.name} ${args.joinToString(" ")}"
        val lines = shell(cmd, (timeoutS + 5) * 1000L).lines().map { it.trimEnd() }.filter { it.isNotEmpty() }
        return if (ProbeMain.DONE in lines) lines - ProbeMain.DONE
        else lines + "보조 프로그램이 도중에 끝남(시간 초과 또는 오류)"
    }

    // ---- 방향지시등 ----

    fun recordTurn(want: TurnSignal, progress: (String) -> Unit) {
        progress("'${want.korean}' 상태로 읽는 중… 약 10초 동안 그대로 두세요.")
        val result = LinkedHashMap<String, Samples>()
        val notes = ArrayList<String>()
        try {
            result["앱"] = onCar(10_000) {
                val s = Samples()
                val end = System.nanoTime() + TURN_MS * 1_000_000
                while (System.nanoTime() < end) { s.add(car.turnSignals()); Thread.sleep(50) }
                s
            }
        } catch (e: Exception) { notes += "앱: " + BydVehicleReader.describe(e) }
        if (shellReady) try {
            val lines = probe("turn", TURN_MS.toString(), timeoutS = 15)
            result["shell"] = Samples.decode(lines)
            notes += lines.filterNot { it.startsWith("S|") }.map { "shell: $it" }
        } catch (e: Exception) { notes += "shell: " + BydVehicleReader.describe(e) }
        turnRecords[want] = result
        report.section("방향지시등 — ${want.korean}", result.entries.joinToString("\n") { (src, s) ->
            s.keys().joinToString("\n") { "$src ${Signals.label(it)}: ${s.describe(it)}" }
        } + notes.joinToString("") { "\n$it" })
        Evaluator.turn(turnRecords).let { report.set("turn", it.status, it.detail) }
    }

    fun lastTurnText(want: TurnSignal): String = turnRecords[want]?.entries?.joinToString("\n") { (src, s) ->
        Signals.turnFlashKeys.joinToString("\n") { k -> "$src ${Signals.label(k)}: " + s.describe(k).ifEmpty { "값 없음" } }
    } ?: ""

    // ---- 문, 잠금, 기어, 전원 ----

    fun recordState(moment: Moment, progress: (String) -> Unit) {
        progress("'${moment.korean}' 상태를 읽는 중…")
        val all = ArrayList<Reading>()
        val notes = ArrayList<String>()
        try {
            all += onCar(10_000) { car.snapshot() }.map { it.copy(key = "앱:" + it.key) }
        } catch (e: Exception) { notes += "앱: " + BydVehicleReader.describe(e) }
        if (shellReady) try {
            val lines = probe("state", timeoutS = 15)
            all += ReadingLines.decode(lines).map { it.copy(key = "shell:" + it.key) }
            notes += lines.filterNot { it.startsWith("R|") }.map { "shell: $it" }
        } catch (e: Exception) { notes += "shell: " + BydVehicleReader.describe(e) }
        moments[moment] = all
        report.section("차량 상태 — ${moment.korean}", all.joinToString("\n") {
            "${it.key} ${it.label} = ${it.value ?: "실패(${it.error})"}"
        } + notes.joinToString("") { "\n$it" })
        val flat = moments.values.flatten()
        Evaluator.door(moments).let { report.set("door", it.status, it.detail) }
        Evaluator.lock(moments).let { report.set("lock", it.status, it.detail) }
        Evaluator.gear(flat).let { report.set("gear", it.status, it.detail) }
        Evaluator.power(flat).let { report.set("power", it.status, it.detail) }
    }

    // ---- 카메라 ----

    fun captureCameras(progress: (String) -> Unit) {
        imageDir.listFiles()?.forEach { it.delete() }
        if (!shellReady) {
            report.set("camera", Status.FAIL, "ADB shell이 필요함 — 2번을 먼저 하세요")
            return
        }
        val got = sortedMapOf<Int, String>()
        for (route in listOf("A", "B", "C")) {
            progress("카메라 방법 $route 시험 중… (최대 50초)")
            val log = try {
                shell("rm -rf $REMOTE_DIR")
                val lines = probe("camera", route, REMOTE_DIR, timeoutS = 50)
                for (l in lines) {
                    val p = l.split("|")
                    val ch = if (p.size == 3 && p[0] == "IMG") p[1].toIntOrNull() ?: continue else continue
                    if (ch !in 1..4 || ch in got) continue
                    val jpg = adb.exec("cat $REMOTE_DIR/ch$ch.jpg", 15_000)
                    if (jpg.size > 1000 && jpg[0] == 0xFF.toByte() && jpg[1] == 0xD8.toByte()) {
                        File(imageDir, "channel$ch.jpg").writeBytes(jpg)
                        got[ch] = route
                    }
                }
                lines
            } catch (e: Exception) { listOf(BydVehicleReader.describe(e)) }
            report.section("카메라 방법 $route", log.joinToString("\n"))
            if (got.size == 4) break
        }
        runCatching { shell("rm -rf $REMOTE_DIR") }
        val detail = if (got.isEmpty()) "한 장도 받지 못함"
        else got.entries.joinToString { "채널 ${it.key}(방법 ${it.value})" } + " 저장"
        report.set("camera", if (got.size == 4) Status.OK else if (got.isEmpty()) Status.FAIL else Status.PARTIAL, detail)
    }

    // ---- 문 잠금 / 열림 (쓰기) ----

    fun doorAction(action: LockAttempt.Action, progress: (String) -> Unit) {
        progress("문 ${action.korean} 명령을 보내는 중… 차에서 직접 확인하세요.")
        val a = try {
            onCar(15_000) { doorLock.run(action) }
        } catch (e: Exception) {
            report.set("doorControl", Status.FAIL, "시간 초과 또는 오류: " + BydVehicleReader.describe(e))
            return
        }
        lastLock = a
        report.section("문 ${action.korean} 시도", a.log.joinToString("\n"))
        Evaluator.lockAction(a).let { report.set("doorControl", it.status, it.detail) }
    }

    // ---- 블루투스 ----

    fun measureRssi(phone: PhoneRssi.Phone, number: Int, progress: (String) -> Unit) {
        val r = PhoneRssi.measure(app, phone, progress)
        // 폰 이름과 주소는 보고서에 남기지 않는다.
        report.section("폰 신호 세기 — 폰 $number", "연결 상태: ${phone.connected ?: "알 수 없음"}\n" + r.log.joinToString("\n"))
        report.set(
            "rssi", if (r.values.size >= 3) Status.OK else if (r.values.isNotEmpty()) Status.PARTIAL else Status.FAIL,
            if (r.values.isEmpty()) "신호 세기를 받지 못함" else "폰 $number: ${r.values.joinToString()} dBm (${r.method})",
        )
    }

    companion object {
        private const val TURN_MS = 4_000L
        private const val REMOTE_DIR = "/data/local/tmp/mydolphin_diag"
        private val PROP_FILTER = Regex(
            "^\\[(ro\\.build\\.(display|version|fingerprint|date|type)|ro\\.product\\.(model|name|device)|ro\\.board\\.platform|" +
                "service\\.adb|persist\\.sys\\.adb|ro\\.adb\\.secure|sys\\.byd\\.pano|persist\\.sys\\.byd\\.countrycode|" +
                "[^]]*(mcu|soft|firmware|system)[^]]*ver|vehicle\\.config)", RegexOption.IGNORE_CASE,
        )
    }
}
