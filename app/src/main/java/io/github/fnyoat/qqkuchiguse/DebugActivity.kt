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
 * 从桌面图标或 LSPosed 管理器点开模块时显示的引导说明页。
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
            SettingsUi.buildTopBar(
                activity = this,
                titleText = getString(R.string.debug_title),
                badgeText = "v" + versionName(),
            ),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
        screen.addView(View(this).apply {
            setBackgroundColor(col(R.color.divider))
        }, LinearLayout.LayoutParams(MATCH_PARENT, 1))

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(28))
        }

        val guideCard = SettingsUi.groupCard(this)
        guideCard.addView(TextView(this).apply {
            text = getString(R.string.debug_body)
            textSize = 14f
            setLineSpacing(dp(4).toFloat(), 1f)
            setTextColor(col(R.color.text_primary))
            setTextIsSelectable(true)
        })
        content.addView(guideCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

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
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextColor(col(R.color.text_secondary))
        })
        content.addView(
            envCard,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) },
        )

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
