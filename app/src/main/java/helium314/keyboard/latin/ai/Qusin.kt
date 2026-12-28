// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.ai

import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.graphics.Color
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.text.InputType
import android.util.AttributeSet
import android.util.Base64
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.*
import helium314.keyboard.latin.LatinIME
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.concurrent.thread

class Store(c: Context) {
    val p: SharedPreferences = c.getSharedPreferences("qusin_ai", 0)
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("qusin", null) as SecretKey?)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("qusin", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
        }.generateKey()
    }
    var n: Int
        get() = p.getInt("n", 0)
        set(v) = p.edit().putInt("n", v).apply()
    var count: Int
        get() = p.getInt("count", 1)
        set(v) = p.edit().putInt("count", v).apply()
    private fun k(s: String) = if (n == 0) s else "$s$n"
    fun get(k: String) = p.getString(k(k), "") ?: ""
    fun put(k: String, v: String) = p.edit().putString(k(k), v).apply()
    fun profileName(i: Int) = p.getString(if (i == 0) "name" else "name$i", "").orEmpty().ifEmpty { "${t("Hồ sơ")} ${i + 1}" }
    private fun enc(v: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(v.toByteArray()), Base64.NO_WRAP)
    }
    private fun dec(v: String): String {
        val b = Base64.decode(v, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
        return String(c.doFinal(b, 12, b.size - 12))
    }
    fun models(): Array<String> {
        val c = open("/models"); c.check()
        val a = JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("data")
        return Array(a.length()) { a.getJSONObject(it).getString("id") }.sortedArray()
    }
    var apiKey: String
        get() = runCatching { dec(get("key")) }.getOrDefault("")
        set(v) = put("key", enc(v))
    var history: JSONArray
        get() = runCatching {
            val r = p.getString("history", "").orEmpty()
            JSONArray(if (r.startsWith("[")) r else dec(r))
        }.getOrDefault(JSONArray())
        set(v) = p.edit().putString("history", enc(v.toString())).apply()

    fun open(path: String): HttpURLConnection =
        (URL(get("url").trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000; readTimeout = 60000
            instanceFollowRedirects = false
            setRequestProperty("Authorization", "Bearer $apiKey")
        }
}

fun HttpURLConnection.check() {
    if (responseCode !in 200..299) error("HTTP $responseCode: " + errorStream?.bufferedReader()?.readText()?.take(300))
}

class AiPanel(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    private val store = Store(context)
    private val ime get() = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<LatinIME>().firstOrNull() ?: LatinIME.qusinInstance
    private val body = LinearLayout(context).apply { orientation = VERTICAL; visibility = GONE }
    private val list = LinearLayout(context).apply { orientation = VERTICAL }
    private val scroll = ScrollView(context).apply { addView(list) }
    private val input = EditText(context).apply { hint = t("Hỏi Qusin AI…"); maxLines = 2; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY) }
    private var chat = newChat()
    @Volatile private var running: HttpURLConnection? = null
    @Volatile private var cancelled = false
    private val send = button(t("Gửi")) { if (running == null) ask() else stop() }
    private val toggle = button("✨ Qusin AI") { if (body.visibility == GONE) show() else hide() }

    private val modelButton = button("Model") { pickModel() }

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.rgb(32, 33, 36))
        addView(toggle, LayoutParams(-1, dp(40)))
        body.addView(modelButton)
        body.addView(row(button(t("Lịch sử")) { showHistory() }, button(t("Chat mới")) { stop(); chat = newChat(); render() },
            button(t("Cài đặt")) {
                hide()
                context.startActivity(Intent(context, AiSettings::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }))
        val h = resources.displayMetrics.heightPixels
        body.addView(scroll, LayoutParams(-1, (h * if (h > resources.displayMetrics.widthPixels) 0.22 else 0.15).toInt()))
        val line = LinearLayout(context)
        line.addView(input, LayoutParams(0, -2, 1f)); line.addView(send)
        body.addView(line)
        addView(body)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun button(t: String, f: () -> Unit) = Button(context).apply { text = t; isAllCaps = false; setOnClickListener { f() } }
    private fun row(vararg v: View) = LinearLayout(context).apply { v.forEach { addView(it, LayoutParams(0, -2, 1f)) } }
    private fun text(t: String) = TextView(context).apply { text = t; setTextColor(Color.WHITE); setPadding(dp(8), dp(4), dp(8), dp(4)) }
    private fun newChat() = JSONObject().put("id", System.currentTimeMillis()).put("m", JSONArray())

    private fun show() {
        val ime = ime ?: return
        if (ime.isSensitiveField) { Toast.makeText(context, t("AI tắt ở ô mật khẩu / ẩn danh"), Toast.LENGTH_SHORT).show(); return }
        body.visibility = VISIBLE; toggle.text = t("Đóng AI ✕")
        input.requestFocus()
        val info = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        ime.setAiTarget(input.onCreateInputConnection(info))
        input.setOnClickListener { ime.setAiTarget(input.onCreateInputConnection(info)) }
        render()
    }

    fun hide() {
        if (body.visibility == GONE) return
        stop(); ime?.setAiTarget(null)
        body.visibility = GONE; toggle.text = "✨ Qusin AI"
    }

    private fun pickModel() {
        stop()
        list.removeAllViews()
        for (i in 0 until store.count) list.addView(button((if (i == store.n) "● " else "") + store.profileName(i)) {
            store.n = i; pickModel()
        })
        val status = text(t("Đang tải model…"))
        list.addView(status)
        thread {
            val r = runCatching { store.models() }
            post {
                if (status.parent !== list) return@post
                r.onSuccess { ids -> list.removeView(status); ids.forEach { id -> list.addView(button(id) { store.put("model", id); render() }) } }
                r.onFailure { status.text = "${t("Lỗi")}: ${it.message}" }
            }
        }
    }

    private fun render() {
        list.removeAllViews()
        modelButton.text = store.get("model").ifEmpty { "Model" } + " ▾"
        val m = chat.getJSONArray("m")
        if (store.get("url").isEmpty() || store.get("model").isEmpty()) list.addView(text(t("Chưa cấu hình. Bấm Cài đặt.")))
        for (i in 0 until m.length()) {
            val o = m.getJSONObject(i)
            val c = o.getString("content")
            val me = o.getString("role") == "user"
            list.addView(text((if (me) t("Bạn: ") else "AI: ") + c))
            if (!me) list.addView(row(button(t("Chèn")) { ime?.insertFromAi(c, input) }, button(t("Sao chép")) {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("AI", c))
            }))
        }
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun save() {
        val h = store.history
        val out = JSONArray().put(chat)
        for (i in 0 until h.length()) if (out.length() < 100 && h.getJSONObject(i).getLong("id") != chat.getLong("id")) out.put(h.getJSONObject(i))
        store.history = out
    }

    // Gõ vào ô chat rồi bấm Lịch sử để tìm
    private fun showHistory() {
        stop()
        val q = input.text.toString().trim()
        val h = store.history
        list.removeAllViews()
        list.addView(button(t("Xóa hết lịch sử")) { store.history = JSONArray(); chat = newChat(); showHistory() })
        for (i in 0 until h.length()) {
            val c = h.getJSONObject(i)
            if (!c.toString().contains(q, true)) continue
            val title = c.getJSONArray("m").optJSONObject(0)?.optString("content")?.take(40) ?: continue
            val line = LinearLayout(context)
            line.addView(button(title) { chat = c; input.setText(""); ime?.setAiTarget(null); show() }, LayoutParams(0, -2, 1f))
            line.addView(button("✕") {
                h.remove(i); store.history = h
                if (chat.getLong("id") == c.getLong("id")) chat = newChat()
                showHistory()
            })
            list.addView(line)
        }
    }

    private fun stop() {
        cancelled = true
        running?.let { thread { it.disconnect() } }
    }

    private fun ask() {
        val q = input.text.toString().trim()
        if (q.isEmpty() || store.get("url").isEmpty() || store.get("model").isEmpty()) return render()
        input.setText(""); ime?.setAiTarget(null); show()
        val target = chat
        val m = target.getJSONArray("m")
        m.put(JSONObject().put("role", "user").put("content", q))
        render()
        val answer = text("AI: …"); list.addView(answer)
        val req = JSONArray()
        store.get("system").takeIf { it.isNotBlank() }?.let { req.put(JSONObject().put("role", "system").put("content", it)) }
        for (i in 0 until m.length()) req.put(m.getJSONObject(i))
        val payload = JSONObject().put("model", store.get("model")).put("stream", true).put("messages", req).toString()
        cancelled = false; send.text = t("Dừng")
        val conn = runCatching { store.open("/chat/completions") }.getOrElse { send.text = t("Gửi"); answer.text = "${t("Lỗi")}: ${it.message}"; return }
        running = conn
        thread {
            val out = StringBuilder()
            val err = runCatching {
                conn.requestMethod = "POST"; conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(payload.toByteArray()) }
                conn.check()
                conn.inputStream.bufferedReader().useLines { lines ->
                    for (l in lines) {
                        if (cancelled || l == "data: [DONE]") break
                        if (!l.startsWith("data:")) continue
                        val d = JSONObject(l.substring(5)).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: continue
                        if (d.isNull("content")) continue
                        out.append(d.getString("content"))
                        val now = out.toString()
                        post { answer.text = "AI: $now"; scroll.fullScroll(View.FOCUS_DOWN) }
                    }
                }
            }.exceptionOrNull()
            post {
                running = null; send.text = t("Gửi")
                if (out.isNotEmpty()) m.put(JSONObject().put("role", "assistant").put("content", out.toString()))
                if (chat === target) {
                    save(); render()
                    if (err != null && !cancelled) list.addView(text("${t("Lỗi")}: ${err.message}"))
                }
            }
        }
    }
}

class AiSettings : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val s = Store(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; setPadding(48, 48, 48, 48) }
        fun field(label: String, value: String) = EditText(this).also {
            root.addView(TextView(this).apply { text = label }); it.setText(value); root.addView(it)
        }
        val profile = Button(this).apply { text = s.profileName(s.n) + " ▾" }
        root.addView(profile)
        val name = field(t("Tên hồ sơ"), s.profileName(s.n))
        val url = field("Base URL (vd. https://api.openai.com/v1)", s.get("url"))
        val key = field("API key", s.apiKey).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        val model = field("Model", s.get("model"))
        val system = field("System prompt", s.get("system"))
        fun save() {
            s.put("name", name.text.toString().trim())
            s.put("url", url.text.toString().trim()); s.apiKey = key.text.toString().trim()
            s.put("model", model.text.toString().trim()); s.put("system", system.text.toString())
            if (url.text.startsWith("http://")) Toast.makeText(this, t("Cảnh báo: http:// không mã hóa, API key có thể bị lộ"), Toast.LENGTH_LONG).show()
        }
        profile.setOnClickListener {
            save()
            val items = Array(s.count) { s.profileName(it) } + t("+ Thêm hồ sơ")
            AlertDialog.Builder(this).setItems(items) { _, i ->
                if (i == s.count) s.count = i + 1
                s.n = i; recreate()
            }.show()
        }
        root.addView(Button(this).apply { text = t("Tải model / Kiểm tra kết nối"); setOnClickListener {
            save()
            thread {
                val r = runCatching {
                    s.models()
                }
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    r.onSuccess { ids -> AlertDialog.Builder(this@AiSettings).setTitle(t("Chọn model"))
                        .setItems(ids) { _, i -> model.setText(ids[i]); save() }.show() }
                    r.onFailure { Toast.makeText(this@AiSettings, "${t("Lỗi")}: ${it.message}", Toast.LENGTH_LONG).show() }
                }
            }
        } })
        root.addView(Button(this).apply { text = t("Lưu"); setOnClickListener { save(); finish() } })
        setContentView(ScrollView(this).apply { addView(root) })
    }
}

private val TR = mapOf(
    "Gửi" to arrayOf("Send","发送","보내기","送信"),
    "Dừng" to arrayOf("Stop","停止","중지","停止"),
    "Hỏi Qusin AI…" to arrayOf("Ask Qusin AI…","向 Qusin AI 提问…","Qusin AI에게 묻기…","Qusin AI に質問…"),
    "Lịch sử" to arrayOf("History","历史","기록","履歴"),
    "Chat mới" to arrayOf("New chat","新对话","새 채팅","新規チャット"),
    "Cài đặt" to arrayOf("Settings","设置","설정","設定"),
    "Đóng AI ✕" to arrayOf("Close AI ✕","关闭 AI ✕","AI 닫기 ✕","AI を閉じる ✕"),
    "AI tắt ở ô mật khẩu / ẩn danh" to arrayOf("AI is off in password/incognito fields","密码框或无痕模式下 AI 已关闭","비밀번호/시크릿 입력창에서는 AI가 꺼집니다","パスワード欄・シークレットでは AI はオフです"),
    "Chưa cấu hình. Bấm Cài đặt." to arrayOf("Not set up. Tap Settings.","尚未配置，请点设置。","설정이 필요합니다.","未設定です。設定を開いてください。"),
    "Bạn: " to arrayOf("You: ","你：","나: ","あなた："),
    "Chèn" to arrayOf("Insert","插入","삽입","挿入"),
    "Sao chép" to arrayOf("Copy","复制","복사","コピー"),
    "Xóa hết lịch sử" to arrayOf("Clear history","清空历史","기록 모두 삭제","履歴をすべて削除"),
    "Tải model / Kiểm tra kết nối" to arrayOf("Load models / Test","加载模型 / 测试连接","모델 불러오기 / 연결 테스트","モデル取得 / 接続テスト"),
    "Chọn model" to arrayOf("Choose model","选择模型","모델 선택","モデルを選択"),
    "Lưu" to arrayOf("Save","保存","저장","保存"),
    "Tên hồ sơ" to arrayOf("Profile name","配置名称","프로필 이름","プロファイル名"),
    "Cảnh báo: http:// không mã hóa, API key có thể bị lộ" to arrayOf("Warning: http:// is unencrypted, your API key may leak","警告：http:// 未加密，API key 可能泄露","경고: http://는 암호화되지 않아 API key가 노출될 수 있습니다","警告：http:// は暗号化されず、API key が漏れる恐れがあります"),
    "Hồ sơ" to arrayOf("Profile","配置","프로필","プロファイル"),
    "+ Thêm hồ sơ" to arrayOf("+ Add profile","+ 添加配置","+ 프로필 추가","+ プロファイル追加"),
    "Đang tải model…" to arrayOf("Loading models…","正在加载模型…","모델 불러오는 중…","モデル読み込み中…"),
    "Lỗi" to arrayOf("Error","错误","오류","エラー"),
)
fun t(s: String): String {
    val lang = java.util.Locale.getDefault().language
    if (lang == "vi") return s
    return TR[s]?.get(maxOf(0, listOf("en", "zh", "ko", "ja").indexOf(lang))) ?: s
}
