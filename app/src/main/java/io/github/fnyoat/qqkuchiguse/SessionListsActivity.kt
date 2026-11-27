package io.github.fnyoat.qqkuchiguse

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.github.fnyoat.qqkuchiguse.config.ConfigBridge
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig
import io.github.fnyoat.qqkuchiguse.config.ListMode
import io.github.fnyoat.qqkuchiguse.ui.SettingsUi

/**
 * 会话黑白名单管理页：四份名单独立切换查看与清理，改动即刻写盘并同步宿主缓存。
 */
class SessionListsActivity : Activity() {

    private data class ListId(val isGroup: Boolean, val mode: ListMode)

    private val allLists = listOf(
        ListId(false, ListMode.WHITELIST),
        ListId(false, ListMode.BLACKLIST),
        ListId(true, ListMode.WHITELIST),
        ListId(true, ListMode.BLACKLIST),
    )

    private lateinit var nav: LinearLayout
    private lateinit var bodyCard: LinearLayout
    private var current: KuchiguseConfig = KuchiguseConfig()
    private var selected: ListId = ListId(false, ListMode.BLACKLIST)

    private fun dp(v: Int): Int = SettingsUi.dp(this, v)
    private fun col(resId: Int): Int = SettingsUi.color(this, resId)

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_Kuchiguse)
        super.onCreate(savedInstanceState)
        title = getString(R.string.session_lists_title)
        current = (ConfigBridge.load(ConfigBridge.appFile(this)) as? ConfigBridge.Load.Ok)?.cfg
            ?: KuchiguseConfig()
        selected = ListId(false, current.singleListMode)
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        current = (ConfigBridge.load(ConfigBridge.appFile(this)) as? ConfigBridge.Load.Ok)?.cfg
            ?: KuchiguseConfig()
        if (this::nav.isInitialized) refresh()
    }

    private fun buildUi(): View {
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(col(R.color.bg))
        }
        screen.addView(
            SettingsUi.buildTopBar(this, titleText = getString(R.string.session_lists_title)),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
        screen.addView(View(this).apply {
            setBackgroundColor(col(R.color.divider))
        }, LinearLayout.LayoutParams(MATCH_PARENT, 1))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(28))
        }
        val lp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        root.addView(TextView(this).apply {
            text = getString(R.string.lists_section_hint)
            setTextColor(col(R.color.text_secondary))
            textSize = 12.5f
        }, lp)

        nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(nav, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(10)
            bottomMargin = dp(10)
        })

        bodyCard = SettingsUi.groupCard(this)
        root.addView(bodyCard, lp)

        refresh()
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(root, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        screen.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        return screen
    }

    private fun refresh() {
        nav.removeAllViews()
        allLists.forEachIndexed { idx, id ->
            nav.addView(
                tab(id),
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    if (idx > 0) leftMargin = dp(6)
                },
            )
        }
        bodyCard.removeAllViews()
        val id = selected
        val lp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        val active = id.mode == current.listModeFor(id.isGroup)
        val shown = current.sessionsIn(id.isGroup, id.mode)

        bodyCard.addView(TextView(this).apply {
            text = if (active) {
                getString(R.string.session_list_title_active, listNameOf(id), shown.size)
            } else {
                getString(R.string.session_list_title_inactive, listNameOf(id), shown.size)
            }
            setTextColor(col(if (active) R.color.ok else R.color.text_secondary))
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
        }, lp)

        if (!active) {
            bodyCard.addView(caption(getString(R.string.session_list_off_notice)), lp)
        }

        if (shown.isEmpty()) {
            bodyCard.addView(
                caption(getString(R.string.session_list_empty)).apply {
                    setPadding(0, dp(12), 0, dp(8))
                },
                lp,
            )
        } else {
            bodyCard.addView(
                SettingsUi.actionButton(this, getString(R.string.session_list_clear_all), filled = false, danger = true) {
                    AlertDialog.Builder(this@SessionListsActivity)
                        .setMessage(getString(R.string.session_list_clear_all_confirm, shown.size))
                        .setPositiveButton(R.string.ok) { _, _ -> clearList(id) }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10); bottomMargin = dp(4) },
            )
        }

        shown.forEach { key ->
            val row = SettingsUi.subItemCard(this)
            row.addView(TextView(this).apply {
                text = getString(if (id.isGroup) R.string.group_chat else R.string.single_chat, key)
                setTextColor(col(if (active) R.color.text_primary else R.color.text_secondary))
                textSize = 14f
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(TextView(this).apply {
                text = getString(R.string.delete)
                textSize = 12.5f
                setTextColor(col(R.color.danger))
                setPadding(dp(10), dp(4), dp(4), dp(4))
                setOnClickListener { removeKey(id, key) }
            })
            bodyCard.addView(
                row,
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) },
            )
        }
    }

    private fun tab(id: ListId): TextView = TextView(this).apply {
        text = getString(
            when (id) {
                ListId(false, ListMode.WHITELIST) -> R.string.tab_single_whitelist
                ListId(false, ListMode.BLACKLIST) -> R.string.tab_single_blacklist
                ListId(true, ListMode.WHITELIST) -> R.string.tab_group_whitelist
                else -> R.string.tab_group_blacklist
            },
        )
        textSize = 12.5f
        gravity = Gravity.CENTER
        val picked = id == selected
        val effective = id.mode == current.listModeFor(id.isGroup)
        setTextColor(
            col(
                when {
                    effective -> R.color.ok
                    picked -> R.color.accent
                    else -> R.color.text_secondary
                },
            ),
        )
        typeface = if (picked || effective) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            setColor(
                col(
                    when {
                        picked -> R.color.accent_wash
                        effective -> R.color.ok_wash
                        else -> R.color.card
                    },
                ),
            )
            if (picked) {
                setStroke(dp(2), col(R.color.accent))
            } else if (effective) {
                setStroke(dp(1), col(R.color.ok))
            } else {
                setStroke(1, col(R.color.border_subtle))
            }
        }
        contentDescription = getString(
            when {
                picked && effective -> R.string.tab_state_picked_effective
                picked -> R.string.tab_state_picked
                effective -> R.string.tab_state_effective
                else -> R.string.tab_state_plain
            },
            text.toString(),
        )
        setPadding(dp(4), dp(9), dp(4), dp(9))
        setOnClickListener {
            if (id == selected) return@setOnClickListener
            selected = id
            refresh()
        }
    }

    private fun removeKey(id: ListId, key: String) {
        val next = current.withoutListedIn(id.isGroup, id.mode, key)
        if (!persist(next)) return
        current = next
        refresh()
    }

    private fun clearList(id: ListId) {
        val next = current.withClearedList(id.isGroup, id.mode)
        if (!persist(next)) return
        current = next
        refresh()
    }

    private fun persist(next: KuchiguseConfig): Boolean {
        if (ConfigBridge.writeFromApp(this, next)) return true
        Toast.makeText(this, R.string.save_failed_toast, Toast.LENGTH_LONG).show()
        return false
    }

    private fun listNameOf(id: ListId): String = getString(
        if (id.isGroup) R.string.scope_group_short else R.string.scope_single_short,
    ) + getString(if (id.mode == ListMode.WHITELIST) R.string.list_name_whitelist else R.string.list_name_blacklist)

    private fun caption(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(col(R.color.text_secondary))
        textSize = 12.5f
        setPadding(0, dp(4), 0, 0)
    }
}
