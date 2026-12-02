package dev.local.screenrec

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var button: Button
    private lateinit var last: TextView
    private lateinit var mic: Switch
    private lateinit var sim: Switch

    private val tick = object : Runnable {
        override fun run() {
            render()
            main.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(24)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        status = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            setTypeface(typeface, Typeface.BOLD)
        }
        button = Button(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setOnClickListener { toggle() }
        }
        mic = Switch(this).apply {
            text = "마이크 소리도 같이 녹음"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            isChecked = Prefs.mic(this@MainActivity)
            setOnCheckedChangeListener { _, on ->
                Prefs.setMic(this@MainActivity, on)
                if (on && !granted(Manifest.permission.RECORD_AUDIO)) {
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
                }
            }
        }
        sim = Switch(this).apply {
            text = "유심 없음 알림 숨기기"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setOnClickListener {
                val on = isChecked
                Prefs.setHideSim(this@MainActivity, on)
                if (on && !SimHider.allowed(this@MainActivity)) {
                    startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                }
            }
        }
        val simHint = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            text = "처음 켤 때 알림 접근 화면이 열려요. 거기서 \"유심 없음 알림 숨기기\"를 켜 주세요. 유심 없음 알림만 지우고 다른 알림은 건드리지 않아요."
        }
        last = TextView(this).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f) }
        val hint = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            text = listOf(
                "녹화를 시작하면 홈 화면으로 나갈게요. 찍을 앱을 열면 돼요.",
                "멈출 때는 알림창의 \"멈추기\"를 눌러요.",
                "알림창 빠른 설정에 \"화면 녹화\" 타일을 넣어 두면 다른 앱을 띄운 채로 켜고 끌 수 있어요.",
                "화면이 꺼져 있는 동안은 영상이 검은 화면으로 이어져요.",
                "영상은 내장 메모리 Movies/ScreenRec에 저장하고 갤러리에도 보여요.",
            ).joinToString("\n\n") { "· $it" }
        }
        fun gap(h: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(h) }
        root.addView(status)
        root.addView(button, gap(20))
        root.addView(mic, gap(16))
        root.addView(sim, gap(16))
        root.addView(simHint, gap(4))
        root.addView(last, gap(16))
        root.addView(hint, gap(28))
        setContentView(root)

        val ask = buildList {
            if (Build.VERSION.SDK_INT <= 28) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Prefs.mic(this@MainActivity)) add(Manifest.permission.RECORD_AUDIO)
        }.filterNot { granted(it) }
        if (ask.isNotEmpty()) requestPermissions(ask.toTypedArray(), REQ_START)
    }

    override fun onResume() {
        super.onResume()
        main.post(tick)
    }

    override fun onPause() {
        main.removeCallbacks(tick)
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC && !granted(Manifest.permission.RECORD_AUDIO)) {
            mic.isChecked = false
        }
    }

    private fun toggle() {
        if (RecorderService.running) {
            RecorderService.stop(this)
            main.postDelayed({ render() }, 300)
        } else {
            startActivity(Intent(this, StartActivity::class.java).putExtra(StartActivity.EXTRA_GO_HOME, true))
        }
    }

    private fun render() {
        if (RecorderService.running) {
            val s = (SystemClock.elapsedRealtime() - RecorderService.startedAt) / 1000
            status.text = "녹화하고 있어요 · ${RecorderService.clock(s)}"
            button.text = "녹화 멈추기"
        } else {
            status.text = "녹화하고 있지 않아요"
            button.text = "녹화 시작"
        }
        last.text = Prefs.last(this)?.let { "마지막 녹화: $it" } ?: ""
        sim.isChecked = Prefs.hideSim(this) && SimHider.allowed(this)
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQ_START = 1
        private const val REQ_MIC = 2
    }
}
