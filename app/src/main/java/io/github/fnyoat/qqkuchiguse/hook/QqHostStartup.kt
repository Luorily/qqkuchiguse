/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.hook

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import io.github.fnyoat.qqkuchiguse.ActProxy
import io.github.fnyoat.qqkuchiguse.config.ConfigBridge
import io.github.fnyoat.qqkuchiguse.hook.KuchiguseCore.TAG
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

internal object QqHostStartup : Application.ActivityLifecycleCallbacks {
    private val started = AtomicBoolean()

    @Volatile
    var sendHookInstalled: Boolean? = null
        private set

    fun afterApplicationCreate(
        created: Application,
        installActivityHooks: () -> Unit,
        installSendHook: (ClassLoader) -> Unit,
        installSettingsHooks: (ClassLoader) -> Unit,
        installChatHooks: (ClassLoader) -> Unit,
    ) {
        // QQ 9.3.90 的 RFix 代理会在 onCreate 中替换 Application，并可切换类加载器。
        // Instrumentation 调用返回后，从 QQ 的 Context 取得此时真正承载界面的 Application。
        val app = created.applicationContext as? Application ?: created
        if (app.packageName != ConfigBridge.HOST_PACKAGE || !started.compareAndSet(false, true)) return
        val loader = app.classLoader
        KuchiguseCore.bind(app, KuchiguseCore.processName)
        val isMain = KuchiguseCore.isMainProcess()
        if (isMain) {
            ActProxy.install(app, loader)
            runCatching { installActivityHooks() }
                .onFailure { Log.e(TAG, "settings activity hook failed", it) }
        }
        if (!isMain) runCatching { ConfigBridge.watchHostChanges(app) }
            .onFailure { Log.w(TAG, "config file observer unavailable", it) }
        runCatching { ConfigBridge.loadIntoCache(app) }
            .onSuccess { Log.i(TAG, "config loaded: enabled=${it.enabled} affixes=${it.affixes.size} scope=${it.scope}") }
            .onFailure { Log.w(TAG, "config preload failed", it) }
        runCatching { app.registerActivityLifecycleCallbacks(this) }
            .onFailure { Log.w(TAG, "registerActivityLifecycleCallbacks failed", it) }

        thread(name = "kuchiguse-install", isDaemon = true) {
            runCatching { installSendHook(loader) }
                .onSuccess { sendHookInstalled = true }
                .onFailure {
                    sendHookInstalled = false
                    Log.e(TAG, "sendMsg hook failed in ${KuchiguseCore.processName}", it)
                }
            if (isMain) {
                runCatching { installSettingsHooks(loader) }
                    .onFailure { Log.e(TAG, "settings hook failed", it) }
                runCatching { installChatHooks(loader) }
                    .onFailure { Log.e(TAG, "chat lifecycle hook failed", it) }
            }
        }
    }

    override fun onActivityResumed(activity: Activity) = KuchiguseCore.onHostActivityResumed(activity)
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
