/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.fnyoat.qqkuchiguse.config.ConfigBridge
import io.github.fnyoat.qqkuchiguse.ui.SettingsUi

/**
 * 桌面/管理器打开时的 QQ 风格引导说明页。
 */
class DebugActivity : Activity() {

    private fun dp(v: Int): Int = SettingsUi.dp(this, v)
    private fun col(resId: Int): Int = SettingsUi.color(this, resId)

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_Kuchiguse)
        super.onCreate(savedInstanceState)
        title = getString(R.string.debug_title)

        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(col(R.color.bg))
        }
        screen.addView(
            SettingsUi.buildQuiTopBar(this, initialTitle = getString(R.string.debug_title)).view,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(28))
        }

        content.addView(SettingsUi.sectionHeader(this, "使用说明"))
        val guideCard = SettingsUi.groupCard(this)
        guideCard.addView(TextView(this).apply {
            text = getString(R.string.debug_body)
            textSize = 14.5f
            setLineSpacing(dp(4).toFloat(), 1f)
            setTextColor(col(R.color.text_primary))
            setTextIsSelectable(true)
        })
        content.addView(guideCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        content.addView(SettingsUi.sectionHeader(this, "环境信息"))
        val envCard = SettingsUi.groupCard(this)
        envCard.addView(TextView(this).apply {
            text = buildString {
                append(getString(R.string.debug_version_line, "${versionName()} (${BuildConfig.VERSION_CODE})"))
                val qq = qqVersion()
                if (qq != null) {
                    append('\n')
                    append(getString(R.string.debug_qq_line, qq))
                }
            }
            textSize = 13.5f
            typeface = Typeface.MONOSPACE
            setTextColor(col(R.color.text_secondary))
        })
        content.addView(envCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        screen.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(screen)
    }

    private fun versionName(): String =
        if (BuildConfig.VERSION_NAME.isEmpty()) "1.0" else BuildConfig.VERSION_NAME

    private fun qqVersion(): String? = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(ConfigBridge.HOST_PACKAGE, 0).versionName
    } catch (_: Throwable) {
        null
    }
}
