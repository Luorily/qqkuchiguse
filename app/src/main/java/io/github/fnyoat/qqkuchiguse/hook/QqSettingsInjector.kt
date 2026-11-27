/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.hook

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.github.fnyoat.qqkuchiguse.ActProxy
import io.github.fnyoat.qqkuchiguse.BuildConfig
import io.github.fnyoat.qqkuchiguse.config.ConfigBridge
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.WeakHashMap

/**
 * 将「Kuchiguse 口癖设置」入口注入到 QQ 原生的「设置」主界面（类似 QWish / QAuxiliary 的原生设置入口）。
 *
 * 采用双层兼容方案，确保即便用户关闭了聊天悬浮球，也永远能从「QQ → 设置」进入模块配置页：
 *  1. **原生数据层注入（优先）**：拦截 QQNT 的 `NewSettingConfigProvider` / `MainSettingConfigProvider`
 *     构建分组列表的方法（`build(Context): List<Group>`），动态构造原生的 QUI 单行设置项并置顶为首个
 *     `Group`，与 QQ 自身的「账号管理 / 消息通知 / 通用」拥有完全一致的原生视觉与滚动体验；
 *  2. **视图层兜底注入（回退）**：若旧版 QQ（`QQSettingSettingActivity`）或未来新版 QQ 改动了内部
 *     `ConfigProvider` 类名导致数据层未命中，在 `MainSettingFragment` / `QQSettingSettingActivity`
 *     进入前台后自动检测并插入一张与 QUI 深浅色完全对齐的置顶入口卡片，彻底杜绝「入口消失」。
 *
 * 本对象不直接引用任何 Xposed API，由 legacy 与 modern 入口共用。
 */
object QqSettingsInjector {

    private const val TAG = "KuchiguseSettingHook"

    private val CONFIG_PROVIDERS = arrayOf(
        "com.tencent.mobileqq.setting.main.NewSettingConfigProvider",
        "com.tencent.mobileqq.setting.main.MainSettingConfigProvider",
    )

    private const val QQ_SETTING_ACTIVITY = "com.tencent.mobileqq.activity.QQSettingSettingActivity"
    private const val ENTRY_TITLE = "Kuchiguse"
    private const val ENTRY_ID = 0x714B4347 // "qKCG"
    private const val ENTRY_VIEW_TAG = "io.github.fnyoat.qqkuchiguse.setting_entry_card"
    private const val ENTRY_STATUS_TAG = "io.github.fnyoat.qqkuchiguse.setting_entry_status"

    /** 记录由本模块创建的原生 Processor 实例（弱引用），供点击方法兜底拦截识别。 */
    private val ownedProcessors = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Any, Boolean>()),
    )

    /** 已挂过点击兜底 hook 的 Processor 类，每类只挂一次。 */
    private val hookedProcessorClasses = Collections.synchronizedSet(HashSet<Class<*>>())

    @Volatile
    private var lastProviderInjectedUptime = 0L

    @Volatile
    private var lastLaunchUptime = 0L

    /** 查找 QQNT 设置页 `ConfigProvider` 上所有形如 `(Context) -> List` 的构建方法。 */
    fun findConfigProviderMethods(loader: ClassLoader): List<Method> {
        val methods = ArrayList<Method>(4)
        for (clsName in CONFIG_PROVIDERS) {
            val cls = try {
                Class.forName(clsName, false, loader)
            } catch (_: Throwable) {
                continue
            }
            for (m in cls.declaredMethods) {
                if (Modifier.isAbstract(m.modifiers) || m.isSynthetic || m.isBridge) continue
                val params = m.parameterTypes
                if (params.size == 1 &&
                    Context::class.java.isAssignableFrom(params[0]) &&
                    List::class.java.isAssignableFrom(m.returnType)
                ) {
                    m.isAccessible = true
                    methods.add(m)
                }
            }
        }
        return methods
    }

    /**
     * `ConfigProvider.build(Context)` 返回后的后置处理：构造原生 QUI `Group` 并插入列表首位。
     *
     * @param installClickHook 可选回调：为指定 [Method] 安装前置拦截，若回调返回 `true` 则消费点击并不调原方法。
     */
    fun onConfigProviderBuilt(
        context: Context?,
        originalResult: Any?,
        loader: ClassLoader,
        installClickHook: ((Method, (thisObj: Any?) -> Boolean) -> Unit)? = null,
    ): Any? {
        val ctx = context ?: return originalResult
        val list = originalResult as? List<*> ?: return originalResult
        if (list.isEmpty()) return originalResult

        return try {
            val firstGroup = list.firstOrNull { it != null } ?: return originalResult
            val groupClass = firstGroup.javaClass
            val itemsField = findGroupItemsArrayField(groupClass) ?: return originalResult
            val itemBaseType = itemsField.type.componentType ?: return originalResult

            // 防止同一份列表被重复注入
            if (containsOwnedGroup(list, itemsField)) return originalResult

            val sampleItems = collectSampleItems(list, itemsField)
            val createdItem = buildNativeSettingItem(
                ctx = ctx,
                loader = loader,
                itemBaseType = itemBaseType,
                sampleItems = sampleItems,
                installClickHook = installClickHook,
            ) ?: return originalResult

            val newGroup = wrapInGroup(groupClass, itemBaseType, createdItem) ?: return originalResult
            lastProviderInjectedUptime = SystemClock.uptimeMillis()
            Log.i(TAG, "injected Kuchiguse group into ${groupClass.name} (total=${list.size + 1})")

            ArrayList<Any?>(list.size + 1).apply {
                add(newGroup)
                addAll(list)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "native ConfigProvider inject skipped, will fallback to view: ${t.message}")
            originalResult
        }
    }

    /**
     * 宿主 Activity `onResume` 回调：
     *  - 若数据层已成功注入原生 `Group`，则无需重复挂载视图；
     *  - 若处于旧版 `QQSettingSettingActivity` 或数据层未命中，自动挂载置顶 QUI 卡片，并刷新启用状态文案。
     */
    fun onHostActivityResumed(activity: Activity) {
        if (!isQqMainSettingsActivity(activity)) return
        val decor = runCatching { activity.window?.decorView as? ViewGroup }.getOrNull() ?: return
        decor.post {
            if (activity.isFinishing || activity.isDestroyed) return@post
            runCatching { ensureFallbackOrRefresh(activity, decor) }
                .onFailure { Log.w(TAG, "fallback view check failed: ${it.message}") }
        }
    }

    private fun openSettingsSafely(context: Context?) {
        val now = SystemClock.uptimeMillis()
        if (now - lastLaunchUptime < 350L) return
        lastLaunchUptime = now
        val ctx = context ?: Reflect.currentActivity() ?: KuchiguseCore.app() ?: return
        try {
            ActProxy.launchSettings(ctx)
        } catch (t: Throwable) {
            Log.e(TAG, "openSettingsSafely failed", t)
            runCatching {
                Toast.makeText(ctx, "打开口癖设置失败: ${t.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun statusSummary(ctx: Context): String {
        val cfg = runCatching { ConfigBridge.current(ctx) }.getOrNull()
        val version = BuildConfig.VERSION_NAME.ifEmpty { "1.0" }
        return if (cfg == null) {
            "v$version"
        } else if (cfg.enabled) {
            "已启用 · v$version"
        } else {
            "已停用 · v$version"
        }
    }

    // -------------------------------------------------------------------------
    // Layer 1: Native QQNT Group / ItemProcessor / QUI SingleLineConfig Builder
    // -------------------------------------------------------------------------

    private fun findGroupItemsArrayField(groupClass: Class<*>): Field? {
        var c: Class<*>? = groupClass
        while (c != null && c != Any::class.java) {
            for (f in c.declaredFields) {
                if (!f.type.isArray) continue
                val comp = f.type.componentType ?: continue
                if (comp.isPrimitive || comp == String::class.java || comp == CharSequence::class.java) continue
                f.isAccessible = true
                return f
            }
            c = c.superclass
        }
        return null
    }

    private fun containsOwnedGroup(groups: List<*>, itemsField: Field): Boolean {
        for (g in groups) {
            if (g == null) continue
            val arr = runCatching { itemsField.get(g) as? Array<*> }.getOrNull() ?: continue
            for (item in arr) {
                if (item != null && item in ownedProcessors) return true
            }
        }
        return false
    }

    private fun collectSampleItems(groups: List<*>, itemsField: Field): List<Any> {
        val out = ArrayList<Any>(16)
        for (g in groups) {
            if (g == null) continue
            val arr = runCatching { itemsField.get(g) as? Array<*> }.getOrNull() ?: continue
            for (item in arr) {
                if (item != null) out.add(item)
            }
        }
        return out
    }

    private fun resolveSafeIconResId(ctx: Context): Int {
        val candidates = arrayOf(
            "qui_tuning",
            "qui_setting",
            "qui_sparkles",
            "qui_plugin",
            "qui_edit",
            "skin_setting_icon",
        )
        for (name in candidates) {
            val id = runCatching {
                ctx.resources.getIdentifier(name, "drawable", ConfigBridge.HOST_PACKAGE)
            }.getOrDefault(0)
            if (id != 0) return id
        }
        // 系统内置图标在所有 Android ROM 上恒定存在，绝不触发 Resources$NotFoundException
        return android.R.drawable.ic_menu_manage
    }

    private fun buildNativeSettingItem(
        ctx: Context,
        loader: ClassLoader,
        itemBaseType: Class<*>,
        sampleItems: List<Any>,
        installClickHook: ((Method, (thisObj: Any?) -> Boolean) -> Unit)?,
    ): Any? {
        val iconRes = resolveSafeIconResId(ctx)
        val subtitle = statusSummary(ctx)

        // 候选处理器类：先从样本项的父类链中动态发现 setting.processor 基类，再兜底已知类名
        val processorCandidates = LinkedHashSet<Class<*>>()
        for (sample in sampleItems) {
            var sup: Class<*>? = sample.javaClass
            while (sup != null && sup != Any::class.java) {
                if (sup.name.startsWith("com.tencent.mobileqq.setting.processor")) {
                    if (!Modifier.isAbstract(sup.modifiers)) {
                        processorCandidates.add(sup)
                    }
                }
                sup = sup.superclass
            }
        }
        runCatching { Class.forName("com.tencent.mobileqq.setting.processor.c", false, loader) }
            .getOrNull()?.takeIf { !Modifier.isAbstract(it.modifiers) }?.let { processorCandidates.add(it) }

        // 策略 1A：通过 SimpleItemProcessor 构造（直接属于 itemBaseType，或能产出 itemBaseType）
        for (procCls in processorCandidates) {
            val direct = itemBaseType.isAssignableFrom(procCls)
            val bridgeMethod = if (direct) null else procCls.declaredMethods.firstOrNull { m ->
                m.parameterTypes.isEmpty() && !Modifier.isStatic(m.modifiers) &&
                    itemBaseType.isAssignableFrom(m.returnType)
            }?.apply { isAccessible = true }
            if (!direct && bridgeMethod == null) continue

            val procInstance = instantiateProcessor(procCls, ctx, iconRes, subtitle) ?: continue
            ownedProcessors.add(procInstance)
            bindClickHandlers(procInstance, procCls, ctx, loader, installClickHook)

            val finalItem = if (direct) {
                procInstance
            } else {
                runCatching { bridgeMethod!!.invoke(procInstance) }.getOrNull() ?: continue
            }
            if (finalItem !== procInstance) {
                ownedProcessors.add(finalItem)
                bindClickHandlers(finalItem, finalItem.javaClass, ctx, loader, null)
            }
            return finalItem
        }

        // 策略 1B：直接克隆/构造 QUI SingleLineListItemConfig（如 com.tencent.mobileqq.widget.listitem.x）
        for (sample in sampleItems) {
            val built = tryBuildQuiSingleLineFromSample(sample, itemBaseType, ctx, iconRes, subtitle, loader)
            if (built != null) {
                ownedProcessors.add(built)
                return built
            }
        }
        return null
    }

    private fun instantiateProcessor(
        procCls: Class<*>,
        ctx: Context,
        iconRes: Int,
        subtitle: String,
    ): Any? {
        // 按参数精确度依次尝试：(Context, int, CharSequence, int, String) -> (Context, int, CharSequence, int) -> (Context, CharSequence, int)
        for (ctor in procCls.declaredConstructors) {
            val p = ctor.parameterTypes
            ctor.isAccessible = true
            val instance = runCatching {
                when {
                    p.size == 5 &&
                        Context::class.java.isAssignableFrom(p[0]) &&
                        p[1] == Int::class.javaPrimitiveType &&
                        CharSequence::class.java.isAssignableFrom(p[2]) &&
                        p[3] == Int::class.javaPrimitiveType &&
                        CharSequence::class.java.isAssignableFrom(p[4]) ->
                        ctor.newInstance(ctx, ENTRY_ID, ENTRY_TITLE, iconRes, subtitle)

                    p.size == 4 &&
                        Context::class.java.isAssignableFrom(p[0]) &&
                        p[1] == Int::class.javaPrimitiveType &&
                        CharSequence::class.java.isAssignableFrom(p[2]) &&
                        p[3] == Int::class.javaPrimitiveType ->
                        ctor.newInstance(ctx, ENTRY_ID, ENTRY_TITLE, iconRes)

                    p.size == 3 &&
                        Context::class.java.isAssignableFrom(p[0]) &&
                        CharSequence::class.java.isAssignableFrom(p[1]) &&
                        p[2] == Int::class.javaPrimitiveType ->
                        ctor.newInstance(ctx, ENTRY_TITLE, iconRes)

                    else -> null
                }
            }.getOrNull()
            if (instance != null) return instance
        }
        return null
    }

    /**
     * 为原生设置项绑定点击事件：
     *  1. 调用接受宿主 `kotlin.jvm.functions.Function0` 的回调注册方法；
     *  2. 调用接受 `android.view.View.OnClickListener` 的方法；
     *  3. 写入内部的 `Function0` 成员字段；
     *  4. 兜底 hook 该 Processor 自身的点击分发方法（按实例引用精确过滤，绝不影响其它设置项）。
     */
    private fun bindClickHandlers(
        target: Any,
        cls: Class<*>,
        ctx: Context,
        loader: ClassLoader,
        installClickHook: ((Method, (thisObj: Any?) -> Boolean) -> Unit)?,
    ) {
        val fn0Class = runCatching { Class.forName("kotlin.jvm.functions.Function0", false, loader) }.getOrNull()
        val fn0Proxy = fn0Class?.let { fnCls ->
            Proxy.newProxyInstance(loader, arrayOf(fnCls)) { _, method, _ ->
                if (method.name == "invoke") {
                    openSettingsSafely(ctx)
                }
                null
            }
        }
        val viewClickListener = View.OnClickListener { v ->
            openSettingsSafely(v?.context ?: ctx)
        }

        var boundAny = false
        var c: Class<*>? = cls
        while (c != null && c != Any::class.java) {
            for (m in c.declaredMethods) {
                if (Modifier.isStatic(m.modifiers) || Modifier.isAbstract(m.modifiers)) continue
                if (m.parameterTypes.size == 1) {
                    val p0 = m.parameterTypes[0]
                    if (fn0Class != null && p0 == fn0Class && fn0Proxy != null) {
                        runCatching {
                            m.isAccessible = true
                            m.invoke(target, fn0Proxy)
                            boundAny = true
                        }
                    } else if (p0 == View.OnClickListener::class.java) {
                        runCatching {
                            m.isAccessible = true
                            m.invoke(target, viewClickListener)
                            boundAny = true
                        }
                    }
                }
            }
            if (fn0Class != null && fn0Proxy != null) {
                for (f in c.declaredFields) {
                    if (Modifier.isStatic(f.modifiers)) continue
                    if (f.type == fn0Class) {
                        runCatching {
                            f.isAccessible = true
                            f.set(target, fn0Proxy)
                            boundAny = true
                        }
                    } else if (f.type == View.OnClickListener::class.java) {
                        runCatching {
                            f.isAccessible = true
                            f.set(target, viewClickListener)
                            boundAny = true
                        }
                    }
                }
            }
            c = c.superclass
        }

        if (installClickHook != null && hookedProcessorClasses.add(cls)) {
            for (m in cls.declaredMethods) {
                if (Modifier.isStatic(m.modifiers) || Modifier.isAbstract(m.modifiers)) continue
                val isClickLike = (m.name.contains("click", ignoreCase = true) ||
                    (m.returnType == Void.TYPE && m.parameterTypes.size == 1 && m.parameterTypes[0] == View::class.java))
                if (isClickLike) {
                    runCatching {
                        m.isAccessible = true
                        installClickHook(m) { thisObj ->
                            if (thisObj != null && thisObj in ownedProcessors) {
                                openSettingsSafely(null)
                                true
                            } else {
                                false
                            }
                        }
                    }
                }
            }
        }
        if (!boundAny) {
            Log.d(TAG, "bindClickHandlers: relied on method hook for ${cls.name}")
        }
    }

    private fun tryBuildQuiSingleLineFromSample(
        sample: Any,
        itemBaseType: Class<*>,
        ctx: Context,
        iconRes: Int,
        subtitle: String,
        loader: ClassLoader,
    ): Any? {
        val cls = sample.javaClass
        if (!cls.name.startsWith("com.tencent.mobileqq.widget.listitem")) return null
        if (!itemBaseType.isAssignableFrom(cls)) return null

        val twoArgCtor = cls.declaredConstructors.firstOrNull { it.parameterTypes.size == 2 }?.apply {
            isAccessible = true
        } ?: return null
        val leftType = twoArgCtor.parameterTypes[0]
        val rightType = twoArgCtor.parameterTypes[1]

        // 找样品里的 left / right 实例以获知具体实现子类（如 x$b$b / x$c$g）
        val sampleLeft = cls.declaredFields.firstOrNull { leftType.isAssignableFrom(it.type) }
            ?.apply { isAccessible = true }?.let { runCatching { it.get(sample) }.getOrNull() }
            ?: return null
        val sampleRight = cls.declaredFields.firstOrNull { rightType.isAssignableFrom(it.type) }
            ?.apply { isAccessible = true }?.let { runCatching { it.get(sample) }.getOrNull() }
            ?: return null

        val newLeft = instantiateLeftConfig(sampleLeft.javaClass, iconRes) ?: return null
        val newRight = instantiateRightConfig(sampleRight.javaClass, subtitle) ?: return null
        val item = runCatching { twoArgCtor.newInstance(newLeft, newRight) }.getOrNull() ?: return null
        bindClickHandlers(item, cls, ctx, loader, null)
        return item
    }

    private fun instantiateLeftConfig(leftCls: Class<*>, iconRes: Int): Any? {
        for (ctor in leftCls.declaredConstructors) {
            ctor.isAccessible = true
            val p = ctor.parameterTypes
            val obj = runCatching {
                when {
                    p.size == 2 && CharSequence::class.java.isAssignableFrom(p[0]) && p[1] == Int::class.javaPrimitiveType ->
                        ctor.newInstance(ENTRY_TITLE, iconRes)
                    p.size == 2 && p[0] == Int::class.javaPrimitiveType && CharSequence::class.java.isAssignableFrom(p[1]) ->
                        ctor.newInstance(iconRes, ENTRY_TITLE)
                    p.size == 1 && CharSequence::class.java.isAssignableFrom(p[0]) ->
                        ctor.newInstance(ENTRY_TITLE)
                    else -> null
                }
            }.getOrNull()
            if (obj != null) return obj
        }
        return null
    }

    private fun instantiateRightConfig(rightCls: Class<*>, subtitle: String): Any? {
        for (ctor in rightCls.declaredConstructors) {
            ctor.isAccessible = true
            val p = ctor.parameterTypes
            val obj = runCatching {
                when {
                    p.isEmpty() -> ctor.newInstance()
                    p.size == 1 && CharSequence::class.java.isAssignableFrom(p[0]) ->
                        ctor.newInstance(subtitle)
                    p.size >= 2 && CharSequence::class.java.isAssignableFrom(p[0]) &&
                        p.drop(1).all { it == Boolean::class.javaPrimitiveType } -> {
                        val args = Array<Any?>(p.size) { idx -> if (idx == 0) subtitle else false }
                        ctor.newInstance(*args)
                    }
                    else -> null
                }
            }.getOrNull()
            if (obj != null) return obj
        }
        return null
    }

    private fun wrapInGroup(groupClass: Class<*>, itemBaseType: Class<*>, item: Any): Any? {
        val arr = java.lang.reflect.Array.newInstance(itemBaseType, 1)
        java.lang.reflect.Array.set(arr, 0, item)
        val arrClass = arr.javaClass

        for (ctor in groupClass.declaredConstructors) {
            ctor.isAccessible = true
            val p = ctor.parameterTypes
            val g = runCatching {
                when {
                    p.size == 1 && p[0].isAssignableFrom(arrClass) ->
                        ctor.newInstance(arr)
                    p.size == 2 && CharSequence::class.java.isAssignableFrom(p[0]) && p[1].isAssignableFrom(arrClass) ->
                        ctor.newInstance("", arr)
                    p.size == 3 &&
                        CharSequence::class.java.isAssignableFrom(p[0]) &&
                        CharSequence::class.java.isAssignableFrom(p[1]) &&
                        p[2].isAssignableFrom(arrClass) ->
                        ctor.newInstance("", null, arr)
                    else -> null
                }
            }.getOrNull()
            if (g != null) return g
        }
        return null
    }

    // -------------------------------------------------------------------------
    // Layer 2: Universal Activity / View Fallback (QQSettingSettingActivity & Future QQ)
    // -------------------------------------------------------------------------

    private fun isQqMainSettingsActivity(activity: Activity): Boolean {
        val name = activity.javaClass.name
        if (name == QQ_SETTING_ACTIVITY) return true
        if (name.endsWith("QPublicFragmentActivity") || name.endsWith("QPublicTransFragmentActivity")) {
            val frag = runCatching {
                activity.intent?.getStringExtra("public_fragment_class")
            }.getOrNull() ?: return false
            return frag.endsWith(".MainSettingFragment") || frag.contains("setting.main.MainSetting")
        }
        return false
    }

    private fun ensureFallbackOrRefresh(activity: Activity, decor: ViewGroup) {
        // 1) 若兜底卡片已在当前页面上，仅刷新右侧状态文字（比如刚从设置页关掉总开关返回）
        val existingCard = decor.findViewWithTag<View>(ENTRY_VIEW_TAG)
        if (existingCard != null) {
            existingCard.findViewWithTag<TextView>(ENTRY_STATUS_TAG)?.text = statusSummary(activity)
            return
        }

        // 2) 若原生 ConfigProvider 刚刚完成注入，或者视图树里已经渲染出原生 Kuchiguse 项，则不重复插卡片
        if (SystemClock.uptimeMillis() - lastProviderInjectedUptime < 8_000L || hasTextInTree(decor, ENTRY_TITLE)) {
            return
        }

        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: decor

        // 3A) 经典 ScrollView -> LinearLayout 设置页结构（老版 QQSettingSettingActivity）
        val scrollLinear = findScrollLinearContainer(content)
        if (scrollLinear != null) {
            scrollLinear.addView(buildQuiEntryCard(activity), 0)
            Log.i(TAG, "injected fallback QUI card into ScrollView LinearLayout")
            return
        }

        // 3B) RecyclerView 设置页结构（MainSettingFragment 未来改版兜底）
        val recycler = findViewByClassHint(content, "RecyclerView") as? ViewGroup
        if (recycler != null) {
            val parent = recycler.parent as? ViewGroup ?: return
            val card = buildQuiEntryCard(activity)
            if (parent is LinearLayout && parent.orientation == LinearLayout.VERTICAL) {
                val idx = parent.indexOfChild(recycler).coerceAtLeast(0)
                parent.addView(card, idx)
                Log.i(TAG, "injected fallback QUI card above RecyclerView in LinearLayout")
            } else if (parent is FrameLayout || parent is RelativeLayout || parent.javaClass.name.contains("ConstraintLayout")) {
                val density = activity.resources.displayMetrics.density
                val cardSpace = (68 * density).toInt()
                recycler.clipToPadding = false
                recycler.setPadding(
                    recycler.paddingLeft,
                    recycler.paddingTop + cardSpace,
                    recycler.paddingRight,
                    recycler.paddingBottom,
                )
                val topMarginPx = (recycler.top + recycler.paddingTop - cardSpace + (8 * density).toInt()).coerceAtLeast(0)
                val lp: ViewGroup.MarginLayoutParams = when (parent) {
                    is FrameLayout -> FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    is RelativeLayout -> RelativeLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    else -> ViewGroup.MarginLayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                }.apply { topMargin = topMarginPx }
                parent.addView(card, lp)
                recycler.viewTreeObserver.addOnScrollChangedListener {
                    // 跟随列表顶部偏移，不遮挡下方原生条目
                    val firstChild = recycler.getChildAt(0)
                    if (firstChild != null) {
                        card.translationY = (firstChild.top - recycler.paddingTop).toFloat().coerceAtMost(0f)
                    }
                }
                Log.i(TAG, "injected fallback QUI card into ${parent.javaClass.simpleName}")
            }
        }
    }

    private fun hasTextInTree(v: View, target: String): Boolean {
        if (v is TextView && v.text?.toString() == target) return true
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                if (hasTextInTree(v.getChildAt(i), target)) return true
            }
        }
        return false
    }

    private fun findScrollLinearContainer(v: View): LinearLayout? {
        if (v is ScrollView && v.childCount > 0) {
            val child = v.getChildAt(0)
            if (child is LinearLayout && child.orientation == LinearLayout.VERTICAL) {
                return child
            }
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                findScrollLinearContainer(v.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun findViewByClassHint(v: View, hint: String): View? {
        if (v.javaClass.name.contains(hint, ignoreCase = true)) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                findViewByClassHint(v.getChildAt(i), hint)?.let { return it }
            }
        }
        return null
    }

    /** 构造与 QQNT QUI 设置卡片视觉一致的入口行（自适应日间 / 夜间模式）。 */
    private fun buildQuiEntryCard(context: Context): View {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val isNight = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        val cardBg = if (isNight) 0xFF1C1C1E.toInt() else 0xFFFFFFFF.toInt()
        val pressedBg = if (isNight) 0xFF2C2C2E.toInt() else 0xFFF2F3F5.toInt()
        val primaryText = if (isNight) 0xFFF2F2F7.toInt() else 0xFF1A1A1A.toInt()
        val secondaryText = if (isNight) 0xFF8E8E93.toInt() else 0xFF8A8A8E.toInt()
        val accentBg = if (isNight) 0x337D87FF else 0x1F4F5AF5
        val accentFg = if (isNight) 0xFF8E97FF.toInt() else 0xFF4F5AF5.toInt()

        val wrapper = FrameLayout(context).apply {
            tag = ENTRY_VIEW_TAG
            setPadding(dp(16), dp(10), dp(16), dp(4))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        val normalDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            setColor(cardBg)
        }
        val pressedDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            setColor(pressedBg)
        }
        val bgSelector = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressedDrawable)
            addState(intArrayOf(), normalDrawable)
        }

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bgSelector
            isClickable = true
            isFocusable = true
            setPadding(dp(16), dp(13), dp(14), dp(13))
            setOnClickListener { openSettingsSafely(context) }
        }

        // 左侧圆角徽标「喵」
        val badge = TextView(context).apply {
            text = "喵"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(accentFg)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(accentBg)
            }
        }
        row.addView(badge, LinearLayout.LayoutParams(dp(28), dp(28)).apply { rightMargin = dp(12) })

        // 标题 + 副标题
        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        titleCol.addView(TextView(context).apply {
            text = "Kuchiguse 口癖设置"
            textSize = 16f
            setTextColor(primaryText)
        })
        row.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // 右侧状态 + 箭头
        val statusTv = TextView(context).apply {
            tag = ENTRY_STATUS_TAG
            text = statusSummary(context)
            textSize = 13f
            setTextColor(secondaryText)
            setPadding(dp(8), 0, dp(6), 0)
        }
        row.addView(statusTv)

        val arrow = TextView(context).apply {
            text = "›"
            textSize = 20f
            setTextColor(Color.argb(140, Color.red(secondaryText), Color.green(secondaryText), Color.blue(secondaryText)))
        }
        row.addView(arrow)

        wrapper.addView(row, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        return wrapper
    }
}
