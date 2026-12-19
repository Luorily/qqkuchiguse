/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import io.github.fnyoat.qqkuchiguse.config.AffixItem
import io.github.fnyoat.qqkuchiguse.config.AffixKind
import io.github.fnyoat.qqkuchiguse.config.CaptionKind
import io.github.fnyoat.qqkuchiguse.config.CaptionKindConfig
import io.github.fnyoat.qqkuchiguse.config.CaptionMode
import io.github.fnyoat.qqkuchiguse.config.ChatTarget
import io.github.fnyoat.qqkuchiguse.config.styleFor
import io.github.fnyoat.qqkuchiguse.config.ConfigBridge
import io.github.fnyoat.qqkuchiguse.config.ImageDescMode
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig
import io.github.fnyoat.qqkuchiguse.config.ListMode
import io.github.fnyoat.qqkuchiguse.config.PanguMode
import io.github.fnyoat.qqkuchiguse.config.Replacement
import io.github.fnyoat.qqkuchiguse.config.Scope
import io.github.fnyoat.qqkuchiguse.config.TailParticleMode
import io.github.fnyoat.qqkuchiguse.engine.KuchiguseEngine
import io.github.fnyoat.qqkuchiguse.hook.KuchiguseCore
import io.github.fnyoat.qqkuchiguse.hook.QqHostStartup
import io.github.fnyoat.qqkuchiguse.hook.SessionKeys
import io.github.fnyoat.qqkuchiguse.ui.ChatStyleSettings
import io.github.fnyoat.qqkuchiguse.ui.ExpressionSettings
import io.github.fnyoat.qqkuchiguse.ui.displayName
import io.github.fnyoat.qqkuchiguse.ui.FlowLayout
import io.github.fnyoat.qqkuchiguse.ui.KaomojiSettings
import io.github.fnyoat.qqkuchiguse.ui.QqKuchiguseIconDrawable
import io.github.fnyoat.qqkuchiguse.ui.SettingsUi
import io.github.fnyoat.qqkuchiguse.ui.StatisticsSettings
import io.github.fnyoat.qqkuchiguse.ui.ThemePicker
import io.github.fnyoat.qqkuchiguse.util.MathExprEvaluator
import java.util.Locale

/**
 * 仿 QQ 原生设置页（QUI）风格的分层设置界面。
 *
 * 主页面采用与 QQ「设置 / 通用」完全一致的灰底无描边白卡 + 缩进细分割线列表，
 * 各分类点击进入二级子页面（顶栏自动同步宿主 QQ 主题配色，返回键逐级回退并即时保存）。
 */
class SettingsActivity : Activity() {

    private enum class SubPage(val title: String) {
        HOME("口癖设置"),
        AFFIXES("前后缀口癖词表"),
        TAIL_PARTICLE("句末语气词处理"),
        KAOMOJI("句尾颜文字"),
        EXPRESSIONS("冷却与情绪口癖"),
        STYLES("会话风格"),
        FORMAT("抽签范围与排版"),
        REPLACEMENTS("正文词语替换"),
        PROBABILITY("出现频率"),
        IMAGE_CAPTION("图片与表情外显"),
        SESSION_SCOPE("会话黑白名单"),
        FILTERS("内容安全与屏蔽词"),
        FLOAT_STYLE("聊天悬浮球"),
        STATISTICS("猫叫统计"),
        TESTER("试一句"),
    }

    private companion object {
        const val LOGTAG = "KuchiguseSettings"

        val QUICK_SAMPLES = listOf(
            "好开心！",
            "好委屈",
            "想你啦",
            "在干嘛",
            "忙完了，晚安！",
            "刚吃完饭，正在下楼。马上就到！！",
            "@猫猫 /签到",
            "你在干嘛呢？好累啊~",
            "今晚去网吧！你在干嘛？",
            "今天天气真不错，出去散步吧！",
            "床前明月光，疑是地上霜。",
            "我喜欢你www",
            "我喜欢你hhh",
            "我喜欢你.jpg",
            "好开心（确信）！",
            "今天好累QAQ",
        )
    }

    private lateinit var current: KuchiguseConfig
    private lateinit var saved: KuchiguseConfig
    internal val themeOverride: Int get() = current.themeColor
    private lateinit var themeSummary: TextView
    private lateinit var statisticsSettings: StatisticsSettings
    private var configWarning: View? = null
    private var isBindingUi = false
    private var resumedOnce = false
    private val saveHandler = Handler(Looper.getMainLooper())
    private val saveTask = Runnable { persistConfig() }
    private val hideSaveStatus = Runnable { saveStatusRow.visibility = View.GONE }
    private lateinit var saveStatusRow: LinearLayout
    private lateinit var saveStatusText: TextView
    private lateinit var retrySaveButton: TextView

    private lateinit var topBar: SettingsUi.QuiTopBarHolder
    private lateinit var pageScroll: ScrollView
    private lateinit var pageContainer: LinearLayout
    private val screenViews = LinkedHashMap<SubPage, View>()
    private var activeScreen: SubPage = SubPage.HOME

    // 主列表行右侧状态摘要 TextView
    private lateinit var homeEnableSwitch: Switch
    private val homeSummaries = mutableMapOf<SubPage, TextView>()

    // 二级子页面控件
    private lateinit var affixListCard: LinearLayout
    private lateinit var affixEmptyNote: TextView

    private lateinit var selectTailModeCheck: (Int) -> Unit
    private lateinit var tailModeExampleTv: TextView
    private lateinit var tailParticlesSection: LinearLayout
    private lateinit var tailParticlesCloud: FlowLayout
    private lateinit var tailProtectedRightTv: TextView

    private lateinit var kaomojiSettings: KaomojiSettings
    private lateinit var expressionSettings: ExpressionSettings
    private lateinit var styleSettings: ChatStyleSettings
    private var testerChat: ChatTarget? = null
    private lateinit var testerChatLabel: TextView
    private lateinit var selectScopeCheck: (Int) -> Unit
    private lateinit var allowPrefixSuffixSwitch: Switch
    private lateinit var affixRepeatPenaltyEdit: EditText
    private lateinit var selectPanguCheck: (Int) -> Unit
    private lateinit var affixSpaceLatinSwitch: Switch
    private lateinit var affixTailTildeSwitch: Switch
    private lateinit var botChinesePeriodSwitch: Switch
    private lateinit var botPeriodEdit: EditText
    private lateinit var lineEndsSentenceSwitch: Switch

    private lateinit var replacementListCard: LinearLayout
    private lateinit var replacementEmptyNote: TextView

    private lateinit var probabilityEdit: EditText
    private lateinit var lengthGateEdit: EditText
    private lateinit var gradientEdit: EditText
    private lateinit var lengthCurve: LengthCurveView
    private lateinit var lengthAutoAdjustSwitch: Switch
    private lateinit var stabilityEdit: EditText
    private lateinit var stabilityMinGuaranteedEdit: EditText
    private lateinit var antithesisSwitch: Switch

    private lateinit var imageDescMasterSwitch: Switch
    private lateinit var imageDescIgnoreScopeSwitch: Switch
    private lateinit var imageDescDetailBox: LinearLayout
    private val captionKindValueTvs = mutableMapOf<CaptionKind, TextView>()
    private lateinit var imageDescPublicCard: LinearLayout
    private lateinit var imageDescBaseRowWrap: LinearLayout

    private lateinit var selectSingleModeCheck: (Int) -> Unit
    private lateinit var selectGroupModeCheck: (Int) -> Unit
    private lateinit var sessionListsCountTv: TextView

    private lateinit var ignoreUrlSwitch: Switch
    private lateinit var ignoreIpv4Switch: Switch
    private lateinit var commandIgnoreSwitch: Switch
    private lateinit var chineseOnlySwitch: Switch
    private lateinit var suffixBlockKeywordsEdit: EditText
    private lateinit var ignoreEmojiSwitch: Switch
    private lateinit var ignoreRandomSwitch: Switch
    private lateinit var blockKeywordsEdit: EditText

    private lateinit var subFloatSwitch: Switch
    private lateinit var floatSizeEdit: EditText
    private lateinit var floatAlphaEdit: EditText
    private lateinit var hideSessionNumberSwitch: Switch

    private lateinit var testerInput: EditText
    private lateinit var testerRunBtn: TextView
    private var testerActive = false
    private var testerOriginal = ""

    private val tailModeOrder = listOf(
        TailParticleMode.SKIP,
        TailParticleMode.REPLACE,
        TailParticleMode.OFF,
    )
    private val panguOrder = listOf(
        PanguMode.OFF,
        PanguMode.AFFIX,
        PanguMode.WHOLE_MESSAGE,
    )

    private fun dp(v: Int): Int = SettingsUi.dp(this, v)
    private fun col(resId: Int): Int = SettingsUi.color(this, resId)

    private fun formatPercent(v: Double): String =
        if (v == kotlin.math.floor(v) && !v.isInfinite()) v.toInt().toString() else v.toString()

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_Kuchiguse)
        super.onCreate(savedInstanceState)
        title = getString(R.string.settings_title)
        val load = ConfigBridge.load(ConfigBridge.appFile(this))
        current = SessionKeys.effective((load as? ConfigBridge.Load.Ok)?.cfg ?: KuchiguseConfig.DEFAULT)
        saved = current
        setContentView(buildRootView(load is ConfigBridge.Load.Unreadable))
        val chat = ChatTarget.of(intent?.getStringExtra(ActProxy.STYLE_KEY), intent?.getBooleanExtra(ActProxy.STYLE_GROUP, false) == true)
        if (chat != null && savedInstanceState == null) {
            navigateTo(SubPage.STYLES)
            styleSettings.edit(chat)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!resumedOnce) {
            resumedOnce = true
            return
        }
        val latest = ConfigBridge.load(ConfigBridge.appFile(this))
        if (latest is ConfigBridge.Load.Ok) {
            current = current.withSessionListsFrom(latest.cfg)
            saved = saved.withSessionListsFrom(latest.cfg)
            if (::sessionListsCountTv.isInitialized) refreshSessionListCount()
            refreshHomeSummaries()
        }
    }

    override fun onPause() {
        super.onPause()
        persistConfig()
    }

    override fun onDestroy() {
        saveHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (activeScreen != SubPage.HOME) {
            navigateTo(SubPage.HOME)
            return
        }
        @Suppress("DEPRECATION")
        if (persistConfig()) super.onBackPressed()
    }

    // =========================================================================
    // Root Frame & QQ Hierarchical SubPage Navigation
    // =========================================================================

    private fun buildRootView(unreadable: Boolean): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(col(R.color.bg))
        }

        topBar = SettingsUi.buildQuiTopBar(
            activity = this,
            initialTitle = SubPage.HOME.title,
            onBack = {
                if (activeScreen != SubPage.HOME) navigateTo(SubPage.HOME)
                else if (persistConfig()) finish()
            },
        )
        topBar.actionView.visibility = View.GONE
        root.addView(topBar.view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        saveStatusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(4))
            visibility = View.GONE
        }
        saveStatusText = SettingsUi.groupFooterNote(this, "").apply { setPadding(0, 0, 0, 0) }
        saveStatusText.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        saveStatusRow.addView(saveStatusText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        retrySaveButton = SettingsUi.actionButton(this, "重试", filled = false) { persistConfig() }
        saveStatusRow.addView(retrySaveButton)
        root.addView(saveStatusRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        pageContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(32))
        }

        if (unreadable) {
            val warn = SettingsUi.groupCard(this).apply {
                addView(TextView(this@SettingsActivity).apply {
                    setText(R.string.config_unreadable_title)
                    textSize = 15f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(col(R.color.danger))
                })
                addView(SettingsUi.groupFooterNote(this@SettingsActivity, getString(R.string.config_unreadable_hint)).apply {
                    setPadding(0, dp(4), 0, 0)
                })
            }
            pageContainer.addView(warn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
            configWarning = warn
        }

        pageView(SubPage.HOME)

        pageScroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(pageContainer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        root.addView(pageScroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        return root
    }

    private fun pageView(page: SubPage): View = screenViews.getOrPut(page) {
        val view = when (page) {
            SubPage.HOME -> buildHomePage()
            SubPage.AFFIXES -> buildAffixesSubPage()
            SubPage.TAIL_PARTICLE -> buildTailParticleSubPage()
            SubPage.KAOMOJI -> KaomojiSettings(this, { current }) {
                current = it
                persistConfig()
            }.also { kaomojiSettings = it }.view
            SubPage.EXPRESSIONS -> ExpressionSettings(this, { current }) {
                current = it
                persistConfig()
            }.also { expressionSettings = it }.view
            SubPage.STYLES -> ChatStyleSettings(this, { current }, {
                current = it
                persistConfig()
            }) { chat ->
                testerChat = chat
                navigateTo(SubPage.TESTER)
            }.also { styleSettings = it }.view
            SubPage.FORMAT -> buildFormatSubPage()
            SubPage.REPLACEMENTS -> buildReplacementsSubPage()
            SubPage.PROBABILITY -> buildProbabilitySubPage()
            SubPage.IMAGE_CAPTION -> buildImageCaptionSubPage()
            SubPage.SESSION_SCOPE -> buildSessionScopeSubPage()
            SubPage.FILTERS -> buildFiltersSubPage()
            SubPage.FLOAT_STYLE -> buildFloatStyleSubPage()
            SubPage.STATISTICS -> StatisticsSettings(this, { current }) {
                current = it
                persistConfig()
            }.also { statisticsSettings = it }.view
            SubPage.TESTER -> buildTesterSubPage()
        }
        bindPage(page)
        watchTextInputs(page)
        pageContainer.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        view
    }

    private fun navigateTo(target: SubPage) {
        if (target == activeScreen) return
        // 离开子页面时自动收拢并保存输入框改动
        if (!persistConfig()) return

        screenViews.getValue(activeScreen).visibility = View.GONE
        activeScreen = target
        if (target == SubPage.STATISTICS && target in screenViews) statisticsSettings.refresh()
        if (target == SubPage.TESTER && testerActive) cancelTester()
        pageView(target).visibility = View.VISIBLE
        if (target == SubPage.STYLES) styleSettings.bind()
        if (target == SubPage.TESTER) refreshTesterChat()
        topBar.titleView.text = target.title

        if (target == SubPage.HOME) {
            refreshHomeSummaries()
        }
        pageScroll.scrollTo(0, 0)
    }

    // =========================================================================
    // Home Page (100% Native QQ Settings Group List Style)
    // =========================================================================

    private fun buildHomePage(): View {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val fullLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        // 分组 1：基础开关
        page.addView(SettingsUi.sectionHeader(this, "基础"), fullLp)
        val baseGroup = SettingsUi.quiGroupCard(this)
        val (enableRow, masterSw) = SettingsUi.quiSwitchRow(
            ctx = this,
            title = getString(R.string.enable_module),
            leftIcon = QqKuchiguseIconDrawable(this, 20),
            initial = current.enabled,
        ) { checked ->
            if (isBindingUi) return@quiSwitchRow
            current = current.copy(enabled = checked)
            persistConfig()
        }
        homeEnableSwitch = masterSw
        baseGroup.addView(enableRow, fullLp)
        baseGroup.addView(SettingsUi.quiIndentedDivider(this, leftIndentDp = 48))

        val (testRow, _) = SettingsUi.quiNavRow(this, SubPage.TESTER.title, rightValue = "效果预览") {
            testerChat = null
            navigateTo(SubPage.TESTER)
        }
        baseGroup.addView(testRow, fullLp)
        page.addView(baseGroup, fullLp)

        fun addPageGroup(title: String, vararg destinations: SubPage) {
            page.addView(SettingsUi.sectionHeader(this, title), fullLp)
            val group = SettingsUi.quiGroupCard(this)
            destinations.forEachIndexed { index, destination ->
                if (index > 0) group.addView(SettingsUi.quiIndentedDivider(this))
                val (row, summary) = SettingsUi.quiNavRow(
                    this, destination.title,
                    valueBelowTitle = destination == SubPage.PROBABILITY || destination == SubPage.SESSION_SCOPE,
                ) { navigateTo(destination) }
                homeSummaries[destination] = summary
                group.addView(row, fullLp)
            }
            page.addView(group, fullLp)
        }

        addPageGroup("改写规则", SubPage.AFFIXES, SubPage.TAIL_PARTICLE, SubPage.EXPRESSIONS,
            SubPage.KAOMOJI, SubPage.FORMAT, SubPage.REPLACEMENTS)
        addPageGroup("概率与外显", SubPage.PROBABILITY, SubPage.IMAGE_CAPTION)
        addPageGroup("过滤与会话", SubPage.STYLES, SubPage.SESSION_SCOPE, SubPage.FILTERS)
        addPageGroup("聊天工具", SubPage.FLOAT_STYLE, SubPage.STATISTICS)

        // 分组 5：调试与系统
        page.addView(SettingsUi.sectionHeader(this, "工具与关于"), fullLp)
        val sysGroup = SettingsUi.quiGroupCard(this)
        val (themeRow, themeValue) = SettingsUi.quiNavRow(this, "主题配色") {
            ThemePicker.show(this, current.themeColor) { color ->
                if (color != current.themeColor) {
                    current = current.copy(themeColor = color)
                    persistConfig()
                }
            }
        }
        themeSummary = themeValue
        sysGroup.addView(themeRow, fullLp)
        sysGroup.addView(SettingsUi.quiIndentedDivider(this))

        val (reloadNav, _) = SettingsUi.quiNavRow(this, getString(R.string.reload_config_label)) {
            reloadFromDisk()
        }
        sysGroup.addView(reloadNav, fullLp)
        sysGroup.addView(SettingsUi.quiIndentedDivider(this))

        val verName = "v" + BuildConfig.VERSION_NAME.ifEmpty { "1.0" }
        val (aboutNav, _) = SettingsUi.quiNavRow(this, getString(R.string.about_label), rightValue = verName) {
            showAboutDialog()
        }
        sysGroup.addView(aboutNav, fullLp)
        sysGroup.addView(SettingsUi.quiIndentedDivider(this))

        val (resetNav, _) = SettingsUi.quiNavRow(this, getString(R.string.reset_config_label), danger = true) {
            confirmResetConfig()
        }
        sysGroup.addView(resetNav, fullLp)
        page.addView(sysGroup, fullLp)

        return page
    }

    private fun refreshHomeSummaries() {
        themeSummary.text = ThemePicker.label(current.themeColor)
        for ((page, summary) in homeSummaries) {
            summary.text = when (page) {
                SubPage.AFFIXES -> if (current.affixes.isEmpty()) "未配置" else "${current.affixes.size} 条口癖"
                SubPage.TAIL_PARTICLE -> getString(when (current.tailParticleMode) {
                    TailParticleMode.SKIP -> R.string.tail_mode_skip
                    TailParticleMode.REPLACE -> R.string.tail_mode_replace
                    TailParticleMode.OFF -> R.string.tail_mode_off
                })
                SubPage.KAOMOJI -> when {
                    !current.kaomojiEnabled -> "已关闭"
                    current.kaomojiList.isEmpty() -> "表情库为空"
                    else -> "${current.kaomojiProbability}% · ${current.kaomojiList.size} 个"
                }
                SubPage.EXPRESSIONS -> listOfNotNull(
                    if (current.cooldownSeconds > 0) getString(R.string.cooldown_seconds, current.cooldownSeconds) else null,
                    if (current.emotionalEnabled) "按语气" else null,
                ).joinToString(" · ").ifEmpty { "已关闭" }
                SubPage.STYLES -> if (current.chatStyles.isEmpty()) "跟随全局" else "${current.chatStyles.size} 个会话"
                SubPage.FORMAT -> when (current.scope) {
                    Scope.PER_SENTENCE -> "逐句抽签"
                    Scope.WHOLE_MESSAGE -> "整条统一"
                    Scope.LAST_SENTENCE -> "只改最后一句"
                }
                SubPage.REPLACEMENTS -> if (current.replacements.isEmpty()) "未配置" else "${current.replacements.size} 条规则"
                SubPage.PROBABILITY -> {
                    val pool = runCatching { MathExprEvaluator.evaluate(current.probabilityExpr) }.getOrNull()
                    val rate = if (pool == null) current.probabilityExpr else formatPercent(pool.coerceIn(0.0, 1.0) * 100) + "%"
                    "总概率 $rate · " + if (current.maxLength > 0) "句长门槛 ${current.maxLength} 字" else "句长不限"
                }
                SubPage.IMAGE_CAPTION -> if (current.imageDescMode != ImageDescMode.OFF) "已开启" else "已关闭"
                SubPage.SESSION_SCOPE -> {
                    val single = if (current.singleListMode == ListMode.WHITELIST) "白名单" else "黑名单"
                    val group = if (current.groupListMode == ListMode.WHITELIST) "白名单" else "黑名单"
                    "单聊$single ${current.activeList(false).size} · 群聊$group ${current.activeList(true).size}"
                }
                SubPage.FILTERS -> {
                    val count = listOf(current.ignoreUrl, current.ignoreIpv4, current.commandIgnore,
                        current.strongIgnoreChineseOnly, current.ignoreEmoji, current.ignoreRandomLike).count { it }
                    if (current.blockKeywords.isEmpty()) "$count 项保护" else "$count 项保护 · ${current.blockKeywords.size} 屏蔽词"
                }
                SubPage.FLOAT_STYLE -> if (current.floatEnabled) "已开启 · ${current.floatSizeDp} dp" else "已关闭"
                SubPage.STATISTICS -> if (current.statisticsEnabled) "已开启" else "已关闭"
                SubPage.HOME, SubPage.TESTER -> ""
            }
        }
    }

    private fun updateFloatEnabled(checked: Boolean) {
        current = current.copy(floatEnabled = checked)
        persistConfig()
    }

    // =========================================================================
    // SubPage 1: 前后缀口癖词表
    // =========================================================================

    private fun buildAffixesSubPage(): View {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val fullLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        page.addView(SettingsUi.sectionHeader(this, "当前口癖列表（点击条目可编辑）"), fullLp)
        affixListCard = SettingsUi.quiGroupCard(this)
        page.addView(affixListCard, fullLp)

        affixEmptyNote = SettingsUi.groupFooterNote(this, getString(R.string.affix_empty))
        page.addView(affixEmptyNote, fullLp)
        page.addView(SettingsUi.groupFooterNote(this, getString(R.string.affix_note)), fullLp)

        page.addView(
            SettingsUi.actionButton(this, getString(R.string.add_affix), filled = true) {
                showAffixEditor(null)
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) },
        )
        return page
    }

    // =========================================================================
    // SubPage 2: 句末语气词处理
    // =========================================================================

    private fun buildTailParticleSubPage(): View {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val fullLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        page.addView(SettingsUi.sectionHeader(this, "遇到句末语气词时"), fullLp)
        val (modeCard, applyModeCheck) = SettingsUi.quiCheckGroupCard(
            ctx = this,
            items = listOf(
                getString(R.string.tail_mode_skip) to "保留原句末尾语气词与情绪，不再额外追加后缀口癖",
                getString(R.string.tail_mode_replace) to "将句尾语气词（含单字叠词）直接替换为抽中的后缀口癖",
                getString(R.string.tail_mode_off) to "忽略句末语气词，照常在其后追加口癖",
            ),
            initialIndex = tailModeOrder.indexOf(current.tailParticleMode).coerceAtLeast(0),
        ) { idx ->
            if (isBindingUi) return@quiCheckGroupCard
            current = current.copy(tailParticleMode = tailModeOrder[idx])
            refreshTailParticleUi()
            persistConfig()
        }
        selectTailModeCheck = applyModeCheck
        page.addView(modeCard, fullLp)

        tailModeExampleTv = SettingsUi.groupFooterNote(this, "")
        page.addView(tailModeExampleTv, fullLp)

        tailParticlesSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tailParticlesSection.addView(SettingsUi.sectionHeader(this, getString(R.string.tail_particles_label)), fullLp)

        val cloudCard = SettingsUi.groupCard(this)
        tailParticlesCloud = FlowLayout(this, hGapPx = dp(8), vGapPx = dp(8))
        cloudCard.addView(tailParticlesCloud, fullLp)
        tailParticlesSection.addView(cloudCard, fullLp)

        tailParticlesSection.addView(SettingsUi.sectionHeader(this, "词表维护与防误伤保护"), fullLp)
        val maintGroup = SettingsUi.quiGroupCard(this)
        val (protRow, protRight) = SettingsUi.quiNavRow(
            ctx = this,
            title = getString(R.string.tail_protected_row_title),
            subtitle = "保护「网吧、酒吧、干嘛」等实词不被当作语气词跳过或替换",
            rightValue = "${current.tailProtectedWords.size} 个",
        ) {
            showTailProtectedDialog()
        }
        tailProtectedRightTv = protRight
        maintGroup.addView(protRow, fullLp)
        maintGroup.addView(SettingsUi.quiIndentedDivider(this))

        val (resetParticlesRow, _) = SettingsUi.quiNavRow(
            ctx = this,
            title = getString(R.string.tail_particle_reset),
            showChevron = false,
        ) {
            current = current.copy(tailParticles = KuchiguseConfig.DEFAULT_TAIL_PARTICLES)
            refreshTailParticleUi()
            persistConfig()
            Toast.makeText(this, "已恢复默认语气词表", Toast.LENGTH_SHORT).show()
        }
        maintGroup.addView(resetParticlesRow, fullLp)
        tailParticlesSection.addView(maintGroup, fullLp)

        page.addView(tailParticlesSection, fullLp)
        return page
    }

    private fun refreshTailParticleUi() {
        if (!::tailModeExampleTv.isInitialized) return
        val mode = current.tailParticleMode
        tailModeExampleTv.setText(
            when (mode) {
                TailParticleMode.SKIP -> R.string.tail_example_skip
                TailParticleMode.REPLACE -> R.string.tail_example_replace
                TailParticleMode.OFF -> R.string.tail_example_off
            },
        )
        tailParticlesSection.visibility = if (mode == TailParticleMode.OFF) View.GONE else View.VISIBLE
        if (mode == TailParticleMode.OFF) return
        tailProtectedRightTv.text = "${current.tailProtectedWords.size} 个"

        tailParticlesCloud.removeAllViews()
        for (p in current.tailParticles) {
            tailParticlesCloud.addView(SettingsUi.chipView(this, "$p  ×", accentStyle = false) {
                current = current.copy(tailParticles = current.tailParticles.filter { it != p })
                refreshTailParticleUi()
                persistConfig()
            })
        }
        tailParticlesCloud.addView(SettingsUi.chipView(this, getString(R.string.tail_particle_add), accentStyle = true) {
            showAddTailParticleDialog()
        })
    }

    // =========================================================================
    // SubPage 3: 抽签范围与排版细节
    // =========================================================================

    private fun buildFormatSubPage(): View {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val fullLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        page.addView(SettingsUi.sectionHeader(this, getString(R.string.scope_label)), fullLp)
        val (scopeCard, applyScope) = SettingsUi.quiCheckGroupCard(
            ctx = this,
            items = listOf(
                getString(R.string.scope_sentence) to "每句话独立随机抽取一条口癖",
                getString(R.string.scope_whole) to "整条消息抽一次，所有命中分句共用同一个口癖",
                "只改最后一句" to "只在收尾时加一次口癖，前面的分句保持原样",
            ),
            initialIndex = current.scope.ordinal,
        ) { idx ->
            if (isBindingUi) return@quiCheckGroupCard
            current = current.copy(scope = Scope.entries[idx])
            persistConfig()
        }
        selectScopeCheck = applyScope
        page.addView(scopeCard, fullLp)

        page.addView(SettingsUi.sectionHeader(this, "平衡与混排"), fullLp)
        val mixGroup = SettingsUi.quiGroupCard(this)
        val (mixRow, mixSw) = SettingsUi.quiSwitchRow(
            ctx = this,
            title = getString(R.string.affix_mix_kinds_label),
            subtitle = getString(R.string.affix_mix_kinds_hint),
            initial = current.allowPrefixSuffixTogether,
        ) { checked ->
            if (isBindingUi) return@quiSwitchRow
            current = current.copy(allowPrefixSuffixTogether = checked)
            persistConfig()
        }
        allowPrefixSuffixSwitch = mixSw
        mixGroup.addView(mixRow, fullLp)
        page.addView(mixGroup, fullLp)

        val repeatCard = SettingsUi.groupCard(this).apply {
            addView(fieldTitle(getString(R.string.affix_repeat_penalty_label)))
            affixRepeatPenaltyEdit = SettingsUi.styledInput(
                this@SettingsActivity,
                inputTypeFlags = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
            )
            addView(affixRepeatPenaltyEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        page.addView(repeatCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        page.addView(SettingsUi.groupFooterNote(this, getString(R.string.affix_repeat_penalty_hint)), fullLp)

        page.addView(SettingsUi.sectionHeader(this, getString(R.string.pangu_label)), fullLp)
        val (panguCard, applyPangu) = SettingsUi.quiCheckGroupCard(
            ctx = this,
            items = listOf(
                getString(R.string.pangu_mode_off) to null,
                getString(R.string.pangu_mode_affix) to "仅在正文与口癖衔接处补空格",
                getString(R.string.pangu_mode_whole) to "整条消息汉字与西文之间均自动补空格（保护 URL）",
            ),
            initialIndex = panguOrder.indexOf(current.panguMode).coerceAtLeast(0),
        ) { idx ->
            if (isBindingUi) return@quiCheckGroupCard
            current = current.copy(panguMode = panguOrder[idx])
            persistConfig()
        }
        selectPanguCheck = applyPangu
        page.addView(panguCard, fullLp)

        page.addView(SettingsUi.sectionHeader(this, "接缝与句尾符号"), fullLp)
        val punctGroup = SettingsUi.quiGroupCard(this)

        val (latinRow, latinSw) = SettingsUi.quiSwitchRow(
            ctx = this,
            title = getString(R.string.affix_space_latin_latin_label),
            subtitle = getString(R.string.affix_space_latin_latin_hint),
            initial = current.affixSpaceLatinLatin,
        ) { checked ->
            if (isBindingUi) return@quiSwitchRow
            current = current.copy(affixSpaceLatinLatin = checked)
            persistConfig()
        }
        affixSpaceLatinSwitch = latinSw
        punctGroup.addView(latinRow, fullLp)
        punctGroup.addView(SettingsUi.quiIndentedDivider(this))

        val (tildeRow, tildeSw) = SettingsUi.quiSwitchRow(
            ctx = this,
            title = getString(R.string.affix_tail_tilde_label),
            subtitle = getString(R.string.affix_tail_tilde_hint),
            initial = current.affixTailTilde,
        ) { checked ->
            if (isBindingUi) return@quiSwitchRow
            current = current.copy(affixTailTilde = checked)
            persistConfig()
        }
        affixTailTildeSwitch = tildeSw
        punctGroup.addView(tildeRow, fullLp)
        punctGroup.addView(SettingsUi.quiIndentedDivider(this))

        val (botRow, botSw) = SettingsUi.quiSwitchRow(
            ctx = this,
            title = getString(R.string.bot_chinese_period_label),
            subtitle = getString(R.string.bot_chinese_period_hint),
            initial = current.botChinesePeriod,
        ) { checked ->
            if (isBindingUi) return@quiSwitchRow
            current = current.copy(botChinesePeriod = checked)
            persistConfig()
        }
        botChinesePeriodSwitch = botSw
        punctGroup.addView(botRow, fullLp)
        punctGroup.addView(SettingsUi.quiIndentedDivider(this))

        val (lineEndRow, lineEndSw) = SettingsUi.quiSwitchRow(
            ctx = this,
            title = getString(R.string.line_ends_sentence_label),
            subtitle = getString(R.string.line_ends_sentence_hint),
            initial = current.lineEndsSentence,
        ) { checked ->
            if (isBindingUi) return@quiSwitchRow
            current = current.copy(lineEndsSentence = checked)
            persistConfig()
        }
        lineEndsSentenceSwitch = lineEndSw
        punctGroup.addView(lineEndRow, fullLp)

        page.addView(punctGroup, fullLp)
        page.addView(SettingsUi.groupCard(this).apply {
            addView(fieldTitle("自动补的句末符号"))
            botPeriodEdit = SettingsUi.styledInput(this@SettingsActivity, hintText = "留空补「。」")
            addView(botPeriodEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        page.addView(SettingsUi.groupFooterNote(this,
            "句尾的 www、hhh、2333、.jpg、QAQ、（笑）等按装饰保留，口癖加在它们前面。例如「我喜欢你www」→「我喜欢你喵www」。"), fullLp)
        return page
    }

    // =========================================================================
    // SubPage 4: 正文词语替换
    // =========================================================================

    private fun buildReplacementsSubPage(): View {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val fullLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        page.addView(SettingsUi.sectionHeader(this, "替换规则列表（点击条目可编辑）"), fullLp)
        replacementListCard = SettingsUi.quiGroupCard(this)
        page.addView(replacementListCard, fullLp)

        replacementEmptyNote = SettingsUi.groupFooterNote(this, getString(R.string.replace_empty))
        page.addView(replacementEmptyNote, fullLp)
        page.addView(SettingsUi.groupFooterNote(this, getString(R.string.replace_note)), fullLp)

        page.addView(
            SettingsUi.actionButton(this, getString(R.string.add_replacement), filled = true) {
                showReplacementEditor(null)
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) },
        )
        return page
    }

    // =========================================================================
    // SubPage 5: 命中概率与句长门控
    // =========================================================================

    private fun buildProbabilitySubPage(): View {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val fullLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        page.addView(SettingsUi.sectionHeader(this, "总概率池"), fullLp)
        val poolCard = SettingsUi.groupCard(this)
        poolCard.addView(fieldTitle(getString(R.string.probability_pool_label)), fullLp)
        probabilityEdit = SettingsUi.styledInput(this)
        poolCard.addView(probabilityEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        page.addView(poolCard, fullLp)
        page.addView(SettingsUi.groupFooterNote(this, getString(R.string.probability_pool_hint)), fullLp)

        page.addView(SettingsUi.sectionHeader(this, "句长衰减曲线"), fullLp)
        val curveCard = SettingsUi.groupCard(this)
        val advanced = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }

        val leftCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        leftCol.addView(fieldTitle(getString(R.string.length_prob_label)))
        lengthGateEdit = SettingsUi.styledInput(this, inputTypeFlags = InputType.TYPE_CLASS_NUMBER)
        leftCol.addView(lengthGateEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })

        val rightCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rightCol.addView(fieldTitle(getString(R.string.length_gradient_label)))
        gradientEdit = SettingsUi.styledInput(
            this,
            inputTypeFlags = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
        )
        rightCol.addView(gradientEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })

        curveCard.addView(leftCol, fullLp)
        val gradientCard = SettingsUi.groupCard(this)
        gradientCard.addView(rightCol, fullLp)
        advanced.addView(SettingsUi.sectionHeader(this, "句长梯度"), fullLp)
        advanced.addView(gradientCard, fullLp)

        lengthCurve = LengthCurveView(this)
        curveCard.addView(lengthCurve, LinearLayout.LayoutParams(MATCH_PARENT, dp(116)).apply { topMargin = dp(10) })
        page.addView(curveCard, fullLp)
        page.addView(SettingsUi.groupFooterNote(this, getString(R.string.length_prob_hint)), fullLp)

        val updateCurveState = {
            val maxLen = lengthGateEdit.text.toString().trim().toIntOrNull() ?: 0
            val enabled = maxLen > 0
            gradientEdit.isEnabled = enabled
            gradientEdit.alpha = if (enabled) 1f else 0.45f
            lengthCurve.isEnabled = enabled
            lengthCurve.alpha = if (enabled) 1f else 0.45f
            val grad = gradientEdit.text.toString().trim().toDoubleOrNull() ?: current.lengthGradient
            lengthCurve.setParams(maxLen, grad)
        }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { updateCurveState() }
        }
        lengthGateEdit.addTextChangedListener(watcher)
        gradientEdit.addTextChangedListener(watcher)

        lateinit var expandButton: TextView
        expandButton = SettingsUi.actionButton(this, getString(R.string.show_advanced), filled = false) {
            val expand = advanced.visibility != View.VISIBLE
            advanced.visibility = if (expand) View.VISIBLE else View.GONE
            expandButton.setText(if (expand) R.string.hide_advanced else R.string.show_advanced)
        }
        page.addView(expandButton, fullLp)
        page.addView(advanced, fullLp)
        advanced.addView(SettingsUi.sectionHeader(this, "保底与特殊门控"), fullLp)
        val stabCard = SettingsUi.groupCard(this)
        val stabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val stabCol1 = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        stabCol1.addView(fieldTitle(getString(R.string.stability_label)))
        stabilityEdit = SettingsUi.styledInput(
            this,
            inputTypeFlags = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
        )
        stabCol1.addView(stabilityEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })

        val stabCol2 = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        stabCol2.addView(fieldTitle(getString(R.string.stability_min_guaranteed_label)))
        stabilityMinGuaranteedEdit = SettingsUi.styledInput(this, inputTypeFlags = InputType.TYPE_CLASS_NUMBER)
        stabCol2.addView(stabilityMinGuaranteedEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })

        stabRow.addView(stabCol1, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        stabRow.addView(stabCol2, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(6) })
        stabCard.addView(stabRow, fullLp)
        advanced.addView(stabCard, fullLp)
        advanced.addView(SettingsUi.groupFooterNote(this, getString(R.string.stability_hint)), fullLp)

        val extraSwitchCard = SettingsUi.quiGroupCard(this)
        val (denseRow, denseSw) = SettingsUi.quiSwitchRow(
            ctx = this,
            title = getString(R.string.length_auto_adjust_pool_label),
            subtitle = getString(R.string.length_auto_adjust_pool_hint),
            initial = current.lengthAutoAdjustPool,
        ) { checked ->
            if (isBindingUi) return@quiSwitchRow
            current = current.copy(lengthAutoAdjustPool = checked)
            persistConfig()
        }
        lengthAutoAdjustSwitch = denseSw
        extraSwitchCard.addView(denseRow, fullLp)
        extraSwitchCard.addView(SettingsUi.quiIndentedDivider(this))

        val (antiRow, antiSw) = SettingsUi.quiSwitchRow(
            ctx = this,
            title = getString(R.string.antithesis_label),
            subtitle = getString(R.string.antithesis_hint),
            initial = current.antithesisEnabled,
        ) { checked ->
            if (isBindingUi) return@quiSwitchRow
            current = current.copy(antithesisEnabled = checked)
            persistConfig()
        }
        antithesisSwitch = antiSw
        extraSwitchCard.addView(antiRow, fullLp)
        advanced.addView(extraSwitchCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })

        return page
    }

    // =========================================================================
    // SubPage 6: 图片与表情外显
    // =========================================================================

    private fun buildImageCaptionSubPage(): View {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val fullLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        page.addView(SettingsUi.sectionHeader(this, "外显总开关"), fullLp)
        val masterCard = SettingsUi.quiGroupCard(this)
        val (imgMasterRow, imgMasterSw) = SettingsUi.quiSwitchRow(
            ctx = this,
            title = getString(R.string.image_desc_master_label),
            subtitle = getString(R.string.image_desc_affix_hint),
            initial = current.imageDescMode != ImageDescMode.OFF,
        ) { checked ->
            if (isBindingUi) return@quiSwitchRow
            current = current.copy(imageDescMode = if (checked) ImageDescMode.MAIN else ImageDescMode.OFF)
            refreshImageDescUi()
            persistConfig()
        }
        imageDescMasterSwitch = imgMasterSw
        masterCard.addView(imgMasterRow, fullLp)
        page.addView(masterCard, fullLp)

        imageDescDetailBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        imageDescDetailBox.addView(SettingsUi.sectionHeader(this, "会话范围"), fullLp)
        val (scopeRow, scopeSwitch) = SettingsUi.quiSwitchRow(
            this, "外显不受会话名单限制", "开启后，黑名单和白名单外的图片与表情描述也会改写。正文仍遵守名单。",
            initial = current.imageDescIgnoreScope,
        ) { checked ->
            if (isBindingUi) return@quiSwitchRow
            current = current.copy(imageDescIgnoreScope = checked)
            persistConfig()
        }
        imageDescIgnoreScopeSwitch = scopeSwitch
        imageDescDetailBox.addView(SettingsUi.quiGroupCard(this).apply { addView(scopeRow) }, fullLp)
        imageDescDetailBox.addView(SettingsUi.sectionHeader(this, "各类型外显策略"), fullLp)
        val kindGroup = SettingsUi.quiGroupCard(this)
        CaptionKind.entries.forEachIndexed { idx, kind ->
            if (idx > 0) kindGroup.addView(SettingsUi.quiIndentedDivider(this))
            val (row, valTv) = SettingsUi.quiNavRow(
                ctx = this,
                title = getString(kindLabel(kind)),
                rightValue = getString(captionModeLabel(current.captionKind(kind).mode)),
            ) {
                showCaptionModePicker(kind)
            }
            captionKindValueTvs[kind] = valTv
            kindGroup.addView(row, fullLp)
        }
        imageDescDetailBox.addView(kindGroup, fullLp)

        imageDescBaseRowWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        imageDescDetailBox.addView(imageDescBaseRowWrap, fullLp)

        imageDescDetailBox.addView(SettingsUi.sectionHeader(this, getString(R.string.caption_public_affix_label)), fullLp)
        imageDescPublicCard = SettingsUi.quiGroupCard(this)
        imageDescDetailBox.addView(imageDescPublicCard, fullLp)
        imageDescDetailBox.addView(SettingsUi.groupFooterNote(this, getString(R.string.caption_public_affix_hint)), fullLp)
        imageDescDetailBox.addView(
            SettingsUi.actionButton(this, getString(R.string.add_affix), filled = false) {
                editAffixDialog(null) { created ->
                    current = current.copy(imageDescAffixes = current.imageDescAffixes + created)
                    KuchiguseEngine.resetAffixStreaks()
                    renderPublicAffixSection()
                    persistConfig()
                }
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) },
        )

        page.addView(imageDescDetailBox, fullLp)
        return page
    }

    // =========================================================================
    // SubPage 7: 会话黑白名单
    // =========================================================================

    private fun buildSessionScopeSubPage(): View {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val fullLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        page.addView(SettingsUi.sectionHeader(this, getString(R.string.single_scope_label)), fullLp)
        val (singleCard, applySingle) = SettingsUi.quiCheckGroupCard(
            ctx = this,
            items = listOf(
                getString(R.string.list_mode_blacklist) to "名单内好友停用，其余单聊生效",
                getString(R.string.list_mode_whitelist) to "仅名单内好友生效，其余单聊停用",
            ),
            initialIndex = if (current.singleListMode == ListMode.WHITELIST) 1 else 0,
        ) { idx ->
            if (isBindingUi) return@quiCheckGroupCard
            current = current.copy(singleListMode = if (idx == 1) ListMode.WHITELIST else ListMode.BLACKLIST)
            persistConfig()
        }
        selectSingleModeCheck = applySingle
        page.addView(singleCard, fullLp)

        page.addView(SettingsUi.sectionHeader(this, getString(R.string.group_scope_label)), fullLp)
        val (groupCard, applyGroup) = SettingsUi.quiCheckGroupCard(
            ctx = this,
            items = listOf(
                getString(R.string.list_mode_blacklist) to "名单内群聊停用，其余群聊生效",
                getString(R.string.list_mode_whitelist) to "仅名单内群聊生效，其余群聊停用",
            ),
            initialIndex = if (current.groupListMode == ListMode.WHITELIST) 1 else 0,
        ) { idx ->
            if (isBindingUi) return@quiCheckGroupCard
            current = current.copy(groupListMode = if (idx == 1) ListMode.WHITELIST else ListMode.BLACKLIST)
            persistConfig()
        }
        selectGroupModeCheck = applyGroup
        page.addView(groupCard, fullLp)

        page.addView(SettingsUi.sectionHeader(this, "名单条目管理"), fullLp)
        val entryCard = SettingsUi.quiGroupCard(this)
        val (listsRow, countTv) = SettingsUi.quiNavRow(
            ctx = this,
            title = getString(R.string.session_lists_entry),
            subtitle = "查看或清理单聊/群聊黑白名单中的会话",
        ) {
            openSessionListsPage()
        }
        sessionListsCountTv = countTv
        entryCard.addView(listsRow, fullLp)
        page.addView(entryCard, fullLp)
        return page
    }

    // =========================================================================
    // SubPage 8: 内容安全与屏蔽词
    // =========================================================================

    private fun buildFiltersSubPage(): View {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val fullLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        page.addView(SettingsUi.sectionHeader(this, getString(R.string.ignore_section)), fullLp)
        val protGroup = SettingsUi.quiGroupCard(this)

        fun addRule(title: String, hint: String? = null, update: (Boolean) -> KuchiguseConfig): Switch {
            if (protGroup.childCount > 0) protGroup.addView(SettingsUi.quiIndentedDivider(this))
            val (row, toggle) = SettingsUi.quiSwitchRow(this, title, hint) { checked ->
                if (isBindingUi) return@quiSwitchRow
                current = update(checked)
                persistConfig()
            }
            protGroup.addView(row, fullLp)
            return toggle
        }
        commandIgnoreSwitch = addRule("跳过 @ 命令", "例如 @猫猫 /签到、@/help，整条消息保持原样") {
            current.copy(commandIgnore = it)
        }
        chineseOnlySwitch = addRule("只处理含汉字的分句", "跳过纯英文、纯数字等不含汉字的分句") {
            current.copy(strongIgnoreChineseOnly = it)
        }
        ignoreUrlSwitch = addRule(getString(R.string.ignore_url)) { current.copy(ignoreUrl = it) }
        ignoreIpv4Switch = addRule("保护 IPv4 地址", "四段数字是版本号时，可以单独关闭这一项") {
            current.copy(ignoreIpv4 = it)
        }
        ignoreEmojiSwitch = addRule(getString(R.string.ignore_emoji)) { current.copy(ignoreEmoji = it) }
        ignoreRandomSwitch = addRule(getString(R.string.ignore_random)) { current.copy(ignoreRandomLike = it) }
        page.addView(protGroup, fullLp)
        page.addView(SettingsUi.groupFooterNote(this, getString(R.string.ignore_note)), fullLp)

        page.addView(SettingsUi.sectionHeader(this, getString(R.string.block_section)), fullLp)
        val blockCard = SettingsUi.groupCard(this)
        blockKeywordsEdit = SettingsUi.styledInput(this, singleLine = false, hintText = "每行一个屏蔽关键词")
        blockCard.addView(blockKeywordsEdit, fullLp)
        page.addView(blockCard, fullLp)
        page.addView(SettingsUi.groupFooterNote(this, getString(R.string.block_hint)), fullLp)
        page.addView(SettingsUi.sectionHeader(this, "后缀禁用关键词"), fullLp)
        suffixBlockKeywordsEdit = SettingsUi.styledInput(this, singleLine = false, hintText = "每行一个，例如「收到」")
        page.addView(SettingsUi.groupCard(this).apply { addView(suffixBlockKeywordsEdit, fullLp) }, fullLp)
        page.addView(SettingsUi.groupFooterNote(this, "分句以这些词结尾时不加后缀和颜文字，前缀仍可使用。判断时会略过尾部标点和表情。"), fullLp)
        return page
    }

    // =========================================================================
    // SubPage 9: 悬浮球尺寸与隐私
    // =========================================================================

    private fun buildFloatStyleSubPage(): View {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val fullLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        page.addView(SettingsUi.sectionHeader(this, "显示与隐私"), fullLp)
        val swCard = SettingsUi.quiGroupCard(this)

        val (fRow, fSw) = SettingsUi.quiSwitchRow(
            ctx = this,
            title = getString(R.string.float_enable),
            subtitle = getString(R.string.float_enable_hint),
            initial = current.floatEnabled,
        ) { checked ->
            if (isBindingUi) return@quiSwitchRow
            updateFloatEnabled(checked)
        }
        subFloatSwitch = fSw
        swCard.addView(fRow, fullLp)
        swCard.addView(SettingsUi.quiIndentedDivider(this))

        val (hideRow, hideSw) = SettingsUi.quiSwitchRow(
            ctx = this,
            title = getString(R.string.hide_session_number),
            subtitle = getString(R.string.hide_session_number_hint),
            initial = current.hideSessionNumber,
        ) { checked ->
            if (isBindingUi) return@quiSwitchRow
            current = current.copy(hideSessionNumber = checked)
            persistConfig()
        }
        hideSessionNumberSwitch = hideSw
        swCard.addView(hideRow, fullLp)
        page.addView(swCard, fullLp)

        page.addView(SettingsUi.sectionHeader(this, "尺寸与不透明度"), fullLp)
        val paramCard = SettingsUi.groupCard(this)
        paramCard.addView(fieldTitle(getString(R.string.float_size_label)), fullLp)
        floatSizeEdit = SettingsUi.styledInput(this, inputTypeFlags = InputType.TYPE_CLASS_NUMBER)
        paramCard.addView(floatSizeEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
        paramCard.addView(SettingsUi.groupFooterNote(this, getString(R.string.float_style_size_hint)).apply {
            setPadding(0, dp(4), 0, dp(8))
        }, fullLp)

        paramCard.addView(fieldTitle(getString(R.string.float_alpha_label)), fullLp)
        floatAlphaEdit = SettingsUi.styledInput(
            this,
            inputTypeFlags = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
        )
        paramCard.addView(floatAlphaEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
        paramCard.addView(SettingsUi.groupFooterNote(this, getString(R.string.float_style_alpha_hint)).apply {
            setPadding(0, dp(4), 0, 0)
        }, fullLp)
        page.addView(paramCard, fullLp)

        return page
    }

    // =========================================================================
    // SubPage 10: 实时效果检测台
    // =========================================================================

    private fun buildTesterSubPage(): View {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val fullLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        val (choose, label) = SettingsUi.quiNavRow(this, "预览风格", valueBelowTitle = true) { chooseTesterChat() }
        testerChatLabel = label
        page.addView(SettingsUi.quiGroupCard(this).apply { addView(choose) }, fullLp)
        page.addView(SettingsUi.groupFooterNote(this, "预览遵守所选会话的风格和名单。不会触发冷却或消耗「下一条发原文」。"), fullLp)
        page.addView(SettingsUi.sectionHeader(this, getString(R.string.tester_section)), fullLp)
        val testerCard = SettingsUi.groupCard(this)

        testerInput = SettingsUi.styledInput(
            ctx = this,
            singleLine = false,
            hintText = getString(R.string.tester_placeholder),
        ).apply {
            minLines = 4
            setShowSoftInputOnFocus(true)
        }
        testerCard.addView(testerInput, fullLp)

        testerRunBtn = SettingsUi.actionButton(this, getString(R.string.tester_run), filled = true) {
            runTester()
        }
        testerCard.addView(
            testerRunBtn,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) },
        )
        page.addView(testerCard, fullLp)
        page.addView(SettingsUi.groupFooterNote(this, getString(R.string.tester_hint)), fullLp)

        page.addView(SettingsUi.sectionHeader(this, "点选快捷测试短句"), fullLp)
        val sampleGroup = SettingsUi.quiGroupCard(this)
        QUICK_SAMPLES.forEachIndexed { idx, sample ->
            if (idx > 0) sampleGroup.addView(SettingsUi.quiIndentedDivider(this))
            val (sRow, _) = SettingsUi.quiNavRow(this, sample, showChevron = false) {
                if (testerActive) cancelTester()
                testerInput.setText(sample)
                testerInput.setSelection(sample.length)
                runTester()
            }
            sampleGroup.addView(sRow, fullLp)
        }
        page.addView(sampleGroup, fullLp)
        return page
    }

    // =========================================================================
    // Dialogs & Dynamic List Renderers
    // =========================================================================

    private fun showAddTailParticleDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(4))
        }
        val input = SettingsUi.styledInput(this, hintText = getString(R.string.tail_particle_add_hint))
        box.addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        AlertDialog.Builder(this)
            .setTitle(R.string.tail_particle_add_title)
            .setView(box)
            .setPositiveButton(R.string.ok) { _, _ ->
                val added = input.text.toString()
                    .split(' ', ',', '，', '、', '\n', '\t')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                if (added.isEmpty()) return@setPositiveButton
                current = current.copy(tailParticles = (current.tailParticles + added).distinct())
                refreshTailParticleUi()
                persistConfig()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showTailProtectedDialog() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(8))
        }
        val wm = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        var pendingText = ""

        fun rebuild() {
            content.removeAllViews()
            content.addView(SettingsUi.groupFooterNote(this, getString(R.string.tail_protected_dialog_hint)).apply {
                setPadding(0, 0, 0, dp(6))
            }, wm)

            val chipCloud = FlowLayout(this, hGapPx = dp(6), vGapPx = dp(6)).apply {
                setPadding(0, dp(6), 0, dp(8))
            }
            for (word in current.tailProtectedWords) {
                chipCloud.addView(SettingsUi.chipView(this, "$word  ×") {
                    current = current.copy(tailProtectedWords = current.tailProtectedWords.filter { it != word })
                    persistConfig()
                    refreshTailParticleUi()
                    rebuild()
                })
            }
            content.addView(chipCloud, wm)

            val input = SettingsUi.styledInput(this, hintText = getString(R.string.tail_protected_input_hint)).apply {
                setText(pendingText)
                setSelection(pendingText.length)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) { pendingText = s?.toString().orEmpty() }
                })
            }
            content.addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })

            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            btnRow.addView(
                SettingsUi.actionButton(this, getString(R.string.tail_protected_add), filled = true) {
                    val words = input.text.toString()
                        .split(' ', ',', '，', '、', '\n', '\t')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                    if (words.isEmpty()) return@actionButton
                    current = current.copy(tailProtectedWords = (current.tailProtectedWords + words).distinct())
                    pendingText = ""
                    persistConfig()
                    refreshTailParticleUi()
                    rebuild()
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(6) },
            )
            btnRow.addView(
                SettingsUi.actionButton(this, getString(R.string.tail_particle_reset), filled = false) {
                    current = current.copy(tailProtectedWords = KuchiguseConfig.DEFAULT_TAIL_PROTECTED_WORDS)
                    persistConfig()
                    refreshTailParticleUi()
                    rebuild()
                },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
            )
            content.addView(btnRow, wm)
        }
        rebuild()

        val scroller = ScrollView(this).apply {
            addView(content, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.tail_protected_dialog_title)
            .setView(scroller)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun refreshAffixes() {
        affixListCard.removeAllViews()
        val empty = current.affixes.isEmpty()
        affixListCard.visibility = if (empty) View.GONE else View.VISIBLE
        affixEmptyNote.visibility = if (empty) View.VISIBLE else View.GONE
        if (empty) return

        val total = sumWeights(current.affixes)
        current.affixes.forEachIndexed { idx, item ->
            if (idx > 0) affixListCard.addView(SettingsUi.quiIndentedDivider(this, leftIndentDp = 48))
            renderAffixRowInto(
                into = affixListCard,
                item = item,
                totalWeight = total,
                onClick = { showAffixEditor(idx) },
                onDelete = {
                    current = current.copy(affixes = current.affixes.filterIndexed { k, _ -> k != idx })
                    KuchiguseEngine.resetAffixStreaks()
                    refreshAffixes()
                    persistConfig()
                },
            )
        }
    }

    private fun renderAffixRowInto(
        into: LinearLayout,
        item: AffixItem,
        totalWeight: Int,
        onClick: () -> Unit,
        onDelete: () -> Unit,
    ) {
        val row = SettingsUi.subItemCard(this)
        row.setOnClickListener { onClick() }

        val badge = TextView(this).apply {
            text = getString(if (item.kind == AffixKind.PREFIX) R.string.prefix_short else R.string.suffix_short)
            setTextColor(Color.WHITE)
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(6).toFloat()
                setColor(if (item.kind == AffixKind.PREFIX) col(R.color.ok) else SettingsUi.accentColor(this@SettingsActivity))
            }
        }
        row.addView(badge, LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(10) })

        row.addView(TextView(this).apply {
            text = item.text
            textSize = 16f
            setTextColor(col(R.color.text_primary))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        row.addView(TextView(this).apply {
            text = "${getString(R.string.weight_of, item.weight)} · ${getString(R.string.affix_share, sharePercent(item.weight, totalWeight))}"
            textSize = 13f
            setTextColor(col(R.color.text_secondary))
            setPadding(dp(6), 0, dp(10), 0)
        })

        row.addView(TextView(this).apply {
            text = getString(R.string.delete)
            textSize = 13.5f
            setTextColor(col(R.color.danger))
            setPadding(dp(6), dp(4), dp(4), dp(4))
            setOnClickListener { onDelete() }
        })
        into.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun showAffixEditor(target: Int?) {
        val list = current.affixes
        val existing = target?.let { list.getOrNull(it) }
        editAffixDialog(existing) { item ->
            val edited = list.toMutableList()
            if (target == null || target !in edited.indices) edited.add(item) else edited[target] = item
            current = current.copy(affixes = edited)
            KuchiguseEngine.resetAffixStreaks()
            refreshAffixes()
            persistConfig()
        }
    }

    private fun editAffixDialog(existing: AffixItem?, onSave: (AffixItem) -> Unit) {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(4))
        }
        val kindGroup = RadioGroup(this).apply { orientation = LinearLayout.HORIZONTAL }
        val prefixRb = RadioButton(this).apply { setText(R.string.kind_prefix) }
        val suffixRb = RadioButton(this).apply { setText(R.string.kind_suffix) }
        kindGroup.addView(prefixRb, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        kindGroup.addView(suffixRb, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (existing?.kind == AffixKind.PREFIX) prefixRb.isChecked = true else suffixRb.isChecked = true
        form.addView(kindGroup)

        val textEdit = SettingsUi.styledInput(this, hintText = getString(R.string.affix_text)).apply {
            setText(existing?.text.orEmpty())
        }
        form.addView(textEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

        val weightEdit = SettingsUi.styledInput(
            this,
            inputTypeFlags = InputType.TYPE_CLASS_NUMBER,
            hintText = getString(R.string.affix_weight),
        ).apply {
            setText((existing?.weight ?: 100).toString())
        }
        form.addView(weightEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

        AlertDialog.Builder(this)
            .setTitle(if (existing == null) R.string.add_affix else R.string.edit_affix)
            .setView(form)
            .setPositiveButton(R.string.ok) { _, _ ->
                val kind = if (prefixRb.isChecked) AffixKind.PREFIX else AffixKind.SUFFIX
                val text = textEdit.text.toString().trim()
                if (text.isEmpty()) {
                    Toast.makeText(this, "口癖内容不能为空", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val weight = weightEdit.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 100
                onSave(AffixItem(kind, text, weight))
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun refreshReplacements() {
        replacementListCard.removeAllViews()
        val empty = current.replacements.isEmpty()
        replacementListCard.visibility = if (empty) View.GONE else View.VISIBLE
        replacementEmptyNote.visibility = if (empty) View.VISIBLE else View.GONE
        if (empty) return

        current.replacements.forEachIndexed { idx, r ->
            if (idx > 0) replacementListCard.addView(SettingsUi.quiIndentedDivider(this))
            val row = SettingsUi.subItemCard(this)
            row.setOnClickListener { showReplacementEditor(idx) }
            row.addView(TextView(this).apply {
                text = getString(R.string.from_to, r.from, r.to)
                textSize = 16f
                setTextColor(col(R.color.text_primary))
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(TextView(this).apply {
                text = getString(R.string.delete)
                textSize = 13.5f
                setTextColor(col(R.color.danger))
                setPadding(dp(8), dp(4), dp(4), dp(4))
                setOnClickListener {
                    current = current.copy(replacements = current.replacements.filterIndexed { i, _ -> i != idx })
                    refreshReplacements()
                    persistConfig()
                }
            })
            replacementListCard.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun showReplacementEditor(target: Int?) {
        val existing = target?.let { current.replacements.getOrNull(it) }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(4))
        }
        val fromEdit = SettingsUi.styledInput(this, hintText = getString(R.string.replace_from)).apply {
            setText(existing?.from.orEmpty())
        }
        val toEdit = SettingsUi.styledInput(this, hintText = getString(R.string.replace_to)).apply {
            setText(existing?.to.orEmpty())
        }
        form.addView(fromEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        form.addView(toEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

        AlertDialog.Builder(this)
            .setTitle(if (existing == null) R.string.add_replacement else R.string.edit_replacement)
            .setView(form)
            .setPositiveButton(R.string.ok) { _, _ ->
                val from = fromEdit.text.toString()
                val to = toEdit.text.toString()
                if (from.isEmpty()) return@setPositiveButton
                val next = current.replacements.toMutableList()
                if (target == null || target !in next.indices) next.add(Replacement(from, to))
                else next[target] = Replacement(from, to)
                current = current.copy(replacements = next)
                refreshReplacements()
                persistConfig()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showCaptionModePicker(kind: CaptionKind) {
        val modes = CaptionMode.entries
        val labels = modes.map { getString(captionModeLabel(it)) }.toTypedArray()
        val checkedIdx = modes.indexOf(current.captionKind(kind).mode).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(kindLabel(kind))
            .setSingleChoiceItems(labels, checkedIdx) { dialog, which ->
                val picked = modes.getOrNull(which) ?: return@setSingleChoiceItems
                updateCaptionKind(kind) { it.copy(mode = picked) }
                refreshImageDescUi()
                persistConfig()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun refreshImageDescUi() {
        if (!::imageDescDetailBox.isInitialized) return
        val enabled = current.imageDescMode != ImageDescMode.OFF
        imageDescDetailBox.visibility = if (enabled) View.VISIBLE else View.GONE
        if (!enabled) return

        for (kind in CaptionKind.entries) {
            captionKindValueTvs[kind]?.text = getString(captionModeLabel(current.captionKind(kind).mode))
        }
        renderPublicAffixSection()
        renderCaptionBaseEntry()
    }

    private fun renderPublicAffixSection() {
        imageDescPublicCard.removeAllViews()
        if (current.imageDescAffixes.isEmpty()) {
            imageDescPublicCard.visibility = View.GONE
            return
        }
        imageDescPublicCard.visibility = View.VISIBLE
        val total = sumWeights(current.imageDescAffixes)
        current.imageDescAffixes.forEachIndexed { idx, item ->
            if (idx > 0) imageDescPublicCard.addView(SettingsUi.quiIndentedDivider(this, leftIndentDp = 48))
            renderAffixRowInto(
                into = imageDescPublicCard,
                item = item,
                totalWeight = total,
                onClick = {
                    editAffixDialog(item) { updated ->
                        val next = current.imageDescAffixes.toMutableList()
                        next[idx] = updated
                        current = current.copy(imageDescAffixes = next)
                        KuchiguseEngine.resetAffixStreaks()
                        renderPublicAffixSection()
                        persistConfig()
                    }
                },
                onDelete = {
                    current = current.copy(
                        imageDescAffixes = current.imageDescAffixes.filterIndexed { k, _ -> k != idx },
                    )
                    KuchiguseEngine.resetAffixStreaks()
                    renderPublicAffixSection()
                    persistConfig()
                },
            )
        }
    }

    private fun renderCaptionBaseEntry() {
        imageDescBaseRowWrap.removeAllViews()
        val inUse = CaptionKind.entries.filter { current.captionKind(it).mode == CaptionMode.RANDOM_WHOLE_MSG }
        if (inUse.isEmpty()) {
            imageDescBaseRowWrap.visibility = View.GONE
            return
        }
        imageDescBaseRowWrap.visibility = View.VISIBLE
        val fullLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        imageDescBaseRowWrap.addView(SettingsUi.sectionHeader(this, "随机底句配置"), fullLp)
        val card = SettingsUi.quiGroupCard(this)
        val (row, _) = SettingsUi.quiNavRow(
            ctx = this,
            title = getString(R.string.caption_base_section_label),
            rightValue = "${inUse.size} 类启用",
        ) {
            showCaptionBaseDialog()
        }
        card.addView(row, fullLp)
        imageDescBaseRowWrap.addView(card, fullLp)
    }

    private fun showCaptionBaseDialog() {
        val inUse = CaptionKind.entries.filter { current.captionKind(it).mode == CaptionMode.RANDOM_WHOLE_MSG }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(8))
        }
        val pending = mutableMapOf<CaptionKind, String>()

        fun fill() {
            content.removeAllViews()
            val wm = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            inUse.forEachIndexed { i, kind ->
                if (i > 0) content.addView(SettingsUi.cardDivider(this))
                val cfg = current.captionKind(kind)
                content.addView(fieldTitle(getString(kindLabel(kind))), wm)
                if (cfg.bases.isEmpty()) {
                    content.addView(SettingsUi.groupFooterNote(this, getString(R.string.caption_base_fallback)).apply {
                        setPadding(0, dp(4), 0, dp(4))
                    }, wm)
                } else {
                    cfg.bases.forEachIndexed { idx, text ->
                        val row = SettingsUi.subItemCard(this)
                        row.setOnClickListener { showCaptionBaseItemEditor(kind, idx) { fill() } }
                        row.addView(TextView(this).apply {
                            this.text = text
                            textSize = 15f
                            setTextColor(col(R.color.text_primary))
                        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                        row.addView(TextView(this).apply {
                            this.text = getString(R.string.delete)
                            textSize = 13f
                            setTextColor(col(R.color.danger))
                            setPadding(dp(8), dp(4), dp(4), dp(4))
                            setOnClickListener {
                                updateCaptionKind(kind) { c -> c.copy(bases = c.bases.filterIndexed { k, _ -> k != idx }) }
                                persistConfig()
                                fill()
                            }
                        })
                        content.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
                    }
                }
                val input = SettingsUi.styledInput(this, hintText = getString(R.string.caption_base_placeholder)).apply {
                    setText(pending[kind].orEmpty())
                    setSelection(pending[kind].orEmpty().length)
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                        override fun afterTextChanged(s: Editable?) { pending[kind] = s?.toString().orEmpty() }
                    })
                }
                content.addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
                content.addView(
                    SettingsUi.actionButton(this, getString(R.string.add_caption_base), filled = false) {
                        val text = input.text.toString().trim()
                        if (text.isEmpty()) return@actionButton
                        updateCaptionKind(kind) { it.copy(bases = it.bases + text) }
                        pending.remove(kind)
                        persistConfig()
                        fill()
                    },
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) },
                )
            }
        }
        fill()
        val scroller = ScrollView(this).apply {
            addView(content, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.caption_base_section_label)
            .setView(scroller)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun showCaptionBaseItemEditor(kind: CaptionKind, targetIdx: Int, onChanged: () -> Unit) {
        val list = current.captionKind(kind).bases
        val existing = list.getOrNull(targetIdx) ?: return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(4))
        }
        val edit = SettingsUi.styledInput(this, hintText = getString(R.string.caption_base_placeholder)).apply {
            setText(existing)
        }
        box.addView(edit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        AlertDialog.Builder(this)
            .setTitle(R.string.edit_caption_base)
            .setView(box)
            .setPositiveButton(R.string.ok) { _, _ ->
                val text = edit.text.toString().trim()
                if (text.isEmpty()) return@setPositiveButton
                val next = list.toMutableList()
                next[targetIdx] = text
                updateCaptionKind(kind) { it.copy(bases = next) }
                persistConfig()
                onChanged()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun updateCaptionKind(kind: CaptionKind, block: (CaptionKindConfig) -> CaptionKindConfig) {
        val next = current.imageDescKinds.toMutableMap()
        next[kind] = block(current.captionKind(kind))
        current = current.copy(imageDescKinds = next)
        KuchiguseEngine.resetAffixStreaks()
    }

    private fun kindLabel(kind: CaptionKind): Int = when (kind) {
        CaptionKind.PICTURE -> R.string.caption_kind_picture
        CaptionKind.ANIMATED_EMOJI -> R.string.caption_kind_animated
        CaptionKind.EMOJI -> R.string.caption_kind_emoji
        CaptionKind.FACE_BUBBLE -> R.string.caption_kind_face_bubble
    }

    private fun captionModeLabel(mode: CaptionMode): Int = when (mode) {
        CaptionMode.OFF -> R.string.caption_mode_off
        CaptionMode.MAIN_AFFIX -> R.string.caption_mode_main_affix
        CaptionMode.AFFIX -> R.string.caption_mode_affix
        CaptionMode.RANDOM_WHOLE_MSG -> R.string.caption_mode_random_whole
    }

    private fun sumWeights(items: List<AffixItem>): Int = items.sumOf { it.weight.coerceAtLeast(1) }

    private fun sharePercent(weight: Int, totalWeight: Int): String {
        val s = String.format(Locale.ROOT, "%.1f%%", weight.coerceAtLeast(1) * 100.0 / totalWeight)
        return if (s.endsWith(".0%")) s.dropLast(2) + "%" else s
    }

    // =========================================================================
    // Real-time Tester
    // =========================================================================

    private fun refreshTesterChat() {
        val chat = testerChat
        testerChatLabel.text = if (chat == null) "全局设置" else {
            val state = if (current.enabledForSession(chat.key, chat.isGroup)) current.styleFor(chat).label else "已停用"
            chat.displayName(current) + " · " + state
        }
    }

    private fun chooseTesterChat() {
        val chats = current.chatStyles.keys.toList()
        val choices = listOf("全局设置") + chats.map { it.displayName(current) + " · " + current.styleFor(it).label }
        AlertDialog.Builder(this).setTitle("预览风格")
            .setItems(choices.toTypedArray()) { _, index ->
                if (testerActive) cancelTester()
                testerChat = chats.getOrNull(index - 1)
                refreshTesterChat()
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun runTester() {
        val raw = testerInput.text.toString()
        if (raw.isBlank()) return
        if (testerActive) {
            cancelTester()
            return
        }

        val engine = KuchiguseEngine
        val chat = testerChat
        val previewConfig = if (chat != null && !current.enabledForSession(chat.key, chat.isGroup))
            current.copy(enabled = false) else current.styleFor(chat).applyTo(current)
        val previews = engine.previewChunks(raw, previewConfig)
        testerOriginal = raw
        testerActive = true

        val ss = SpannableStringBuilder()
        val highlight = SettingsUi.accentColor(this)
        previews.forEach { p ->
            val (lead, rawBody, trail) = engine.splitChunkWhitespace(p.text)
            if (rawBody.isEmpty()) {
                ss.append(p.text)
            } else if (p.hit) {
                val body = p.result.removePrefix(lead).removeSuffix(trail)
                ss.append(lead)
                val start = ss.length
                ss.append(body)
                val face = p.kaomoji
                if (face != null && body.endsWith(face)) {
                    ss.setSpan(ForegroundColorSpan(highlight), ss.length - face.length, ss.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                val affixText = p.affix?.text.orEmpty()
                if (affixText.isNotEmpty()) {
                    val affixStart: Int
                    val affixEnd: Int
                    if (p.affix?.kind == AffixKind.PREFIX) {
                        affixStart = start
                        affixEnd = start + affixText.length
                    } else {
                        val withoutFace = if (face == null) body else body.removeSuffix(" $face")
                        val (core, _) = engine.stripTrailingDecor(withoutFace)
                        if (withoutFace.endsWith(affixText)) {
                            affixStart = start + withoutFace.length - affixText.length
                            affixEnd = start + withoutFace.length
                        } else if (core.endsWith(affixText)) {
                            affixStart = start + core.length - affixText.length
                            affixEnd = start + core.length
                        } else if (withoutFace.startsWith(affixText, core.length - engine.stripTrailingDecor(affixText).first.length)) {
                            affixStart = start + core.length - engine.stripTrailingDecor(affixText).first.length
                            affixEnd = affixStart + affixText.length
                        } else {
                            affixStart = start
                            affixEnd = start
                        }
                    }
                    if (affixEnd > affixStart) {
                        ss.setSpan(ForegroundColorSpan(highlight), affixStart, affixEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        ss.setSpan(StyleSpan(Typeface.BOLD), affixStart, affixEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                ss.append(trail)
            } else if (p.probability > 0 && !p.ignored) {
                val (core, decor) = engine.stripTrailingDecor(rawBody)
                ss.append(lead)
                ss.append(core)
                val start = ss.length
                ss.append(String.format(Locale.ROOT, " %.0f%%", p.probability * 100))
                ss.setSpan(ForegroundColorSpan(highlight), start, ss.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                ss.setSpan(StyleSpan(Typeface.BOLD), start, ss.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                ss.append(decor)
                ss.append(trail)
            } else {
                ss.append(p.text)
            }
        }
        testerInput.setText(ss)
        lockTester(true)
        testerRunBtn.setText(R.string.tester_cancel)
    }

    private fun lockTester(locked: Boolean) {
        testerInput.isFocusableInTouchMode = !locked
        testerInput.isFocusable = !locked
        testerInput.isEnabled = !locked
        testerInput.isClickable = locked
        testerInput.setOnClickListener { if (locked) cancelTester() }
        testerInput.setShowSoftInputOnFocus(!locked)
    }

    private fun cancelTester() {
        if (testerActive) testerInput.setText(testerOriginal)
        testerActive = false
        lockTester(false)
        testerRunBtn.setText(R.string.tester_run)
    }

    // =========================================================================
    // Load, Sync & Save
    // =========================================================================

    private fun openSessionListsPage() {
        try {
            startActivity(Intent().setClassName(ConfigBridge.HOST_PACKAGE, ConfigBridge.LISTS_ACTIVITY))
        } catch (t: Throwable) {
            Log.w(LOGTAG, "open lists page failed", t)
            Toast.makeText(this, R.string.open_lists_failed_toast, Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshSessionListCount() {
        val total = current.sessionListEntryCount
        sessionListsCountTv.text = if (total > 0) "$total 个" else "空"
    }

    private fun bindPage(page: SubPage) {
        isBindingUi = true
        try {
            when (page) {
                SubPage.HOME -> {
                    homeEnableSwitch.isChecked = current.enabled
                    refreshHomeSummaries()
                }
                SubPage.AFFIXES -> refreshAffixes()
                SubPage.TAIL_PARTICLE -> {
                    selectTailModeCheck(tailModeOrder.indexOf(current.tailParticleMode).coerceAtLeast(0))
                    refreshTailParticleUi()
                }
                SubPage.KAOMOJI -> kaomojiSettings.bind()
                SubPage.EXPRESSIONS -> expressionSettings.bind()
                SubPage.STYLES -> styleSettings.bind()
                SubPage.FORMAT -> {
                    selectScopeCheck(current.scope.ordinal)
                    botPeriodEdit.setText(current.botPeriod)
                    allowPrefixSuffixSwitch.isChecked = current.allowPrefixSuffixTogether
                    affixRepeatPenaltyEdit.setText(formatPercent(current.affixRepeatPenalty))
                    selectPanguCheck(panguOrder.indexOf(current.panguMode).coerceAtLeast(0))
                    affixSpaceLatinSwitch.isChecked = current.affixSpaceLatinLatin
                    affixTailTildeSwitch.isChecked = current.affixTailTilde
                    botChinesePeriodSwitch.isChecked = current.botChinesePeriod
                    lineEndsSentenceSwitch.isChecked = current.lineEndsSentence
                }
                SubPage.REPLACEMENTS -> refreshReplacements()
                SubPage.PROBABILITY -> {
                    probabilityEdit.setText(current.probabilityExpr)
                    lengthGateEdit.setText(current.maxLength.toString())
                    gradientEdit.setText(current.lengthGradient.toString())
                    lengthAutoAdjustSwitch.isChecked = current.lengthAutoAdjustPool
                    stabilityEdit.setText(if (current.stability > 0) current.stability.toString() else "0")
                    stabilityMinGuaranteedEdit.setText(current.stabilityMinGuaranteed.toString())
                    antithesisSwitch.isChecked = current.antithesisEnabled
                }
                SubPage.IMAGE_CAPTION -> {
                    imageDescMasterSwitch.isChecked = current.imageDescMode != ImageDescMode.OFF
                    imageDescIgnoreScopeSwitch.isChecked = current.imageDescIgnoreScope
                    refreshImageDescUi()
                }
                SubPage.SESSION_SCOPE -> {
                    selectSingleModeCheck(if (current.singleListMode == ListMode.WHITELIST) 1 else 0)
                    selectGroupModeCheck(if (current.groupListMode == ListMode.WHITELIST) 1 else 0)
                    refreshSessionListCount()
                }
                SubPage.FILTERS -> {
                    ignoreUrlSwitch.isChecked = current.ignoreUrl
                    ignoreIpv4Switch.isChecked = current.ignoreIpv4
                    commandIgnoreSwitch.isChecked = current.commandIgnore
                    chineseOnlySwitch.isChecked = current.strongIgnoreChineseOnly
                    suffixBlockKeywordsEdit.setText(current.suffixBlockKeywords.joinToString("\n"))
                    ignoreEmojiSwitch.isChecked = current.ignoreEmoji
                    ignoreRandomSwitch.isChecked = current.ignoreRandomLike
                    blockKeywordsEdit.setText(current.blockKeywords.joinToString("\n"))
                }
                SubPage.FLOAT_STYLE -> {
                    subFloatSwitch.isChecked = current.floatEnabled
                    floatSizeEdit.setText(current.floatSizeDp.toString())
                    floatAlphaEdit.setText(current.floatAlpha.toString())
                    hideSessionNumberSwitch.isChecked = current.hideSessionNumber
                }
                SubPage.TESTER -> refreshTesterChat()
                SubPage.STATISTICS -> statisticsSettings.bind()
            }
        } finally {
            isBindingUi = false
        }
    }

    private fun collectTextFieldsIntoCurrent() {
        current = when (activeScreen) {
            SubPage.FORMAT -> current.copy(
                botPeriod = botPeriodEdit.text.toString().trim().ifEmpty { "。" },
                affixRepeatPenalty = affixRepeatPenaltyEdit.text.toString().trim()
                    .toDoubleOrNull()?.coerceIn(0.0, 99.0) ?: current.affixRepeatPenalty,
            )
            SubPage.PROBABILITY -> current.copy(
                probabilityExpr = probabilityEdit.text.toString().trim().ifEmpty { "1" },
                maxLength = lengthGateEdit.text.toString().trim()
                    .toIntOrNull()?.coerceAtLeast(0) ?: current.maxLength,
                lengthGradient = gradientEdit.text.toString().trim()
                    .toDoubleOrNull()?.coerceAtLeast(0.0) ?: current.lengthGradient,
                stability = stabilityEdit.text.toString().trim()
                    .toDoubleOrNull()?.coerceIn(0.0, 1.0) ?: current.stability,
                stabilityMinGuaranteed = stabilityMinGuaranteedEdit.text.toString().trim()
                    .toIntOrNull()?.coerceAtLeast(0) ?: current.stabilityMinGuaranteed,
            )
            SubPage.FILTERS -> current.copy(
                suffixBlockKeywords = suffixBlockKeywordsEdit.text.toString()
                    .lines().map(String::trim).filter(String::isNotEmpty).distinct(),
                blockKeywords = blockKeywordsEdit.text.toString()
                    .lines().map { it.trim() }.filter { it.isNotEmpty() },
            )
            SubPage.FLOAT_STYLE -> current.copy(
                floatSizeDp = floatSizeEdit.text.toString().trim()
                    .toIntOrNull()?.coerceIn(10, 80) ?: current.floatSizeDp,
                floatAlpha = floatAlphaEdit.text.toString().trim()
                    .toFloatOrNull()?.coerceIn(0.0f, 1.0f) ?: current.floatAlpha,
            )
            else -> current
        }
    }

    private fun pageTextInputs(page: SubPage): List<EditText> = when (page) {
        SubPage.FORMAT -> listOf(affixRepeatPenaltyEdit, botPeriodEdit)
        SubPage.PROBABILITY -> listOf(probabilityEdit, lengthGateEdit, gradientEdit, stabilityEdit, stabilityMinGuaranteedEdit)
        SubPage.FILTERS -> listOf(blockKeywordsEdit, suffixBlockKeywordsEdit)
        SubPage.FLOAT_STYLE -> listOf(floatSizeEdit, floatAlphaEdit)
        else -> emptyList()
    }

    private fun watchTextInputs(page: SubPage) {
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (isBindingUi) return
                saveHandler.removeCallbacks(saveTask)
                saveHandler.removeCallbacks(hideSaveStatus)
                showSaveStatus("待保存", failed = false)
                saveHandler.postDelayed(saveTask, 600)
            }
        }
        pageTextInputs(page).forEach { it.addTextChangedListener(watcher) }
    }

    private fun validateTextFields(): Boolean {
        var valid = true
        for (input in pageTextInputs(activeScreen)) {
            val text = input.text.toString().trim()
            val numeric = input.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_NUMBER
            val accepted = when {
                ::probabilityEdit.isInitialized && input === probabilityEdit ->
                    runCatching { MathExprEvaluator.evaluate(text.ifEmpty { "1" }) }.isSuccess
                !numeric -> true
                input.inputType and InputType.TYPE_NUMBER_FLAG_DECIMAL == 0 ->
                    text.toIntOrNull()?.let { it >= 0 } == true
                else -> text.toDoubleOrNull()?.let { it.isFinite() && it >= 0 } == true
            }
            input.error = if (accepted) null else "请输入有效的数值或算式"
            if (!accepted) valid = false
        }
        return valid
    }

    private fun showSaveStatus(text: String, failed: Boolean) {
        saveStatusRow.visibility = View.VISIBLE
        saveStatusText.text = text
        saveStatusText.setTextColor(col(if (failed) R.color.danger else R.color.text_secondary))
        retrySaveButton.visibility = if (failed) View.VISIBLE else View.GONE
    }

    private fun persistConfig(): Boolean {
        saveHandler.removeCallbacks(saveTask)
        if (!validateTextFields()) {
            saveHandler.removeCallbacks(hideSaveStatus)
            showSaveStatus("请检查输入后重试", failed = true)
            return false
        }
        collectTextFieldsIntoCurrent()
        if (current == saved) {
            if (saveStatusRow.visibility == View.VISIBLE && saveStatusText.text != "已保存") {
                showSaveStatus("已保存", failed = false)
                saveHandler.postDelayed(hideSaveStatus, 1800)
            }
            return true
        }
        val changedTheme = current.themeColor != saved.themeColor
        val ok = runCatching {
            val disk = ConfigBridge.load(ConfigBridge.appFile(this))
            val merged = when (disk) {
                is ConfigBridge.Load.Ok -> current.withSessionListsFrom(disk.cfg)
                ConfigBridge.Load.Missing -> current.withSessionListsFrom(KuchiguseConfig.DEFAULT)
                is ConfigBridge.Load.Unreadable -> return@runCatching false
            }
            if (!ConfigBridge.writeFromApp(this, merged)) return@runCatching false
            current = merged
            saved = merged
            configWarning?.visibility = View.GONE
            true
        }.getOrElse {
            Log.w(LOGTAG, "save failed", it)
            false
        }
        saveHandler.removeCallbacks(hideSaveStatus)
        if (ok && changedTheme) rebuildThemedPages()
        showSaveStatus(if (ok) "已保存" else "保存失败", failed = !ok)
        if (ok) {
            refreshHomeSummaries()
            saveHandler.postDelayed(hideSaveStatus, 1800)
        }
        return ok
    }

    private fun reloadFromDisk() {
        val fresh = when (val result = ConfigBridge.reloadResult(this)) {
            is ConfigBridge.Load.Ok -> result.cfg
            ConfigBridge.Load.Missing -> KuchiguseConfig.DEFAULT
            is ConfigBridge.Load.Unreadable -> {
                Toast.makeText(this, R.string.config_unreadable_title, Toast.LENGTH_LONG).show()
                return
            }
        }
        displaySavedConfig(fresh)
        Toast.makeText(
            this,
            "已重新读取：" + if (fresh.enabled) "启用中" else "已停用",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun displaySavedConfig(cfg: KuchiguseConfig) {
        saveHandler.removeCallbacks(saveTask)
        saveHandler.removeCallbacks(hideSaveStatus)
        saveStatusRow.visibility = View.GONE
        val changedTheme = current.themeColor != cfg.themeColor
        current = cfg
        saved = cfg
        configWarning?.visibility = View.GONE
        if (testerActive) cancelTester()
        if (changedTheme) rebuildThemedPages() else screenViews.keys.forEach(::bindPage)
    }

    /** 配色入口、重载与重置都在首页。丢弃旧颜色创建的缓存页，保留用户的滚动位置。 */
    private fun rebuildThemedPages() {
        val scroll = pageScroll.scrollY
        pageContainer.removeAllViews()
        screenViews.clear()
        homeSummaries.clear()
        captionKindValueTvs.clear()
        testerActive = false
        activeScreen = SubPage.HOME
        setContentView(buildRootView(unreadable = false))
        pageScroll.post { pageScroll.scrollTo(0, scroll) }
    }

    private fun confirmResetConfig() {
        AlertDialog.Builder(this)
            .setTitle(R.string.reset_config_label)
            .setMessage("确定要删除配置文件并将所有参数、口癖与语气词规则恢复为默认值吗？")
            .setPositiveButton(R.string.ok) { _, _ ->
                if (!ConfigBridge.delete(this)) {
                    Toast.makeText(this, R.string.save_failed_toast, Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                KuchiguseCore.pacing.clear()
                testerChat = null
                displaySavedConfig(KuchiguseConfig.DEFAULT)
                Toast.makeText(this, "已恢复为默认设置", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showAboutDialog() {
        val verName = BuildConfig.VERSION_NAME.ifEmpty { "1.0" }
        val verLine = getString(R.string.about_version_line, verName, BuildConfig.VERSION_CODE)
        val sendStatus = when {
            KuchiguseCore.hostApp == null -> "请在 QQ 内打开此页查看发送状态"
            KuchiguseCore.sendTextWritten -> "本次启动已改写过发送的文字"
            KuchiguseCore.sendCallbackSeen -> "已检测到发送，尚未改写文字"
            QqHostStartup.sendHookInstalled == true -> "已就绪，等待首次发送"
            QqHostStartup.sendHookInstalled == false -> "发送功能加载失败"
            else -> "正在加载发送功能"
        }
        val message = "$verLine\n本次 QQ 进程的消息状态：$sendStatus\n\n${getString(R.string.about_dialog_message)}"
        AlertDialog.Builder(this)
            .setTitle(R.string.about_dialog_title)
            .setMessage(message)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun fieldTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 13.5f
        setTextColor(col(R.color.text_secondary))
        setPadding(0, dp(2), 0, dp(2))
    }
}
