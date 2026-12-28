// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.ai

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupWindow
import helium314.keyboard.latin.database.ClipboardDao

fun showClipMenu(anchor: View, id: Long) {
    val context = anchor.context
    val dao = ClipboardDao.getInstance(context) ?: return
    val entry = runCatching { dao.get(id) }.getOrNull() ?: return
    val ui = Ui(context, true)
    val row = LinearLayout(context).apply {
        background = ui.shape(ui.bg, 22).apply { setStroke(ui.dp(1), ui.sub) }
        setPadding(ui.dp(4), ui.dp(2), ui.dp(4), ui.dp(2))
    }
    val popup = PopupWindow(row, -2, -2, false)
    popup.isOutsideTouchable = true
    popup.setBackgroundDrawable(ColorDrawable(0))
    fun item(label: String, action: () -> Unit) {
        row.addView(ui.button(t(label)) { popup.dismiss(); action() })
    }
    item(if (entry.isPinned) "Bỏ ghim" else "Ghim") { dao.togglePinned(id) }
    if (entry.filename == null) item("Sửa") {
        context.startActivity(Intent(context, ClipEdit::class.java).putExtra("id", id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    item("Xóa") { dao.removeById(id) }
    popup.showAsDropDown(anchor, 0, -anchor.height)
}

class ClipEdit : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val id = intent.getLongExtra("id", -1)
        val dao = ClipboardDao.getInstance(this)
        val entry = runCatching { dao?.get(id) }.getOrNull()
        if (dao == null || entry == null) return finish()
        val old = entry.text?.toString().orEmpty()
        val pinned = entry.isPinned
        val field = EditText(this).apply { setText(old); maxLines = 10 }
        val save = Button(this).apply {
            text = t("Lưu")
            setOnClickListener {
                val new = field.text.toString()
                if (new.isNotBlank() && new != old) {
                    dao.removeById(id)
                    dao.addClip(System.currentTimeMillis(), pinned, new)
                }
                finish()
            }
        }
        setTitle(t("Sửa"))
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 24)
            addView(field, LinearLayout.LayoutParams(-1, -2))
            addView(save, LinearLayout.LayoutParams(-1, -2))
        })
    }
}
