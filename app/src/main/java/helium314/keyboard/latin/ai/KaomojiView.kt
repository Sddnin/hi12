// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.ai

import android.annotation.SuppressLint
import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.core.widget.TextViewCompat

fun interface OnPick { fun pick(text: String) }

private val GROUPS = listOf(
    "Cổ điển" to """:-) :^) ^_^ (^^) :,-) 8-) B-) o:-) :-D }:-) ;) ;-) :-* :-P :-! :-$ :-X :-| :-\ :-[ :-( :'( (TT) =_= :)) =)) :v :3""",
    "Cười" to """(＾▽＾) (≧▽≦) (◕‿◕✿) ٩(◕‿◕)۶ ヽ(°▽°)ノ (•‿•) (≧ω≦) (¬‿¬) (๑˃̵ᴗ˂̵)و (⌐■_■) (☞ﾟヮﾟ)☞ (￣ω￣)""",
    "Tình yêu" to """(｡♥‿♥｡) ♡(˃͈◡˂͈) (づ￣³￣)づ (♥ω♥) <3 (*^3^) (˘³˘)♥""",
    "Ôm" to """(づ｡◕‿‿◕｡)づ (っ´▽`)っ ⊂(◉‿◉)つ (つ≧▽≦)つ ʕっ•ᴥ•ʔっ""",
    "Buồn" to """(╥﹏╥) (T_T) (ಥ﹏ಥ) (｡•́︿•̀｡) (；一_一) m(_._)m (>_<) (－_－)zzz""",
    "Giận" to """(ノಠ益ಠ)ノ彡┻━┻ (╯°□°)╯︵┻━┻ (ง•̀_•́)ง ಠ_ಠ (¬_¬) ヽ(`Д´)ﾉ""",
    "Động vật" to """(=^･ω･^=) ฅ^•ﻌ•^ฅ ʕ•ᴥ•ʔ (ᵔᴥᵔ) >゜))彡""",
    "Khác" to """¯\_(ツ)_/¯ (・_・?) (⊙_⊙) (•_•)>⌐■-■ ┬─┬ノ(º_ºノ)"""
)

// Lưới 4 cột chia theo nhóm, giống Gboard
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class KaomojiView(context: Context, private val onPick: OnPick) : LinearLayout(context) {
    private val ui = Ui(context, true)
    private val grid = GridView(context).apply { numColumns = 4 }
    private val tabs = mutableListOf<TextView>()

    init {
        orientation = VERTICAL
        layoutParams = FrameLayout.LayoutParams(-1, -1)
        val row = LinearLayout(context)
        GROUPS.forEachIndexed { index, group ->
            val tab = TextView(context).apply {
                text = group.first; textSize = 14f; gravity = Gravity.CENTER; setTextColor(ui.fg)
                setPadding(ui.dp(14), 0, ui.dp(14), 0)
                setOnClickListener { select(index) }
            }
            tabs.add(tab)
            row.addView(tab, LayoutParams(-2, ui.dp(34)))
        }
        val bar = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(row) }
        // vuốt hàng nhóm không làm lật trang emoji
        bar.setOnTouchListener { v, _ -> v.parent.requestDisallowInterceptTouchEvent(true); false }
        addView(bar, LayoutParams(-1, -2))
        addView(grid, LayoutParams(-1, 0, 1f))
        select(0)
    }

    private fun select(index: Int) {
        tabs.forEachIndexed { i, tab -> tab.background = if (i == index) ui.shape(ui.card, 17) else null }
        val items = GROUPS[index].second.split(" ")
        grid.adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItem(position: Int) = items[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val cell = convertView as? TextView ?: TextView(context).apply {
                    gravity = Gravity.CENTER; maxLines = 1; setTextColor(ui.fg)
                    layoutParams = AbsListView.LayoutParams(-1, ui.dp(52))
                    setPadding(ui.dp(4), 0, ui.dp(4), 0)
                    TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, 8, 18, 1, TypedValue.COMPLEX_UNIT_SP)
                }
                cell.text = items[position]
                cell.setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onPick.pick(items[position])
                }
                return cell
            }
        }
    }
}
