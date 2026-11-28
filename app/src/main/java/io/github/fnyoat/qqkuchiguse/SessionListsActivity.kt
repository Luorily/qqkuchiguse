/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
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
 * 仿 QQ 原生设置页（QUI）风格的会话黑白名单管理页。
 */
class SessionListsActivity : Activity() {

    private data class ListId(val isGroup: Boolean, val mode: ListMode)

    private val allLists = listOf(
        ListId(false, ListMode.BLACKLIST),
        ListId(false, ListMode.WHITELIST),
        ListId(true, ListMode.BLACKLIST),
        ListId(true, ListMode.WHITELIST),
    )

    private lateinit var nav: LinearLayout
    private lateinit var statusHeaderTv: TextView
    private lateinit var listGroupCard: LinearLayout
    private lateinit var footerNoteTv: TextView
    private lateinit var clearBtn: View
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
            SettingsUi.buildQuiTopBar(this, initialTitle = getString(R.string.session_lists_title)).view,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(28))
        }
        val lp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(nav, lp)

        statusHeaderTv = SettingsUi.sectionHeader(this, "")
        root.addView(statusHeaderTv, lp)

        listGroupCard = SettingsUi.quiGroupCard(this)
        root.addView(listGroupCard, lp)

        footerNoteTv = SettingsUi.groupFooterNote(this, "")
        root.addView(footerNoteTv, lp)

        clearBtn = SettingsUi.actionButton(this, getString(R.string.session_list_clear_all), filled = false, danger = true) {
            val id = selected
            val count = current.sessionsIn(id.isGroup, id.mode).size
            if (count == 0) return@actionButton
            AlertDialog.Builder(this@SessionListsActivity)
                .setMessage(getString(R.string.session_list_clear_all_confirm, count))
                .setPositiveButton(R.string.ok) { _, _ -> clearList(id) }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
        root.addView(clearBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })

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
        listGroupCard.removeAllViews()
        val id = selected
        val active = id.mode == current.listModeFor(id.isGroup)
        val shown = current.sessionsIn(id.isGroup, id.mode)

        statusHeaderTv.text = if (active) {
            getString(R.string.session_list_title_active, listNameOf(id), shown.size)
        } else {
            getString(R.string.session_list_title_inactive, listNameOf(id), shown.size)
        }

        if (shown.isEmpty()) {
            listGroupCard.visibility = View.GONE
            clearBtn.visibility = View.GONE
            footerNoteTv.text = if (!active) {
                getString(R.string.session_list_off_notice) + "\n" + getString(R.string.session_list_empty)
            } else {
                getString(R.string.session_list_empty)
            }
            return
        }

        listGroupCard.visibility = View.VISIBLE
        clearBtn.visibility = View.VISIBLE
        footerNoteTv.text = if (!active) getString(R.string.session_list_off_notice) else getString(R.string.lists_section_hint)

        shown.forEachIndexed { idx, key ->
            if (idx > 0) listGroupCard.addView(SettingsUi.quiIndentedDivider(this))
            val row = SettingsUi.subItemCard(this)
            row.addView(TextView(this).apply {
                text = getString(if (id.isGroup) R.string.group_chat else R.string.single_chat, key)
                setTextColor(col(if (active) R.color.text_primary else R.color.text_secondary))
                textSize = 15.5f
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(TextView(this).apply {
                text = getString(R.string.delete)
                textSize = 13.5f
                setTextColor(col(R.color.danger))
                setPadding(dp(10), dp(4), dp(4), dp(4))
                setOnClickListener { removeKey(id, key) }
            })
            listGroupCard.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun tab(id: ListId): TextView {
        val brand = SettingsUi.accentColor(this)
        val brandWash = SettingsUi.accentWashColor(this)
        return TextView(this).apply {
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
                when {
                    picked -> brand
                    effective -> col(R.color.ok)
                    else -> col(R.color.text_secondary)
                },
            )
            typeface = if (picked || effective) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            background = SettingsUi.roundedBg(
                fillColor = if (picked) brandWash else col(R.color.card),
                radiusPx = dp(8).toFloat(),
                strokeColor = if (picked) brand else 0,
            )
            setPadding(dp(4), dp(9), dp(4), dp(9))
            setOnClickListener {
                if (id == selected) return@setOnClickListener
                selected = id
                refresh()
            }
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
}
