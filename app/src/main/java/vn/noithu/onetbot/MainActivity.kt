package vn.noithu.onetbot

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    companion object {
        const val EXTRA_REQ_PROJECTION = "req_projection"
        private const val REQ_PROJECTION = 77
    }

    private lateinit var prefs: Prefs
    private lateinit var state: TextView
    private val fields = LinkedHashMap<String, EditText>()

    @SuppressLint("SetTextI18n")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        Logger.init(this)
        val d = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt())
        }
        fun text(s: String, size: Float = 14f) = TextView(this).apply { text = s; textSize = size; setPadding(0, (6 * d).toInt(), 0, (6 * d).toInt()) }
        fun button(s: String, f: () -> Unit) = Button(this).apply { text = s; isAllCaps = false; setOnClickListener { f() } }

        root.addView(text("Onet Bot – tự chơi Pikachu / Onet", 20f))
        Logger.lastCrash(this)?.let { crash ->
            root.addView(text("⚠️ Lần trước app bị lỗi văng. Bấm nút dưới để copy rồi dán gửi cho người hỗ trợ:", 14f))
            root.addView(text(crash.lines().take(8).joinToString("\n"), 11f))
            root.addView(button("Copy thông tin lỗi") {
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("onetbot-crash", crash))
                Toast.makeText(this, "Đã copy – dán vào tin nhắn để gửi", Toast.LENGTH_LONG).show()
            })
            root.addView(button("Xoá thông báo lỗi") { Logger.clearCrash(this); recreate() })
        }
        state = text("")
        root.addView(state)
        root.addView(text(
            "Cách dùng:\n" +
                "1. Bấm \"Bật dịch vụ Trợ năng\" → chọn Onet Bot → Bật (cho phép chụp màn hình và thao tác).\n" +
                "2. Mở game, vào một màn chơi lúc bàn cờ còn đầy.\n" +
                "3. Trên nút nổi: ▦ để kiểm tra/chỉnh lưới (khung xanh phải trùng bàn cờ, chấm đỏ nằm giữa từng ô) → Lưu.\n" +
                "4. Bấm ▶ để tự chơi, ❚❚ để dừng.\n\n" +
                "⚠ LDPlayer: ảnh chụp bằng quyền \"Bắt đầu ngay\" thường bị ĐEN ở vùng game. Hãy bật Root: " +
                "Cài đặt LDPlayer → Cài đặt khác → Quyền ROOT → Bật → Lưu, khởi động lại giả lập. " +
                "Bot sẽ tự chụp bằng root (nếu hiện hộp thoại Superuser thì bấm Cho phép/Luôn cho phép).\n\n" +
                "Bot tự chụp màn hình, nhận dạng hình, tìm chuỗi nước đi phá hết bàn (ưu tiên nước giữ được nhiều đường nối nhất, " +
                "tự đoán kiểu dồn ô của từng màn), rồi tự bấm."
        ))
        root.addView(button("Bật dịch vụ Trợ năng") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(button("Hiện lại nút nổi") {
            val svc = BotService.instance
            if (svc == null) Toast.makeText(this, "Hãy bật dịch vụ Trợ năng trước", Toast.LENGTH_SHORT).show()
            else { svc.showPanel(); Toast.makeText(this, "Đã hiện nút nổi", Toast.LENGTH_SHORT).show() }
        })
        root.addView(button("Mở game Onet Plus") {
            val i = packageManager.getLaunchIntentForPackage("com.onet.plus")
            if (i != null) startActivity(i) else Toast.makeText(this, "Chưa cài com.onet.plus", Toast.LENGTH_SHORT).show()
        })

        root.addView(text("\nCài đặt", 17f))
        fun field(key: String, label: String, value: String, decimal: Boolean = false) {
            root.addView(text(label, 13f))
            val e = EditText(this).apply {
                setText(value)
                inputType = InputType.TYPE_CLASS_NUMBER or (if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0)
            }
            root.addView(e, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            fields[key] = e
        }
        field("tapGap", "Nghỉ giữa 2 lần chạm của một cặp (ms)", prefs.tapGapMs.toString())
        field("afterMove", "Chờ sau mỗi cặp để hiệu ứng biến mất (ms)", prefs.afterMoveMs.toString())
        field("budget", "Thời gian suy nghĩ tối đa mỗi nước (ms)", prefs.budgetMs.toString())
        field("movesPerScan", "Số cặp bấm mỗi lần chụp khi đã chắc kiểu dồn ô (1 = an toàn nhất)", prefs.movesPerScan.toString())
        field("threshold", "Ngưỡng giống hình (mặc định 15; tăng nếu cùng hình mà không nhận ra, giảm nếu nhầm hình)", prefs.matchThreshold.toString(), decimal = true)
        field("maxGroup", "Số ô tối đa của một loại hình (Pikachu = 4; 0 = không giới hạn)", prefs.maxGroup.toString())
        root.addView(button("Lưu cài đặt") { save() })
        root.addView(button("Xoá các lưới đã lưu (dò lại từ đầu)") {
            prefs.clearGrids(); Toast.makeText(this, "Đã xoá", Toast.LENGTH_SHORT).show()
        })
        setContentView(ScrollView(this).apply { addView(root) })
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        // chỉ hỏi 1 lần (không hỏi lại khi màn hình xoay làm Activity tạo lại)
        if (savedInstanceState == null && intent?.getBooleanExtra(EXTRA_REQ_PROJECTION, false) == true) {
            intent.removeExtra(EXTRA_REQ_PROJECTION)
            requestProjection()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_REQ_PROJECTION, false) && ProjectionService.instance == null) requestProjection()
    }

    private fun requestProjection() {
        try {
            val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            Logger.i("Xin quyền MediaProjection")
            @Suppress("DEPRECATION")
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION)
        } catch (t: Throwable) {
            Logger.e("Không mở được hộp thoại xin quyền chụp", t)
            Toast.makeText(this, "Lỗi xin quyền chụp: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PROJECTION) return
        Logger.i("Kết quả xin quyền chụp: ${if (resultCode == RESULT_OK) "ĐỒNG Ý" else "từ chối"}")
        if (resultCode == RESULT_OK && data != null) {
            try {
                ProjectionService.start(this, resultCode, data)
                Toast.makeText(this, "Đã bật chụp màn hình – quay lại game", Toast.LENGTH_LONG).show()
                moveTaskToBack(true)
            } catch (t: Throwable) {
                Logger.e("Không khởi động được dịch vụ chụp", t)
                Toast.makeText(this, "Lỗi bật chụp màn hình: ${t.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun save() {
        fun i(k: String, def: Int) = fields[k]?.text?.toString()?.toIntOrNull() ?: def
        prefs.tapGapMs = i("tapGap", 70).coerceIn(0, 2000)
        prefs.afterMoveMs = i("afterMove", 380).coerceIn(0, 5000)
        prefs.budgetMs = i("budget", 700).coerceIn(50, 10000)
        prefs.movesPerScan = i("movesPerScan", 1).coerceIn(1, 5)
        prefs.maxGroup = i("maxGroup", 4).coerceIn(0, 64)
        prefs.matchThreshold = (fields["threshold"]?.text?.toString()?.toFloatOrNull() ?: 15f).coerceIn(2f, 80f)
        Toast.makeText(this, "Đã lưu", Toast.LENGTH_SHORT).show()
    }

    @SuppressLint("SetTextI18n")
    override fun onResume() {
        super.onResume()
        Logger.init(this)
        BotService.instance?.let { runCatching { it.showPanel() } }
        state.text = (if (BotService.instance != null) "✅ Dịch vụ đang bật – nút nổi đã hiện trên màn hình."
        else "⚠️ Dịch vụ chưa bật.") +
            (if (ProjectionService.instance != null) "\n✅ Chụp màn hình dự phòng: đang bật" else "") +
            "\n📄 Log & ảnh debug: ${Logger.dir}"
    }
}
