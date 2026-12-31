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
import helium314.keyboard.latin.R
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

class Ui(private val c: Context, themed: Boolean = false) {
    private val theme = if (themed) helium314.keyboard.latin.settings.Settings.getValues().mColors else null
    private val dark = c.resources.configuration.uiMode and 0x30 == 0x20
    val bg = theme?.get(helium314.keyboard.latin.common.ColorType.MAIN_BACKGROUND)?.or(0xFF000000.toInt()) ?: Color.parseColor(if (dark) "#14151B" else "#F3F4FA")
    val fg = theme?.get(helium314.keyboard.latin.common.ColorType.KEY_TEXT) ?: Color.parseColor(if (dark) "#F1F2F8" else "#1C1D26")
    val card = if (theme != null) fg and 0x00FFFFFF or 0x18000000 else Color.parseColor(if (dark) "#242631" else "#FFFFFF")
    val sub = Color.parseColor("#8B8FA3")
    val accent = Color.parseColor("#6C5CE7")
    fun dp(v: Int) = (v * c.resources.displayMetrics.density).toInt()
    fun shape(color: Int, r: Int = 18) = android.graphics.drawable.GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }
    fun button(label: String, primary: Boolean = false, f: () -> Unit) = Button(c).apply {
        text = label; isAllCaps = false; textSize = 13f; stateListAnimator = null
        setTextColor(if (primary) Color.WHITE else fg)
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = android.graphics.drawable.InsetDrawable(shape(if (primary) accent else card), dp(3))
        setPadding(dp(16), dp(10), dp(16), dp(10))
        setOnClickListener { f() }
    }
}

class AiPanel(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    private val ui = Ui(context, true)
    private val store = Store(context)
    private val ime get() = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<LatinIME>().firstOrNull() ?: LatinIME.qusinInstance
    private val body = LinearLayout(context).apply { orientation = VERTICAL; visibility = GONE }
    private val list = LinearLayout(context).apply { orientation = VERTICAL }
    private val scroll = ScrollView(context).apply { addView(list) }
    private val input = EditText(context).apply {
        hint = t("Hỏi Qusin AI…"); maxLines = 3; textSize = 15f
        setTextColor(ui.fg); setHintTextColor(ui.sub)
        background = null; setPadding(ui.dp(6), ui.dp(10), ui.dp(12), ui.dp(10))
    }
    private var chat = newChat()
    @Volatile private var running: HttpURLConnection? = null
    @Volatile private var cancelled = false
    private var recognizer: android.speech.SpeechRecognizer? = null
    private val send = ImageButton(context).apply { setOnClickListener { if (running == null) ask() else stop() } }
    private val toggle = button("✨ Qusin AI") { if (body.visibility == GONE) show() else hide() }

    private val modelButton = button("Model") { pickModel() }

    init {
        orientation = VERTICAL
        setBackgroundColor(ui.bg)
        setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4))
        visibility = GONE
        modelButton.isSingleLine = true
        modelButton.ellipsize = android.text.TextUtils.TruncateAt.END
        modelButton.background = android.graphics.drawable.InsetDrawable(glass(), dp(3))
        modelButton.setPadding(dp(14), dp(9), dp(16), dp(9)); modelButton.textSize = 15f
        modelButton.setCompoundDrawablesRelativeWithIntrinsicBounds(Star(dp(18)), null, null, null)
        modelButton.compoundDrawablePadding = dp(8)
        val header = LinearLayout(context).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        val model = LinearLayout(context)
        model.addView(modelButton, LayoutParams(-2, dp(46)))
        header.addView(model, LayoutParams(0, -2, 1f))
        header.addView(circle(R.drawable.q_refresh, "Lịch sử") { showHistory() }, LayoutParams(dp(46), dp(46)))
        header.addView(circle(R.drawable.q_plus, "Chat mới") { stop(); chat = newChat(); render() }, LayoutParams(dp(46), dp(46)))
        header.addView(circle(R.drawable.q_gear, "Cài đặt") { open(AiSettings::class.java) }, LayoutParams(dp(46), dp(46)))
        header.addView(circle(R.drawable.q_close, "Đóng AI ✕") { hide() }, LayoutParams(dp(46), dp(46)))
        body.addView(header)
        val h = resources.displayMetrics.heightPixels
        body.addView(scroll, LayoutParams(-1, (h * if (h > resources.displayMetrics.widthPixels) 0.22 else 0.12).toInt()))
        val chips = LinearLayout(context)
        val languages = mapOf("Việt" to "tiếng Việt", "Anh" to "tiếng Anh", "Trung" to "tiếng Trung giản thể",
            "Hàn" to "tiếng Hàn", "Nhật" to "tiếng Nhật")
        fun target() = store.p.getString("lang", null)?.takeIf { it in languages } ?: "Anh"
        chips.addView(pill(t("Dịch"), R.drawable.q_translate) { quick("Dịch sang ${languages[target()]}. Chỉ trả về kết quả.") })
        val pick = pill("→ " + t(target()) + " ▾", 0) {}
        pick.setOnClickListener {
            stop()
            list.removeAllViews()
            list.addView(text(t("Dịch sang")))
            languages.keys.forEach { name ->
                list.addView(button((if (name == target()) "● " else "") + t(name)) {
                    store.p.edit().putString("lang", name).apply()
                    pick.text = "→ " + t(name) + " ▾"
                    render()
                }, LayoutParams(-1, -2))
            }
            scroll.post { scroll.scrollTo(0, 0) }
        }
        chips.addView(pick)
        listOf(Triple("Sửa lỗi", R.drawable.q_wand, "Sửa lỗi chính tả và ngữ pháp, giữ nguyên ngôn ngữ"),
            Triple("Viết lại", R.drawable.q_rewrite, "Viết lại cho tự nhiên, lịch sự, giữ nguyên ngôn ngữ"),
            Triple("Trả lời", R.drawable.q_reply, "Soạn câu trả lời ngắn cho tin nhắn sau, cùng ngôn ngữ"),
            Triple("Tóm tắt", R.drawable.q_doc, "Tóm tắt ngắn gọn, cùng ngôn ngữ")).forEach { (label, icon, order) ->
            chips.addView(pill(t(label), icon) { quick("$order. Chỉ trả về kết quả.") })
        }
        body.addView(android.widget.HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
        val line = LinearLayout(context).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        val box = LinearLayout(context).apply { gravity = android.view.Gravity.CENTER_VERTICAL; background = glass(28); setPadding(dp(6), 0, 0, 0) }
        fun small(icon: Int, label: String, f: () -> Unit) = circle(icon, label, f).apply { background = null }
        box.addView(small(R.drawable.q_mic, "Nói") { listen() }, LayoutParams(dp(36), dp(48)))
        box.addView(small(R.drawable.q_clip, "Đính kèm") {
            val source = ime?.appText().orEmpty()
            if (source.isEmpty()) toast("Chưa có văn bản") else fill(source)
        }, LayoutParams(dp(36), dp(48)))
        box.addView(input, LayoutParams(0, -2, 1f))
        line.addView(box, LayoutParams(0, -2, 1f))
        send.setImageResource(R.drawable.q_send)
        send.background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.rgb(42, 160, 176), Color.rgb(98, 70, 222), Color.rgb(138, 60, 230))).apply { shape = android.graphics.drawable.GradientDrawable.OVAL }
        line.addView(send, LayoutParams(dp(50), dp(50)).apply { marginStart = dp(8) })
        body.addView(line)
        addView(body)
    }

    private fun dp(v: Int) = ui.dp(v)
    private fun button(label: String, primary: Boolean = false, f: () -> Unit) = ui.button(label, primary, f)
    private fun glass(radius: Int = 24) = ui.shape(ui.fg and 0x00FFFFFF or 0x0E000000, radius).apply {
        val light = Color.red(ui.bg) + Color.green(ui.bg) + Color.blue(ui.bg) > 384
        setStroke(dp(1), if (light) 0xDDFFFFFF.toInt() else 0x26FFFFFF)
    }
    private fun glyph(id: Int) = context.getDrawable(id)!!.mutate().apply { setTint(ui.fg) }
    private fun pill(label: String, icon: Int, f: () -> Unit) = button(label, false, f).apply {
        background = android.graphics.drawable.InsetDrawable(glass(), dp(3)); textSize = 14f
        setPadding(dp(16), dp(10), dp(16), dp(10))
        if (icon != 0) { setCompoundDrawablesRelativeWithIntrinsicBounds(glyph(icon), null, null, null); compoundDrawablePadding = dp(8) }
    }
    private fun circle(icon: Int, label: String, f: () -> Unit) = ImageButton(context).apply {
        setImageDrawable(glyph(icon)); contentDescription = t(label)
        background = android.graphics.drawable.InsetDrawable(glass(), dp(3))
        setPadding(0, 0, 0, 0); setOnClickListener { f() }
    }
    private fun toast(message: String) = Toast.makeText(context, t(message), Toast.LENGTH_SHORT).show()
    private fun open(activity: Class<*>) {
        hide()
        context.startActivity(Intent(context, activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    private fun fill(value: String) {
        val all = input.text.toString() + value
        ime?.setAiTarget(null)
        input.setText(all); input.setSelection(all.length)
        val info = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        ime?.setAiTarget(input.onCreateInputConnection(info))
    }

    private fun listen() {
        if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            return open(MicPermission::class.java)
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(context)) { toast("Máy không hỗ trợ nhận giọng nói"); return }
        recognizer?.destroy()
        val engine = android.speech.SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = engine
        engine.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { toast("Đang nghe…") }
            override fun onResults(results: Bundle?) {
                results?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { fill(it) }
            }
            override fun onError(error: Int) { toast("Không nghe rõ") }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        engine.startListening(Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault().toLanguageTag()))
    }

    private fun hero() {
        list.addView(ImageView(context).apply { setImageDrawable(Star(dp(56), true)); scaleType = ImageView.ScaleType.CENTER }, LayoutParams(-1, dp(72)))
        list.addView(TextView(context).apply {
            text = t("Mình giúp gì cho bạn?"); textSize = 22f; gravity = android.view.Gravity.CENTER; setTextColor(ui.fg)
        }, LayoutParams(-1, -2))
        val row = LinearLayout(context).apply { gravity = android.view.Gravity.CENTER }
        row.addView(pill(t("Soạn email"), R.drawable.q_mail) { fill("Viết giúp mình một email về: ") })
        row.addView(pill(t("Sửa ngữ pháp"), R.drawable.q_wand) { quick("Sửa lỗi ngữ pháp, giữ nguyên ngôn ngữ. Chỉ trả về kết quả.") })
        row.addView(pill(t("Tóm tắt bài"), R.drawable.q_doc) { quick("Tóm tắt ngắn gọn bài sau. Chỉ trả về kết quả.") })
        list.addView(android.widget.HorizontalScrollView(context).apply {
            isFillViewport = true; isHorizontalScrollBarEnabled = false; addView(row)
        }, LayoutParams(-1, -2))
    }

    private fun row(vararg v: View) = LinearLayout(context).apply { v.forEach { addView(it) } }
    private fun text(value: String, me: Boolean = false) = TextView(context).apply {
        text = value; textSize = 14.5f; setTextColor(if (me) Color.WHITE else ui.fg)
        background = ui.shape(if (me) ui.accent else ui.card)
        setPadding(dp(14), dp(9), dp(14), dp(9))
        layoutParams = LayoutParams(-2, -2).apply {
            gravity = if (me) android.view.Gravity.END else android.view.Gravity.START
            setMargins(if (me) dp(48) else 0, dp(3), if (me) 0 else dp(32), dp(3))
        }
    }
    private fun newChat() = JSONObject().put("id", System.currentTimeMillis()).put("m", JSONArray())

    private fun show() {
        val ime = ime ?: return
        if (ime.isSensitiveField) { Toast.makeText(context, t("AI tắt ở ô mật khẩu / ẩn danh"), Toast.LENGTH_SHORT).show(); return }
        visibility = VISIBLE; body.visibility = VISIBLE; toggle.text = t("Đóng AI ✕")
        input.requestFocus()
        val info = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        ime.setAiTarget(input.onCreateInputConnection(info))
        input.setOnClickListener { ime.setAiTarget(input.onCreateInputConnection(info)) }
        render()
    }

    fun hide() {
        if (body.visibility == GONE) return
        stop(); ime?.setAiTarget(null)
        recognizer?.destroy(); recognizer = null
        visibility = GONE; body.visibility = GONE; toggle.text = "✨ Qusin AI"
    }

    private fun quick(order: String) {
        if (running != null) return
        val source = input.text.toString().trim().ifEmpty { ime?.appText().orEmpty() }
        if (source.isEmpty()) Toast.makeText(context, t("Chưa có văn bản"), Toast.LENGTH_SHORT).show()
        else ask("$order\n\n$source")
    }

    private fun retry() {
        val m = chat.getJSONArray("m")
        if (running != null || m.length() == 0) return
        if (m.getJSONObject(m.length() - 1).getString("role") == "assistant") m.remove(m.length() - 1)
        if (m.length() == 0) return
        val question = m.getJSONObject(m.length() - 1).getString("content")
        m.remove(m.length() - 1)
        ask(question)
    }

    // Model cố định theo hồ sơ, chỉ đổi trong Cài đặt
    private fun labelled(icon: android.graphics.drawable.Drawable, size: Int, label: String): CharSequence {
        icon.setBounds(0, 0, dp(size), dp(size))
        return android.text.SpannableString("   $label").apply {
            setSpan(android.text.style.ImageSpan(icon), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    // Viền chuyển màu cho hồ sơ đang chọn
    private fun selected(): android.graphics.drawable.Drawable {
        val border = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.rgb(190, 160, 245), Color.rgb(140, 214, 214))).apply { cornerRadius = dp(24).toFloat() }
        val layers = android.graphics.drawable.LayerDrawable(arrayOf(border, ui.shape(ui.bg, 22), ui.shape(0x40FFFFFF, 22)))
        layers.setLayerInset(1, dp(2), dp(2), dp(2), dp(2)); layers.setLayerInset(2, dp(2), dp(2), dp(2), dp(2))
        return android.graphics.drawable.InsetDrawable(layers, dp(3))
    }

    private fun wide(label: String, f: () -> Unit) = pill(label, 0, f).apply { textSize = 15f }

    // Model cố định theo hồ sơ, chỉ đổi trong Cài đặt
    private fun pickModel() {
        stop()
        list.removeAllViews()
        list.addView(wide(t("Hồ sơ")) {}, LayoutParams(-2, dp(46)))
        val current = store.n
        for (i in 0 until store.count) {
            store.n = i
            val name = store.profileName(i)
            val item = wide(name) { store.n = i; render() }
            if (i == current) {
                val dot = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Color.rgb(38, 190, 170), Color.rgb(150, 60, 230))).apply { shape = android.graphics.drawable.GradientDrawable.OVAL }
                item.text = labelled(dot, 14, name)
                item.background = selected()
            }
            list.addView(item, LayoutParams(-1, dp(48)))
        }
        store.n = current
        scroll.post { scroll.scrollTo(0, 0) }
    }

    fun flip() { if (body.visibility == GONE) show() else hide() }

    private fun render() {
        list.removeAllViews()
        modelButton.text = store.profileName(store.n) + "  ▾"
        val m = chat.getJSONArray("m")
        if (store.get("url").isEmpty() || store.get("model").isEmpty()) list.addView(text(t("Chưa cấu hình. Bấm Cài đặt.")))
        else if (m.length() == 0) hero()
        for (i in 0 until m.length()) {
            val o = m.getJSONObject(i)
            val c = o.getString("content")
            val me = o.getString("role") == "user"
            list.addView(text(c, me))
            if (!me) list.addView(row(button(t("Chèn")) { ime?.insertFromAi(c, input) }, button(t("Sao chép")) {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("AI", c))
            }))
        }
        if (m.length() >= 2) list.addView(button("↻ " + t("Thử lại")) { retry() }, LayoutParams(-2, -2))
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
        var sure = false
        val label = t("Xóa hết lịch sử")
        val clear = wide(label) {}
        clear.text = labelled(glyph(R.drawable.q_broom), 20, label)
        clear.setOnClickListener {
            if (!sure) { sure = true; clear.text = t("Chạm lần nữa để xóa hết") }
            else { store.history = JSONArray(); chat = newChat(); showHistory() }
        }
        list.addView(clear, LayoutParams(-1, dp(48)))
        for (i in 0 until h.length()) {
            val c = h.getJSONObject(i)
            if (!c.toString().contains(q, true)) continue
            val title = c.getJSONArray("m").optJSONObject(0)?.optString("content")?.replace('\n', ' ')?.take(40) ?: continue
            val line = LinearLayout(context)
            val item = wide(title) { chat = c; input.setText(""); ime?.setAiTarget(null); show() }
            item.isSingleLine = true
            item.ellipsize = android.text.TextUtils.TruncateAt.END
            line.addView(item, LayoutParams(0, dp(48), 1f))
            line.addView(circle(R.drawable.q_close, "Xóa") {
                h.remove(i); store.history = h
                if (chat.getLong("id") == c.getLong("id")) chat = newChat()
                showHistory()
            }, LayoutParams(dp(48), dp(48)))
            list.addView(line, LayoutParams(-1, -2))
        }
        scroll.post { scroll.scrollTo(0, 0) }
    }

    private fun stop() {
        cancelled = true
        running?.let { thread { it.disconnect() } }
    }

    private fun ask(preset: String? = null) {
        val q = preset ?: input.text.toString().trim()
        if (q.isEmpty() || store.get("url").isEmpty() || store.get("model").isEmpty()) return render()
        input.setText(""); ime?.setAiTarget(null); show()
        val target = chat
        val m = target.getJSONArray("m")
        m.put(JSONObject().put("role", "user").put("content", q))
        render()
        val answer = text("●●●"); list.addView(answer)
        val req = JSONArray()
        store.get("system").takeIf { it.isNotBlank() }?.let { req.put(JSONObject().put("role", "system").put("content", it)) }
        for (i in maxOf(0, m.length() - 12) until m.length()) req.put(m.getJSONObject(i))
        val body = JSONObject().put("model", store.get("model")).put("stream", true).put("messages", req)
        val plain = body.toString()
        val gemini = store.get("url").contains("generativelanguage.googleapis.com")
        val payload = if (gemini) body.put("reasoning_effort", "low").toString() else plain
        cancelled = false; send.setImageResource(R.drawable.q_stop)
        val conn = runCatching { store.open("/chat/completions") }.getOrElse { send.setImageResource(R.drawable.q_send); answer.text = "${t("Lỗi")}: ${it.message}"; return }
        running = conn
        val start = System.currentTimeMillis()
        postDelayed(object : Runnable {
            override fun run() {
                if (running == null || !answer.text.startsWith("●")) return
                answer.text = "●●● ${(System.currentTimeMillis() - start) / 1000}s"
                postDelayed(this, 1000)
            }
        }, 1000)
        thread {
            val out = StringBuilder()
            val raw = StringBuilder()
            val err = runCatching {
                var c = conn
                fun request(json: String) {
                    c.requestMethod = "POST"; c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json")
                    c.outputStream.use { it.write(json.toByteArray()) }
                }
                request(payload)
                // model không nhận reasoning_effort thì gửi lại bản thường
                if (gemini && c.responseCode == 400 && !cancelled) {
                    c = store.open("/chat/completions"); running = c; request(plain)
                }
                c.check()
                c.inputStream.bufferedReader().useLines { lines ->
                    for (l in lines) {
                        if (cancelled || l == "data: [DONE]") break
                        if (!l.startsWith("data:")) { raw.append(l); continue }
                        val d = JSONObject(l.substring(5)).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: continue
                        if (d.isNull("content")) continue
                        out.append(d.getString("content"))
                        val now = out.toString()
                        post { answer.text = now; scroll.fullScroll(View.FOCUS_DOWN) }
                    }
                }
                // máy chủ không stream: đọc nguyên câu trả lời
                if (out.isEmpty() && !cancelled) {
                    val whole = runCatching {
                        JSONObject(raw.toString()).getJSONArray("choices").getJSONObject(0)
                            .getJSONObject("message").getString("content")
                    }.getOrNull()
                    if (whole.isNullOrBlank() || whole == "null") error(t("Model không trả về nội dung, hãy thử model khác"))
                    out.append(whole)
                }
                Unit
            }.exceptionOrNull()
            post {
                running = null; send.setImageResource(R.drawable.q_send)
                if (out.isNotEmpty()) m.put(JSONObject().put("role", "assistant").put("content", out.toString()))
                if (chat === target) {
                    save(); render()
                    if (err != null && !cancelled) list.addView(text("${t("Lỗi")}: ${err.message}"))
                }
            }
        }
    }
}

class QusinKey(context: Context, attrs: AttributeSet?) : TextView(context, attrs) {
    init {
        setTextColor(Ui(context, true).fg)
        val ui = Ui(context, true)
        background = android.graphics.drawable.InsetDrawable(ui.shape(ui.card, 14), ui.dp(3), ui.dp(5), ui.dp(3), ui.dp(5))
        setPadding(0, 0, 0, 0)
        setOnClickListener { rootView.findViewById<AiPanel>(helium314.keyboard.latin.R.id.qusin_ai)?.flip() }
    }
}

class MicPermission : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 1)
    }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) = finish()
}

// Ngôi sao 4 cánh chuyển màu, có quầng sáng
class Star(private val size: Int, private val glow: Boolean = false) : android.graphics.drawable.Drawable() {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    override fun getIntrinsicWidth() = if (glow) size * 13 / 10 else size
    override fun getIntrinsicHeight() = intrinsicWidth
    override fun draw(canvas: android.graphics.Canvas) {
        val x = bounds.exactCenterX(); val y = bounds.exactCenterY(); val r = size / 2f; val k = r * 0.16f
        if (glow) {
            paint.shader = android.graphics.RadialGradient(x, y, r * 1.3f, 0x7058C8D0, 0x0058C8D0, android.graphics.Shader.TileMode.CLAMP)
            canvas.drawCircle(x, y, r * 1.3f, paint)
        }
        paint.shader = android.graphics.LinearGradient(x - r, y - r, x + r, y + r,
            Color.rgb(38, 190, 170), Color.rgb(128, 62, 225), android.graphics.Shader.TileMode.CLAMP)
        canvas.drawPath(android.graphics.Path().apply {
            moveTo(x, y - r); quadTo(x + k, y - k, x + r, y); quadTo(x + k, y + k, x, y + r)
            quadTo(x - k, y + k, x - r, y); quadTo(x - k, y - k, x, y - r); close()
        }, paint)
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: android.graphics.ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

class AiSettings : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val s = Store(this)
        val ui = Ui(this)
        window.decorView.setBackgroundColor(ui.bg)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(24)) }
        root.addView(TextView(this).apply { text = "✦ Qusin AI"; textSize = 28f; setTextColor(ui.fg); setPadding(0, 0, 0, ui.dp(12)) })
        fun field(label: String, value: String) = EditText(this).also {
            root.addView(TextView(this).apply { text = label; textSize = 12f; setTextColor(ui.sub); setPadding(ui.dp(4), ui.dp(12), 0, ui.dp(4)) })
            it.setText(value); it.setTextColor(ui.fg); it.textSize = 15f
            it.background = ui.shape(ui.card, 14); it.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            root.addView(it)
        }
        val profile = ui.button(s.profileName(s.n) + " ▾") {}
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
        root.addView(ui.button(t("Tải model / Kiểm tra kết nối"), false) {}.apply { setOnClickListener {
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
        root.addView(ui.button(t("Lưu"), true) {}.apply { setOnClickListener { save(); finish() } })
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(root) })
    }
}

private val TR = mapOf(
    "Chạm lần nữa để xóa hết" to arrayOf("Tap again to clear all","再点一次清空","한 번 더 누르면 삭제","もう一度タップで削除"),
    "Soạn email" to arrayOf("Draft an email","写邮件","이메일 작성","メール作成"),
    "Sửa ngữ pháp" to arrayOf("Fix grammar","修正语法","문법 교정","文法修正"),
    "Tóm tắt bài" to arrayOf("Summarize article","总结文章","글 요약","記事を要約"),
    "Nói" to arrayOf("Speak","语音","말하기","話す"),
    "Đính kèm" to arrayOf("Attach text","附加文本","텍스트 첨부","テキストを添付"),
    "Đang nghe…" to arrayOf("Listening…","正在听…","듣는 중…","聞き取り中…"),
    "Không nghe rõ" to arrayOf("Didn’t catch that","没听清","못 들었습니다","聞き取れません"),
    "Máy không hỗ trợ nhận giọng nói" to arrayOf("Speech recognition unavailable","不支持语音识别","음성 인식 불가","音声認識は使えません"),
    "Model không trả về nội dung, hãy thử model khác" to arrayOf("The model returned nothing, try another one","模型没有返回内容，请换一个","모델이 응답하지 않았습니다. 다른 모델을 사용하세요","モデルが応答しませんでした。別のモデルをお試しください"),
    "Ghim" to arrayOf("Pin","置顶","고정","固定"),
    "Bỏ ghim" to arrayOf("Unpin","取消置顶","고정 해제","固定解除"),
    "Sửa" to arrayOf("Edit","编辑","편집","編集"),
    "Xóa" to arrayOf("Delete","删除","삭제","削除"),
    "Gần đây" to arrayOf("Recent","最近","최근","最近"),
    "Tải lại" to arrayOf("Reload","重新加载","새로고침","再読み込み"),
    "Dịch sang" to arrayOf("Translate to","翻译为","번역 언어","翻訳先"),
    "Việt" to arrayOf("Vietnamese","越南语","베트남어","ベトナム語"),
    "Anh" to arrayOf("English","英语","영어","英語"),
    "Trung" to arrayOf("Chinese","中文","중국어","中国語"),
    "Hàn" to arrayOf("Korean","韩语","한국어","韓国語"),
    "Nhật" to arrayOf("Japanese","日语","일본어","日本語"),
    "Dịch" to arrayOf("Translate","翻译","번역","翻訳"),
    "Sửa lỗi" to arrayOf("Fix","纠错","교정","校正"),
    "Viết lại" to arrayOf("Rewrite","改写","다시 쓰기","書き直す"),
    "Trả lời" to arrayOf("Reply","回复","답장","返信"),
    "Tóm tắt" to arrayOf("Summarize","总结","요약","要約"),
    "Thử lại" to arrayOf("Retry","重试","다시 시도","再試行"),
    "Chưa có văn bản" to arrayOf("No text yet","没有文本","텍스트 없음","テキストがありません"),
    "Mình giúp gì cho bạn?" to arrayOf("How can I help?","需要什么帮助？","무엇을 도와드릴까요?","ご用件は？"),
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
