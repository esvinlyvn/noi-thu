package vn.noithu.onetbot

import android.annotation.SuppressLint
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

    private lateinit var prefs: Prefs
    private lateinit var state: TextView
    private val fields = LinkedHashMap<String, EditText>()

    @SuppressLint("SetTextI18n")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        val d = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt())
        }
        fun text(s: String, size: Float = 14f) = TextView(this).apply { text = s; textSize = size; setPadding(0, (6 * d).toInt(), 0, (6 * d).toInt()) }
        fun button(s: String, f: () -> Unit) = Button(this).apply { text = s; isAllCaps = false; setOnClickListener { f() } }

        root.addView(text("Onet Bot – tự chơi Pikachu / Onet", 20f))
        state = text("")
        root.addView(state)
        root.addView(text(
            "Cách dùng:\n" +
                "1. Bấm \"Bật dịch vụ Trợ năng\" → chọn Onet Bot → Bật (cho phép chụp màn hình và thao tác).\n" +
                "2. Mở game, vào một màn chơi lúc bàn cờ còn đầy.\n" +
                "3. Trên nút nổi: ▦ để kiểm tra/chỉnh lưới (khung xanh phải trùng bàn cờ, chấm đỏ nằm giữa từng ô) → Lưu.\n" +
                "4. Bấm ▶ để tự chơi, ■ để dừng. Phím Giảm âm lượng = dừng khẩn cấp.\n\n" +
                "Bot tự chụp màn hình, nhận dạng hình, tìm chuỗi nước đi phá hết bàn (ưu tiên nước giữ được nhiều đường nối nhất, " +
                "tự đoán kiểu dồn ô của từng màn), rồi tự bấm."
        ))
        root.addView(button("Bật dịch vụ Trợ năng") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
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
        state.text = if (BotService.instance != null) "✅ Dịch vụ đang bật – nút nổi đã hiện trên màn hình."
        else "⚠️ Dịch vụ chưa bật."
    }
}
