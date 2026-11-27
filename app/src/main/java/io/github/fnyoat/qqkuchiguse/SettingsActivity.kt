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
import android.os.Build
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
import android.view.ViewGroup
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
import io.github.fnyoat.qqkuchiguse.ui.FlowLayout
import io.github.fnyoat.qqkuchiguse.ui.SettingsUi
import java.util.Locale

/**
 * QWish 风格现代多栏分组卡片设置页。
 *
 * 运行于宿主 QQ 进程内（由 [ActProxy] 经「QQ → 设置 → Kuchiguse」或聊天悬浮球齿轮拉起），
 * 读写 QQ 自有目录下的 JSON 配置并同步刷新内存缓存，修改后无需重启 QQ 即刻生效。
 */
class SettingsActivity : Activity() {

    private companion object {
        const val LOGTAG = "KuchiguseSettings"

        val QUICK_SAMPLES = listOf(
            "你在干嘛呢？好累啊~",
            "今晚去网吧！你在干嘛？",
            "今天天气真不错，出去散步吧！",
            "床前明月光，疑是地上霜。",
        )
    }

    private var current: KuchiguseConfig = KuchiguseConfig()
    private var configLoad: ConfigBridge.Load = ConfigBridge.Load.Missing
    private var isBindingUi = false
    private var skipSaveOnPause = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var pageScroll: ScrollView
    private val tabPages = ArrayList<LinearLayout>(4)
    private var activeTabIndex = 0

    // 概览页控件
    private lateinit var heroStatusBadge: TextView
    private lateinit var heroSummaryTv: TextView
    private lateinit var enableSwitch: Switch
    private lateinit var quickFloatSwitch: Switch
    private lateinit var testerInput: EditText
    private lateinit var testerRunBtn: TextView
    private var testerActive = false
    private var testerOriginal = ""

    // 口癖与句尾页控件
    private lateinit var affixSummaryTv: TextView
    private lateinit var affixListContainer: LinearLayout
    private lateinit var selectTailModeBar: (Int) -> Unit
    private lateinit var tailModeExampleTv: TextView
    private lateinit var tailParticlesDetailBox: LinearLayout
    private lateinit var tailParticlesCloud: FlowLayout
    private lateinit var tailProtectedValueTv: TextView
    private lateinit var selectScopeBar: (Int) -> Unit
    private lateinit var allowPrefixSuffixSwitch: Switch
    private lateinit var affixRepeatPenaltyEdit: EditText
    private lateinit var selectPanguBar: (Int) -> Unit
    private lateinit var affixSpaceLatinSwitch: Switch
    private lateinit var affixTailTildeSwitch: Switch
    private lateinit var botChinesePeriodSwitch: Switch
    private lateinit var lineEndsSentenceSwitch: Switch

    // 概率与替换页控件
    private lateinit var probabilityEdit: EditText
    private lateinit var lengthGateEdit: EditText
    private lateinit var gradientEdit: EditText
    private lateinit var lengthCurve: LengthCurveView
    private lateinit var lengthAutoAdjustSwitch: Switch
    private lateinit var stabilityEdit: EditText
    private lateinit var stabilityMinGuaranteedEdit: EditText
    private lateinit var antithesisSwitch: Switch
    private lateinit var replacementListContainer: LinearLayout
    private lateinit var imageDescMasterSwitch: Switch
    private lateinit var imageDescDetailBox: LinearLayout
    private val captionKindValueTvs = mutableMapOf<CaptionKind, TextView>()
    private val captionKindNoteTvs = mutableMapOf<CaptionKind, TextView>()
    private lateinit var imageDescPublicContainer: LinearLayout
    private lateinit var imageDescBaseRowBox: LinearLayout

    // 过滤与系统页控件
    private lateinit var selectSingleModeBar: (Int) -> Unit
    private lateinit var selectGroupModeBar: (Int) -> Unit
    private lateinit var sessionListsCountTv: TextView
    private lateinit var ignoreUrlSwitch: Switch
    private lateinit var ignoreEmojiSwitch: Switch
    private lateinit var ignoreRandomSwitch: Switch
    private lateinit var blockKeywordsEdit: EditText
    private lateinit var systemFloatSwitch: Switch
    private lateinit var floatSizeEdit: EditText
    private lateinit var floatAlphaEdit: EditText
    private lateinit var hideSessionNumberSwitch: Switch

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
        configLoad = ConfigBridge.load(ConfigBridge.appFile(this))
        current = (configLoad as? ConfigBridge.Load.Ok)?.cfg ?: KuchiguseConfig()
        setContentView(buildRootLayout())
        loadIntoFields()
    }

    override fun onResume() {
        super.onResume()
        skipSaveOnPause = false
        val latestLoad = ConfigBridge.load(ConfigBridge.appFile(this))
        if (latestLoad is ConfigBridge.Load.Ok) {
            // 仅同步外部页面（会话名单页 / 悬浮球快捷面板）可能改动的会话名单与开关，不覆盖本页正在输入的数字框
            val disk = latestLoad.cfg
            current = current.copy(
                singleWhitelist = disk.singleWhitelist,
                singleBlacklist = disk.singleBlacklist,
                groupWhitelist = disk.groupWhitelist,
                groupBlacklist = disk.groupBlacklist,
            )
            if (::sessionListsCountTv.isInitialized) {
                refreshSessionListCount()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        // 离开设置页时自动收拢并落盘文本输入框里的修改，告别「忘记拉到底点保存导致白改」
        if (!skipSaveOnPause && configLoad !is ConfigBridge.Load.Unreadable) {
            collectTextFieldsIntoCurrent()
            persistConfig(showToast = false)
        }
    }

    override fun onDestroy() {
        detachContentView()
        super.onDestroy()
        if (testerActive) {
            testerActive = false
        }
        mainHandler.removeCallbacksAndMessages(null)
        if (Build.VERSION.SDK_INT >= 21) {
            val am = getSystemService(android.app.ActivityManager::class.java)
            if (am != null && am.isLowRamDevice) {
                System.gc()
            }
        }
    }

    private fun detachContentView() {
        try {
            (findViewById<View>(android.R.id.content) as? ViewGroup)?.removeAllViews()
        } catch (t: Throwable) {
            Log.w(LOGTAG, "detach content view failed", t)
        }
    }

    // =========================================================================
    // Root Layout & 4-Tab Navigation
    // =========================================================================

    private fun buildRootLayout(): View {
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(col(R.color.bg))
        }

        // 1. 顶部栏（返回 + 标题 + 版本胶囊 + 保存按钮）
        val verBadge = "v" + BuildConfig.VERSION_NAME.ifEmpty { "1.0" }
        screen.addView(
            SettingsUi.buildTopBar(
                activity = this,
                titleText = getString(R.string.settings_title),
                badgeText = verBadge,
                actionText = getString(R.string.save),
                onAction = { saveExplicitly() },
            ),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )

        // 2. 顶部分类胶囊导航栏（固定在顶部，随时一键切页）
        val navContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(col(R.color.card))
            setPadding(dp(14), dp(4), dp(14), dp(10))
        }
        val (navBar, _) = SettingsUi.segmentedBar(
            ctx = this,
            labels = listOf(
                getString(R.string.nav_overview),
                getString(R.string.nav_affix),
                getString(R.string.nav_prob),
                getString(R.string.nav_system),
            ),
            initialIndex = 0,
            onSelect = { idx -> switchTab(idx) },
        )
        navContainer.addView(navBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        screen.addView(navContainer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        screen.addView(View(this).apply {
            setBackgroundColor(col(R.color.divider))
        }, LinearLayout.LayoutParams(MATCH_PARENT, 1))

        // 3. 页面主体滚动区
        val pagesHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(6), dp(14), dp(28))
        }
        if (configLoad is ConfigBridge.Load.Unreadable) {
            pagesHolder.addView(
                buildUnreadableBanner(),
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) },
            )
        }

        tabPages.clear()
        tabPages.add(buildOverviewTab())
        tabPages.add(buildAffixAndTailTab())
        tabPages.add(buildProbAndReplaceTab())
        tabPages.add(buildScopeAndSystemTab())

        tabPages.forEachIndexed { idx, page ->
            page.visibility = if (idx == 0) View.VISIBLE else View.GONE
            pagesHolder.addView(page, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        pageScroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(pagesHolder, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        screen.addView(pageScroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        return screen
    }

    private fun switchTab(index: Int) {
        if (index == activeTabIndex) return
        // 切页前先把输入框里的数字收进 current，使实时检测器等立刻拿到最新参数
        collectTextFieldsIntoCurrent()
        activeTabIndex = index
        tabPages.forEachIndexed { i, page ->
            page.visibility = if (i == index) View.VISIBLE else View.GONE
        }
        pageScroll.scrollTo(0, 0)
        if (index == 0) refreshHeroSummary()
    }

    private fun buildUnreadableBanner(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = SettingsUi.roundedBg(0x28FF9800, dp(14).toFloat(), 0x55FF9800)
        }
        card.addView(TextView(this).apply {
            setText(R.string.config_unreadable_title)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(col(R.color.text_primary))
        })
        card.addView(TextView(this).apply {
            setText(R.string.config_unreadable_hint)
            textSize = 12f
            setTextColor(col(R.color.text_secondary))
            setPadding(0, dp(3), 0, 0)
        })
        return card
    }

    // =========================================================================
    // Tab 0: 概览与实时检测台
    // =========================================================================

    private fun buildOverviewTab(): LinearLayout {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val fullLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        // 1) 状态与快捷核心开关卡片
        page.addView(SettingsUi.sectionHeader(this, getString(R.string.general_section)), fullLp)
        val heroCard = SettingsUi.groupCard(this)

        val statusHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        val statusCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val badgeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroStatusBadge = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(3), dp(10), dp(3))
        }
        badgeRow.addView(heroStatusBadge)
        statusCol.addView(badgeRow)

        heroSummaryTv = TextView(this).apply {
            textSize = 12.5f
            setTextColor(col(R.color.text_secondary))
            setPadding(0, dp(6), 0, 0)
        }
        statusCol.addView(heroSummaryTv)
        statusHeader.addView(statusCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        heroCard.addView(statusHeader, fullLp)

        heroCard.addView(TextView(this).apply {
            setText(R.string.qq_setting_entry_tip)
            textSize = 11.5f
            setTextColor(col(R.color.accent))
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = SettingsUi.roundedBg(col(R.color.accent_wash), dp(9).toFloat())
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4); bottomMargin = dp(4) })

        heroCard.addView(SettingsUi.cardDivider(this))

        val (enableRow, masterSw) = SettingsUi.switchItemRow(
            ctx = this,
            title = getString(R.string.enable_module),
            subtitle = getString(R.string.enable_module_hint),
            initial = current.enabled,
        ) { checked ->
            if (isBindingUi) return@switchItemRow
            current = current.copy(enabled = checked)
            refreshHeroSummary()
            persistConfig(showToast = false)
        }
        enableSwitch = masterSw
        heroCard.addView(enableRow, fullLp)

        heroCard.addView(SettingsUi.cardDivider(this))

        val (floatRow, qFloatSw) = SettingsUi.switchItemRow(
            ctx = this,
            title = getString(R.string.float_enable),
            subtitle = getString(R.string.float_enable_hint),
            initial = current.floatEnabled,
        ) { checked ->
            if (isBindingUi) return@switchItemRow
            updateFloatEnabled(checked)
        }
        quickFloatSwitch = qFloatSw
        heroCard.addView(floatRow, fullLp)
        page.addView(heroCard, fullLp)

        // 2) 实时效果检测台卡片
        page.addView(SettingsUi.sectionHeader(this, getString(R.string.tester_section)), fullLp)
        val testerCard = SettingsUi.groupCard(this)
        testerCard.addView(captionText(getString(R.string.tester_hint)), fullLp)

        testerInput = SettingsUi.styledInput(
            ctx = this,
            singleLine = false,
            hintText = getString(R.string.tester_placeholder),
        ).apply {
            minLines = 3
            setShowSoftInputOnFocus(true)
        }
        testerCard.addView(
            testerInput,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) },
        )

        // 快捷示例填充胶囊
        val sampleCloud = FlowLayout(this, hGapPx = dp(6), vGapPx = dp(6)).apply {
            setPadding(0, dp(8), 0, dp(4))
        }
        for (sample in QUICK_SAMPLES) {
            sampleCloud.addView(SettingsUi.chipView(this, sample, accentStyle = false) {
                if (testerActive) cancelTester()
                testerInput.setText(sample)
                testerInput.setSelection(sample.length)
                runTester()
            })
        }
        testerCard.addView(sampleCloud, fullLp)

        testerRunBtn = SettingsUi.actionButton(this, getString(R.string.tester_run), filled = true) {
            runTester()
        }
        testerCard.addView(
            testerRunBtn,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) },
        )
        page.addView(testerCard, fullLp)
        return page
    }

    private fun updateFloatEnabled(checked: Boolean) {
        current = current.copy(floatEnabled = checked)
        isBindingUi = true
        if (::quickFloatSwitch.isInitialized) quickFloatSwitch.isChecked = checked
        if (::systemFloatSwitch.isInitialized) systemFloatSwitch.isChecked = checked
        isBindingUi = false
        refreshHeroSummary()
        persistConfig(showToast = false)
    }

    private fun refreshHeroSummary() {
        if (!::heroStatusBadge.isInitialized) return
        val active = current.enabled
        heroStatusBadge.text = getString(if (active) R.string.status_active else R.string.status_paused)
        heroStatusBadge.setTextColor(col(if (active) R.color.ok else R.color.danger))
        heroStatusBadge.background = SettingsUi.roundedBg(
            col(if (active) R.color.ok_wash else R.color.danger_wash),
            dp(99).toFloat(),
        )

        val tailLabel = when (current.tailParticleMode) {
            TailParticleMode.SKIP -> getString(R.string.tail_mode_skip)
            TailParticleMode.REPLACE -> getString(R.string.tail_mode_replace)
            TailParticleMode.OFF -> getString(R.string.tail_mode_off)
        }
        val floatState = if (current.floatEnabled) "开启" else "隐藏"
        heroSummaryTv.text = "已配 ${current.affixes.size} 条口癖 · 句末语气词：$tailLabel · 悬浮球：$floatState"
    }

    // =========================================================================
    // Tab 1: 口癖词表与句末语气词规则
    // =========================================================================

    private fun buildAffixAndTailTab(): LinearLayout {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val fullLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        // 1) 前后缀词表卡片
        page.addView(SettingsUi.sectionHeader(this, getString(R.string.affix_section)), fullLp)
        val affixCard = SettingsUi.groupCard(this)
        affixSummaryTv = captionText("")
        affixCard.addView(affixSummaryTv, fullLp)

        affixListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        affixCard.addView(
            affixListContainer,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) },
        )
        affixCard.addView(
            SettingsUi.actionButton(this, getString(R.string.add_affix), filled = false) {
                showAffixEditor(null)
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) },
        )
        page.addView(affixCard, fullLp)

        // 2) 句末语气词新规则卡片（核心新增功能！）
        page.addView(SettingsUi.sectionHeader(this, getString(R.string.tail_particle_section)), fullLp)
        val tailCard = SettingsUi.groupCard(this)
        tailCard.addView(captionText(getString(R.string.tail_particle_hint)), fullLp)

        val (tailBar, applyTailSelection) = SettingsUi.segmentedBar(
            ctx = this,
            labels = listOf(
                getString(R.string.tail_mode_skip),
                getString(R.string.tail_mode_replace),
                getString(R.string.tail_mode_off),
            ),
            initialIndex = tailModeOrder.indexOf(current.tailParticleMode).coerceAtLeast(0),
        ) { idx ->
            if (isBindingUi) return@segmentedBar
            val nextMode = tailModeOrder[idx]
            current = current.copy(tailParticleMode = nextMode)
            refreshTailParticleUi()
            refreshHeroSummary()
            persistConfig(showToast = false)
        }
        selectTailModeBar = applyTailSelection
        tailCard.addView(
            tailBar,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) },
        )

        tailModeExampleTv = TextView(this).apply {
            textSize = 12f
            setTextColor(col(R.color.accent))
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = SettingsUi.roundedBg(col(R.color.accent_wash), dp(9).toFloat())
        }
        tailCard.addView(
            tailModeExampleTv,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) },
        )

        tailParticlesDetailBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tailParticlesDetailBox.addView(SettingsUi.cardDivider(this))

        val cloudHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        cloudHeader.addView(TextView(this).apply {
            setText(R.string.tail_particles_label)
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(col(R.color.text_secondary))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        cloudHeader.addView(TextView(this).apply {
            setText(R.string.tail_particle_reset)
            textSize = 12f
            setTextColor(col(R.color.accent))
            setPadding(dp(8), dp(4), dp(2), dp(4))
            setOnClickListener {
                current = current.copy(tailParticles = KuchiguseConfig.DEFAULT_TAIL_PARTICLES)
                refreshTailParticleUi()
                persistConfig(showToast = false)
            }
        })
        tailParticlesDetailBox.addView(cloudHeader, fullLp)

        tailParticlesCloud = FlowLayout(this, hGapPx = dp(6), vGapPx = dp(6)).apply {
            setPadding(0, dp(8), 0, dp(4))
        }
        tailParticlesDetailBox.addView(tailParticlesCloud, fullLp)

        tailParticlesDetailBox.addView(SettingsUi.cardDivider(this))
        val (protRow, protValTv) = SettingsUi.navRow(
            ctx = this,
            title = getString(R.string.tail_protected_row_title),
            subtitle = getString(R.string.tail_protected_row_sub, current.tailProtectedWords.size),
            rightValue = "管理",
            onClick = { showTailProtectedDialog() },
        )
        // 用 protRow 内部副标题动态更新保护词数
        tailProtectedValueTv = (protRow.getChildAt(0) as LinearLayout).getChildAt(1) as TextView
        protValTv.text = "管理"
        tailParticlesDetailBox.addView(protRow, fullLp)

        tailCard.addView(tailParticlesDetailBox, fullLp)
        page.addView(tailCard, fullLp)

        // 3) 抽签与排版细节卡片
        page.addView(SettingsUi.sectionHeader(this, "抽签范围与排版细节"), fullLp)
        val formatCard = SettingsUi.groupCard(this)

        formatCard.addView(fieldTitle(getString(R.string.scope_label)), fullLp)
        val (scopeBar, applyScopeSelection) = SettingsUi.segmentedBar(
            ctx = this,
            labels = listOf(getString(R.string.scope_sentence), getString(R.string.scope_whole)),
            initialIndex = if (current.scope == Scope.WHOLE_MESSAGE) 1 else 0,
        ) { idx ->
            if (isBindingUi) return@segmentedBar
            current = current.copy(scope = if (idx == 1) Scope.WHOLE_MESSAGE else Scope.PER_SENTENCE)
            persistConfig(showToast = false)
        }
        selectScopeBar = applyScopeSelection
        formatCard.addView(
            scopeBar,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) },
        )

        formatCard.addView(SettingsUi.cardDivider(this))
        val (mixRow, mixSw) = SettingsUi.switchItemRow(
            ctx = this,
            title = getString(R.string.affix_mix_kinds_label),
            subtitle = getString(R.string.affix_mix_kinds_hint),
            initial = current.allowPrefixSuffixTogether,
        ) { checked ->
            if (isBindingUi) return@switchItemRow
            current = current.copy(allowPrefixSuffixTogether = checked)
            persistConfig(showToast = false)
        }
        allowPrefixSuffixSwitch = mixSw
        formatCard.addView(mixRow, fullLp)

        formatCard.addView(SettingsUi.cardDivider(this))
        formatCard.addView(fieldTitle(getString(R.string.affix_repeat_penalty_label)), fullLp)
        affixRepeatPenaltyEdit = SettingsUi.styledInput(
            ctx = this,
            inputTypeFlags = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
        )
        formatCard.addView(
            affixRepeatPenaltyEdit,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) },
        )
        formatCard.addView(captionText(getString(R.string.affix_repeat_penalty_hint)), fullLp)

        formatCard.addView(SettingsUi.cardDivider(this))
        formatCard.addView(fieldTitle(getString(R.string.pangu_label)), fullLp)
        val (panguBar, applyPanguSelection) = SettingsUi.segmentedBar(
            ctx = this,
            labels = listOf(
                getString(R.string.pangu_mode_off),
                getString(R.string.pangu_mode_affix),
                getString(R.string.pangu_mode_whole),
            ),
            initialIndex = panguOrder.indexOf(current.panguMode).coerceAtLeast(0),
        ) { idx ->
            if (isBindingUi) return@segmentedBar
            current = current.copy(panguMode = panguOrder[idx])
            persistConfig(showToast = false)
        }
        selectPanguBar = applyPanguSelection
        formatCard.addView(
            panguBar,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) },
        )
        formatCard.addView(captionText(getString(R.string.pangu_hint)), fullLp)

        formatCard.addView(SettingsUi.cardDivider(this))
        val (latinRow, latinSw) = SettingsUi.switchItemRow(
            ctx = this,
            title = getString(R.string.affix_space_latin_latin_label),
            subtitle = getString(R.string.affix_space_latin_latin_hint),
            initial = current.affixSpaceLatinLatin,
        ) { checked ->
            if (isBindingUi) return@switchItemRow
            current = current.copy(affixSpaceLatinLatin = checked)
            persistConfig(showToast = false)
        }
        affixSpaceLatinSwitch = latinSw
        formatCard.addView(latinRow, fullLp)

        formatCard.addView(SettingsUi.cardDivider(this))
        val (tildeRow, tildeSw) = SettingsUi.switchItemRow(
            ctx = this,
            title = getString(R.string.affix_tail_tilde_label),
            subtitle = getString(R.string.affix_tail_tilde_hint),
            initial = current.affixTailTilde,
        ) { checked ->
            if (isBindingUi) return@switchItemRow
            current = current.copy(affixTailTilde = checked)
            persistConfig(showToast = false)
        }
        affixTailTildeSwitch = tildeSw
        formatCard.addView(tildeRow, fullLp)

        formatCard.addView(SettingsUi.cardDivider(this))
        val (botRow, botSw) = SettingsUi.switchItemRow(
            ctx = this,
            title = getString(R.string.bot_chinese_period_label),
            subtitle = getString(R.string.bot_chinese_period_hint),
            initial = current.botChinesePeriod,
        ) { checked ->
            if (isBindingUi) return@switchItemRow
            current = current.copy(botChinesePeriod = checked)
            persistConfig(showToast = false)
        }
        botChinesePeriodSwitch = botSw
        formatCard.addView(botRow, fullLp)

        formatCard.addView(SettingsUi.cardDivider(this))
        val (lineEndRow, lineEndSw) = SettingsUi.switchItemRow(
            ctx = this,
            title = getString(R.string.line_ends_sentence_label),
            subtitle = getString(R.string.line_ends_sentence_hint),
            initial = current.lineEndsSentence,
        ) { checked ->
            if (isBindingUi) return@switchItemRow
            current = current.copy(lineEndsSentence = checked)
            persistConfig(showToast = false)
        }
        lineEndsSentenceSwitch = lineEndSw
        formatCard.addView(lineEndRow, fullLp)

        page.addView(formatCard, fullLp)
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
        tailParticlesDetailBox.visibility = if (mode == TailParticleMode.OFF) View.GONE else View.VISIBLE
        tailProtectedValueTv.text = getString(R.string.tail_protected_row_sub, current.tailProtectedWords.size)

        tailParticlesCloud.removeAllViews()
        for (p in current.tailParticles) {
            tailParticlesCloud.addView(SettingsUi.chipView(this, "$p  ×", accentStyle = false) {
                current = current.copy(tailParticles = current.tailParticles.filter { it != p })
                refreshTailParticleUi()
                persistConfig(showToast = false)
            })
        }
        tailParticlesCloud.addView(SettingsUi.chipView(this, getString(R.string.tail_particle_add), accentStyle = true) {
            showAddTailParticleDialog()
        })
    }

    private fun showAddTailParticleDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(4))
        }
        val input = SettingsUi.styledInput(
            ctx = this,
            hintText = getString(R.string.tail_particle_add_hint),
        )
        box.addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        AlertDialog.Builder(this)
            .setTitle(R.string.tail_particle_add_title)
            .setView(box)
            .setPositiveButton(R.string.ok) { _, _ ->
                val raw = input.text.toString()
                val added = raw.split(' ', ',', '，', '、', '\n', '\t')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                if (added.isEmpty()) return@setPositiveButton
                current = current.copy(tailParticles = (current.tailParticles + added).distinct())
                refreshTailParticleUi()
                persistConfig(showToast = false)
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
            content.addView(captionText(getString(R.string.tail_protected_dialog_hint)), wm)

            val chipCloud = FlowLayout(this, hGapPx = dp(6), vGapPx = dp(6)).apply {
                setPadding(0, dp(10), 0, dp(8))
            }
            for (word in current.tailProtectedWords) {
                chipCloud.addView(SettingsUi.chipView(this, "$word  ×") {
                    current = current.copy(tailProtectedWords = current.tailProtectedWords.filter { it != word })
                    persistConfig(showToast = false)
                    refreshTailParticleUi()
                    rebuild()
                })
            }
            content.addView(chipCloud, wm)

            val input = SettingsUi.styledInput(
                ctx = this,
                hintText = getString(R.string.tail_protected_input_hint),
            ).apply {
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
                    persistConfig(showToast = false)
                    refreshTailParticleUi()
                    rebuild()
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(6) },
            )
            btnRow.addView(
                SettingsUi.actionButton(this, getString(R.string.tail_particle_reset), filled = false) {
                    current = current.copy(tailProtectedWords = KuchiguseConfig.DEFAULT_TAIL_PROTECTED_WORDS)
                    persistConfig(showToast = false)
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

    // =========================================================================
    // Tab 2: 概率曲线、词语替换与图片表情外显
    // =========================================================================

    private fun buildProbAndReplaceTab(): LinearLayout {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val fullLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        // 1) 命中概率与句长曲线卡片
        page.addView(SettingsUi.sectionHeader(this, "命中概率与长度门控"), fullLp)
        val probCard = SettingsUi.groupCard(this)

        probCard.addView(fieldTitle(getString(R.string.probability_pool_label)), fullLp)
        probabilityEdit = SettingsUi.styledInput(this)
        probCard.addView(
            probabilityEdit,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) },
        )
        probCard.addView(captionText(getString(R.string.probability_pool_hint)), fullLp)

        probCard.addView(SettingsUi.cardDivider(this))

        // 两列紧凑并排：句长门槛 + 衰减梯度
        val lenRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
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

        lenRow.addView(leftCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        lenRow.addView(rightCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(6) })
        probCard.addView(lenRow, fullLp)
        probCard.addView(captionText(getString(R.string.length_prob_hint)), fullLp)

        lengthCurve = LengthCurveView(this)
        probCard.addView(
            lengthCurve,
            LinearLayout.LayoutParams(MATCH_PARENT, dp(116)).apply { topMargin = dp(8) },
        )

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
        val curveWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { updateCurveState() }
        }
        lengthGateEdit.addTextChangedListener(curveWatcher)
        gradientEdit.addTextChangedListener(curveWatcher)

        probCard.addView(SettingsUi.cardDivider(this))
        val (denseRow, denseSw) = SettingsUi.switchItemRow(
            ctx = this,
            title = getString(R.string.length_auto_adjust_pool_label),
            subtitle = getString(R.string.length_auto_adjust_pool_hint),
            initial = current.lengthAutoAdjustPool,
        ) { checked ->
            if (isBindingUi) return@switchItemRow
            current = current.copy(lengthAutoAdjustPool = checked)
            persistConfig(showToast = false)
        }
        lengthAutoAdjustSwitch = denseSw
        probCard.addView(denseRow, fullLp)

        probCard.addView(SettingsUi.cardDivider(this))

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
        stabCol2.addView(
            stabilityMinGuaranteedEdit,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) },
        )

        stabRow.addView(stabCol1, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        stabRow.addView(stabCol2, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(6) })
        probCard.addView(stabRow, fullLp)
        probCard.addView(captionText(getString(R.string.stability_hint)), fullLp)

        probCard.addView(SettingsUi.cardDivider(this))
        val (antiRow, antiSw) = SettingsUi.switchItemRow(
            ctx = this,
            title = getString(R.string.antithesis_label),
            subtitle = getString(R.string.antithesis_hint),
            initial = current.antithesisEnabled,
        ) { checked ->
            if (isBindingUi) return@switchItemRow
            current = current.copy(antithesisEnabled = checked)
            persistConfig(showToast = false)
        }
        antithesisSwitch = antiSw
        probCard.addView(antiRow, fullLp)
        page.addView(probCard, fullLp)

        // 2) 正文词语替换卡片
        page.addView(SettingsUi.sectionHeader(this, getString(R.string.replace_section)), fullLp)
        val replaceCard = SettingsUi.groupCard(this)
        replaceCard.addView(captionText(getString(R.string.replace_note)), fullLp)
        replacementListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        replaceCard.addView(
            replacementListContainer,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) },
        )
        replaceCard.addView(
            SettingsUi.actionButton(this, getString(R.string.add_replacement), filled = false) {
                showReplacementEditor(null)
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) },
        )
        page.addView(replaceCard, fullLp)

        // 3) 图片与表情外显卡片
        page.addView(SettingsUi.sectionHeader(this, getString(R.string.image_desc_section)), fullLp)
        val captionCard = SettingsUi.groupCard(this)
        val (imgMasterRow, imgMasterSw) = SettingsUi.switchItemRow(
            ctx = this,
            title = getString(R.string.image_desc_master_label),
            subtitle = getString(R.string.image_desc_affix_hint),
            initial = current.imageDescMode != ImageDescMode.OFF,
        ) { checked ->
            if (isBindingUi) return@switchItemRow
            current = current.copy(imageDescMode = if (checked) ImageDescMode.MAIN else ImageDescMode.OFF)
            refreshImageDescUi()
            persistConfig(showToast = false)
        }
        imageDescMasterSwitch = imgMasterSw
        captionCard.addView(imgMasterRow, fullLp)

        imageDescDetailBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (kind in CaptionKind.entries) {
            imageDescDetailBox.addView(SettingsUi.cardDivider(this))
            imageDescDetailBox.addView(buildCaptionKindRow(kind), fullLp)
        }
        imageDescDetailBox.addView(SettingsUi.cardDivider(this))
        imageDescPublicContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        imageDescDetailBox.addView(imageDescPublicContainer, fullLp)

        imageDescBaseRowBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        imageDescDetailBox.addView(imageDescBaseRowBox, fullLp)

        captionCard.addView(imageDescDetailBox, fullLp)
        page.addView(captionCard, fullLp)

        return page
    }

    private fun buildCaptionKindRow(kind: CaptionKind): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val (row, valTv) = SettingsUi.navRow(
            ctx = this,
            title = getString(kindLabel(kind)),
            rightValue = getString(captionModeLabel(current.captionKind(kind).mode)),
            onClick = { showCaptionModePicker(kind) },
        )
        captionKindValueTvs[kind] = valTv
        box.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val noteTv = captionText("").apply { setPadding(dp(4), 0, dp(4), 0) }
        captionKindNoteTvs[kind] = noteTv
        box.addView(noteTv, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return box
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
                persistConfig(showToast = false)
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
            val mode = current.captionKind(kind).mode
            captionKindValueTvs[kind]?.text = getString(captionModeLabel(mode))
            captionKindNoteTvs[kind]?.setText(
                when (mode) {
                    CaptionMode.OFF -> R.string.caption_kind_mode_off_note
                    CaptionMode.MAIN_AFFIX -> R.string.caption_kind_mode_main_note
                    CaptionMode.AFFIX -> R.string.caption_kind_affix_note
                    CaptionMode.RANDOM_WHOLE_MSG -> R.string.caption_kind_base_note
                },
            )
        }
        renderPublicAffixSection()
        renderCaptionBaseEntry()
    }

    // =========================================================================
    // Tab 3: 会话黑白名单、安全过滤、悬浮球外观与系统配置
    // =========================================================================

    private fun buildScopeAndSystemTab(): LinearLayout {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val fullLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

        // 1) 会话黑白名单卡片
        page.addView(SettingsUi.sectionHeader(this, getString(R.string.session_scope_section)), fullLp)
        val scopeCard = SettingsUi.groupCard(this)
        scopeCard.addView(captionText(getString(R.string.session_scope_hint)), fullLp)

        scopeCard.addView(fieldTitle(getString(R.string.single_scope_label)), fullLp)
        val (singleBar, applySingleSel) = SettingsUi.segmentedBar(
            ctx = this,
            labels = listOf(getString(R.string.list_mode_blacklist), getString(R.string.list_mode_whitelist)),
            initialIndex = if (current.singleListMode == ListMode.WHITELIST) 1 else 0,
        ) { idx ->
            if (isBindingUi) return@segmentedBar
            current = current.copy(singleListMode = if (idx == 1) ListMode.WHITELIST else ListMode.BLACKLIST)
            persistConfig(showToast = false)
        }
        selectSingleModeBar = applySingleSel
        scopeCard.addView(singleBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })

        scopeCard.addView(
            fieldTitle(getString(R.string.group_scope_label)),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) },
        )
        val (groupBar, applyGroupSel) = SettingsUi.segmentedBar(
            ctx = this,
            labels = listOf(getString(R.string.list_mode_blacklist), getString(R.string.list_mode_whitelist)),
            initialIndex = if (current.groupListMode == ListMode.WHITELIST) 1 else 0,
        ) { idx ->
            if (isBindingUi) return@segmentedBar
            current = current.copy(groupListMode = if (idx == 1) ListMode.WHITELIST else ListMode.BLACKLIST)
            persistConfig(showToast = false)
        }
        selectGroupModeBar = applyGroupSel
        scopeCard.addView(groupBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })

        scopeCard.addView(SettingsUi.cardDivider(this))
        val (listsNavRow, listsCountTv) = SettingsUi.navRow(
            ctx = this,
            title = getString(R.string.session_lists_entry),
            subtitle = "查看或移除单聊/群聊黑白名单中的会话",
            onClick = { openSessionListsPage() },
        )
        sessionListsCountTv = listsCountTv
        scopeCard.addView(listsNavRow, fullLp)
        page.addView(scopeCard, fullLp)

        // 2) 安全过滤与全局屏蔽关键词卡片
        page.addView(SettingsUi.sectionHeader(this, getString(R.string.ignore_section)), fullLp)
        val filterCard = SettingsUi.groupCard(this)
        filterCard.addView(captionText(getString(R.string.ignore_note)), fullLp)

        val (urlRow, urlSw) = SettingsUi.switchItemRow(
            ctx = this,
            title = getString(R.string.ignore_url),
            initial = current.ignoreUrl,
        ) { checked ->
            if (isBindingUi) return@switchItemRow
            current = current.copy(ignoreUrl = checked)
            persistConfig(showToast = false)
        }
        ignoreUrlSwitch = urlSw
        filterCard.addView(urlRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })

        filterCard.addView(SettingsUi.cardDivider(this))
        val (emojiRow, emojiSw) = SettingsUi.switchItemRow(
            ctx = this,
            title = getString(R.string.ignore_emoji),
            initial = current.ignoreEmoji,
        ) { checked ->
            if (isBindingUi) return@switchItemRow
            current = current.copy(ignoreEmoji = checked)
            persistConfig(showToast = false)
        }
        ignoreEmojiSwitch = emojiSw
        filterCard.addView(emojiRow, fullLp)

        filterCard.addView(SettingsUi.cardDivider(this))
        val (secretRow, secretSw) = SettingsUi.switchItemRow(
            ctx = this,
            title = getString(R.string.ignore_random),
            initial = current.ignoreRandomLike,
        ) { checked ->
            if (isBindingUi) return@switchItemRow
            current = current.copy(ignoreRandomLike = checked)
            persistConfig(showToast = false)
        }
        ignoreRandomSwitch = secretSw
        filterCard.addView(secretRow, fullLp)

        filterCard.addView(SettingsUi.cardDivider(this))
        filterCard.addView(fieldTitle(getString(R.string.block_section)), fullLp)
        filterCard.addView(captionText(getString(R.string.block_hint)), fullLp)
        blockKeywordsEdit = SettingsUi.styledInput(
            ctx = this,
            singleLine = false,
            hintText = "每行一个屏蔽词",
        )
        filterCard.addView(
            blockKeywordsEdit,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) },
        )
        page.addView(filterCard, fullLp)

        // 3) 悬浮球外观与隐私卡片
        page.addView(SettingsUi.sectionHeader(this, getString(R.string.float_style_label)), fullLp)
        val floatCard = SettingsUi.groupCard(this)
        val (sysFloatRow, sysFloatSw) = SettingsUi.switchItemRow(
            ctx = this,
            title = getString(R.string.float_enable),
            subtitle = getString(R.string.float_enable_hint),
            initial = current.floatEnabled,
        ) { checked ->
            if (isBindingUi) return@switchItemRow
            updateFloatEnabled(checked)
        }
        systemFloatSwitch = sysFloatSw
        floatCard.addView(sysFloatRow, fullLp)

        floatCard.addView(SettingsUi.cardDivider(this))
        val styleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val sizeCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sizeCol.addView(fieldTitle(getString(R.string.float_size_label)))
        floatSizeEdit = SettingsUi.styledInput(this, inputTypeFlags = InputType.TYPE_CLASS_NUMBER)
        sizeCol.addView(floatSizeEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
        sizeCol.addView(captionText(getString(R.string.float_style_size_hint)))

        val alphaCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        alphaCol.addView(fieldTitle(getString(R.string.float_alpha_label)))
        floatAlphaEdit = SettingsUi.styledInput(
            this,
            inputTypeFlags = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
        )
        alphaCol.addView(floatAlphaEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
        alphaCol.addView(captionText(getString(R.string.float_style_alpha_hint)))

        styleRow.addView(sizeCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        styleRow.addView(alphaCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(6) })
        floatCard.addView(styleRow, fullLp)

        floatCard.addView(SettingsUi.cardDivider(this))
        val (hideNumRow, hideNumSw) = SettingsUi.switchItemRow(
            ctx = this,
            title = getString(R.string.hide_session_number),
            subtitle = getString(R.string.hide_session_number_hint),
            initial = current.hideSessionNumber,
        ) { checked ->
            if (isBindingUi) return@switchItemRow
            current = current.copy(hideSessionNumber = checked)
            persistConfig(showToast = false)
        }
        hideSessionNumberSwitch = hideNumSw
        floatCard.addView(hideNumRow, fullLp)
        page.addView(floatCard, fullLp)

        // 4) 配置同步、恢复默认与关于卡片
        page.addView(SettingsUi.sectionHeader(this, getString(R.string.advanced_section)), fullLp)
        val sysCard = SettingsUi.groupCard(this)

        val (reloadRow, _) = SettingsUi.navRow(
            ctx = this,
            title = getString(R.string.reload_config_label),
            subtitle = "重新从磁盘读取 config.json 并刷新 QQ 内存缓存",
            onClick = { reloadFromDisk() },
        )
        sysCard.addView(reloadRow, fullLp)
        sysCard.addView(SettingsUi.cardDivider(this))

        val (aboutRow, _) = SettingsUi.navRow(
            ctx = this,
            title = getString(R.string.about_label),
            rightValue = "v" + BuildConfig.VERSION_NAME.ifEmpty { "1.0" },
            onClick = { showAboutDialog() },
        )
        sysCard.addView(aboutRow, fullLp)
        sysCard.addView(SettingsUi.cardDivider(this))

        val (resetRow, _) = SettingsUi.navRow(
            ctx = this,
            title = getString(R.string.reset_config_label),
            subtitle = "清空本地配置文件并将所有参数还原为初始默认值",
            danger = true,
            onClick = { confirmResetConfig() },
        )
        sysCard.addView(resetRow, fullLp)

        page.addView(sysCard, fullLp)
        return page
    }

    private fun openSessionListsPage() {
        try {
            startActivity(Intent().setClassName(ConfigBridge.HOST_PACKAGE, ConfigBridge.LISTS_ACTIVITY))
        } catch (t: Throwable) {
            Log.w(LOGTAG, "open lists page failed", t)
            Toast.makeText(this, R.string.open_lists_failed_toast, Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshSessionListCount() {
        val total = current.singleWhitelist.size + current.singleBlacklist.size +
            current.groupWhitelist.size + current.groupBlacklist.size
        sessionListsCountTv.text = if (total > 0) "共 $total 个" else "空"
    }

    // =========================================================================
    // Affix, Replacement & Image Caption List Renderers & Dialogs
    // =========================================================================

    private fun refreshAffixes() {
        affixListContainer.removeAllViews()
        if (current.affixes.isEmpty()) {
            affixSummaryTv.text = getString(R.string.affix_note) + "\n" + getString(R.string.affix_empty)
            return
        }
        affixSummaryTv.text = getString(R.string.affix_note)
        val total = sumWeights(current.affixes)
        current.affixes.forEachIndexed { idx, item ->
            renderAffixRowInto(
                into = affixListContainer,
                item = item,
                totalWeight = total,
                onClick = { showAffixEditor(idx) },
                onDelete = {
                    current = current.copy(affixes = current.affixes.filterIndexed { k, _ -> k != idx })
                    KuchiguseEngine.resetAffixStreaks()
                    refreshAffixes()
                    refreshHeroSummary()
                    persistConfig(showToast = false)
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
                cornerRadius = dp(7).toFloat()
                setColor(if (item.kind == AffixKind.PREFIX) 0xFF4F5AF5.toInt() else 0xFF18A058.toInt())
            }
        }
        row.addView(badge, LinearLayout.LayoutParams(dp(24), dp(24)).apply { rightMargin = dp(10) })

        row.addView(TextView(this).apply {
            text = item.text
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(col(R.color.text_primary))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        row.addView(TextView(this).apply {
            text = getString(R.string.weight_of, item.weight)
            textSize = 12f
            setTextColor(col(R.color.text_secondary))
        })
        row.addView(TextView(this).apply {
            text = getString(R.string.affix_share, sharePercent(item.weight, totalWeight))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(col(R.color.accent))
            setPadding(dp(6), 0, dp(8), 0)
        })

        // 修复上游旧版点击删除却调了 onClick 打开编辑器的 Bug
        val delBtn = TextView(this).apply {
            text = getString(R.string.delete)
            textSize = 12.5f
            setTextColor(col(R.color.danger))
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setOnClickListener { onDelete() }
        }
        row.addView(delBtn)

        into.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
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
            refreshHeroSummary()
            persistConfig(showToast = false)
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
                    Toast.makeText(this, "口癖文本不能为空", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val weight = weightEdit.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 100
                onSave(AffixItem(kind, text, weight))
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun refreshReplacements() {
        replacementListContainer.removeAllViews()
        if (current.replacements.isEmpty()) {
            replacementListContainer.addView(captionText(getString(R.string.replace_empty)))
            return
        }
        current.replacements.forEachIndexed { idx, r ->
            val row = SettingsUi.subItemCard(this)
            row.setOnClickListener { showReplacementEditor(idx) }
            row.addView(TextView(this).apply {
                text = getString(R.string.from_to, r.from, r.to)
                textSize = 14.5f
                setTextColor(col(R.color.text_primary))
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(TextView(this).apply {
                text = getString(R.string.delete)
                textSize = 12.5f
                setTextColor(col(R.color.danger))
                setPadding(dp(8), dp(4), dp(4), dp(4))
                setOnClickListener {
                    current = current.copy(replacements = current.replacements.filterIndexed { i, _ -> i != idx })
                    refreshReplacements()
                    persistConfig(showToast = false)
                }
            })
            replacementListContainer.addView(
                row,
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) },
            )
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
                persistConfig(showToast = false)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun renderPublicAffixSection() {
        imageDescPublicContainer.removeAllViews()
        val wm = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        imageDescPublicContainer.addView(fieldTitle(getString(R.string.caption_public_affix_label)), wm)
        imageDescPublicContainer.addView(captionText(getString(R.string.caption_public_affix_hint)), wm)
        if (current.imageDescAffixes.isEmpty()) {
            imageDescPublicContainer.addView(captionText(getString(R.string.caption_public_affix_empty)), wm)
        } else {
            val total = sumWeights(current.imageDescAffixes)
            current.imageDescAffixes.forEachIndexed { idx, item ->
                renderAffixRowInto(
                    into = imageDescPublicContainer,
                    item = item,
                    totalWeight = total,
                    onClick = {
                        editAffixDialog(item) { updated ->
                            val next = current.imageDescAffixes.toMutableList()
                            next[idx] = updated
                            current = current.copy(imageDescAffixes = next)
                            KuchiguseEngine.resetAffixStreaks()
                            renderPublicAffixSection()
                            persistConfig(showToast = false)
                        }
                    },
                    onDelete = {
                        current = current.copy(
                            imageDescAffixes = current.imageDescAffixes.filterIndexed { k, _ -> k != idx },
                        )
                        KuchiguseEngine.resetAffixStreaks()
                        renderPublicAffixSection()
                        persistConfig(showToast = false)
                    },
                )
            }
        }
        imageDescPublicContainer.addView(
            SettingsUi.actionButton(this, getString(R.string.add_affix), filled = false) {
                editAffixDialog(null) { created ->
                    current = current.copy(imageDescAffixes = current.imageDescAffixes + created)
                    KuchiguseEngine.resetAffixStreaks()
                    renderPublicAffixSection()
                    persistConfig(showToast = false)
                }
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) },
        )
    }

    private fun renderCaptionBaseEntry() {
        imageDescBaseRowBox.removeAllViews()
        val inUse = CaptionKind.entries.filter { current.captionKind(it).mode == CaptionMode.RANDOM_WHOLE_MSG }
        if (inUse.isEmpty()) {
            imageDescBaseRowBox.visibility = View.GONE
            return
        }
        imageDescBaseRowBox.visibility = View.VISIBLE
        imageDescBaseRowBox.addView(SettingsUi.cardDivider(this))
        val (row, _) = SettingsUi.navRow(
            ctx = this,
            title = getString(R.string.caption_base_section_label),
            subtitle = "当前有 ${inUse.size} 类外显启用了随机底句",
            rightValue = getString(R.string.show_list),
            onClick = { showCaptionBaseDialog() },
        )
        imageDescBaseRowBox.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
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
                    content.addView(captionText(getString(R.string.caption_base_fallback)), wm)
                } else {
                    cfg.bases.forEachIndexed { idx, text ->
                        val row = SettingsUi.subItemCard(this)
                        row.setOnClickListener {
                            showCaptionBaseItemEditor(kind, idx) { fill() }
                        }
                        row.addView(TextView(this).apply {
                            this.text = text
                            textSize = 14.5f
                            setTextColor(col(R.color.text_primary))
                        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                        row.addView(TextView(this).apply {
                            this.text = getString(R.string.delete)
                            textSize = 12.5f
                            setTextColor(col(R.color.danger))
                            setPadding(dp(8), dp(4), dp(4), dp(4))
                            setOnClickListener {
                                updateCaptionKind(kind) { c -> c.copy(bases = c.bases.filterIndexed { k, _ -> k != idx }) }
                                persistConfig(showToast = false)
                                fill()
                            }
                        })
                        content.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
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
                        persistConfig(showToast = false)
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
                persistConfig(showToast = false)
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

    private fun runTester() {
        val raw = testerInput.text.toString()
        if (raw.isBlank()) return
        if (testerActive) {
            cancelTester()
            return
        }

        // 先从各页输入框收集最新数值，确保预览与屏幕上填的参数严格一致
        collectTextFieldsIntoCurrent()

        val engine = KuchiguseEngine
        val previews = engine.previewChunks(raw, current)
        testerOriginal = raw
        testerActive = true

        val ss = SpannableStringBuilder()
        val pink = 0xFFFF7FA8.toInt()
        previews.forEach { p ->
            val (lead, rawBody, trail) = engine.splitChunkWhitespace(p.text)
            if (rawBody.isEmpty()) {
                ss.append(p.text)
            } else if (p.hit) {
                val body = p.result.removePrefix(lead).removeSuffix(trail)
                ss.append(lead)
                val start = ss.length
                ss.append(body)
                val affixText = p.affix?.text.orEmpty()
                if (affixText.isNotEmpty()) {
                    val affixStart: Int
                    val affixEnd: Int
                    if (p.affix?.kind == AffixKind.PREFIX) {
                        affixStart = start
                        affixEnd = start + affixText.length
                    } else {
                        val (core, _) = engine.stripTrailingDecor(body)
                        if (core.endsWith(affixText)) {
                            affixStart = start + core.length - affixText.length
                            affixEnd = start + core.length
                        } else {
                            affixStart = start
                            affixEnd = start
                        }
                    }
                    if (affixEnd > affixStart) {
                        ss.setSpan(ForegroundColorSpan(pink), affixStart, affixEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        ss.setSpan(StyleSpan(Typeface.BOLD), affixStart, affixEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                ss.append(trail)
            } else if (p.probability > 0) {
                val (core, decor) = engine.stripTrailingDecor(rawBody)
                ss.append(lead)
                ss.append(core)
                val start = ss.length
                ss.append(String.format(Locale.ROOT, "%.0f%%", p.probability * 100))
                ss.setSpan(ForegroundColorSpan(pink), start, ss.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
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

    private fun loadIntoFields() {
        isBindingUi = true
        try {
            enableSwitch.isChecked = current.enabled
            quickFloatSwitch.isChecked = current.floatEnabled
            systemFloatSwitch.isChecked = current.floatEnabled

            selectTailModeBar(tailModeOrder.indexOf(current.tailParticleMode).coerceAtLeast(0))
            refreshTailParticleUi()

            selectScopeBar(if (current.scope == Scope.WHOLE_MESSAGE) 1 else 0)
            allowPrefixSuffixSwitch.isChecked = current.allowPrefixSuffixTogether
            affixRepeatPenaltyEdit.setText(formatPercent(current.affixRepeatPenalty))
            selectPanguBar(panguOrder.indexOf(current.panguMode).coerceAtLeast(0))
            affixSpaceLatinSwitch.isChecked = current.affixSpaceLatinLatin
            affixTailTildeSwitch.isChecked = current.affixTailTilde
            botChinesePeriodSwitch.isChecked = current.botChinesePeriod
            lineEndsSentenceSwitch.isChecked = current.lineEndsSentence

            probabilityEdit.setText(current.probabilityExpr)
            lengthGateEdit.setText(current.maxLength.toString())
            gradientEdit.setText(current.lengthGradient.toString())
            lengthCurve.setParams(current.maxLength, current.lengthGradient)
            lengthAutoAdjustSwitch.isChecked = current.lengthAutoAdjustPool
            stabilityEdit.setText(if (current.stability > 0) current.stability.toString() else "0")
            stabilityMinGuaranteedEdit.setText(current.stabilityMinGuaranteed.toString())
            antithesisSwitch.isChecked = current.antithesisEnabled

            imageDescMasterSwitch.isChecked = current.imageDescMode != ImageDescMode.OFF
            refreshImageDescUi()

            selectSingleModeBar(if (current.singleListMode == ListMode.WHITELIST) 1 else 0)
            selectGroupModeBar(if (current.groupListMode == ListMode.WHITELIST) 1 else 0)
            refreshSessionListCount()

            ignoreUrlSwitch.isChecked = current.ignoreUrl
            ignoreEmojiSwitch.isChecked = current.ignoreEmoji
            ignoreRandomSwitch.isChecked = current.ignoreRandomLike
            blockKeywordsEdit.setText(current.blockKeywords.joinToString("\n"))

            floatSizeEdit.setText(current.floatSizeDp.toString())
            floatAlphaEdit.setText(current.floatAlpha.toString())
            hideSessionNumberSwitch.isChecked = current.hideSessionNumber

            refreshAffixes()
            refreshReplacements()
            refreshHeroSummary()
        } finally {
            isBindingUi = false
        }
    }

    private fun collectTextFieldsIntoCurrent() {
        current = current.copy(
            probabilityExpr = probabilityEdit.text.toString().trim().ifEmpty { "1" },
            affixRepeatPenalty = affixRepeatPenaltyEdit.text.toString().trim()
                .toDoubleOrNull()?.coerceIn(0.0, 99.0) ?: current.affixRepeatPenalty,
            maxLength = lengthGateEdit.text.toString().trim()
                .toIntOrNull()?.coerceAtLeast(0) ?: current.maxLength,
            lengthGradient = gradientEdit.text.toString().trim()
                .toDoubleOrNull()?.coerceAtLeast(0.0) ?: current.lengthGradient,
            stability = stabilityEdit.text.toString().trim()
                .toDoubleOrNull()?.coerceIn(0.0, 1.0) ?: current.stability,
            stabilityMinGuaranteed = stabilityMinGuaranteedEdit.text.toString().trim()
                .toIntOrNull()?.coerceAtLeast(0) ?: current.stabilityMinGuaranteed,
            blockKeywords = blockKeywordsEdit.text.toString()
                .lines().map { it.trim() }.filter { it.isNotEmpty() },
            floatSizeDp = floatSizeEdit.text.toString().trim()
                .toIntOrNull()?.coerceIn(10, 80) ?: current.floatSizeDp,
            floatAlpha = floatAlphaEdit.text.toString().trim()
                .toFloatOrNull()?.coerceIn(0.0f, 1.0f) ?: current.floatAlpha,
        )
    }

    private fun saveExplicitly() {
        collectTextFieldsIntoCurrent()
        persistConfig(showToast = true)
    }

    private fun persistConfig(showToast: Boolean) {
        // 合并磁盘上可能刚刚被悬浮面板或名单页修改过的四份会话名单，防止覆盖
        val onDisk = ConfigBridge.read(ConfigBridge.appFile(this))
        val merged = current.copy(
            singleWhitelist = onDisk.singleWhitelist,
            singleBlacklist = onDisk.singleBlacklist,
            groupWhitelist = onDisk.groupWhitelist,
            groupBlacklist = onDisk.groupBlacklist,
        )
        current = merged
        val ok = ConfigBridge.writeFromApp(this, merged)
        if (showToast) {
            Toast.makeText(
                this,
                if (ok) R.string.saved_toast else R.string.save_failed_toast,
                if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun reloadFromDisk() {
        val fresh = KuchiguseCore.syncConfigNow(this)
        current = fresh
        if (testerActive) cancelTester()
        loadIntoFields()
        Toast.makeText(
            this,
            "已重新读取：" + if (fresh.enabled) "启用中" else "已停用",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun confirmResetConfig() {
        AlertDialog.Builder(this)
            .setTitle(R.string.reset_config_label)
            .setMessage("确定要删除配置文件并将所有参数、口癖与语气词规则恢复为初始默认值吗？")
            .setPositiveButton(R.string.ok) { _, _ ->
                skipSaveOnPause = true
                ConfigBridge.delete(this)
                current = KuchiguseConfig()
                if (testerActive) cancelTester()
                loadIntoFields()
                skipSaveOnPause = false
                Toast.makeText(this, "已恢复为默认设置", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showAboutDialog() {
        val verName = BuildConfig.VERSION_NAME.ifEmpty { "1.0" }
        val verLine = getString(R.string.about_version_line, verName, BuildConfig.VERSION_CODE)
        val message = "$verLine\n\n${getString(R.string.about_dialog_message)}"
        AlertDialog.Builder(this)
            .setTitle(R.string.about_dialog_title)
            .setMessage(message)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun fieldTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(col(R.color.text_primary))
        setPadding(0, dp(2), 0, dp(2))
    }

    private fun captionText(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(col(R.color.text_secondary))
        setPadding(0, dp(3), 0, 0)
    }
}
