package io.github.ccch1mneyyy.dsh_app.chatconsole

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * The console's own settings: the OpenAI-compatible endpoint / key / model the
 * direct chat talks to, plus the one-tap Alpine install. Opened by long-pressing
 * the beacon. Modelled on RainShell's settings screen (base.apk, dev.rain.shell).
 */
class ChatConsoleConfigActivity : Activity() {
    private lateinit var endpoint: EditText
    private lateinit var key: EditText
    private lateinit var model: EditText
    private lateinit var hint: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(18), px(20), px(16))
            setBackgroundColor(0xF2121620.toInt())
        }

        fun label(text: String) = TextView(this).apply {
            this.text = text
            setTextColor(0xFF9FB4D0.toInt())
            textSize = 12f
            setPadding(0, px(8), 0, px(2))
        }

        endpoint = EditText(this).apply {
            hint = "https://api.example.com/v1"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(0xFFE8F2FF.toInt())
            setHintTextColor(0xFF54657D.toInt())
        }
        key = EditText(this).apply {
            hint = "API Key（留空则不修改）"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(0xFFE8F2FF.toInt())
            setHintTextColor(0xFF54657D.toInt())
        }
        model = EditText(this).apply {
            hint = "模型名，例如 deepseek-chat"
            setTextColor(0xFFE8F2FF.toInt())
            setHintTextColor(0xFF54657D.toInt())
        }

        box.addView(label("接口地址（含 /v1，不含 /chat/completions）"))
        box.addView(endpoint)
        box.addView(label("API Key"))
        box.addView(key)
        box.addView(label("模型"))
        box.addView(model)

        hint = TextView(this).apply {
            setTextColor(0xFF7BE7FF.toInt())
            textSize = 12f
            setPadding(0, px(10), 0, px(4))
        }
        box.addView(hint)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun button(text: String, weight: Float, onClick: () -> Unit) =
            Button(this).apply {
                this.text = text
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight)
                setOnClickListener { onClick() }
            }

        row.addView(button("安装 Linux", 1f) {
            hint.text = "正在解包 Alpine…"
            Thread {
                val r = RainShell.install(applicationContext)
                runOnUiThread {
                    hint.text = if (r["ok"] == true) "Alpine 已就绪" else "安装失败: ${r["error"]}"
                }
            }.start()
        })
        row.addView(button("保存", 1f) {
            RainShell.saveConfig(
                applicationContext,
                mapOf(
                    "endpoint" to endpoint.text.toString(),
                    "key" to key.text.toString(),
                    "model" to model.text.toString(),
                ),
            )
            Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
            finish()
        })
        box.addView(row)

        val scroll = android.widget.ScrollView(this).apply { addView(box) }
        setContentView(scroll)

        val cfg = RainShell.config(this)
        endpoint.setText(cfg["endpoint"] as? String ?: "")
        model.setText(cfg["model"] as? String ?: "")
        hint.text = if (cfg["installed"] == true) "Alpine 已就绪" else "Alpine 未安装"
    }
}
