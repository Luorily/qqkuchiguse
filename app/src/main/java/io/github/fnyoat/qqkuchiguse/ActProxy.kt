/*
 * Copyright (C) 2026 fnyoat QQKuchiguse contributors.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the Mozilla Public License 2.0 as published by
 * the Free Software Foundation, either version 2 of the License, or
 * (at your option) any later version.
 *
 * SPDX-License-Identifier: MPL-2.0
 */

package io.github.fnyoat.qqkuchiguse

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import io.github.fnyoat.qqkuchiguse.config.ChatTarget
import io.github.fnyoat.qqkuchiguse.config.ConfigBridge
import io.github.fnyoat.qqkuchiguse.hook.Reflect
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * 让 QQ 进程里能真正启动我们的 [SettingsActivity] 与 [SessionListsActivity]。
 *
 * 直接把 Intent 指向模块包名会被 MIUI/HyperOS 等系统的 `AppsFilter` 拦掉，日志里表现为
 * `Intent or aInfo is null!` 与 `Activity class {...} does not exist`（result code=-92）。
 *
 * 做法是把 QQ 进程持有的 `IPackageManager` 与 `IActivityTaskManager` / `IActivityManager`
 * 换成动态代理：查询时返回沿用 QQ 壳的 [ActivityInfo]，向 system_server 发起启动时换成
 * 真实存在的 stub Activity，回到本进程主线程再还原为目标类名并注入模块资源。
 *
 * 本对象完全基于标准反射实现，legacy（Xposed API 82）与 modern（libxposed）双风味共用。
 */
object ActProxy {
    private var sResourcesLoader: Any? = null

    private const val TAG = "QQKuchiguse.ActProxy"

    /** QQ 侧被借来当壳的 Activity，按可用性排序。 */
    private val SHELL_CANDIDATES = arrayOf(
        "com.tencent.mobileqq.activity.QQSettingSettingActivity",
        "com.tencent.mobileqq.activity.QPublicFragmentActivity",
    )

    const val SETTINGS_ACTIVITY = "io.github.fnyoat.qqkuchiguse.SettingsActivity"
    /** 和 [ConfigBridge.LISTS_ACTIVITY] 同一个类名，别处都以那份为准。 */
    const val LISTS_ACTIVITY = ConfigBridge.LISTS_ACTIVITY

    /** 供模块自身引导页跨进程唤起宿主内设置页的广播 Action 与冷启动 Intent 标记。 */
    const val ACTION_OPEN_SETTINGS = "io.github.fnyoat.qqkuchiguse.ACTION_OPEN_SETTINGS"
    const val EXTRA_OPEN_SETTINGS = "io.github.fnyoat.qqkuchiguse.EXTRA_OPEN_SETTINGS"

    @Volatile
    private var installed = false

    @Volatile
    private var receiverRegistered = false

    @Volatile
    private var lastExternalTriggerUptime = 0L

    fun isProxyActivity(className: String?): Boolean =
        className == SETTINGS_ACTIVITY || className == LISTS_ACTIVITY

    const val STYLE_KEY = "io.github.fnyoat.qqkuchiguse.STYLE_KEY"
    const val STYLE_GROUP = "io.github.fnyoat.qqkuchiguse.STYLE_GROUP"

    /** 传入会话时从悬浮球直达风格编辑，其他入口打开首页。 */
    @JvmOverloads
    fun launchSettings(context: Context, chat: ChatTarget? = null) {
        val intent = Intent().setClassName(ConfigBridge.HOST_PACKAGE, SETTINGS_ACTIVITY)
        if (chat != null) intent.putExtra(STYLE_KEY, chat.key).putExtra(STYLE_GROUP, chat.isGroup)
        if (context !is Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    /**
     * 在宿主 QQ 主进程注册广播接收器，响应模块引导页（LSPosed 模块设置 / 桌面图标）发来的「打开设置」指令。
     */
    @Synchronized
    fun registerOpenSettingsReceiver(app: Application) {
        if (receiverRegistered) return
        runCatching {
            val filter = IntentFilter(ACTION_OPEN_SETTINGS)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    triggerExternalOpenSettings(app)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                // API 32 及以下没有导出标志，必须用旧重载接收来自模块应用的显式广播。
                @Suppress("UnspecifiedRegisterReceiverFlag")
                app.registerReceiver(receiver, filter)
            }
            receiverRegistered = true
            Log.i(TAG, "registered ACTION_OPEN_SETTINGS receiver in host")
        }.onFailure {
            Log.w(TAG, "registerOpenSettingsReceiver failed: ${it.message}")
        }
    }

    /**
     * 检查宿主任意入口 Activity 是否带有来自模块引导页的唤醒标记（覆盖冷启动与 `onNewIntent` 热启动）。
     */
    fun checkExternalOpenSettingsIntent(activity: Activity, incomingIntent: Intent? = activity.intent) {
        val shouldOpen = runCatching {
            val i = incomingIntent ?: return@runCatching false
            val flag = i.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)
            if (flag) {
                i.removeExtra(EXTRA_OPEN_SETTINGS)
                activity.intent?.removeExtra(EXTRA_OPEN_SETTINGS)
            }
            flag
        }.getOrDefault(false)
        if (shouldOpen) {
            val appCtx = activity.applicationContext ?: activity
            Handler(Looper.getMainLooper()).postDelayed({
                triggerExternalOpenSettings(appCtx)
            }, 300L)
        }
    }

    private fun triggerExternalOpenSettings(fallbackCtx: Context) {
        val now = SystemClock.uptimeMillis()
        if (now - lastExternalTriggerUptime < 1500L) return
        val active = Reflect.currentActivity()
        if (active != null && isProxyActivity(active.javaClass.name) && !active.isFinishing) {
            lastExternalTriggerUptime = now
            return
        }
        lastExternalTriggerUptime = now
        val targetCtx: Context = active
            ?.takeIf { !it.isFinishing && !it.isDestroyed }
            ?: fallbackCtx
        runCatching { launchSettings(targetCtx) }
            .onFailure { Log.e(TAG, "triggerExternalOpenSettings failed", it) }
    }

    /**
     * 替换 QQ 进程的 `PackageManager` 与 Activity 启动代理，只应生效一次。
     */
    fun install(app: Application, hostLoader: ClassLoader) {
        if (installed) return
        installed = true
        try {
            val activityThreadClass = Class.forName("android.app.ActivityThread")
            val activityThread = activityThreadClass
                .getDeclaredMethod("currentActivityThread").invoke(null)
            if (activityThread == null) {
                Log.w(TAG, "install: currentActivityThread is null, skip")
                return
            }
            val spmField = activityThreadClass
                .getDeclaredField("sPackageManager").apply { isAccessible = true }
            val spm = spmField.get(activityThread)
            if (spm == null) {
                Log.w(TAG, "install: sPackageManager is null, skip")
                return
            }

            val iPmInterface = Class.forName("android.content.pm.IPackageManager")
            val pmField = app.packageManager.javaClass
                .getDeclaredField("mPM").apply { isAccessible = true }

            val proxy = Proxy.newProxyInstance(
                iPmInterface.classLoader,
                arrayOf(iPmInterface),
                PackageManagerInvocationHandler(spm, app, hostLoader),
            )

            spmField.set(activityThread, proxy)
            pmField.set(app.packageManager, proxy)
            Log.i(TAG, "install: IPackageManager proxied")

            installActivityManagerProxy()
            installLaunchMessageHook()
        } catch (t: Throwable) {
            Log.w(TAG, "install failed: ${t.message}", t)
        }
    }

    /**
     * 供 `Instrumentation.newActivity` 的 hook 回调使用：用模块自己的 classloader 实例化目标页。
     */
    fun takeOverActivity(className: String?, cause: Throwable): Activity? {
        if (!isProxyActivity(className)) return null
        Log.i(TAG, "takeOverActivity: entering for $className")
        return try {
            val c = ActProxy::class.java.classLoader?.loadClass(className) ?: return null
            val a = c.getDeclaredConstructor().newInstance() as Activity
            Log.i(TAG, "takeOverActivity: built $className")
            a
        } catch (t: Throwable) {
            Log.w(TAG, "takeOverActivity failed: ${t.message}", t)
            null
        }
    }

    /**
     * 把模块 APK 挂进宿主 Activity 的 AssetManager / ResourcesLoader，让 `R.string.*` 能解析。
     */
    fun injectResources(activity: Activity): Boolean {
        val name = activity.javaClass.name
        if (!isProxyActivity(name)) {
            return false
        }
        val apk = moduleApkPath()
        if (apk == null) {
            Log.w(TAG, "injectResources: module apk path not found")
            return false
        }
        return try {
            if (Build.VERSION.SDK_INT >= 30) {
                injectResourcesAboveApi30(activity.resources, apk)
            } else {
                injectResourcesBelowApi30(activity.resources, apk)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "injectResources failed: ${t.message}", t)
            false
        }
    }

    /**
     * 在 [android.app.Instrumentation.callActivityOnCreate] 里给被接管的 Activity 挂上模块资源。
     */
    fun onProxyActivityCreating(activity: Activity) {
        if (!isProxyActivity(activity.javaClass.name)) return
        injectResources(activity)
    }

    private fun findDeclaredMethod(
        start: Class<*>,
        name: String,
        vararg params: Class<*>,
    ): Method {
        var k: Class<*>? = start
        while (k != null) {
            try {
                return k.getDeclaredMethod(name, *params)
            } catch (_: NoSuchMethodException) {
                k = k.superclass
            }
        }
        throw NoSuchMethodException("$name not found on ${start.name} hierarchy")
    }

    private fun injectResourcesAboveApi30(res: android.content.res.Resources, apk: String): Boolean {
        val boot = android.content.res.Resources::class.java.classLoader
        val providerClass = Class.forName("android.content.res.loader.ResourcesProvider", true, boot)
        val loaderClass = Class.forName("android.content.res.loader.ResourcesLoader", true, boot)
        if (sResourcesLoader == null) {
            val pfd = android.os.ParcelFileDescriptor.open(
                java.io.File(apk), android.os.ParcelFileDescriptor.MODE_READ_ONLY,
            )
            try {
                val provider = providerClass
                    .getDeclaredMethod("loadFromApk", android.os.ParcelFileDescriptor::class.java)
                    .apply { isAccessible = true }
                    .invoke(null, pfd)
                sResourcesLoader = loaderClass.getDeclaredConstructor().newInstance().also { loader ->
                    loaderClass
                        .getDeclaredMethod("addProvider", providerClass)
                        .apply { isAccessible = true }
                        .invoke(loader, provider)
                }
            } finally {
                pfd.close()
            }
        }
        val loader = sResourcesLoader ?: return false
        return try {
            val arr = java.lang.reflect.Array.newInstance(loaderClass, 1)
            java.lang.reflect.Array.set(arr, 0, loader)
            val m = try {
                android.content.res.Resources::class.java
                    .getDeclaredMethod("addLoaders", arr.javaClass)
            } catch (_: NoSuchMethodException) {
                findDeclaredMethod(res.javaClass, "addLoaders", arr.javaClass)
            }
            m.apply { isAccessible = true }.invoke(res, arr)
            Log.i(TAG, "injectResources: ResourcesLoader added, apk=$apk")
            true
        } catch (t: IllegalArgumentException) {
            Log.w(TAG, "addLoaders rejected: ${t.message}, fallback")
            injectResourcesBelowApi30(res, apk)
        } catch (t: Throwable) {
            Log.w(TAG, "addLoaders failed: ${t.message}", t)
            false
        }
    }

    private fun injectResourcesBelowApi30(res: android.content.res.Resources, apk: String): Boolean {
        val add = Class.forName("android.content.res.AssetManager")
            .getDeclaredMethod("addAssetPath", String::class.java)
            .apply { isAccessible = true }
        add.invoke(res.assets, apk)
        Log.i(TAG, "injectResources: addAssetPath done, apk=$apk")
        return true
    }

    private fun moduleApkPath(): String? {
        val all = mutableListOf<String>()
        var cl: ClassLoader? = ActProxy::class.java.classLoader
        while (cl != null) {
            try {
                val pl = Class.forName("dalvik.system.BaseDexClassLoader")
                    .getDeclaredField("pathList").apply { isAccessible = true }
                    .get(cl) as? List<*>
                if (pl != null) {
                    for (e in pl) {
                        val p = try {
                            e?.javaClass?.getDeclaredField("path")
                                ?.apply { isAccessible = true }?.get(e) as? String
                        } catch (_: Throwable) {
                            null
                        }
                        if (p != null) all.add(p)
                    }
                }
            } catch (_: Throwable) {
            }
            val next = cl.parent
            if (next === cl) break
            cl = next
        }
        val fromLoader = all.firstOrNull { it.contains("qqkuchiguse") && it.endsWith(".apk") }
            ?: all.firstOrNull { it.endsWith(".apk") }
        if (fromLoader != null) return fromLoader

        val fromToString = findApkInClassLoaders(ActProxy::class.java.classLoader)
        if (fromToString != null) return fromToString

        val mapped = try {
            java.io.FileInputStream("/proc/self/maps").use { fis ->
                fis.bufferedReader().readLines()
            }.mapNotNull { line ->
                line.substringAfterLast(' ').trim().takeIf { it.isNotEmpty() }
            }.filter { it.contains("qqkuchiguse") }
        } catch (_: Throwable) {
            emptyList()
        }
        mapped.firstOrNull { it.endsWith(".apk") && java.io.File(it).canRead() }
            ?.let { return it }
        mapped.firstOrNull { it.endsWith(".apk") }?.let { return it }

        return try {
            val app = Class.forName("android.app.ActivityThread")
                .getDeclaredMethod("currentApplication").invoke(null) as? Application
            app?.packageManager?.getApplicationInfo(MODULE_PKG, 0)?.sourceDir
        } catch (_: Throwable) {
            null
        }
    }

    private fun findApkInClassLoaders(start: ClassLoader?): String? {
        var cl: ClassLoader? = start
        var depth = 0
        while (cl != null && depth < 8) {
            depth++
            val text = try { cl.toString() } catch (_: Throwable) { "" }
            APK_IN_PATH.find(text)?.value?.let { return it }

            var k: Class<*>? = cl.javaClass
            var fdepth = 0
            while (k != null && fdepth < 4) {
                fdepth++
                for (f in k.declaredFields) {
                    if (f.type != String::class.java && !ClassLoader::class.java.isAssignableFrom(f.type)) {
                        continue
                    }
                    val v = try {
                        f.apply { isAccessible = true }.get(cl)
                    } catch (_: Throwable) {
                        null
                    }
                    when (v) {
                        is String -> APK_IN_PATH.find(v)?.value?.let { return it }
                        is ClassLoader -> {
                            val s = try { v.toString() } catch (_: Throwable) { "" }
                            APK_IN_PATH.find(s)?.value?.let { return it }
                        }
                    }
                }
                k = k.superclass
            }
            val next = cl.parent
            if (next === cl) break
            cl = next
        }
        return null
    }

    /**
     * 兼容 Android 7 ~ Android 16+ 的 startActivity 代理：
     *  - API 29+：`ActivityTaskManager.IActivityTaskManagerSingleton` (`IActivityTaskManager`)
     *  - API 26..28：`ActivityManager.IActivityManagerSingleton` (`IActivityManager`)
     *  - API <= 25：`ActivityManagerNative.gDefault` (`IActivityManager`)
     */
    private fun installActivityManagerProxy() {
        val singletonClass = try {
            Class.forName("android.util.Singleton")
        } catch (t: Throwable) {
            Log.w(TAG, "Singleton class not found: ${t.message}")
            return
        }
        val mInstance = try {
            singletonClass.getDeclaredField("mInstance").apply { isAccessible = true }
        } catch (t: Throwable) {
            Log.w(TAG, "Singleton.mInstance not found: ${t.message}")
            return
        }

        // 1) Android 10+ (API 29+)
        val hookedAtm = runCatching {
            val singleton = Class.forName("android.app.ActivityTaskManager")
                .getDeclaredField("IActivityTaskManagerSingleton")
                .apply { isAccessible = true }.get(null) ?: return@runCatching false
            singletonClass.getMethod("get").invoke(singleton)
            val target = mInstance.get(singleton) ?: return@runCatching false
            val iAtm = Class.forName("android.app.IActivityTaskManager")
            val proxy = Proxy.newProxyInstance(
                iAtm.classLoader ?: ActProxy::class.java.classLoader,
                arrayOf(iAtm),
                ActivityManagerInvocationHandler(target),
            )
            mInstance.set(singleton, proxy)
            Log.i(TAG, "install: IActivityTaskManager proxied")
            true
        }.getOrDefault(false)
        if (hookedAtm) return

        // 2) Android 8.0 ~ 9.0 (API 26..28) 或 Android 7.x (API 23..25)
        runCatching {
            val singleton = try {
                Class.forName("android.app.ActivityManager")
                    .getDeclaredField("IActivityManagerSingleton")
                    .apply { isAccessible = true }.get(null)
            } catch (_: Throwable) {
                Class.forName("android.app.ActivityManagerNative")
                    .getDeclaredField("gDefault")
                    .apply { isAccessible = true }.get(null)
            } ?: return@runCatching
            singletonClass.getMethod("get").invoke(singleton)
            val target = mInstance.get(singleton) ?: return@runCatching
            val iAm = Class.forName("android.app.IActivityManager")
            val proxy = Proxy.newProxyInstance(
                iAm.classLoader ?: ActProxy::class.java.classLoader,
                arrayOf(iAm),
                ActivityManagerInvocationHandler(target),
            )
            mInstance.set(singleton, proxy)
            Log.i(TAG, "install: IActivityManager proxied")
        }.onFailure { t ->
            Log.w(TAG, "IActivityManager proxy failed: ${t.message}", t)
        }
    }

    private class ActivityManagerInvocationHandler(private val target: Any) : InvocationHandler {
        override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? {
            if (method.name == "startActivity") {
                val a = args ?: return method.invoke(target)
                val intent = a.firstOrNull { it is Intent } as? Intent
                val component = intent?.component
                if (component != null &&
                    component.packageName == ConfigBridge.HOST_PACKAGE &&
                    isProxyActivity(component.className)
                ) {
                    val wrapper = Intent().setClassName(ConfigBridge.HOST_PACKAGE, STUB_ACTIVITY)
                    wrapper.putExtra(EXTRA_REAL_INTENT, intent)
                    for (i in a.indices) {
                        if (a[i] === intent) {
                            @Suppress("UNCHECKED_CAST")
                            (a as Array<Any?>)[i] = wrapper
                            break
                        }
                    }
                    Log.i(TAG, "startActivity: swapped to stub $STUB_ACTIVITY")
                }
            }
            return method.invoke(target, *(args ?: emptyArray()))
        }
    }

    private fun installLaunchMessageHook() {
        try {
            val activityThread = Class.forName("android.app.ActivityThread")
                .getDeclaredMethod("currentActivityThread").invoke(null) ?: return
            val callbackField = Class.forName("android.os.Handler")
                .getDeclaredField("mCallback").apply { isAccessible = true }

            var armed = 0
            for (f in activityThread.javaClass.declaredFields) {
                if (!android.os.Handler::class.java.isAssignableFrom(f.type)) continue
                f.isAccessible = true
                val handler = try {
                    f.get(activityThread) as? android.os.Handler
                } catch (_: Throwable) {
                    null
                } ?: continue
                val current = callbackField.get(handler) as? android.os.Handler.Callback
                if (current != null &&
                    current.javaClass.name.contains("LaunchCallbackInvocationHandler")
                ) continue
                val wrapped = Proxy.newProxyInstance(
                    ActProxy::class.java.classLoader,
                    arrayOf(android.os.Handler.Callback::class.java),
                    LaunchCallbackInvocationHandler(current),
                )
                callbackField.set(handler, wrapped)
                armed++
            }
            Log.i(TAG, "install: LAUNCH_ACTIVITY hook armed on $armed handler(s)")
        } catch (t: Throwable) {
            Log.w(TAG, "launch message hook failed: ${t.message}", t)
        }
    }

    private class LaunchCallbackInvocationHandler(private val target: Any?) : InvocationHandler {
        override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? {
            val msg = args?.firstOrNull { it is android.os.Message } as? android.os.Message
            if (msg != null && (msg.what == 100 || msg.what == 159)) {
                try {
                    if (msg.what == 100) restoreFromLaunchActivity(msg.obj)
                    else restoreFromExecuteTransaction(msg.obj)
                } catch (t: Throwable) {
                    Log.w(TAG, "restore intent failed: ${t.message}", t)
                }
            }
            return if (target != null) {
                method.invoke(target, *(args ?: emptyArray()))
            } else {
                when (method.name) {
                    "handleMessage" -> false
                    else -> null
                }
            }
        }

        private fun intentFieldOf(item: Any): java.lang.reflect.Field? {
            for (name in arrayOf("mIntent", "intent")) {
                val f = try {
                    item.javaClass.getDeclaredField(name).apply { isAccessible = true }
                } catch (_: Throwable) {
                    null
                } ?: continue
                if (Intent::class.java.isAssignableFrom(f.type)) return f
            }
            return null
        }

        private fun restoreFromLaunchActivity(record: Any?) {
            if (record == null) return
            val intentField = intentFieldOf(record) ?: return
            val wrapper = intentField.get(record) as? Intent ?: return
            restore(wrapper, intentField, record)
        }

        private fun restoreFromExecuteTransaction(transaction: Any?) {
            if (transaction == null) return
            val getCallbacks = try {
                Class.forName("android.app.servertransaction.ClientTransaction")
                    .getDeclaredMethod("getCallbacks").apply { isAccessible = true }
            } catch (_: Throwable) {
                return
            }
            val items = try {
                getCallbacks.invoke(transaction) as? List<*>
            } catch (_: Throwable) {
                null
            } ?: return
            for (item in items) {
                if (item == null) continue
                if (!item.javaClass.name.contains("LaunchActivityItem")) continue
                val mIntent = intentFieldOf(item) ?: continue
                val wrapper = mIntent.get(item) as? Intent ?: continue
                restore(wrapper, mIntent, item)
            }
        }

        /**
         * 只读 `wrapper.component` 判断是否是我们的 stub Intent，绝不调 `hasExtra` 提前 unparcel
         * 宿主普通 Activity 的 Bundle（避免污染 QQ 自己的 Parcelable classloader）。
         */
        private fun restore(wrapper: Intent, field: java.lang.reflect.Field, holder: Any) {
            if (wrapper.component?.className != STUB_ACTIVITY) return
            @Suppress("DEPRECATION")
            val real = wrapper.getParcelableExtra<Intent>(EXTRA_REAL_INTENT) ?: return
            val extrasField = Intent::class.java.getDeclaredField("mExtras").apply { isAccessible = true }
            (extrasField.get(wrapper) as? Bundle)?.remove(EXTRA_REAL_INTENT)
            field.set(holder, real)
            Log.i(TAG, "restored real intent: ${real.component}")
        }
    }

    private const val STUB_ACTIVITY = "com.tencent.mobileqq.activity.photo.CameraPreviewActivity"
    private const val MODULE_PKG = "io.github.fnyoat.qqkuchiguse"
    private val APK_IN_PATH = Regex("(/[^\\s\\[\\]]*\\.apk)")
    private const val EXTRA_REAL_INTENT = "io.github.fnyoat.qqkuchiguse.ActProxy.REAL_INTENT"

    private class PackageManagerInvocationHandler(
        private val target: Any,
        private val app: Application,
        private val hostLoader: ClassLoader,
    ) : InvocationHandler {

        override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? {
            val a = args ?: emptyArray()
            if (method.name == "getActivityInfo") {
                val real = method.invoke(target, *a) as ActivityInfo?
                if (real != null) return real

                val component = a.getOrNull(0) as? ComponentName ?: return null
                if (component.packageName != ConfigBridge.HOST_PACKAGE) return null
                if (!isProxyActivity(component.className)) return null
                return makeProxyActivityInfo(component.className, a.getOrNull(1), app)
            }
            return method.invoke(target, *a)
        }
    }

    private fun makeProxyActivityInfo(
        className: String,
        flagsArg: Any?,
        app: Application,
    ): ActivityInfo? {
        return try {
            ActProxy::class.java.classLoader?.loadClass(className) ?: return null

            val flags = ((flagsArg as? Number)?.toLong() ?: 0L).toInt()
            var proto: ActivityInfo? = null
            var last: PackageManager.NameNotFoundException? = null
            var shellUsed = ""
            for (shell in SHELL_CANDIDATES) {
                try {
                    proto = app.packageManager
                        .getActivityInfo(ComponentName(ConfigBridge.HOST_PACKAGE, shell), flags)
                    shellUsed = shell
                    break
                } catch (e: PackageManager.NameNotFoundException) {
                    last = e
                }
            }
            val ai = proto ?: throw IllegalStateException(
                "no shell activity found, are we in the host?", last,
            )

            ai.targetActivity = null
            ai.taskAffinity = null
            ai.descriptionRes = 0
            ai.name = className
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ai.splitName = null
            }
            Log.i(TAG, "makeProxyActivityInfo: $className via $shellUsed")
            ai
        } catch (t: Throwable) {
            Log.w(TAG, "makeProxyActivityInfo failed: ${t.message}", t)
            null
        }
    }
}
