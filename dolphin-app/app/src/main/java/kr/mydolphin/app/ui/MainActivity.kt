package kr.mydolphin.app.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kr.mydolphin.app.report.Diagnostics
import kr.mydolphin.app.report.Exporter
import kr.mydolphin.app.report.PhoneRssi
import kr.mydolphin.app.report.Status
import kr.mydolphin.app.vehicle.BydVehicleReader
import kr.mydolphin.app.vehicle.Evaluator.Moment
import kr.mydolphin.app.vehicle.LockAttempt
import kr.mydolphin.app.vehicle.TurnSignal
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** 1단계 진단 화면. 위에서 아래로 번호 순서대로 누르면 된다. */
class MainActivity : Activity() {
    private lateinit var diag: Diagnostics
    private val worker = Executors.newSingleThreadExecutor()
    private var busy = false
    private var saved: Exporter.Saved? = null

    private val actionButtons = ArrayList<Button>()
    private val badges = HashMap<List<String>, TextView>()
    private lateinit var parked: CheckBox
    private lateinit var statusLine: TextView
    private lateinit var turnResult: TextView
    private lateinit var images: GridLayout
    private lateinit var summary: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        diag = Diagnostics(this)
        setContentView(build())
        refresh()
        run("기본 정보 읽는 중…") { diag.systemInfo() }
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    // ---- 화면 구성 ----

    private fun build(): View {
        val list = column().apply { setPadding(dp(24), dp(16), dp(24), dp(32)) }
        list.addView(text("내 돌핀 진단", 30f, bold = true))
        list.addView(text("차 상태를 읽기만 합니다. 차를 조작하지 않습니다.", 18f, DIM))

        parked = CheckBox(this).apply {
            text = "안전한 곳에 주차했고, P단과 주차 브레이크를 확인했습니다"
            textSize = 20f; setTextColor(Color.WHITE); setPadding(dp(12), dp(16), 0, dp(16))
            setOnCheckedChangeListener { _, _ -> refresh() }
        }
        list.addView(parked)

        list.addView(card("1. 기본 정보", listOf("system"), "앱을 켜면 자동으로 읽습니다."))

        list.addView(card("2. 차 연결 (ADB)", listOf("adb", "shell"),
            "허용 창이 뜨면 '항상 허용'을 체크하고 [허용]을 누르세요.").also {
            it.addView(buttons("연결하기" to { run("연결 중…") { diag.connectAdb(::progress) } }))
        })

        turnResult = text("", 18f, DIM)
        list.addView(card("3. 방향지시등", listOf("turn"),
            "먼저 레버나 비상등 버튼으로 상태를 만든 뒤, 같은 이름의 버튼을 누르세요. 네 가지를 모두 합니다.").also {
            it.addView(buttons(
                turnButton("모두 끔", TurnSignal.OFF), turnButton("왼쪽 켬", TurnSignal.LEFT),
                turnButton("오른쪽 켬", TurnSignal.RIGHT), turnButton("비상등 켬", TurnSignal.HAZARD),
            ))
            it.addView(turnResult)
        })

        images = GridLayout(this).apply { columnCount = 2 }
        list.addView(card("4. 카메라", listOf("camera"),
            "순정 카메라 화면을 끄고 누르세요. 최대 3분 걸립니다. 낮에 하면 색도 확인할 수 있습니다.").also {
            it.addView(buttons("카메라 4개 찍기" to {
                run("카메라 시험 중…", after = ::showImages) { diag.captureCameras(::progress) }
            }))
            it.addView(images)
        })

        list.addView(card("5. 문 · 잠금 · 기어 · 전원", listOf("door", "lock", "gear", "power"),
            "차 안에서 실제로 그 상태를 만든 뒤 같은 이름의 버튼을 누르세요. 키는 몸에 지니세요.").also {
            it.addView(buttons(*Moment.values().map { m ->
                m.korean to { run("읽는 중…") { diag.recordState(m, ::progress) } }
            }.toTypedArray()))
        })

        list.addView(card("6. 문 잠그기 / 열기", listOf("doorControl"),
            "주차하고 키를 지닌 채 누르세요. 누른 뒤 차가 실제로 잠겼는지 꼭 눈으로 확인하세요. " +
            "돌핀에서 될지는 해봐야 알 수 있고, 안 될 수도 있습니다.").also {
            it.addView(buttons(
                "문 잠그기" to { run("문 잠그는 중…") { diag.doorAction(LockAttempt.Action.LOCK, ::progress) } },
                "문 열기" to { run("문 여는 중…") { diag.doorAction(LockAttempt.Action.UNLOCK, ::progress) } },
            ))
        })

        list.addView(card("7. 폰 신호 세기", listOf("rssi"), "폰을 차 블루투스에 연결한 상태에서 누르고, 내 폰을 고르세요.").also {
            it.addView(buttons("폰 고르기" to ::choosePhone))
        })

        summary = text("", 18f).apply { typeface = Typeface.MONOSPACE }
        list.addView(card("8. 결과 저장", emptyList(), "Download/MyDolphin 폴더에 저장합니다. 자동으로 전송하지 않습니다.").also {
            it.addView(buttons("저장하기" to ::save, "공유하기" to ::share))
            it.addView(summary)
        })

        statusLine = text("", 20f, Color.WHITE, bold = true).apply {
            setBackgroundColor(0xFF1E3A4C.toInt()); setPadding(dp(24), dp(14), dp(24), dp(14))
        }
        return column().apply {
            setBackgroundColor(BG)
            fitsSystemWindows = true
            addView(statusLine)
            addView(ScrollView(this@MainActivity).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
    }

    private fun turnButton(label: String, t: TurnSignal) = label to {
        run("읽는 중…", after = { turnResult.text = "[${t.korean}] 읽은 값\n" + diag.lastTurnText(t) }) {
            diag.recordTurn(t, ::progress)
        }
    }

    private fun card(title: String, ids: List<String>, help: String) = column().apply {
        background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(16).toFloat() }
        setPadding(dp(20), dp(16), dp(20), dp(16))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }
        addView(text(title, 24f, bold = true))
        addView(text(help, 18f, DIM))
        if (ids.isNotEmpty()) addView(text("", 18f).also { badges[ids] = it })
    }

    private fun buttons(vararg items: Pair<String, () -> Unit>): View = GridLayout(this).apply {
        columnCount = 2
        for ((label, action) in items) addView(Button(this@MainActivity).apply {
            text = label; textSize = 20f; isAllCaps = false; minHeight = dp(72)
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(ACCENT); cornerRadius = dp(12).toFloat() }
            setOnClickListener { action() }
            actionButtons += this
        }, GridLayout.LayoutParams().apply {
            width = 0; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
            setMargins(0, dp(8), dp(10), dp(4))
        })
    }

    // ---- 동작 ----

    private fun run(message: String, after: () -> Unit = {}, job: () -> Unit) {
        if (busy) return
        busy = true
        statusLine.text = message
        refresh()
        worker.execute {
            val error = try { job(); null } catch (t: Throwable) { BydVehicleReader.describe(t) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                statusLine.text = if (error == null) "끝났습니다. 다음 번호로 가세요." else "오류: $error"
                after()
                refresh()
            }
        }
    }

    private fun progress(s: String) = runOnUiThread { statusLine.text = s }

    private fun refresh() {
        val enabled = !busy && parked.isChecked
        for (b in actionButtons) { b.isEnabled = enabled; b.alpha = if (enabled) 1f else 0.4f }
        if (!busy && !parked.isChecked) statusLine.text = "주차 확인을 체크하면 시작할 수 있습니다."
        for ((ids, view) in badges) {
            val items = diag.report.items.filter { it.id in ids }
            view.text = items.joinToString("\n") { i ->
                val mark = when (i.status) {
                    Status.OK -> "✅"; Status.PARTIAL -> "⚠️"; Status.FAIL -> "❌"; Status.NOT_RUN -> "▫️"
                }
                "$mark ${i.title}: ${i.status.korean}" + if (i.detail.isEmpty()) "" else "\n     ${i.detail}"
            }
        }
    }

    private fun showImages() {
        images.removeAllViews()
        for (ch in 1..4) {
            val f = File(diag.imageDir, "channel$ch.jpg")
            val cell = column().apply { addView(text("채널 $ch" + if (f.exists()) "" else " — 없음", 18f)) }
            if (f.exists()) cell.addView(ImageView(this).apply {
                adjustViewBounds = true
                setImageBitmap(BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 2 }))
            })
            images.addView(cell, GridLayout.LayoutParams().apply {
                width = 0; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f); setMargins(0, dp(8), dp(10), 0)
            })
        }
    }

    private fun choosePhone() {
        val phones = try { PhoneRssi.phones() } catch (t: Throwable) {
            statusLine.text = "오류: " + BydVehicleReader.describe(t); return
        }
        if (phones.isEmpty()) {
            diag.report.set("rssi", Status.FAIL, "앱에서 보이는 등록된 폰이 없음")
            statusLine.text = "차에 등록된 폰이 보이지 않습니다."
            refresh()
            return
        }
        val names = phones.map { it.name + when (it.connected) { true -> " (연결됨)"; false -> " (연결 안 됨)"; null -> "" } }
        AlertDialog.Builder(this).setTitle("내 폰을 고르세요")
            .setItems(names.toTypedArray()) { _, i ->
                run("신호 세기 재는 중…") { diag.measureRssi(phones[i], i + 1, ::progress) }
            }.setNegativeButton("취소", null).show()
    }

    private fun save() = run("저장 중…", after = {
        saved?.let { summary.text = "저장됨: Download/MyDolphin/${it.baseName}.zip" }
        Unit
    }) {
        val now = Date()
        val text = diag.report.render(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA).format(now))
        val pics = diag.imageDir.listFiles()?.sortedBy { it.name }.orEmpty()
        saved = Exporter.save(this, SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now), text, pics)
    }

    private fun share() {
        val s = saved ?: run { statusLine.text = "먼저 [저장하기]를 누르세요."; return }
        val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, s.zip)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(Intent.createChooser(send, "보낼 앱 고르기")) } catch (e: Exception) {
            Toast.makeText(this, "공유할 수 있는 앱이 없습니다. USB로 옮겨 주세요.", Toast.LENGTH_LONG).show()
        }
    }

    // ---- 작은 도구 ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun text(s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); setPadding(0, dp(4), 0, dp(4))
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    companion object {
        private const val BG = 0xFF101418.toInt()
        private const val CARD = 0xFF1C2329.toInt()
        private const val ACCENT = 0xFF1565C0.toInt()
        private const val DIM = 0xFFB0BEC5.toInt()
    }
}
