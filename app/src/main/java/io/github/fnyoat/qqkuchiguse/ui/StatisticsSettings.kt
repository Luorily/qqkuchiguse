/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.TextView
import io.github.fnyoat.qqkuchiguse.CalendarGridView
import io.github.fnyoat.qqkuchiguse.ChartColors
import io.github.fnyoat.qqkuchiguse.R
import io.github.fnyoat.qqkuchiguse.StatsBarView
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig
import io.github.fnyoat.qqkuchiguse.config.StatisticsStore
import io.github.fnyoat.qqkuchiguse.config.StatsSnapshot

internal class StatisticsSettings(
    private val ctx: Activity,
    private val config: () -> KuchiguseConfig,
    private val save: (KuchiguseConfig) -> Unit,
) {
    private var binding = false
    private var requestId = 0
    private val summary = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val master = SettingsUi.quiSwitchRow(ctx, "记录改写次数", "只保存在本机，不记录正文、会话或号码。") {
        if (!binding) {
            save(config().copy(statisticsEnabled = it))
            bind()
        }
    }
    private val hourly = SettingsUi.quiSwitchRow(ctx, "记录时段分布", "按小时汇总改写条数，关闭后停止新增时段记录。") {
        if (!binding) {
            save(config().copy(statsHourlyEnabled = it))
            refresh()
        }
    }
    private val divider = SettingsUi.quiIndentedDivider(ctx)

    val view = LinearLayout(ctx).apply {
        orientation = VERTICAL
        addView(SettingsUi.sectionHeader(ctx, "本地统计"))
        addView(SettingsUi.quiGroupCard(ctx).apply {
            addView(master.first)
            addView(divider)
            addView(hourly.first)
        })
        addView(SettingsUi.groupFooterNote(ctx, "只计入发送前实际改写的文字。一条消息即使改了多句也只计一条。「试一句」和图片外显不计入。"))
        addView(summary)
        addView(SettingsUi.actionButton(ctx, "清空本地统计", danger = true) {
            AlertDialog.Builder(ctx).setTitle("清空本地统计？")
                .setMessage("累计次数和时段记录都将被删除。口癖设置和会话名单会保留。")
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton("清空") { _, _ -> refresh(clear = true) }
                .show()
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = SettingsUi.dp(ctx, 16) })
    }

    fun bind() {
        binding = true
        val cfg = config()
        master.second.isChecked = cfg.statisticsEnabled
        hourly.second.isChecked = cfg.statsHourlyEnabled
        hourly.first.visibility = if (cfg.statisticsEnabled) View.VISIBLE else View.GONE
        divider.visibility = hourly.first.visibility
        binding = false
        refresh()
    }

    fun refresh(clear: Boolean = false) {
        val id = ++requestId
        summary.removeAllViews()
        if (!config().statisticsEnabled && !clear) {
            summary.addView(SettingsUi.groupFooterNote(ctx, "统计已关闭。已有记录会保留，可在下方清空。"))
            return
        }
        StatisticsStore.load(ctx, clear) { data ->
            if (id != requestId || ctx.isDestroyed || ctx.isFinishing) return@load
            if (data == null) {
                summary.addView(SettingsUi.groupFooterNote(ctx, "统计文件读写失败，请稍后重试。"))
            } else if (!config().statisticsEnabled) {
                summary.addView(SettingsUi.groupFooterNote(ctx, "已清空本地统计。"))
            } else {
                render(data)
            }
        }
    }

    private fun render(data: StatsSnapshot) {
        val colors = ChartColors(ctx)
        val windows = listOf(data.today, data.week, data.month, data.total)
        val table = SettingsUi.groupCard(ctx)
        fun row(title: String, values: List<String>, heading: Boolean = false) {
            val line = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
            for ((i, value) in (listOf(title) + values).withIndex()) {
                line.addView(TextView(ctx).apply {
                    text = value
                    textSize = if (heading) 12f else 14f
                    gravity = if (i == 0) Gravity.START else Gravity.END
                    setTextColor(if (heading) colors.onSurfaceVariant else colors.onSurface)
                    if (title == "消息") typeface = Typeface.DEFAULT_BOLD
                    val pad = SettingsUi.dp(ctx, 6)
                    setPadding(0, pad, 0, pad)
                }, LayoutParams(0, WRAP_CONTENT, 1f))
            }
            table.addView(line)
        }
        row("", listOf("今天", "近 7 天", "近 30 天", "累计"), heading = true)
        row("消息", windows.map { it.messages.toString() })
        row("前缀", windows.map { it.prefixes.toString() })
        row("后缀", windows.map { it.suffixes.toString() })
        row("替换", windows.map { it.replacements.toString() })
        row("颜文字", windows.map { it.kaomoji.toString() })
        summary.addView(SettingsUi.sectionHeader(ctx, "改写次数"))
        summary.addView(table)
        if (data.total.messages == 0L) {
            summary.addView(SettingsUi.groupFooterNote(ctx, "还没有改写记录。下次发消息后再来看看吧。"))
            return
        }

        fun chart(title: String, view: View) {
            summary.addView(SettingsUi.sectionHeader(ctx, title))
            summary.addView(SettingsUi.groupCard(ctx).apply { addView(view, LayoutParams(MATCH_PARENT, WRAP_CONTENT)) })
        }
        if (config().statsHourlyEnabled) {
            chart("今天 · 每小时改写条数", StatsBarView(ctx).apply { setData(data.todayByHour, colors) })
            chart("近 7 天 · 每小时改写条数", StatsBarView(ctx).apply { setData(data.weekByHour, colors) })
            val week = data.days.takeLast(7)
            chart("近 7 天 · 每日改写条数", StatsBarView(ctx).apply {
                setData(week.map { it.second }.toLongArray(), colors, week.map { it.first.takeLast(5).replace('-', '/') })
            })
        }
        chart("近 30 天 · 改写日历", CalendarGridView(ctx).apply { setData(data.days, colors) })
        summary.addView(SettingsUi.groupFooterNote(ctx, "日期底色越深，当天改写的消息越多。"))
    }
}
