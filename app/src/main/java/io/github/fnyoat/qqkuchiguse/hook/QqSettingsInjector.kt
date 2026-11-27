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
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.github.fnyoat.qqkuchiguse.ActProxy
import io.github.fnyoat.qqkuchiguse.config.ConfigBridge
import io.github.fnyoat.qqkuchiguse.ui.QqKuchiguseIconDrawable
import java.lang.ref.WeakReference
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Member
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.WeakHashMap

/**
 * 将「口癖设置」原生嵌入到 QQ「设置 → 功能 → 通用」正下方，并绘制与 QQ 设置页同风格的线稿图标。
 *
 * 三重保障机制：
 *  1. **ConfigProvider 拦截**：拦截 `NewSettingConfigProvider` / `MainSettingConfigProvider` 所有返回
 *     分组集合（`List` / `Group[]`）的方法（兼容含 `简洁模式` 参数的多参签名）；
 *  2. **QUIListItemAdapter 拦截**：拦截 `QUIListItemAdapter` 接收 `Group[]` / `List<Group>` 的构造与
 *     配置方法，定位含「通用」条目的「功能」分组，将「口癖设置」精准插入到「通用」下一行；
 *  3. **视图绑定增强与状态同步**：在 `MainSettingFragment` 渲染及返回前台时，自动为该行挂载单色圆角线稿
 *     [QqKuchiguseIconDrawable]、同步右侧「已启用 / 已停用」状态并兜底绑定点击事件。
 */
object QqSettingsInjector {

    private const val TAG = "KuchiguseSettingHook"

    private val CONFIG_PROVIDERS = arrayOf(
        "com.tencent.mobileqq.setting.main.NewSettingConfigProvider",
        "com.tencent.mobileqq.setting.main.MainSettingConfigProvider",
    )
    private const val QUI_LIST_ADAPTER = "com.tencent.mobileqq.widget.listitem.QUIListItemAdapter"
    private const val QQ_SETTING_ACTIVITY = "com.tencent.mobileqq.activity.QQSettingSettingActivity"

    const val ENTRY_TITLE = "口癖设置"
    private const val ENTRY_ID = 0x714B4347 // "qKCG"
    private const val LEGACY_ROW_TAG = "io.github.fnyoat.qqkuchiguse.legacy_setting_row"
    private const val DECOR_WATCHER_TAG = "io.github.fnyoat.qqkuchiguse.decor_watcher_installed"

    /** 本模块构造出的原生设置项实例集合（弱引用）。 */
    private val ownedItems = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Any, Boolean>()),
    )

    /** 已安装过点击拦截 hook 的宿主类集合。 */
    private val hookedClickClasses = Collections.synchronizedSet(HashSet<Class<*>>())

    @Volatile
    private var lastLaunchUptime = 0L

    // Unsafe 浅拷贝器（Android ART 全版本可用）
    private val unsafeObj: Any? by lazy {
        runCatching {
            val cls = Class.forName("sun.misc.Unsafe")
            cls.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        }.getOrNull()
    }
    private val unsafeAllocMethod: Method? by lazy {
        runCatching {
            Class.forName("sun.misc.Unsafe").getMethod("allocateInstance", Class::class.java)
        }.getOrNull()
    }

    /**
     * 查找 `NewSettingConfigProvider` / `MainSettingConfigProvider` 上所有返回 `List` 或 `Group[]` 的方法
     * （不限制参数个数，兼容新版 QQ 增加的简洁模式参数）。
     */
    fun findConfigProviderMethods(loader: ClassLoader): List<Method> {
        val methods = ArrayList<Method>(6)
        for (clsName in CONFIG_PROVIDERS) {
            val cls = try {
                Class.forName(clsName, false, loader)
            } catch (_: Throwable) {
                continue
            }
            for (m in cls.declaredMethods) {
                if (Modifier.isAbstract(m.modifiers) || m.isSynthetic || m.isBridge) continue
                val ret = m.returnType
                val returnsList = List::class.java.isAssignableFrom(ret)
                val returnsGroupArray = ret.isArray && ret.componentType?.name?.contains("Group") == true
                if (returnsList || returnsGroupArray) {
                    m.isAccessible = true
                    methods.add(m)
                }
            }
        }
        return methods
    }

    /**
     * 查找 `QUIListItemAdapter` 上接收 `Group[]` 或 `List` 的构造器与更新方法。
     * 即使未来 QQ 更换了 `NewSettingConfigProvider` 类名，设置页依然经由此 Adapter 渲染分组。
     */
    fun findQuiAdapterTargets(loader: ClassLoader): List<Member> {
        val out = ArrayList<Member>(6)
        val cls = try {
            Class.forName(QUI_LIST_ADAPTER, false, loader)
        } catch (_: Throwable) {
            return out
        }
        for (ctor in cls.declaredConstructors) {
            if (ctor.isSynthetic) continue
            if (ctor.parameterTypes.any { isGroupCollectionType(it) }) {
                ctor.isAccessible = true
                out.add(ctor)
            }
        }
        for (m in cls.declaredMethods) {
            if (Modifier.isAbstract(m.modifiers) || m.isSynthetic || m.isBridge) continue
            if (m.parameterTypes.any { isGroupCollectionType(it) }) {
                m.isAccessible = true
                out.add(m)
            }
        }
        return out
    }

    private fun isGroupCollectionType(type: Class<*>): Boolean {
        if (List::class.java.isAssignableFrom(type)) return true
        if (type.isArray) {
            val comp = type.componentType ?: return false
            return !comp.isPrimitive && comp != String::class.java && comp != Any::class.java
        }
        return false
    }

    /**
     * `ConfigProvider` 方法返回后的处理：定位「功能 → 通用」并在其正下方就地插入「口癖设置」。
     */
    fun onConfigProviderBuilt(
        thisObj: Any?,
        args: Array<out Any?>,
        originalResult: Any?,
        loader: ClassLoader,
        installClickHook: ((Method, (thisObj: Any?) -> Boolean) -> Unit)? = null,
    ): Any? {
        if (originalResult == null) return null
        val ctx = resolveContext(thisObj, args) ?: return originalResult
        return try {
            when (originalResult) {
                is List<*> -> {
                    injectIntoFunctionalGroup(originalResult, ctx, loader, installClickHook)
                    originalResult
                }
                is Array<*> -> {
                    injectIntoFunctionalGroup(originalResult.toList(), ctx, loader, installClickHook)
                    originalResult
                }
                else -> originalResult
            }
        } catch (t: Throwable) {
            Log.w(TAG, "onConfigProviderBuilt error: ${t.message}")
            originalResult
        }
    }

    /**
     * `QUIListItemAdapter` 接收分组参数时的前置处理：仅当分组集合确属 QQ 主设置页（含「通用」等标志项）时注入。
     */
    fun onQuiAdapterGroupsPassed(
        args: Array<out Any?>,
        loader: ClassLoader,
        installClickHook: ((Method, (thisObj: Any?) -> Boolean) -> Unit)? = null,
    ) {
        val ctx = resolveContext(null, args) ?: return
        for (arg in args) {
            when (arg) {
                is List<*> -> if (looksLikeMainSettingsGroups(arg)) {
                    runCatching { injectIntoFunctionalGroup(arg, ctx, loader, installClickHook) }
                }
                is Array<*> -> {
                    val asList = arg.toList()
                    if (looksLikeMainSettingsGroups(asList)) {
                        runCatching { injectIntoFunctionalGroup(asList, ctx, loader, installClickHook) }
                    }
                }
            }
        }
    }

    /**
     * 宿主 Activity `onResume` 回调：
     *  1. 若冷启动时 Adapter 已提前初始化，直接反射 `RecyclerView.adapter` 补注入到「通用」下方；
     *  2. 为渲染上屏的「口癖设置」条目挂载 [QqKuchiguseIconDrawable] 线稿图标、刷新启用状态并兜底点击。
     */
    fun onHostActivityResumed(activity: Activity) {
        if (!isQqMainSettingsActivity(activity)) return
        val decor = runCatching { activity.window?.decorView as? ViewGroup }.getOrNull() ?: return
        decor.post {
            if (activity.isFinishing || activity.isDestroyed) return@post
            runCatching { syncAndEnhanceSettingsScreen(activity, decor) }
                .onFailure { Log.w(TAG, "syncAndEnhanceSettingsScreen failed: ${it.message}") }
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

    private fun statusShort(ctx: Context): String {
        val cfg = runCatching { ConfigBridge.current(ctx) }.getOrNull() ?: return ""
        return if (cfg.enabled) "已启用" else "已停用"
    }

    private fun resolveContext(thisObj: Any?, args: Array<out Any?>): Context? {
        for (a in args) {
            if (a is Context) return a
        }
        if (thisObj != null) {
            for (f in collectHierarchyFields(thisObj.javaClass)) {
                if (Context::class.java.isAssignableFrom(f.type)) {
                    val c = runCatching { f.get(thisObj) as? Context }.getOrNull()
                    if (c != null) return c
                }
            }
        }
        return Reflect.currentActivity() ?: KuchiguseCore.app()
    }

    // -------------------------------------------------------------------------
    // Core Injection: Insert Right Below「通用」Inside「功能」Group
    // -------------------------------------------------------------------------

    private fun looksLikeMainSettingsGroups(groups: List<*>): Boolean {
        if (groups.size < 2) return false
        val first = groups.firstOrNull { it != null } ?: return false
        val itemsField = findGroupItemsArrayField(first.javaClass) ?: return false
        var hasGeneral = false
        var hasOtherMainItem = false
        for (g in groups) {
            if (g == null) continue
            val arr = runCatching { itemsField.get(g) as? Array<*> }.getOrNull() ?: continue
            for (item in arr) {
                if (item == null) continue
                if (hasLabelInItem(item, "通用") || hasLabelInItem(item, "General")) hasGeneral = true
                if (hasLabelInItem(item, "消息通知") || hasLabelInItem(item, "隐私设置") || hasLabelInItem(item, "账号与安全")) {
                    hasOtherMainItem = true
                }
                if (hasGeneral && hasOtherMainItem) return true
            }
        }
        return false
    }

    private fun injectIntoFunctionalGroup(
        groups: List<*>,
        ctx: Context,
        loader: ClassLoader,
        installClickHook: ((Method, (thisObj: Any?) -> Boolean) -> Unit)?,
    ): Boolean {
        val firstGroup = groups.firstOrNull { it != null } ?: return false
        val itemsField = findGroupItemsArrayField(firstGroup.javaClass) ?: return false
        val itemBaseType = itemsField.type.componentType ?: return false

        // 防重复：检查所有分组是否已包含我们的条目
        for (g in groups) {
            if (g == null) continue
            val arr = runCatching { itemsField.get(g) as? Array<*> }.getOrNull() ?: continue
            for (item in arr) {
                if (item != null && (item in ownedItems || hasLabelInItem(item, ENTRY_TITLE))) {
                    // 顺带刷新右侧启用状态文字
                    updateItemStatusText(item, statusShort(ctx))
                    return true
                }
            }
        }

        // 精准定位包含「通用」的那一个 Group 以及「通用」在组内的下标
        var targetGroup: Any? = null
        var targetArr: Array<*>? = null
        var insertIndex = -1
        var templateItem: Any? = null

        for (g in groups) {
            if (g == null) continue
            val arr = runCatching { itemsField.get(g) as? Array<*> }.getOrNull() ?: continue
            for (i in arr.indices) {
                val item = arr[i] ?: continue
                if (hasLabelInItem(item, "通用") || hasLabelInItem(item, "General")) {
                    targetGroup = g
                    targetArr = arr
                    insertIndex = i + 1
                    templateItem = item
                    break
                }
            }
            if (targetGroup != null) break
        }

        // 若未按条目名搜到「通用」，回退寻找组标题为「功能」的分组插在组末
        if (targetGroup == null) {
            for (g in groups) {
                if (g == null) continue
                if (hasCharSequenceFieldValue(g, "功能")) {
                    val arr = runCatching { itemsField.get(g) as? Array<*> }.getOrNull()
                    if (!arr.isNullOrEmpty()) {
                        targetGroup = g
                        targetArr = arr
                        insertIndex = arr.size
                        templateItem = arr.lastOrNull { it != null }
                        break
                    }
                }
            }
        }

        val group = targetGroup ?: return false
        val oldArr = targetArr ?: return false
        val sample = templateItem ?: return false

        val createdItem = buildItemFromGeneralSample(
            sample = sample,
            itemBaseType = itemBaseType,
            ctx = ctx,
            loader = loader,
            installClickHook = installClickHook,
        ) ?: return false

        ownedItems.add(createdItem)

        // 构造扩容后的新数组，把「口癖设置」插在「通用」紧邻的下一位（insertIndex）
        val newArr = java.lang.reflect.Array.newInstance(itemBaseType, oldArr.size + 1)
        val safeIdx = insertIndex.coerceIn(0, oldArr.size)
        for (i in 0 until safeIdx) {
            java.lang.reflect.Array.set(newArr, i, oldArr[i])
        }
        java.lang.reflect.Array.set(newArr, safeIdx, createdItem)
        for (i in safeIdx until oldArr.size) {
            java.lang.reflect.Array.set(newArr, i + 1, oldArr[i])
        }
        itemsField.set(group, newArr)
        Log.i(TAG, "inserted '$ENTRY_TITLE' into 功能 group at index $safeIdx/${oldArr.size + 1}")
        return true
    }

    /**
     * 以真实的「通用」条目 [sample] 为蓝本构造「口癖设置」条目：
     *  - 完整遍历父类链（解决子类继承泛型 `x<L, R>` 时 `declaredFields` 找不到父类字段的问题）；
     *  - 优先寻找 QUI `Left` 密封类族中接受 `(Drawable, CharSequence)` 的兄弟类，直接传入自绘的
     *    [QqKuchiguseIconDrawable]；
     *  - 对右侧 `Right` 配置写入「已启用 / 已停用」状态，绝不污染原「通用」实例。
     */
    private fun buildItemFromGeneralSample(
        sample: Any,
        itemBaseType: Class<*>,
        ctx: Context,
        loader: ClassLoader,
        installClickHook: ((Method, (thisObj: Any?) -> Boolean) -> Unit)?,
    ): Any? {
        val iconDrawable: Drawable = QqKuchiguseIconDrawable(ctx, sizeDp = 20)
        val status = statusShort(ctx)

        // 路径 1：深拷贝「通用」配置实例并替换其标题、图标、右侧文案与点击回调（100% 类型兼容）
        val cloned = cloneAndCustomizeSample(sample, iconDrawable, status)
        if (cloned != null && itemBaseType.isAssignableFrom(cloned.javaClass)) {
            bindClickHandlers(cloned, cloned.javaClass, ctx, loader, installClickHook)
            return cloned
        }

        // 路径 2：尝试通过 SimpleItemProcessor 基类构造器创建
        val iconRes = resolveFallbackIconRes(ctx)
        var sup: Class<*>? = sample.javaClass
        while (sup != null && sup != Any::class.java) {
            if (sup.name.startsWith("com.tencent.mobileqq.setting.processor") && !Modifier.isAbstract(sup.modifiers)) {
                val proc = instantiateProcessor(sup, ctx, iconRes, status)
                if (proc != null && itemBaseType.isAssignableFrom(proc.javaClass)) {
                    bindClickHandlers(proc, sup, ctx, loader, installClickHook)
                    return proc
                }
            }
            sup = sup.superclass
        }
        return null
    }

    private fun cloneAndCustomizeSample(
        sample: Any,
        iconDrawable: Drawable,
        status: String,
    ): Any? {
        val copy = shallowClone(sample) ?: return null
        val fields = collectHierarchyFields(copy.javaClass)

        // 清空视图缓存引用，防止复用「通用」行的旧 View 引用
        for (f in fields) {
            if (View::class.java.isAssignableFrom(f.type)) {
                runCatching { f.set(copy, null) }
            } else if (WeakReference::class.java.isAssignableFrom(f.type)) {
                runCatching { f.set(copy, WeakReference<Any?>(null)) }
            } else if (f.type == Int::class.javaPrimitiveType && f.name.contains("id", ignoreCase = true)) {
                runCatching { f.setInt(copy, ENTRY_ID) }
            }
        }

        var replacedTitle = false

        // 情况 A：标题直接挂在顶层对象字段上（如 SimpleItemProcessor.title = "通用"）
        for (f in fields) {
            if (CharSequence::class.java.isAssignableFrom(f.type)) {
                val v = runCatching { f.get(copy) as? CharSequence }.getOrNull()?.toString()
                if (v == "通用" || v == "General") {
                    runCatching {
                        f.set(copy, ENTRY_TITLE)
                        replacedTitle = true
                    }
                }
            } else if (Drawable::class.java.isAssignableFrom(f.type)) {
                runCatching { f.set(copy, iconDrawable) }
            }
        }

        // 情况 B：标题挂在内部子配置对象上（如 SingleLineConfig.left.text = "通用"，或 Processor.config.left.text）
        for (f in fields) {
            if (f.type.isPrimitive || f.type == String::class.java || CharSequence::class.java.isAssignableFrom(f.type)) {
                continue
            }
            val sub = runCatching { f.get(sample) }.getOrNull() ?: continue
            val pkg = sub.javaClass.name
            if (!pkg.startsWith("com.tencent.mobileqq")) continue

            if (hasCharSequenceFieldValue(sub, "通用") || hasCharSequenceFieldValue(sub, "General")) {
                // 优先尝试构造接受 (Drawable, CharSequence) 的同族 Left 配置类（与 QWish 同款原生图标通道）
                val customDrawableLeft = tryCreateDrawableLeftSibling(sub, f.type, iconDrawable)
                if (customDrawableLeft != null) {
                    runCatching {
                        f.set(copy, customDrawableLeft)
                        replacedTitle = true
                    }
                } else {
                    val subCopy = shallowClone(sub)
                    if (subCopy != null) {
                        replaceTitleAndDrawableInObject(subCopy, iconDrawable)
                        runCatching {
                            f.set(copy, subCopy)
                            replacedTitle = true
                        }
                    }
                }
            } else if (pkg.startsWith("com.tencent.mobileqq.widget.listitem")) {
                // 可能是外层包装的 SingleLineConfig，或右侧的 Right.Arrow 配置
                if (hasLabelInItem(sub, "通用") || hasLabelInItem(sub, "General")) {
                    val nested = cloneAndCustomizeSample(sub, iconDrawable, status)
                    if (nested != null) {
                        runCatching {
                            f.set(copy, nested)
                            replacedTitle = true
                        }
                    }
                } else {
                    // 右侧 Right.Arrow：克隆一份并填入「已启用 / 已停用」副文案
                    val rightCopy = shallowClone(sub)
                    if (rightCopy != null) {
                        setFirstCharSequenceField(rightCopy, status)
                        runCatching { f.set(copy, rightCopy) }
                    }
                }
            }
        }

        return if (replacedTitle) copy else null
    }

    /**
     * 在 QUI `Left` 密封类（如 `x$b`）的所有子类中查找包含 `(Drawable, CharSequence)` 或
     * `(CharSequence, Drawable)` 构造器的实现类并实例化，使宿主直接渲染我们的自绘线稿图标。
     */
    private fun tryCreateDrawableLeftSibling(
        sampleLeft: Any,
        fieldDeclaredType: Class<*>,
        drawable: Drawable,
    ): Any? {
        val candidates = LinkedHashSet<Class<*>>()
        candidates.add(sampleLeft.javaClass)
        sampleLeft.javaClass.enclosingClass?.declaredClasses?.let { candidates.addAll(it) }
        fieldDeclaredType.declaredClasses.let { candidates.addAll(it) }

        val loader = sampleLeft.javaClass.classLoader
        val enclosingName = sampleLeft.javaClass.enclosingClass?.name ?: fieldDeclaredType.name
        if (loader != null && enclosingName.startsWith("com.tencent.mobileqq.widget.listitem")) {
            for (ch in 'a'..'k') {
                runCatching { Class.forName("$enclosingName$$ch", false, loader) }
                    .getOrNull()?.let { candidates.add(it) }
            }
        }

        for (cls in candidates) {
            if (Modifier.isAbstract(cls.modifiers) || !fieldDeclaredType.isAssignableFrom(cls)) continue
            for (ctor in cls.declaredConstructors) {
                ctor.isAccessible = true
                val p = ctor.parameterTypes
                val obj = runCatching {
                    when {
                        p.size == 2 && Drawable::class.java.isAssignableFrom(p[0]) &&
                            CharSequence::class.java.isAssignableFrom(p[1]) ->
                            ctor.newInstance(drawable, ENTRY_TITLE)

                        p.size == 2 && CharSequence::class.java.isAssignableFrom(p[0]) &&
                            Drawable::class.java.isAssignableFrom(p[1]) ->
                            ctor.newInstance(ENTRY_TITLE, drawable)

                        p.size == 3 && Drawable::class.java.isAssignableFrom(p[0]) &&
                            CharSequence::class.java.isAssignableFrom(p[1]) &&
                            p[2] == Int::class.javaPrimitiveType ->
                            ctor.newInstance(drawable, ENTRY_TITLE, 0)

                        else -> null
                    }
                }.getOrNull()
                if (obj != null) return obj
            }
        }
        return null
    }

    private fun replaceTitleAndDrawableInObject(target: Any, drawable: Drawable) {
        for (f in collectHierarchyFields(target.javaClass)) {
            if (CharSequence::class.java.isAssignableFrom(f.type)) {
                val cur = runCatching { f.get(target) as? CharSequence }.getOrNull()?.toString()
                if (cur == "通用" || cur == "General") {
                    runCatching { f.set(target, ENTRY_TITLE) }
                }
            } else if (Drawable::class.java.isAssignableFrom(f.type)) {
                runCatching { f.set(target, drawable) }
            }
        }
    }

    private fun setFirstCharSequenceField(target: Any, text: String) {
        for (f in collectHierarchyFields(target.javaClass)) {
            if (CharSequence::class.java.isAssignableFrom(f.type)) {
                runCatching { f.set(target, text) }
                return
            }
        }
    }

    private fun updateItemStatusText(item: Any, status: String) {
        for (f in collectHierarchyFields(item.javaClass)) {
            if (f.type.isPrimitive || CharSequence::class.java.isAssignableFrom(f.type)) continue
            val sub = runCatching { f.get(item) }.getOrNull() ?: continue
            if (sub.javaClass.name.startsWith("com.tencent.mobileqq.widget.listitem") &&
                !hasCharSequenceFieldValue(sub, ENTRY_TITLE)
            ) {
                setFirstCharSequenceField(sub, status)
            }
        }
    }

    private fun instantiateProcessor(
        procCls: Class<*>,
        ctx: Context,
        iconRes: Int,
        subtitle: String,
    ): Any? {
        for (ctor: Constructor<*> in procCls.declaredConstructors) {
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
     * 覆盖克隆对象及内部子配置上的所有点击回调字段（`Function0` / `Function1` / `View.OnClickListener`），
     * 并对所属类的点击方法挂按实例识别的前置拦截，确保点击「口癖设置」绝不会误跳进「通用」。
     */
    private fun bindClickHandlers(
        target: Any,
        cls: Class<*>,
        ctx: Context,
        loader: ClassLoader,
        installClickHook: ((Method, (thisObj: Any?) -> Boolean) -> Unit)?,
    ) {
        val fn0Class = runCatching { Class.forName("kotlin.jvm.functions.Function0", false, loader) }.getOrNull()
        val fn1Class = runCatching { Class.forName("kotlin.jvm.functions.Function1", false, loader) }.getOrNull()

        val fn0Proxy = fn0Class?.let { fnCls ->
            Proxy.newProxyInstance(loader, arrayOf(fnCls)) { _, method, _ ->
                if (method.name == "invoke") openSettingsSafely(ctx)
                null
            }
        }
        val fn1Proxy = fn1Class?.let { fnCls ->
            Proxy.newProxyInstance(loader, arrayOf(fnCls)) { _, method, args ->
                if (method.name == "invoke") {
                    val vCtx = (args?.firstOrNull() as? View)?.context ?: ctx
                    openSettingsSafely(vCtx)
                }
                null
            }
        }
        val viewClick = View.OnClickListener { v -> openSettingsSafely(v?.context ?: ctx) }

        fun overwriteCallbacksOn(obj: Any) {
            val objFields = collectHierarchyFields(obj.javaClass)
            for (f in objFields) {
                when {
                    fn0Class != null && f.type == fn0Class && fn0Proxy != null ->
                        runCatching { f.set(obj, fn0Proxy) }
                    fn1Class != null && f.type == fn1Class && fn1Proxy != null ->
                        runCatching { f.set(obj, fn1Proxy) }
                    View.OnClickListener::class.java.isAssignableFrom(f.type) ->
                        runCatching { f.set(obj, viewClick) }
                }
            }
            for (m in Reflect.instanceMethods(obj.javaClass)) {
                if (m.parameterTypes.size == 1 && m.returnType == Void.TYPE) {
                    val p0 = m.parameterTypes[0]
                    if (fn0Class != null && p0 == fn0Class && fn0Proxy != null) {
                        runCatching { m.isAccessible = true; m.invoke(obj, fn0Proxy) }
                    } else if (p0 == View.OnClickListener::class.java) {
                        runCatching { m.isAccessible = true; m.invoke(obj, viewClick) }
                    }
                }
            }
        }

        overwriteCallbacksOn(target)
        // 若顶层是 Processor 且内部持有 listitem 子配置，同步覆盖子配置上的回调
        for (f in collectHierarchyFields(cls)) {
            if (f.type.isPrimitive) continue
            val sub = runCatching { f.get(target) }.getOrNull() ?: continue
            if (sub.javaClass.name.startsWith("com.tencent.mobileqq.widget.listitem")) {
                ownedItems.add(sub)
                overwriteCallbacksOn(sub)
            }
        }

        if (installClickHook != null) {
            var k: Class<*>? = cls
            while (k != null && k != Any::class.java && k.name.startsWith("com.tencent.mobileqq")) {
                if (hookedClickClasses.add(k)) {
                    for (m in k.declaredMethods) {
                        if (Modifier.isStatic(m.modifiers) || Modifier.isAbstract(m.modifiers) || m.isSynthetic) continue
                        val p = m.parameterTypes
                        val mayHandleClick = m.returnType == Void.TYPE && (
                            p.isEmpty() ||
                                (p.size == 1 && (p[0] == View::class.java || Context::class.java.isAssignableFrom(p[0])))
                            ) && !m.name.startsWith("onDestroy") && !m.name.startsWith("onCreate") &&
                            !m.name.startsWith("onResume") && !m.name.startsWith("onPause")
                        if (mayHandleClick) {
                            runCatching {
                                m.isAccessible = true
                                installClickHook(m) { thisObj ->
                                    if (thisObj != null && thisObj in ownedItems) {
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
                k = k.superclass
            }
        }
    }

    // -------------------------------------------------------------------------
    // Live Adapter Recovery & Rendered Row Icon/Status Enhancement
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

    private fun syncAndEnhanceSettingsScreen(activity: Activity, decor: ViewGroup) {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: decor
        val recycler = findViewByClassHint(content, "RecyclerView") as? ViewGroup

        if (recycler != null) {
            // 1) 若冷启动阶段 Adapter 数据先于后台 hook 生成，直接从存活的 Adapter 中取 Group 列表补注入
            tryInjectViaLiveAdapter(recycler, activity)

            // 2) 为滚动上屏的「口癖设置」原生行绑定自绘线稿图标、最新启用状态与点击事件
            enhanceRenderedRowInTree(recycler, activity)
            if (decor.findViewWithTag<View>(DECOR_WATCHER_TAG) == null) {
                val marker = View(activity).apply {
                    tag = DECOR_WATCHER_TAG
                    visibility = View.GONE
                }
                decor.addView(marker, 0, 0)
                val listener = ViewTreeObserver.OnGlobalLayoutListener {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        enhanceRenderedRowInTree(recycler, activity)
                    }
                }
                recycler.viewTreeObserver.addOnGlobalLayoutListener(listener)
            }
            return
        }

        // 3) 极老版本 QQSettingSettingActivity（ScrollView -> LinearLayout）兜底：同样插在「通用」正下方
        val scrollLinear = findScrollLinearContainer(content) ?: return
        val existing = scrollLinear.findViewWithTag<View>(LEGACY_ROW_TAG)
        if (existing != null) {
            existing.findViewWithTag<TextView>("status")?.text = statusShort(activity)
            return
        }
        var insertAt = scrollLinear.childCount
        for (i in 0 until scrollLinear.childCount) {
            if (hasTextInView(scrollLinear.getChildAt(i), "通用")) {
                insertAt = i + 1
                break
            }
        }
        scrollLinear.addView(buildLegacyGeneralBelowRow(activity), insertAt)
    }

    private fun tryInjectViaLiveAdapter(recycler: ViewGroup, activity: Activity) {
        val getAdapter = Reflect.instanceMethods(recycler.javaClass)
            .firstOrNull { it.name == "getAdapter" && it.parameterTypes.isEmpty() }
            ?: return
        val rootAdapter = runCatching { getAdapter.apply { isAccessible = true }.invoke(recycler) }.getOrNull() ?: return
        val adapters = ArrayList<Any>(4)
        adapters.add(rootAdapter)
        // 兼容 ConcatAdapter 包裹子 Adapter 的情况
        for (m in Reflect.instanceMethods(rootAdapter.javaClass)) {
            if (m.parameterTypes.isEmpty() && List::class.java.isAssignableFrom(m.returnType)) {
                val sub = runCatching { m.apply { isAccessible = true }.invoke(rootAdapter) as? List<*> }.getOrNull()
                sub?.filterNotNull()?.forEach { if (it.javaClass.name.contains("Adapter")) adapters.add(it) }
            }
        }

        val loader = activity.classLoader ?: return
        for (adapter in adapters) {
            for (f in collectHierarchyFields(adapter.javaClass)) {
                val raw = runCatching { f.get(adapter) }.getOrNull() ?: continue
                val injected = when (raw) {
                    is List<*> -> if (looksLikeMainSettingsGroups(raw)) {
                        injectIntoFunctionalGroup(raw, activity, loader, null)
                    } else false
                    is Array<*> -> {
                        val list = raw.toList()
                        if (looksLikeMainSettingsGroups(list)) {
                            injectIntoFunctionalGroup(list, activity, loader, null)
                        } else false
                    }
                    else -> false
                }
                if (injected) {
                    Reflect.instanceMethods(adapter.javaClass)
                        .firstOrNull { it.name == "notifyDataSetChanged" && it.parameterTypes.isEmpty() }
                        ?.let { runCatching { it.apply { isAccessible = true }.invoke(adapter) } }
                    return
                }
            }
        }
    }

    /**
     * 在已渲染的视图树中找到标题为 [ENTRY_TITLE] 的列表项容器：
     *  - 将左侧图标替换/确认为 [QqKuchiguseIconDrawable]（20dp 单色圆角线稿，与「通用」完全一致）；
     *  - 刷新右侧「已启用 / 已停用」文字；
     *  - 直接在行容器上兜底绑定 `OnClickListener`。
     */
    private fun enhanceRenderedRowInTree(root: View, activity: Activity) {
        val titleTv = findExactTextView(root, ENTRY_TITLE) ?: return
        // 向上寻找整行容器（QUIListItem 单行高度通常在 44dp~68dp 之间且宽度接近父容器）
        var rowView: ViewGroup? = null
        var p = titleTv.parent
        var depth = 0
        while (p is ViewGroup && p !== root && depth < 5) {
            if (p.isClickable || p.javaClass.name.contains("ListItem", ignoreCase = true)) {
                rowView = p
                break
            }
            if (rowView == null && p.childCount >= 2) {
                rowView = p
            }
            p = p.parent
            depth++
        }
        val row = rowView ?: (titleTv.parent as? ViewGroup) ?: return

        // 挂载我们的自绘 QQ 线稿风图标（仅首次或被 RecyclerView 回收重绑后替换）
        val leftIv = findFirstImageViewBeforeText(row, titleTv)
        if (leftIv != null && leftIv.drawable !is QqKuchiguseIconDrawable) {
            leftIv.visibility = View.VISIBLE
            leftIv.setImageDrawable(QqKuchiguseIconDrawable(activity, sizeDp = 20))
        }

        // 同步右侧副文案（返回设置页时即时反映总开关最新状态）
        val status = statusShort(activity)
        updateStatusTextViewInRow(row, titleTv, status)

        // 视图层直接兜底点击打开设置页
        row.isClickable = true
        row.setOnClickListener { openSettingsSafely(activity) }
    }

    private fun findExactTextView(v: View, text: String): TextView? {
        if (v is TextView && v.text?.toString() == text) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                findExactTextView(v.getChildAt(i), text)?.let { return it }
            }
        }
        return null
    }

    private fun findFirstImageViewBeforeText(row: ViewGroup, titleTv: TextView): ImageView? {
        val allImages = ArrayList<ImageView>(3)
        fun collect(v: View) {
            if (v is ImageView) {
                allImages.add(v)
            } else if (v is ViewGroup) {
                for (i in 0 until v.childCount) collect(v.getChildAt(i))
            }
        }
        collect(row)
        // 左侧功能图标位于标题左侧（x 较小，排除最右侧的 `>` 箭头 ImageView）
        return allImages.firstOrNull { iv ->
            iv.width <= (36 * row.resources.displayMetrics.density).toInt() || iv.left <= titleTv.left
        }
    }

    private fun updateStatusTextViewInRow(row: ViewGroup, titleTv: TextView, status: String) {
        fun walk(v: View) {
            if (v is TextView && v !== titleTv) {
                val cur = v.text?.toString().orEmpty()
                if (cur == "已启用" || cur == "已停用" || cur.isEmpty()) {
                    if (cur != status) v.text = status
                }
            } else if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(row)
    }

    // -------------------------------------------------------------------------
    // Reflection & Fallback Helpers
    // -------------------------------------------------------------------------

    private fun findGroupItemsArrayField(groupClass: Class<*>): Field? {
        for (f in collectHierarchyFields(groupClass)) {
            if (!f.type.isArray) continue
            val comp = f.type.componentType ?: continue
            if (comp.isPrimitive || comp == String::class.java || comp == CharSequence::class.java) continue
            return f
        }
        return null
    }

    private fun collectHierarchyFields(startClass: Class<*>): List<Field> {
        val out = ArrayList<Field>(12)
        var c: Class<*>? = startClass
        while (c != null && c != Any::class.java) {
            for (f in c.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                f.isAccessible = true
                out.add(f)
            }
            c = c.superclass
        }
        return out
    }

    private fun shallowClone(src: Any): Any? {
        val u = unsafeObj ?: return null
        val alloc = unsafeAllocMethod ?: return null
        return runCatching {
            val copy = alloc.invoke(u, src.javaClass) ?: return null
            for (f in collectHierarchyFields(src.javaClass)) {
                f.set(copy, f.get(src))
            }
            copy
        }.getOrNull()
    }

    private fun hasLabelInItem(item: Any, target: String, depth: Int = 0): Boolean {
        if (depth > 2) return false
        for (f in collectHierarchyFields(item.javaClass)) {
            if (CharSequence::class.java.isAssignableFrom(f.type)) {
                val s = runCatching { f.get(item) as? CharSequence }.getOrNull()?.toString()
                if (s == target) return true
            } else if (!f.type.isPrimitive && f.type.name.startsWith("com.tencent.mobileqq")) {
                val sub = runCatching { f.get(item) }.getOrNull() ?: continue
                if (hasLabelInItem(sub, target, depth + 1)) return true
            }
        }
        return false
    }

    private fun hasCharSequenceFieldValue(obj: Any, expected: String): Boolean {
        for (f in collectHierarchyFields(obj.javaClass)) {
            if (CharSequence::class.java.isAssignableFrom(f.type)) {
                val v = runCatching { f.get(obj) as? CharSequence }.getOrNull()?.toString()
                if (v == expected) return true
            }
        }
        return false
    }

    private fun resolveFallbackIconRes(ctx: Context): Int {
        for (name in arrayOf("qui_tuning", "qui_setting", "skin_setting_icon")) {
            val id = runCatching {
                ctx.resources.getIdentifier(name, "drawable", ConfigBridge.HOST_PACKAGE)
            }.getOrDefault(0)
            if (id != 0) return id
        }
        return android.R.drawable.ic_menu_manage
    }

    private fun hasTextInView(v: View, target: String): Boolean {
        if (v is TextView && v.text?.toString() == target) return true
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                if (hasTextInView(v.getChildAt(i), target)) return true
            }
        }
        return false
    }

    private fun findScrollLinearContainer(v: View): LinearLayout? {
        if (v is ScrollView && v.childCount > 0) {
            val child = v.getChildAt(0)
            if (child is LinearLayout && child.orientation == LinearLayout.VERTICAL) return child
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

    /** 仅用于极老版本 `ScrollView -> LinearLayout` 的同款单行条目。 */
    private fun buildLegacyGeneralBelowRow(context: Context): View {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val isNight = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val bg = if (isNight) 0xFF1C1C1E.toInt() else Color.WHITE
        val pressed = if (isNight) 0xFF2C2C2E.toInt() else 0xFFECEEF2.toInt()
        val fg = if (isNight) 0xFFF0F0F2.toInt() else 0xFF1A1A1A.toInt()
        val sub = if (isNight) 0xFF8E8E93.toInt() else 0xFF8C8C93.toInt()

        return LinearLayout(context).apply {
            tag = LEGACY_ROW_TAG
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { setColor(pressed) })
                addState(intArrayOf(), GradientDrawable().apply { setColor(bg) })
            }
            setOnClickListener { openSettingsSafely(context) }

            addView(ImageView(context).apply {
                setImageDrawable(QqKuchiguseIconDrawable(context, 20))
            }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(12) })

            addView(TextView(context).apply {
                text = ENTRY_TITLE
                textSize = 16f
                setTextColor(fg)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            addView(TextView(context).apply {
                tag = "status"
                text = statusShort(context)
                textSize = 14f
                setTextColor(sub)
                setPadding(0, 0, dp(6), 0)
            })
            addView(TextView(context).apply {
                text = "›"
                textSize = 18f
                setTextColor(sub)
            })
        }
    }
}
