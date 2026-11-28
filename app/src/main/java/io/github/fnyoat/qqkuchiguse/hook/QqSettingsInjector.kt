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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.github.fnyoat.qqkuchiguse.ActProxy
import io.github.fnyoat.qqkuchiguse.config.ConfigBridge
import io.github.fnyoat.qqkuchiguse.ui.QqKuchiguseIconDrawable
import io.github.fnyoat.qqkuchiguse.ui.QuiChevronDrawable
import java.lang.ref.WeakReference
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Member
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.roundToInt

/**
 * 将「口癖设置」原生嵌入到 QQ「设置 → 功能 → 通用」正下方，并挂载 QQ 原生线稿风图标。
 *
 * 兼容要点：
 *  1. `Group` 内部子项既可能是 `Array`（`BaseConfig[]`）也可能是 `List`（`ArrayList` / `Arrays$ArrayList`），
 *     通过 [GroupItemsAccessor] 按运行时真实字段值动态适配读写；
 *  2. QQ 原生「通用」「功能」文本既可能是 `CharSequence` 字段，也可能是 `0x7f......` 的 `R.string` 整型资源 ID，
 *     或包在 `kotlin.Lazy` / 泛型擦除后的 `Object` 字段里，统一按运行时对象与 `Resources.getString` 联合识别；
 *  3. 收集整个设置页所有存活条目（含其它模块如 QWish 构造出的 `Left(Drawable, CharSequence)` 实例）的具体类，
 *     即使 R8 将内部类拍平混淆也能直接定位 `(Drawable, CharSequence)` 构造器；
 *  4. 若极端情况下数据层均未命中，在视图渲染完成后定位屏幕上的「通用」行或列表容器做视图级保底，绝不失联。
 */
object QqSettingsInjector {

    private const val TAG = "KuchiguseSettingHook"

    private val CONFIG_PROVIDERS = arrayOf(
        "com.tencent.mobileqq.setting.main.NewSettingConfigProvider",
        "com.tencent.mobileqq.setting.main.MainSettingConfigProvider",
        "com.tencent.mobileqq.setting.main.MainSettingFragment",
    )
    private const val QUI_LIST_ADAPTER = "com.tencent.mobileqq.widget.listitem.QUIListItemAdapter"
    private const val QQ_SETTING_ACTIVITY = "com.tencent.mobileqq.activity.QQSettingSettingActivity"

    const val ENTRY_TITLE = "口癖设置"
    private const val ENTRY_ID = 0x714B4347 // "qKCG"
    private const val FALLBACK_VIEW_TAG = "io.github.fnyoat.qqkuchiguse.fallback_entry_view"
    private const val DECOR_WATCHER_TAG = "io.github.fnyoat.qqkuchiguse.decor_watcher_installed"

    private val ownedItems = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Any, Boolean>()),
    )
    private val hookedClickClasses = Collections.synchronizedSet(HashSet<Class<*>>())

    @Volatile
    private var lastLaunchUptime = 0L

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

    /** 统一封装 `Group` 内部子项集合（兼容 `T[]` 数组字段与 `List` / `ArrayList` 字段）。 */
    private interface GroupItemsAccessor {
        val elementBaseType: Class<*>
        fun read(group: Any): List<Any?>
        fun write(group: Any, newItems: List<Any?>): Boolean
    }

    fun findConfigProviderMethods(loader: ClassLoader): List<Method> {
        val candidateClasses = LinkedHashSet<Class<*>>()
        for (clsName in CONFIG_PROVIDERS) {
            runCatching { Class.forName(clsName, false, loader) }.getOrNull()?.let { cls ->
                candidateClasses.add(cls)
                // 沿 MainSettingFragment 继承链与成员变量自动发现可能被 R8 混淆改名的 ConfigProvider 类
                var sup = cls.superclass
                while (sup != null && sup.name.startsWith("com.tencent.mobileqq.setting")) {
                    candidateClasses.add(sup)
                    sup = sup.superclass
                }
                for (f in collectHierarchyFields(cls)) {
                    if (f.type.name.startsWith("com.tencent.mobileqq.setting.")) {
                        candidateClasses.add(f.type)
                    }
                }
            }
        }
        // 扫描 setting.main 包下常见的单字母混淆类（如 QQ 9.2.30+ NewSettingConfigProvider 被混淆为 b）
        for (ch in 'a'..'z') {
            runCatching {
                Class.forName("com.tencent.mobileqq.setting.main.$ch", false, loader)
            }.getOrNull()?.let { cls ->
                if (!View::class.java.isAssignableFrom(cls)) {
                    candidateClasses.add(cls)
                }
            }
        }

        val methods = ArrayList<Method>(12)
        val seen = HashSet<Method>()
        for (cls in candidateClasses) {
            for (m in cls.declaredMethods) {
                if (Modifier.isAbstract(m.modifiers) || m.isSynthetic || m.isBridge) continue
                val ret = m.returnType
                val returnsList = List::class.java.isAssignableFrom(ret)
                val returnsArray = ret.isArray && !(ret.componentType?.isPrimitive ?: true) &&
                    ret.componentType != String::class.java
                if ((returnsList || returnsArray) && seen.add(m)) {
                    m.isAccessible = true
                    methods.add(m)
                }
            }
        }
        return methods
    }

    fun findQuiAdapterTargets(loader: ClassLoader): List<Member> {
        val out = ArrayList<Member>(12)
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
        val seenMethods = HashSet<Method>()
        var cur: Class<*>? = cls
        while (cur != null && cur != Any::class.java &&
            (cur.name.startsWith("com.tencent.") || cur.name.startsWith("androidx.recyclerview."))
        ) {
            for (m in cur.declaredMethods) {
                if (Modifier.isAbstract(m.modifiers) || m.isSynthetic || m.isBridge) continue
                if (m.parameterTypes.any { isGroupCollectionType(it) } && seenMethods.add(m)) {
                    m.isAccessible = true
                    out.add(m)
                }
            }
            cur = cur.superclass
        }
        return out
    }

    private fun isGroupCollectionType(type: Class<*>): Boolean {
        if (List::class.java.isAssignableFrom(type) || Collection::class.java.isAssignableFrom(type)) return true
        if (type.isArray) {
            val comp = type.componentType ?: return false
            return !comp.isPrimitive && comp != String::class.java && comp != Any::class.java
        }
        return false
    }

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
                    if (looksLikeMainSettingsGroups(originalResult, ctx)) {
                        injectIntoFunctionalGroup(originalResult, ctx, loader, installClickHook)
                    }
                    originalResult
                }
                is Array<*> -> {
                    val list = originalResult.toList()
                    if (looksLikeMainSettingsGroups(list, ctx)) {
                        injectIntoFunctionalGroup(list, ctx, loader, installClickHook)
                    }
                    originalResult
                }
                else -> originalResult
            }
        } catch (t: Throwable) {
            Log.w(TAG, "onConfigProviderBuilt error: ${t.message}")
            originalResult
        }
    }

    fun onQuiAdapterGroupsPassed(
        args: Array<out Any?>,
        loader: ClassLoader,
        installClickHook: ((Method, (thisObj: Any?) -> Boolean) -> Unit)? = null,
    ) {
        val ctx = resolveContext(null, args) ?: return
        for (arg in args) {
            when (arg) {
                is List<*> -> if (looksLikeMainSettingsGroups(arg, ctx)) {
                    runCatching { injectIntoFunctionalGroup(arg, ctx, loader, installClickHook) }
                        .onFailure { Log.w(TAG, "adapter List inject failed: ${it.message}") }
                }
                is Array<*> -> {
                    val list = arg.toList()
                    if (looksLikeMainSettingsGroups(list, ctx)) {
                        runCatching { injectIntoFunctionalGroup(list, ctx, loader, installClickHook) }
                            .onFailure { Log.w(TAG, "adapter Array inject failed: ${it.message}") }
                    }
                }
            }
        }
    }

    fun onHostActivityResumed(activity: Activity) {
        if (!isQqMainSettingsActivity(activity)) return
        val decor = runCatching { activity.window?.decorView as? ViewGroup }.getOrNull() ?: return
        decor.post {
            if (activity.isFinishing || activity.isDestroyed) return@post
            runCatching { syncAndEnhanceSettingsScreen(activity, decor) }
                .onFailure { Log.w(TAG, "syncAndEnhanceSettingsScreen failed: ${it.message}") }
        }
        // 多阶段延迟检查：覆盖 Fragment 协程异步拉取 ConfigProvider 的场景，先尝试存活 Adapter 注入再走视图级保底
        for (delayMs in longArrayOf(180L, 480L)) {
            decor.postDelayed({
                if (!activity.isFinishing && !activity.isDestroyed) {
                    runCatching { syncAndEnhanceSettingsScreen(activity, decor) }
                    runCatching { ensureFallbackIfStillMissing(activity, decor) }
                        .onFailure { Log.w(TAG, "ensureFallbackIfStillMissing failed: ${it.message}") }
                }
            }, delayMs)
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
            if (a != null && a.javaClass.name.contains("Fragment")) {
                val m = Reflect.instanceMethods(a.javaClass)
                    .firstOrNull { (it.name == "getContext" || it.name == "getActivity") && it.parameterTypes.isEmpty() }
                val c = m?.let { runCatching { it.apply { isAccessible = true }.invoke(a) as? Context }.getOrNull() }
                if (c != null) return c
            }
        }
        if (thisObj != null) {
            if (thisObj is Context) return thisObj
            for (f in collectHierarchyFields(thisObj.javaClass)) {
                val v = runCatching { f.get(thisObj) }.getOrNull() ?: continue
                if (v is Context) return v
            }
        }
        return Reflect.currentActivity() ?: KuchiguseCore.app()
    }

    // -------------------------------------------------------------------------
    // Dynamic Group Accessor (Supports BOTH Array Fields and List/ArrayList Fields)
    // -------------------------------------------------------------------------

    private fun findGroupItemsAccessor(groups: List<*>): GroupItemsAccessor? {
        val nonNullGroups = groups.filterNotNull()
        val first = nonNullGroups.firstOrNull() ?: return null
        val fields = collectHierarchyFields(first.javaClass)

        for (f in fields) {
            for (g in nonNullGroups) {
                val v = runCatching { f.get(g) }.getOrNull() ?: continue
                if (v is Array<*>) {
                    val sample = v.firstOrNull { it != null } ?: continue
                    if (isLikelySettingItemObject(sample)) {
                        val compType = f.type.componentType?.takeIf { !it.isPrimitive } ?: sample.javaClass.superclass ?: Any::class.java
                        return object : GroupItemsAccessor {
                            override val elementBaseType: Class<*> = compType
                            override fun read(group: Any): List<Any?> =
                                (runCatching { f.get(group) as? Array<*> }.getOrNull())?.toList() ?: emptyList()

                            override fun write(group: Any, newItems: List<Any?>): Boolean = runCatching {
                                val arr = java.lang.reflect.Array.newInstance(compType, newItems.size)
                                for (i in newItems.indices) {
                                    java.lang.reflect.Array.set(arr, i, newItems[i])
                                }
                                f.set(group, arr)
                                true
                            }.getOrDefault(false)
                        }
                    }
                } else if (v is List<*>) {
                    val sample = v.firstOrNull { it != null } ?: continue
                    if (isLikelySettingItemObject(sample)) {
                        return object : GroupItemsAccessor {
                            override val elementBaseType: Class<*> = Any::class.java
                            override fun read(group: Any): List<Any?> =
                                (runCatching { f.get(group) as? List<*> }.getOrNull()) ?: emptyList()

                            override fun write(group: Any, newItems: List<Any?>): Boolean = runCatching {
                                if (f.type.isAssignableFrom(ArrayList::class.java)) {
                                    f.set(group, ArrayList(newItems))
                                    true
                                } else {
                                    @Suppress("UNCHECKED_CAST")
                                    val mutable = f.get(group) as? MutableList<Any?> ?: return@runCatching false
                                    mutable.clear()
                                    mutable.addAll(newItems)
                                    true
                                }
                            }.getOrElse {
                                runCatching {
                                    @Suppress("UNCHECKED_CAST")
                                    val mutable = f.get(group) as? MutableList<Any?> ?: return@runCatching false
                                    mutable.clear()
                                    mutable.addAll(newItems)
                                    true
                                }.getOrDefault(false)
                            }
                        }
                    }
                }
            }
        }
        return null
    }

    private fun isLikelySettingItemObject(obj: Any): Boolean {
        val name = obj.javaClass.name
        return name.startsWith("com.tencent.") || (!obj.javaClass.isPrimitive && obj !is CharSequence && obj !is Number)
    }

    // -------------------------------------------------------------------------
    // Core Injection: Insert Right Below「通用」Inside「功能」Group
    // -------------------------------------------------------------------------

    private fun looksLikeMainSettingsGroups(groups: List<*>, ctx: Context): Boolean {
        if (groups.isEmpty()) return false
        val accessor = findGroupItemsAccessor(groups) ?: return false
        var hasGeneral = false
        var hasCompanion = false
        for (g in groups) {
            if (g == null) continue
            // QQNT NewSettingConfigProvider / setting.main.b 返回的 ItemProcessorGroup 直接持有组标题 "功能" / "隐私"
            if (hasLabelDeep(g, ctx, "功能", maxDepth = 1) || hasLabelDeep(g, ctx, "隐私", maxDepth = 1)) {
                return true
            }
            for (item in accessor.read(g)) {
                if (item == null) continue
                val clsName = item.javaClass.name
                if (clsName.startsWith("com.tencent.mobileqq.setting.main.processor.")) {
                    return true
                }
                if (hasLabelDeep(item, ctx, "通用") || hasLabelDeep(item, ctx, "General")) hasGeneral = true
                if (hasLabelDeep(item, ctx, "消息通知") || hasLabelDeep(item, ctx, "隐私设置") ||
                    hasLabelDeep(item, ctx, "账号与安全") || hasLabelDeep(item, ctx, "模式选择")
                ) {
                    hasCompanion = true
                }
                if (hasGeneral && hasCompanion) return true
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
        val accessor = findGroupItemsAccessor(groups) ?: run {
            Log.w(TAG, "injectIntoFunctionalGroup: GroupItemsAccessor not found on ${groups.firstOrNull()?.javaClass?.name}")
            return false
        }

        val allItemsAcrossGroups = ArrayList<Any>(24)
        for (g in groups) {
            if (g == null) continue
            for (item in accessor.read(g)) {
                if (item == null) continue
                allItemsAcrossGroups.add(item)
                if (item in ownedItems || hasLabelDeep(item, ctx, ENTRY_TITLE)) {
                    updateItemStatusText(item, statusShort(ctx))
                    return true
                }
            }
        }

        // 1) 优先定位组标题为「功能」的 Group，插入到该分组的最底部（即「通用」正下方）
        var targetGroup: Any? = null
        var targetItems: List<Any?>? = null
        var insertIndex = -1
        var templateItem: Any? = null

        for (g in groups) {
            if (g == null) continue
            if (hasLabelDeep(g, ctx, "功能", maxDepth = 1)) {
                val items = accessor.read(g)
                if (items.isNotEmpty()) {
                    targetGroup = g
                    targetItems = items
                    // 若组内能直接认出「通用」则插在其后，否则直接放在「功能」组最末尾
                    var genIdx = -1
                    for (i in items.indices) {
                        val it = items[i] ?: continue
                        val sn = it.javaClass.simpleName
                        if (hasLabelDeep(it, ctx, "通用") || sn.contains("General", ignoreCase = true) ||
                            sn.contains("Common", ignoreCase = true)
                        ) {
                            genIdx = i
                            templateItem = it
                            break
                        }
                    }
                    insertIndex = if (genIdx >= 0) genIdx + 1 else items.size
                    if (templateItem == null) templateItem = items.lastOrNull { it != null }
                    break
                }
            }
        }

        // 2) 若组标题未直接命中「功能」，按条目文本或 Processor 类名定位包含「通用 / 消息通知」的分组
        if (targetGroup == null) {
            for (g in groups) {
                if (g == null) continue
                val items = accessor.read(g)
                for (i in items.indices) {
                    val item = items[i] ?: continue
                    val sn = item.javaClass.simpleName
                    if (hasLabelDeep(item, ctx, "通用") || hasLabelDeep(item, ctx, "General") ||
                        sn.contains("General", ignoreCase = true)
                    ) {
                        targetGroup = g
                        targetItems = items
                        insertIndex = i + 1
                        templateItem = item
                        break
                    }
                }
                if (targetGroup != null) break
            }
        }

        val group = targetGroup ?: return false
        val oldList = targetItems ?: return false
        val sample = templateItem ?: return false

        val createdItem = buildItemFromGeneralSample(
            sample = sample,
            allLiveItems = allItemsAcrossGroups,
            itemBaseType = accessor.elementBaseType,
            ctx = ctx,
            loader = loader,
            installClickHook = installClickHook,
        ) ?: run {
            Log.w(TAG, "buildItemFromGeneralSample returned null for sample=${sample.javaClass.name}")
            return false
        }

        val newList = ArrayList<Any?>(oldList.size + 1)
        val safeIdx = insertIndex.coerceIn(0, oldList.size)
        newList.addAll(oldList.subList(0, safeIdx))
        newList.add(createdItem)
        newList.addAll(oldList.subList(safeIdx, oldList.size))

        val ok = accessor.write(group, newList)
        if (ok) {
            ownedItems.add(createdItem)
        }
        Log.i(TAG, "inserted '$ENTRY_TITLE' at bottom of 功能 group (index=$safeIdx/${oldList.size}, ok=$ok, item=${createdItem.javaClass.name})")
        return ok
    }

    private fun buildItemFromGeneralSample(
        sample: Any,
        allLiveItems: List<Any>,
        itemBaseType: Class<*>,
        ctx: Context,
        loader: ClassLoader,
        installClickHook: ((Method, (thisObj: Any?) -> Boolean) -> Unit)?,
    ): Any? {
        val iconDrawable: Drawable = QqKuchiguseIconDrawable(ctx, sizeDp = 20)
        val iconRes = resolveFallbackIconRes(ctx)
        val status = statusShort(ctx)

        // 1) 若当前处于 ConfigProvider 的 ItemProcessor 阶段（sample 是 AbstractItemProcessor 子类，无明文字段），
        //    直接定位同继承体系下的原生 SimpleItemProcessor 构造标准条目并绑定点击回调！
        val nativeProcessor = tryBuildNativeSimpleItemProcessor(
            sampleProcessor = sample,
            allLiveItems = allLiveItems,
            itemBaseType = itemBaseType,
            ctx = ctx,
            iconRes = iconRes,
            loader = loader,
            installClickHook = installClickHook,
        )
        if (nativeProcessor != null) {
            return nativeProcessor
        }

        // 2) 若当前处于 QUIListItemAdapter 的 SingleLineConfig 阶段，克隆「通用」配置并替换为自绘图标与标题
        val liveSubClasses = collectLiveSubClasses(allLiveItems)
        val cloned = cloneAndCustomizeSample(
            sample = sample,
            ctx = ctx,
            iconDrawable = iconDrawable,
            iconRes = iconRes,
            status = status,
            liveSubClasses = liveSubClasses,
            loader = loader,
        )
        if (cloned != null && (itemBaseType == Any::class.java || itemBaseType.isAssignableFrom(cloned.javaClass))) {
            bindClickHandlers(cloned, cloned.javaClass, ctx, loader, installClickHook)
            return cloned
        }
        return null
    }

    /**
     * 针对 QQ 8.9.70 ~ 9.3.x+ 的 `MainSettingConfigProvider` / `NewSettingConfigProvider`（含混淆后的 `setting.main.b`）：
     *  1. 从存活条目或 `AccountSecurityItemProcessor` 取得抽象基类 `kAbstractItemProcessor`；
     *  2. 在存活条目类及同包（如 `com.tencent.mobileqq.setting.processor.a..z` 或重打包包名）中定位唯一的
     *     `SimpleItemProcessor`（构造器为 `(Context, int, CharSequence, int[, String])`，且含 `(Function0) -> void` 点击方法）；
     *  3. 构造原生条目实例并通过 `Function0<Unit>` 动态代理绑定点击（妥善处理 `equals`/`hashCode`/`toString` 防止拆箱 NPE）。
     */
    private fun tryBuildNativeSimpleItemProcessor(
        sampleProcessor: Any,
        allLiveItems: List<Any>,
        itemBaseType: Class<*>,
        ctx: Context,
        iconRes: Int,
        loader: ClassLoader,
        installClickHook: ((Method, (thisObj: Any?) -> Boolean) -> Unit)?,
    ): Any? {
        var abstractBase: Class<*>? = null
        for (known in arrayOf(
            "com.tencent.mobileqq.setting.main.processor.AccountSecurityItemProcessor",
            "com.tencent.mobileqq.setting.main.processor.AboutItemProcessor",
        )) {
            val k = runCatching { Class.forName(known, false, loader) }.getOrNull()
            if (k?.superclass != null && k.superclass != Any::class.java) {
                abstractBase = k.superclass
                break
            }
        }
        if (abstractBase == null) {
            val sup = sampleProcessor.javaClass.superclass
            if (sup != null && sup != Any::class.java && sup.name.startsWith("com.tencent.")) {
                abstractBase = sup
            }
        }
        val baseCls = abstractBase ?: return null
        if (itemBaseType != Any::class.java && !itemBaseType.isAssignableFrom(baseCls)) return null

        val candidateClasses = LinkedHashSet<Class<*>>()
        for (live in allLiveItems) {
            if (live.javaClass.superclass == baseCls) {
                candidateClasses.add(live.javaClass)
            }
        }
        val pkgNames = LinkedHashSet<String>()
        baseCls.name.substringBeforeLast('.', "").takeIf { it.isNotEmpty() }?.let { pkgNames.add(it) }
        pkgNames.add("com.tencent.mobileqq.setting.processor")

        for (pkg in pkgNames) {
            runCatching { Class.forName("$pkg.SimpleItemProcessor", false, loader) }.getOrNull()?.let {
                if (it.superclass == baseCls) candidateClasses.add(it)
            }
            for (ch in 'a'..'z') {
                runCatching { Class.forName("$pkg.$ch", false, loader) }.getOrNull()?.let {
                    if (it.superclass == baseCls) candidateClasses.add(it)
                }
            }
            for (c1 in 'a'..'c') {
                for (c2 in 'a'..'z') {
                    runCatching { Class.forName("$pkg.$c1$c2", false, loader) }.getOrNull()?.let {
                        if (it.superclass == baseCls) candidateClasses.add(it)
                    }
                }
            }
        }

        for (cls in candidateClasses) {
            if (Modifier.isAbstract(cls.modifiers)) continue
            val ctor5 = runCatching {
                cls.getDeclaredConstructor(
                    Context::class.java,
                    Int::class.javaPrimitiveType,
                    CharSequence::class.java,
                    Int::class.javaPrimitiveType,
                    String::class.java,
                )
            }.getOrNull()
            val ctor4 = if (ctor5 == null) {
                runCatching {
                    cls.getDeclaredConstructor(
                        Context::class.java,
                        Int::class.javaPrimitiveType,
                        CharSequence::class.java,
                        Int::class.javaPrimitiveType,
                    )
                }.getOrNull()
            } else {
                null
            }
            if (ctor5 == null && ctor4 == null) continue

            val fn0Methods = cls.declaredMethods.filter { m ->
                m.returnType == Void.TYPE &&
                    m.parameterTypes.size == 1 &&
                    m.parameterTypes[0].name == "kotlin.jvm.functions.Function0"
            }.sortedBy { it.name }

            if (fn0Methods.isEmpty()) continue

            val instance = runCatching {
                if (ctor5 != null) {
                    ctor5.isAccessible = true
                    // 第 5 个参数为 tianshuPath: String?，必须传 null
                    ctor5.newInstance(ctx, ENTRY_ID, ENTRY_TITLE, iconRes, null)
                } else {
                    ctor4!!.isAccessible = true
                    ctor4.newInstance(ctx, ENTRY_ID, ENTRY_TITLE, iconRes)
                }
            }.getOrNull() ?: continue

            // 按方法名升序取第一个 (Function0) -> void 即 onClick 回调 setter
            val clickSetter = fn0Methods.first().apply { isAccessible = true }
            val fn0Type = clickSetter.parameterTypes[0]
            val fnLoader = fn0Type.classLoader ?: loader
            val unitObj = runCatching {
                fnLoader.loadClass("kotlin.Unit").getField("INSTANCE").get(null)
            }.getOrNull()

            val clickProxy = Proxy.newProxyInstance(fnLoader, arrayOf(fn0Type)) { proxy, method, args ->
                when (method.name) {
                    "invoke" -> {
                        openSettingsSafely(ctx)
                        unitObj
                    }
                    "equals" -> proxy === args?.firstOrNull()
                    "hashCode" -> System.identityHashCode(proxy)
                    "toString" -> "KuchiguseClickProxy"
                    else -> null
                }
            }
            val bound = runCatching {
                clickSetter.invoke(instance, clickProxy)
                true
            }.getOrDefault(false)

            if (!bound) {
                bindClickHandlers(instance, cls, ctx, loader, installClickHook)
            }
            Log.i(TAG, "built native SimpleItemProcessor via ${cls.name} (ctor=${if (ctor5 != null) 5 else 4}, setter=${clickSetter.name})")
            return instance
        }
        return null
    }

    private fun collectLiveSubClasses(items: List<Any>): Set<Class<*>> {
        val out = LinkedHashSet<Class<*>>()
        for (item in items) {
            out.add(item.javaClass)
            for (f in collectHierarchyFields(item.javaClass)) {
                if (f.type.isPrimitive) continue
                val sub = unwrapLazy(runCatching { f.get(item) }.getOrNull()) ?: continue
                if (sub.javaClass.name.startsWith("com.tencent.")) {
                    out.add(sub.javaClass)
                    for (sf in collectHierarchyFields(sub.javaClass)) {
                        if (sf.type.isPrimitive) continue
                        val ssub = runCatching { sf.get(sub) }.getOrNull() ?: continue
                        if (ssub.javaClass.name.startsWith("com.tencent.")) {
                            out.add(ssub.javaClass)
                        }
                    }
                }
            }
        }
        return out
    }

    private fun cloneAndCustomizeSample(
        sample: Any,
        ctx: Context,
        iconDrawable: Drawable,
        iconRes: Int,
        status: String,
        liveSubClasses: Set<Class<*>>,
        loader: ClassLoader,
        depth: Int = 0,
    ): Any? {
        if (depth > 3) return null
        val copy = shallowClone(sample) ?: return null
        val fields = collectHierarchyFields(copy.javaClass)

        for (f in fields) {
            val v = runCatching { f.get(copy) }.getOrNull()
            if (v is View || View::class.java.isAssignableFrom(f.type)) {
                runCatching { f.set(copy, null) }
            } else if (v is WeakReference<*> || WeakReference::class.java.isAssignableFrom(f.type)) {
                runCatching { f.set(copy, WeakReference<Any?>(null)) }
            } else if (f.type == Int::class.javaPrimitiveType && f.name.equals("id", ignoreCase = true)) {
                runCatching { f.setInt(copy, ENTRY_ID) }
            }
        }

        var replacedTitle = false

        // 1) 检查顶层直接持有的标题字段（支持 CharSequence 明文，或 0x7f 字符串资源 ID）
        for (f in fields) {
            val rawVal = runCatching { f.get(sample) }.getOrNull()
            if (rawVal is CharSequence) {
                val s = rawVal.toString()
                if (s == "通用" || s == "General") {
                    runCatching {
                        f.set(copy, ENTRY_TITLE)
                        replacedTitle = true
                    }
                }
            } else if (Drawable::class.java.isAssignableFrom(f.type)) {
                runCatching { f.set(copy, iconDrawable) }
            }
        }

        // 2) 检查子对象字段（按运行时真实类型判断，兼容泛型擦除为 Object 以及 kotlin.Lazy 包装）
        for (f in fields) {
            if (f.type.isPrimitive) continue
            val rawSub = runCatching { f.get(sample) }.getOrNull() ?: continue
            if (rawSub is CharSequence || rawSub is Number || rawSub is Boolean) continue

            val isLazy = rawSub.javaClass.name.startsWith("kotlin.") && rawSub.javaClass.name.contains("Lazy")
            val sub = if (isLazy) unwrapLazy(rawSub) ?: continue else rawSub
            val subPkg = sub.javaClass.name
            if (!subPkg.startsWith("com.tencent.")) continue

            if (matchesDirectLabel(sub, ctx, "通用") || matchesDirectLabel(sub, ctx, "General")) {
                // 这就是持有「通用」标题与图标的 Left 配置对象！构造带自绘图标与「口癖设置」标题的新 Left
                val candidateLeft = tryCreateCustomLeft(sub, f.type, iconDrawable, iconRes, liveSubClasses)
                val safeLeft = candidateLeft?.takeIf { isCompatibleWithSampleGetters(copy.javaClass, f.type, it) }
                    ?: tryCreateSameClassLeft(sub, iconRes)
                    ?: shallowClone(sub)?.also { mutateLeftInPlace(it, ctx, iconDrawable) }
                if (safeLeft != null) {
                    val toWrite = if (isLazy) wrapInHostLazy(safeLeft, loader) ?: safeLeft else safeLeft
                    if (runCatching { f.set(copy, toWrite) }.isSuccess) {
                        replacedTitle = true
                    }
                }
            } else if (hasLabelDeep(sub, ctx, "通用", maxDepth = 2) || hasLabelDeep(sub, ctx, "General", maxDepth = 2)) {
                // 外层 Processor 持有的 SingleLineConfig（或 Lazy<SingleLineConfig>）
                val nested = cloneAndCustomizeSample(sub, ctx, iconDrawable, iconRes, status, liveSubClasses, loader, depth + 1)
                if (nested != null) {
                    val toWrite = if (isLazy) wrapInHostLazy(nested, loader) ?: nested else nested
                    if (runCatching { f.set(copy, toWrite) }.isSuccess) {
                        replacedTitle = true
                    }
                }
            } else if (subPkg.startsWith("com.tencent.mobileqq.widget.listitem")) {
                // 右侧 Right.Arrow 等附属配置：克隆一份并填入「已启用 / 已停用」
                val rightCopy = shallowClone(sub)
                if (rightCopy != null) {
                    setFirstCharSequenceField(rightCopy, status)
                    runCatching { f.set(copy, rightCopy) }
                }
            }
        }

        return if (replacedTitle) copy else null
    }

    /**
     * 构造带自绘线稿图标与「口癖设置」标题的 `Left` 配置实例：
     *  1. 优先用 `(Drawable, CharSequence)` / `(CharSequence, Drawable)` 构造器（与 QWish 原生图标同通道）；
     *  2. 若无 Drawable 构造器，回退用 `(int, CharSequence)` / `(CharSequence, int)` / `(CharSequence)` 构造器
     *     （即使原「通用」用的是 `(int iconRes, int stringRes)` 也能顺利替换成动态字符串，随后视图层再挂载线稿图标）。
     */
    private fun tryCreateCustomLeft(
        sampleLeft: Any,
        fieldDeclaredType: Class<*>,
        drawable: Drawable,
        fallbackIconRes: Int,
        liveSubClasses: Set<Class<*>>,
    ): Any? {
        val baseType = when {
            fieldDeclaredType != Any::class.java -> fieldDeclaredType
            sampleLeft.javaClass.superclass != null && sampleLeft.javaClass.superclass != Any::class.java ->
                sampleLeft.javaClass.superclass!!
            else -> sampleLeft.javaClass
        }

        val candidates = LinkedHashSet<Class<*>>()
        for (liveCls in liveSubClasses) {
            if (!Modifier.isAbstract(liveCls.modifiers) && baseType.isAssignableFrom(liveCls)) {
                candidates.add(liveCls)
            }
        }
        candidates.add(sampleLeft.javaClass)
        sampleLeft.javaClass.enclosingClass?.declaredClasses?.forEach {
            if (!Modifier.isAbstract(it.modifiers) && baseType.isAssignableFrom(it)) candidates.add(it)
        }
        baseType.declaredClasses.forEach {
            if (!Modifier.isAbstract(it.modifiers) && baseType.isAssignableFrom(it)) candidates.add(it)
        }
        val loader = sampleLeft.javaClass.classLoader
        val enclosingName = sampleLeft.javaClass.enclosingClass?.name ?: baseType.name
        if (loader != null && enclosingName.startsWith("com.tencent.")) {
            for (ch in 'a'..'p') {
                runCatching { Class.forName("$enclosingName$$ch", false, loader) }.getOrNull()?.let {
                    if (!Modifier.isAbstract(it.modifiers) && baseType.isAssignableFrom(it)) candidates.add(it)
                }
            }
        }

        // 第一轮：优先找接受 Drawable + CharSequence 的实现类
        for (cls in candidates) {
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

        // 第二轮：回退接受 iconRes(int) + CharSequence 的实现类（解决原「通用」使用 R.string 整型资源的情况）
        for (cls in candidates) {
            for (ctor in cls.declaredConstructors) {
                ctor.isAccessible = true
                val p = ctor.parameterTypes
                val obj = runCatching {
                    when {
                        p.size == 2 && p[0] == Int::class.javaPrimitiveType &&
                            CharSequence::class.java.isAssignableFrom(p[1]) ->
                            ctor.newInstance(fallbackIconRes, ENTRY_TITLE)
                        p.size == 2 && CharSequence::class.java.isAssignableFrom(p[0]) &&
                            p[1] == Int::class.javaPrimitiveType ->
                            ctor.newInstance(ENTRY_TITLE, fallbackIconRes)
                        p.size == 1 && CharSequence::class.java.isAssignableFrom(p[0]) ->
                            ctor.newInstance(ENTRY_TITLE)
                        else -> null
                    }
                }.getOrNull()
                if (obj != null) return obj
            }
        }
        return null
    }

    private fun isCompatibleWithSampleGetters(ownerCls: Class<*>, fieldType: Class<*>, candidate: Any): Boolean {
        if (!fieldType.isInstance(candidate)) return false
        if (fieldType == Any::class.java) return true
        for (m in ownerCls.declaredMethods) {
            if (m.parameterTypes.isEmpty() && fieldType.isAssignableFrom(m.returnType) && m.returnType != fieldType) {
                if (!m.returnType.isInstance(candidate)) return false
            }
        }
        return true
    }

    private fun tryCreateSameClassLeft(sampleLeft: Any, fallbackIconRes: Int): Any? {
        for (ctor in sampleLeft.javaClass.declaredConstructors) {
            ctor.isAccessible = true
            val p = ctor.parameterTypes
            val obj = runCatching {
                when {
                    p.size == 2 && p[0] == Int::class.javaPrimitiveType &&
                        CharSequence::class.java.isAssignableFrom(p[1]) ->
                        ctor.newInstance(fallbackIconRes, ENTRY_TITLE)
                    p.size == 2 && CharSequence::class.java.isAssignableFrom(p[0]) &&
                        p[1] == Int::class.javaPrimitiveType ->
                        ctor.newInstance(ENTRY_TITLE, fallbackIconRes)
                    p.size == 1 && CharSequence::class.java.isAssignableFrom(p[0]) ->
                        ctor.newInstance(ENTRY_TITLE)
                    else -> null
                }
            }.getOrNull()
            if (obj != null) return obj
        }
        return null
    }

    private fun mutateLeftInPlace(leftCopy: Any, ctx: Context, drawable: Drawable) {
        for (f in collectHierarchyFields(leftCopy.javaClass)) {
            val v = runCatching { f.get(leftCopy) }.getOrNull()
            if (v is CharSequence) {
                val s = v.toString()
                if (s == "通用" || s == "General") {
                    runCatching { f.set(leftCopy, ENTRY_TITLE) }
                }
            } else if (Drawable::class.java.isAssignableFrom(f.type)) {
                runCatching { f.set(leftCopy, drawable) }
            } else if (v is Int && isStringResMatching(ctx, v, "通用")) {
                // 若字段声明类型为 Object 但装的是 Int 资源 ID，直接替换为标题字符串
                if (f.type.isAssignableFrom(String::class.java)) {
                    runCatching { f.set(leftCopy, ENTRY_TITLE) }
                }
            }
        }
    }

    private fun unwrapLazy(obj: Any?): Any? {
        if (obj == null) return null
        if (obj.javaClass.name.startsWith("kotlin.") && obj.javaClass.name.contains("Lazy")) {
            return runCatching {
                obj.javaClass.getMethod("getValue").apply { isAccessible = true }.invoke(obj)
            }.getOrNull()
        }
        return obj
    }

    private fun wrapInHostLazy(value: Any, loader: ClassLoader): Any? = runCatching {
        val lazyCls = Class.forName("kotlin.Lazy", false, loader)
        Proxy.newProxyInstance(loader, arrayOf(lazyCls)) { _, method, _ ->
            when (method.name) {
                "getValue" -> value
                "isInitialized" -> true
                "toString" -> value.toString()
                else -> null
            }
        }
    }.getOrNull()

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
            if (f.type.isPrimitive) continue
            val sub = unwrapLazy(runCatching { f.get(item) }.getOrNull()) ?: continue
            if (sub is CharSequence) continue
            if (sub.javaClass.name.startsWith("com.tencent.mobileqq.widget.listitem") &&
                !matchesDirectLabel(sub, null, ENTRY_TITLE)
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

    private fun bindClickHandlers(
        target: Any,
        cls: Class<*>,
        ctx: Context,
        loader: ClassLoader,
        installClickHook: ((Method, (thisObj: Any?) -> Boolean) -> Unit)?,
    ) {
        val fn0Class = runCatching { Class.forName("kotlin.jvm.functions.Function0", false, loader) }.getOrNull()
        val fn1Class = runCatching { Class.forName("kotlin.jvm.functions.Function1", false, loader) }.getOrNull()
        val unitInstance = runCatching {
            Class.forName("kotlin.Unit", false, loader).getDeclaredField("INSTANCE").apply { isAccessible = true }.get(null)
        }.getOrNull()

        val fn0Proxy = fn0Class?.let { fnCls ->
            Proxy.newProxyInstance(loader, arrayOf(fnCls)) { proxy, method, args ->
                when (method.name) {
                    "invoke" -> {
                        openSettingsSafely(ctx)
                        unitInstance
                    }
                    "equals" -> proxy === args?.firstOrNull()
                    "hashCode" -> System.identityHashCode(proxy)
                    "toString" -> "KuchiguseFn0Proxy"
                    else -> null
                }
            }
        }
        val fn1Proxy = fn1Class?.let { fnCls ->
            Proxy.newProxyInstance(loader, arrayOf(fnCls)) { proxy, method, args ->
                when (method.name) {
                    "invoke" -> {
                        val vCtx = (args?.firstOrNull() as? View)?.context ?: ctx
                        openSettingsSafely(vCtx)
                        unitInstance
                    }
                    "equals" -> proxy === args?.firstOrNull()
                    "hashCode" -> System.identityHashCode(proxy)
                    "toString" -> "KuchiguseFn1Proxy"
                    else -> null
                }
            }
        }
        val viewClick = View.OnClickListener { v -> openSettingsSafely(v?.context ?: ctx) }

        fun isLikelyUnitClickField(f: Field): Boolean {
            val fname = f.name.lowercase()
            if (fname.contains("expose") || fname.contains("report") || fname.contains("visible") ||
                fname.contains("show") || fname.contains("enable")
            ) {
                return false
            }
            val gen = runCatching { f.genericType.toString() }.getOrDefault("")
            return gen.contains("kotlin.Unit") || fname.contains("click")
        }

        fun overwriteCallbacksOn(obj: Any) {
            for (f in collectHierarchyFields(obj.javaClass)) {
                val cur = runCatching { f.get(obj) }.getOrNull()
                when {
                    View.OnClickListener::class.java.isAssignableFrom(f.type) || cur is View.OnClickListener ->
                        runCatching { f.set(obj, viewClick) }
                    fn0Class != null && f.type == fn0Class && fn0Proxy != null && isLikelyUnitClickField(f) ->
                        runCatching { f.set(obj, fn0Proxy) }
                    fn1Class != null && f.type == fn1Class && fn1Proxy != null && isLikelyUnitClickField(f) ->
                        runCatching { f.set(obj, fn1Proxy) }
                }
            }
            for (m in Reflect.instanceMethods(obj.javaClass)) {
                if (m.parameterTypes.size == 1 && m.returnType == Void.TYPE) {
                    val p0 = m.parameterTypes[0]
                    if (p0 == View.OnClickListener::class.java && !m.name.contains("Right", ignoreCase = true)) {
                        runCatching { m.isAccessible = true; m.invoke(obj, viewClick) }
                    } else if (fn0Class != null && p0 == fn0Class && fn0Proxy != null &&
                        m.name.contains("click", ignoreCase = true)
                    ) {
                        runCatching { m.isAccessible = true; m.invoke(obj, fn0Proxy) }
                    }
                }
            }
        }

        overwriteCallbacksOn(target)
        for (f in collectHierarchyFields(cls)) {
            if (f.type.isPrimitive) continue
            val sub = unwrapLazy(runCatching { f.get(target) }.getOrNull()) ?: continue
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
    // Live Adapter Inspection + Guaranteed View-Level Fallback Below「通用」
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
            tryInjectViaLiveAdapter(recycler, activity)
            enhanceRenderedRowInTree(recycler, activity)

            if (decor.findViewWithTag<View>(DECOR_WATCHER_TAG) == null) {
                decor.addView(View(activity).apply {
                    tag = DECOR_WATCHER_TAG
                    visibility = View.GONE
                }, 0, 0)
                    val onLayout = ViewTreeObserver.OnGlobalLayoutListener {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            enhanceRenderedRowInTree(recycler, activity)
                        }
                    }
                    val onScroll = ViewTreeObserver.OnScrollChangedListener {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            enhanceRenderedRowInTree(recycler, activity)
                        }
                    }
                    recycler.viewTreeObserver.addOnGlobalLayoutListener(onLayout)
                    recycler.viewTreeObserver.addOnScrollChangedListener(onScroll)
            }
        }
    }

    private fun tryInjectViaLiveAdapter(recycler: ViewGroup, activity: Activity) {
        val getAdapter = Reflect.instanceMethods(recycler.javaClass)
            .firstOrNull { it.name == "getAdapter" && it.parameterTypes.isEmpty() }
            ?: return
        val rootAdapter = runCatching { getAdapter.apply { isAccessible = true }.invoke(recycler) }.getOrNull() ?: return

        val adapters = ArrayList<Any>(4)
        adapters.add(rootAdapter)
        for (m in Reflect.instanceMethods(rootAdapter.javaClass)) {
            if (m.parameterTypes.isEmpty() && List::class.java.isAssignableFrom(m.returnType)) {
                val sub = runCatching { m.apply { isAccessible = true }.invoke(rootAdapter) as? List<*> }.getOrNull()
                sub?.filterNotNull()?.forEach { if (it.javaClass.name.contains("Adapter")) adapters.add(it) }
            }
        }

        val loader = rootAdapter.javaClass.classLoader ?: activity.javaClass.classLoader ?: activity.classLoader ?: return
        for (adapter in adapters) {
            // 1) 若 Adapter 继承自 ListAdapter（内部通过 AsyncListDiffer 持有 currentList），优先走 getCurrentList + submitList
            val getCurrentList = Reflect.instanceMethods(adapter.javaClass)
                .firstOrNull { it.name == "getCurrentList" && it.parameterTypes.isEmpty() }
            val submitList = Reflect.instanceMethods(adapter.javaClass)
                .firstOrNull { it.name == "submitList" && it.parameterTypes.size == 1 && List::class.java.isAssignableFrom(it.parameterTypes[0]) }
            if (getCurrentList != null && submitList != null) {
                val curList = runCatching { getCurrentList.apply { isAccessible = true }.invoke(adapter) as? List<*> }.getOrNull()
                if (curList != null && looksLikeFlattenedSettingsItems(curList, activity)) {
                    val rebuilt = buildFlattenedCopyWithEntry(curList, activity, loader)
                    if (rebuilt != null && runCatching { submitList.apply { isAccessible = true }.invoke(adapter, rebuilt) }.isSuccess) {
                        return
                    }
                }
            }

            // 2) 扫描 Adapter 自身及其一层内部委托对象（如 AsyncListDiffer / ConfigManager）的 List / Array 字段
            val holders = ArrayList<Any>(4)
            holders.add(adapter)
            for (f in collectHierarchyFields(adapter.javaClass)) {
                if (f.type.isPrimitive) continue
                val sub = runCatching { f.get(adapter) }.getOrNull() ?: continue
                val n = sub.javaClass.name
                if ((n.startsWith("com.tencent.") || n.contains("Differ")) && sub !is View && sub !is Collection<*>) {
                    holders.add(sub)
                }
            }

            for (holder in holders) {
                for (f in collectHierarchyFields(holder.javaClass)) {
                    val raw = runCatching { f.get(holder) }.getOrNull() ?: continue
                    when (raw) {
                        is List<*> -> {
                            if (looksLikeMainSettingsGroups(raw, activity)) {
                                if (injectIntoFunctionalGroup(raw, activity, loader, null)) {
                                    rebindOrNotifyAdapter(adapter, raw)
                                    return
                                }
                            } else if (looksLikeFlattenedSettingsItems(raw, activity)) {
                                if (injectIntoFlattenedItemsList(holder, f, raw, activity, loader)) {
                                    notifyAdapterChanged(adapter)
                                    return
                                }
                            }
                        }
                        is Array<*> -> {
                            val list = raw.toList()
                            if (looksLikeMainSettingsGroups(list, activity)) {
                                if (injectIntoFunctionalGroup(list, activity, loader, null)) {
                                    rebindOrNotifyAdapter(adapter, raw)
                                    return
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** 若 `QUIListItemAdapter` 内部已将所有分组拍平为一维条目列表，直接在「通用」下一位插入克隆条目。 */
    private fun looksLikeFlattenedSettingsItems(items: List<*>, ctx: Context): Boolean {
        if (items.size < 4) return false
        var hasGeneral = false
        var hasOther = false
        for (item in items) {
            if (item == null) continue
            if (hasLabelDeep(item, ctx, "通用") || hasLabelDeep(item, ctx, "General")) hasGeneral = true
            if (hasLabelDeep(item, ctx, "消息通知") || hasLabelDeep(item, ctx, "隐私设置") || hasLabelDeep(item, ctx, "模式选择")) {
                hasOther = true
            }
            if (hasGeneral && hasOther) return true
        }
        return false
    }

    private fun buildFlattenedCopyWithEntry(
        items: List<*>,
        ctx: Context,
        loader: ClassLoader,
    ): ArrayList<Any?>? {
        val nonNull = items.filterNotNull()
        for (item in nonNull) {
            if (item in ownedItems || hasLabelDeep(item, ctx, ENTRY_TITLE)) {
                updateItemStatusText(item, statusShort(ctx))
                return null
            }
        }
        var generalIdx = -1
        var generalSample: Any? = null
        for (i in items.indices) {
            val item = items[i] ?: continue
            if (hasLabelDeep(item, ctx, "通用") || hasLabelDeep(item, ctx, "General")) {
                generalIdx = i
                generalSample = item
                break
            }
        }
        val sample = generalSample ?: return null
        val created = buildItemFromGeneralSample(sample, nonNull, Any::class.java, ctx, loader, null) ?: return null
        ownedItems.add(created)
        val copy = ArrayList<Any?>(items.size + 1)
        copy.addAll(items.subList(0, generalIdx + 1))
        copy.add(created)
        copy.addAll(items.subList(generalIdx + 1, items.size))
        return copy
    }

    private fun injectIntoFlattenedItemsList(
        holder: Any,
        listField: Field,
        items: List<*>,
        ctx: Context,
        loader: ClassLoader,
    ): Boolean {
        val nonNull = items.filterNotNull()
        for (item in nonNull) {
            if (item in ownedItems || hasLabelDeep(item, ctx, ENTRY_TITLE)) {
                updateItemStatusText(item, statusShort(ctx))
                return true
            }
        }
        var generalIdx = -1
        var generalSample: Any? = null
        for (i in items.indices) {
            val item = items[i] ?: continue
            if (hasLabelDeep(item, ctx, "通用") || hasLabelDeep(item, ctx, "General")) {
                generalIdx = i
                generalSample = item
                break
            }
        }
        val sample = generalSample ?: return false
        val created = buildItemFromGeneralSample(sample, nonNull, Any::class.java, ctx, loader, null) ?: return false

        val ok = runCatching {
            val copy = ArrayList<Any?>(items.size + 1)
            copy.addAll(items.subList(0, generalIdx + 1))
            copy.add(created)
            copy.addAll(items.subList(generalIdx + 1, items.size))
            if (listField.type.isAssignableFrom(ArrayList::class.java)) {
                listField.set(holder, copy)
                true
            } else {
                @Suppress("UNCHECKED_CAST")
                val mut = listField.get(holder) as? MutableList<Any?> ?: return@runCatching false
                mut.add(generalIdx + 1, created)
                true
            }
        }.getOrDefault(false)
        if (ok) ownedItems.add(created)
        return ok
    }

    private fun rebindOrNotifyAdapter(adapter: Any, groupsSource: Any) {
        // 若存在接收 Group[] / List 的配置刷新方法，重新触发让 QUI 重算圆角与分割线；否则直接 notifyDataSetChanged
        for (m in Reflect.instanceMethods(adapter.javaClass)) {
            if (m.parameterTypes.size == 1 && m.returnType == Void.TYPE) {
                val p0 = m.parameterTypes[0]
                if (p0.isInstance(groupsSource)) {
                    if (runCatching { m.isAccessible = true; m.invoke(adapter, groupsSource) }.isSuccess) {
                        notifyAdapterChanged(adapter)
                        return
                    }
                }
            }
        }
        notifyAdapterChanged(adapter)
    }

    private fun notifyAdapterChanged(adapter: Any) {
        Reflect.instanceMethods(adapter.javaClass)
            .firstOrNull { it.name == "notifyDataSetChanged" && it.parameterTypes.isEmpty() }
            ?.let { runCatching { it.apply { isAccessible = true }.invoke(adapter) } }
    }

    /**
     * 视图级非漂浮回退（仅用于远古非 RecyclerView 的线性设置布局，彻底移除 RecyclerView 顶部悬浮卡片，杜绝任何滚动漂浮 Bug；
     * 极端情况保底已由 LSPosed 模块设置 / 桌面图标页的「立即跳转打开口癖设置」按钮承接）。
     */
    private fun ensureFallbackIfStillMissing(activity: Activity, decor: ViewGroup) {
        val existingFallback = decor.findViewWithTag<View>(FALLBACK_VIEW_TAG)
        if (existingFallback != null) {
            existingFallback.findViewWithTag<TextView>("status")?.text = statusShort(activity)
            return
        }
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: decor
        if (findExactTextView(content, ENTRY_TITLE) != null || ownedItems.isNotEmpty()) {
            return
        }

        // 1) 若「通用」位于同一个非 RecyclerView 的分组垂直 LinearLayout 卡片内，直接插在「通用」下方
        val generalTv = findExactTextView(content, "通用")
        if (generalTv != null) {
            var p = generalTv.parent
            var childUnderGroup: View = generalTv
            while (p is ViewGroup && p !== content && !p.javaClass.name.contains("RecyclerView")) {
                if (p is LinearLayout && p.orientation == LinearLayout.VERTICAL && p.childCount >= 2 &&
                    hasTextInView(p, "消息通知")
                ) {
                    val idx = p.indexOfChild(childUnderGroup).let { if (it >= 0) it + 1 else p.childCount }
                    p.addView(buildQuiDividerView(activity), idx)
                    p.addView(buildQuiFallbackRow(activity, standaloneCard = false), idx + 1)
                    Log.i(TAG, "mounted view row directly inside 功能 LinearLayout below 通用")
                    return
                }
                childUnderGroup = p
                p = p.parent
            }
        }

        // 2) 老版本 QQ（8.9.70 以下）ScrollView -> LinearLayout：跟随列表自然滚动插在「通用」后
        val scrollLinear = findScrollLinearContainer(content)
        if (scrollLinear != null) {
            var insertAt = scrollLinear.childCount
            for (i in 0 until scrollLinear.childCount) {
                if (hasTextInView(scrollLinear.getChildAt(i), "通用")) {
                    insertAt = i + 1
                    break
                }
            }
            scrollLinear.addView(buildQuiFallbackRow(activity, standaloneCard = true), insertAt)
        }
    }

    private fun enhanceRenderedRowInTree(root: View, activity: Activity) {
        val titleTv = findExactTextView(root, ENTRY_TITLE) ?: return
        if (titleTv.rootView?.findViewWithTag<View>(FALLBACK_VIEW_TAG)?.let { hasTextInView(it, ENTRY_TITLE) } == true &&
            ownedItems.isEmpty()
        ) {
            return
        }
        var rowView: ViewGroup? = null
        var p = titleTv.parent
        var depth = 0
        while (p is ViewGroup && p !== root && depth < 5) {
            if (p.isClickable || p.javaClass.name.contains("ListItem", ignoreCase = true)) {
                rowView = p
                break
            }
            if (rowView == null && p.childCount >= 2) rowView = p
            p = p.parent
            depth++
        }
        val row = rowView ?: (titleTv.parent as? ViewGroup) ?: return

        val leftIv = findFirstImageViewBeforeText(row, titleTv)
        if (leftIv != null && leftIv.drawable !is QqKuchiguseIconDrawable) {
            leftIv.visibility = View.VISIBLE
            leftIv.setImageDrawable(QqKuchiguseIconDrawable(activity, sizeDp = 20))
        }

        updateStatusTextViewInRow(row, titleTv, statusShort(activity))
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
            if (v is ImageView) allImages.add(v)
            else if (v is ViewGroup) {
                for (i in 0 until v.childCount) collect(v.getChildAt(i))
            }
        }
        collect(row)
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
    // Deep Label / String-Resource Inspection & Clone Utilities
    // -------------------------------------------------------------------------

    private fun hasLabelDeep(obj: Any?, ctx: Context?, target: String, maxDepth: Int = 3, depth: Int = 0): Boolean {
        val unwrapped = unwrapLazy(obj) ?: return false
        if (depth > maxDepth) return false
        if (matchesDirectLabel(unwrapped, ctx, target)) return true
        for (f in collectHierarchyFields(unwrapped.javaClass)) {
            if (f.type.isPrimitive) continue
            val sub = unwrapLazy(runCatching { f.get(unwrapped) }.getOrNull()) ?: continue
            if (sub is CharSequence || sub is Number || sub is Boolean) continue
            if (sub.javaClass.name.startsWith("com.tencent.")) {
                if (hasLabelDeep(sub, ctx, target, maxDepth, depth + 1)) return true
            }
        }
        return false
    }

    private fun matchesDirectLabel(obj: Any, ctx: Context?, target: String): Boolean {
        if (obj is CharSequence) return obj.toString() == target
        for (f in collectHierarchyFields(obj.javaClass)) {
            val v = runCatching { f.get(obj) }.getOrNull() ?: continue
            if (v is CharSequence && v.toString() == target) return true
            if (ctx != null && v is Int && isStringResMatching(ctx, v, target)) return true
        }
        return false
    }

    private fun isStringResMatching(ctx: Context, resId: Int, target: String): Boolean {
        // Android 应用自有字符串资源 ID 高字节恒为 0x7f
        if ((resId ushr 24) != 0x7f) return false
        val resolved = runCatching { ctx.resources.getString(resId) }.getOrNull() ?: return false
        return resolved == target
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

    private fun buildQuiDividerView(context: Context): View {
        val density = context.resources.displayMetrics.density
        val isNight = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val h = (0.6f * density).roundToInt().coerceAtLeast(1)
        return View(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h).apply {
                leftMargin = (48 * density).roundToInt()
            }
            setBackgroundColor(if (isNight) 0xFF2C2C2E.toInt() else 0xFFEBEBF0.toInt())
        }
    }

    /** 100% QQ 原生 QUI 视觉行（带 20dp 自绘单色线稿图标 + 16sp 标题 + 14sp 状态 + 矢量细 `>`）。 */
    private fun buildQuiFallbackRow(context: Context, standaloneCard: Boolean): View {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).roundToInt()
        val isNight = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        val cardBg = if (isNight) 0xFF1C1C1E.toInt() else Color.WHITE
        val pressedBg = if (isNight) 0xFF28282C.toInt() else 0xFFECEEF2.toInt()
        val fg = if (isNight) 0xFFF0F0F2.toInt() else 0xFF1A1A1A.toInt()
        val sub = if (isNight) 0xFF8E8E93.toInt() else 0xFF8C8C93.toInt()
        val chevronCol = if (isNight) 0xFF636368.toInt() else 0xFFC2C2C7.toInt()
        val radius = if (standaloneCard) dp(10).toFloat() else 0f

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    GradientDrawable().apply { cornerRadius = radius; setColor(pressedBg) },
                )
                addState(
                    intArrayOf(),
                    GradientDrawable().apply { cornerRadius = radius; setColor(cardBg) },
                )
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
                setPadding(0, 0, dp(8), 0)
            })
            addView(ImageView(context).apply {
                setImageDrawable(QuiChevronDrawable(context, pointLeft = false, strokeColor = chevronCol))
            })
        }

        if (!standaloneCard) {
            row.tag = FALLBACK_VIEW_TAG
            return row
        }
        return FrameLayout(context).apply {
            tag = FALLBACK_VIEW_TAG
            setPadding(dp(16), dp(8), dp(16), dp(4))
            addView(row, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
    }
}
