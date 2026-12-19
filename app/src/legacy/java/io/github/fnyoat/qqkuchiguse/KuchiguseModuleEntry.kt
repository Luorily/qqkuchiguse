/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse

import android.app.Application
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.util.Log
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import io.github.fnyoat.qqkuchiguse.config.ConfigBridge
import io.github.fnyoat.qqkuchiguse.hook.KuchiguseCore
import io.github.fnyoat.qqkuchiguse.hook.KuchiguseCore.TAG
import io.github.fnyoat.qqkuchiguse.hook.QqHostStartup
import io.github.fnyoat.qqkuchiguse.hook.QqSendMsg
import io.github.fnyoat.qqkuchiguse.hook.QqSettingsInjector
import io.github.fnyoat.qqkuchiguse.hook.Reflect
import java.lang.reflect.Method

/**
 * legacy 风味入口：经典 Xposed API（`IXposedHookLoadPackage`）。
 *
 * 只做 hook 装配，业务逻辑全在 [KuchiguseCore]，与 modern 风味的
 * `XposedModule` 入口共用同一份实现。
 *
 * 冷启动注意：本回调跑在 `ActivityThread.handleBindApplication` 里
 * （`LoadedApk.getClassLoader` 内部），此时**不能** findClass/hook QQ 的类——
 * 在主线程上强制加载+校验 MsgService / InputDraftVMDelegate / ChatPie 会抢在
 * QQ 自己的 dex 后台准备之前，把冷启动拖慢好几秒。所以这里只挂一个
 * `Instrumentation.callApplicationOnCreate`，真正的安装挪到 onCreate 之后的后台线程。
 */
class KuchiguseModuleEntry : de.robv.android.xposed.IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != ConfigBridge.HOST_PACKAGE) return
        KuchiguseCore.setProcessName(lpparam.processName)
        Log.i(TAG, "loaded in ${KuchiguseCore.processName}")
        val dispatch = Instrumentation::class.java.getDeclaredMethod("callApplicationOnCreate", Application::class.java)
        XposedBridge.hookMethod(dispatch, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (param.hasThrowable()) return
                val app = param.args[0] as Application
                QqHostStartup.afterApplicationCreate(
                    app, ::hookActivityTakeover, ::hookSendMsg, ::hookQqSettingsEntry, ::hookChatLifecycle,
                )
            }
        })
    }

    private fun hookSendMsg(loader: ClassLoader) {
        val sendMsg = QqSendMsg.resolve(loader)
        XposedBridge.hookMethod(sendMsg, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val args = param.args
                KuchiguseCore.applyToSendMsgArgs(args.toList(), args[1])
            }
        })
        Log.i(TAG, "sendMsg hooked in ${KuchiguseCore.processName}")
    }

    private fun hookActivityTakeover() {
        try {
            val m = Class.forName("android.app.Instrumentation").getDeclaredMethod(
                "newActivity", ClassLoader::class.java, String::class.java, Intent::class.java,
            )
            XposedBridge.hookMethod(m, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val className = param.args.getOrNull(1) as? String
                    if (ActProxy.isProxyActivity(className)) {
                        val a = ActProxy.takeOverActivity(className, RuntimeException("stub"))
                        if (a != null) param.result = a
                    }
                }
            })
            Log.i(TAG, "activity takeover hook installed")
        } catch (t: Throwable) {
            Log.w(TAG, "activity takeover hook failed: ${t.message}", t)
        }
        try {
            val m = Class.forName("android.app.Instrumentation").getDeclaredMethod(
                "callActivityOnCreate", android.app.Activity::class.java, Bundle::class.java,
            )
            XposedBridge.hookMethod(m, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val activity = param.args.getOrNull(0) as? android.app.Activity
                    if (activity != null) ActProxy.onProxyActivityCreating(activity)
                }
            })
            Log.i(TAG, "activity resource inject hook installed")
        } catch (t: Throwable) {
            Log.w(TAG, "activity resource inject hook failed: ${t.message}", t)
        }
        try {
            val m = Class.forName("android.app.Instrumentation").getDeclaredMethod(
                "callActivityOnNewIntent", android.app.Activity::class.java, Intent::class.java,
            )
            XposedBridge.hookMethod(m, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.args.getOrNull(0) as? android.app.Activity ?: return
                    val intent = param.args.getOrNull(1) as? Intent
                    ActProxy.checkExternalOpenSettingsIntent(activity, intent)
                }
            })
        } catch (t: Throwable) {
            Log.w(TAG, "callActivityOnNewIntent hook failed: ${t.message}")
        }
    }

    private fun hookQqSettingsEntry(loader: ClassLoader) {
        val clickInstaller: (Method, (Any?) -> Boolean) -> Unit = { clickMethod, handler ->
            XposedBridge.hookMethod(clickMethod, object : XC_MethodHook() {
                override fun beforeHookedMethod(clickParam: MethodHookParam) {
                    if (handler(clickParam.thisObject)) {
                        clickParam.result = null
                    }
                }
            })
        }
        try {
            for (m in QqSettingsInjector.findConfigProviderMethods(loader)) {
                XposedBridge.hookMethod(m, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        param.result = QqSettingsInjector.onConfigProviderBuilt(
                            thisObj = param.thisObject,
                            args = param.args ?: emptyArray(),
                            originalResult = param.result,
                            loader = loader,
                            installClickHook = clickInstaller,
                        )
                    }
                })
                Log.i(TAG, "hooked QQ setting provider: ${m.declaringClass.name}.${m.name}")
            }
            for (target in QqSettingsInjector.findQuiAdapterTargets(loader)) {
                XposedBridge.hookMethod(target, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        QqSettingsInjector.onQuiAdapterGroupsPassed(
                            args = param.args ?: emptyArray(),
                            loader = loader,
                            installClickHook = clickInstaller,
                        )
                    }
                })
                Log.i(TAG, "hooked QUI adapter target: ${target.declaringClass.simpleName}.${target.name}")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "hookQqSettingsEntry failed: ${t.message}", t)
        }
    }

    /**
     * 聊天相关的三组信号，分工明确：
     *  - [hookDraftVmSignals]：草稿 VM 给出「聊天页开 / 切走 / 关掉」，驱动气泡显隐；
     *  - [hookSessionTracking]：ChatPie + AIO 数据类给出「当前会话是谁」（压栈 / 出栈）；
     *  - [hookAppResumeSignal]：QQ 回前台时把气泡挂回去。
     */
    private fun hookChatLifecycle(loader: ClassLoader) {
        hookDraftVmSignals(loader)
        hookSessionTracking(loader)
        hookAppResumeSignal(loader)
    }

    /**
     * 草稿 VM 的生命周期。`InputDraftVMDelegate` 每次进入聊天页都会新建一个，
     * 所以它的构造 / onStop / onDestroy 是稳定的显隐信号。
     */
    private fun hookDraftVmSignals(loader: ClassLoader) {
        val clsName = DRAFT_VM
        val clazz = try {
            XposedHelpers.findClass(clsName, loader)
        } catch (t: Throwable) {
            Log.w(TAG, "class $clsName not found", t)
            return
        }
        Log.i(TAG, "found chat class $clsName")
        try {
            XposedBridge.hookAllConstructors(clazz, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    Log.i(TAG, "chat page opened: draft vm created")
                    KuchiguseCore.onChatShown()
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    // 构造返回时 VM 里通常已经注入好会话对象，顺手捕获一次
                    KuchiguseCore.onChatVmBuilt(param.thisObject)
                }
            })
            Log.i(TAG, "hooked $clsName.<init> -> chat shown")
        } catch (t: Throwable) {
            Log.e(TAG, "ctor hook failed for $clsName", t)
        }
        try {
            // 切走（进后台、跳别的 Activity）：只收气泡，会话还在，栈不动
            for (m in clazz.declaredMethods.filter { it.name in HIDE_METHODS }) {
                XposedBridge.hookMethod(m, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        KuchiguseCore.onChatHidden()
                    }
                })
                Log.i(TAG, "hooked $clsName.${m.name} -> chat stopped")
            }
            // 真退出会话：清栈。
            // 这里**不能**用 ChatPie.onDestroy —— QQ 复用 pie 实例，切换聊天时它也会触发，
            // 照它弹栈会把紧接着要用的会话提前弹掉（实测第二个聊天就没会话了）。草稿 VM
            // 是每页一个，它销毁即这一页结束；KuchiguseCore 里做了防抖，跨过「切聊天」。
            for (m in clazz.declaredMethods.filter { it.name == "onDestroy" }) {
                XposedBridge.hookMethod(m, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        Log.i(TAG, "chat page closing: draft vm destroyed")
                        KuchiguseCore.onChatPageClosed()
                    }
                })
                Log.i(TAG, "hooked $clsName.onDestroy -> chat closed")
            }
        } catch (t: Throwable) {
            Log.e(TAG, "lifecycle hook failed for $clsName", t)
        }
    }

    /**
     * 当前会话是谁 —— 维护一条「AIO 创建时压栈、聊天页结束时弹栈」的栈。
     *
     * 这里额外加了两个兜底捕获点（AIOParam / AIOSession 的构造与 setter），因为 NT 侧的
     * 类名和字段名逐版本变动，只押一个点很容易整个取不到。
     */
    private fun hookSessionTracking(loader: ClassLoader) {
        val pieClass = try {
            XposedHelpers.findClass(CHAT_PIE, loader)
        } catch (t: Throwable) {
            Log.w(TAG, "class $CHAT_PIE not found; session tracking limited", t)
            null
        }
        if (pieClass != null) {
            val pieMethods = Reflect.instanceMethods(pieClass)
            // AIO 创建入口。不写死方法名：名字里同时含
            // aio 和 创建/初始化 语义的全部挂上，混淆换了字母也照样命中。
            for (m in pieMethods.filter { isAioCreate(it.name) }) {
                XposedBridge.hookMethod(m, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        KuchiguseCore.onChatPieTouched(param.thisObject)
                    }
                })
                Log.i(TAG, "hooked ${m.declaringClass.name}.${m.name} -> aio create")
            }
            // 聊天页 View 生命周期：进聊天页时就把「主人」认下来。子类构造器没法提前
            // 枚举，光靠构造 hook 的话 owner 会一直是 null（会话就归不到任何聊天页上）。
            for (m in pieMethods.filter { isPieLifecycle(it) }) {
                XposedBridge.hookMethod(m, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        KuchiguseCore.onChatPieTouched(param.thisObject)
                    }
                })
                Log.i(TAG, "hooked ${m.declaringClass.name}.${m.name} -> pie owner")
            }
            // 这里**不**挂 ChatPie.onDestroy 做弹栈：切换聊天时旧页的 onDestroy 也会
            // 触发，弹栈会把紧接着要用的会话提前弹掉。出栈交给草稿 VM 的 onDestroy。
            XposedBridge.hookAllConstructors(pieClass, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    // 就这一次捕获。曾经还补一个 500ms 后的延迟捕获，等 AIO 挂上来，
                    // 但它会在「开聊天后很快退出」时把已经关掉的页面重新压回栈里 ——
                    // 草稿 VM 的清栈 debounce 只有 250ms，早就跑完了。
                    KuchiguseCore.onChatPieCreated(param.thisObject)
                }
            })
            Log.i(TAG, "hooked $CHAT_PIE.<init> -> session capture")
        }

        // 兜底捕获点：AIOParam / AIOSession 的构造与 setter 就是「会话被绑定」的瞬间。
        for (name in arrayOf(AIO_PARAM, AIO_SESSION)) {
            val cls = try {
                XposedHelpers.findClass(name, loader)
            } catch (t: Throwable) {
                Log.w(TAG, "class $name not found", t)
                continue
            }
            XposedBridge.hookAllConstructors(cls, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    KuchiguseCore.onChatVmBuilt(param.thisObject)
                }
            })
            for (m in Reflect.instanceMethods(cls).filter { it.name.startsWith("set") && it.parameterTypes.size == 1 }) {
                XposedBridge.hookMethod(m, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        KuchiguseCore.onChatVmBuilt(param.thisObject)
                    }
                })
                Log.i(TAG, "hooked ${cls.simpleName}.${m.name} -> session capture")
            }
        }
    }

    /** 名字里同时有 aio 和 创建/初始化 语义 —— 就是 AIO 创建入口。 */
    private fun isAioCreate(name: String): Boolean {
        if (!name.contains("aio", ignoreCase = true)) return false
        return AIO_LIFECYCLE_HINTS.any { name.contains(it, ignoreCase = true) }
    }

    /**
     * 聊天页 View 生命周期里一定会走、而且是 **QQ 自己声明** 的方法。
     *
     * 必须排除 `android.view.View` 上声明的那些：挂上去的话整个 QQ 里每个 View 都会
     * 走我们的回调。所以只认 `com.tencent` 声明处。
     */
    private fun isPieLifecycle(m: Method): Boolean {
        if (!m.declaringClass.name.startsWith("com.tencent")) return false
        if (m.parameterTypes.isNotEmpty()) return false
        return m.name in PIE_LIFECYCLE
    }

    /**
     * QQ 回到前台时把气泡挂回去（聊天 VM 还活着的场景）。
     * QQ 的 NT 类混淆，onResume 可能在父类上，所以沿继承链往上找。
     */
    private fun hookAppResumeSignal(loader: ClassLoader) {
        try {
            var activityClass: Class<*>? = XposedHelpers.findClass(
                "com.tencent.mobileqq.activity.SplashActivity",
                loader,
            )
            var resumeMethod: java.lang.reflect.Method? = null
            while (activityClass != null && resumeMethod == null) {
                resumeMethod = try {
                    activityClass.getDeclaredMethod("onResume")
                } catch (t: Throwable) {
                    null
                }
                if (resumeMethod == null) {
                    activityClass = activityClass.superclass
                }
            }
            if (resumeMethod != null) {
                XposedBridge.hookMethod(resumeMethod, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        KuchiguseCore.onAppResumed()
                    }
                })
                Log.i(TAG, "hooked SplashActivity.onResume -> app resumed")
            } else {
                Log.w(TAG, "SplashActivity.onResume not found in class hierarchy")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "SplashActivity.onResume hook failed", t)
        }
    }

    companion object {
        private const val DRAFT_VM = "com.tencent.mobileqq.aio.input.draft.InputDraftVMDelegate"
        private const val CHAT_PIE = "com.tencent.aio.base.chat.ChatPie"
        private const val AIO_PARAM = "com.tencent.aio.data.AIOParam"
        private const val AIO_SESSION = "com.tencent.aio.data.AIOSession"

        /** 名字里同时含 aio + 这些语义的就是 AIO 创建入口。 */
        private val AIO_LIFECYCLE_HINTS = arrayOf("create", "init", "attach", "bind")

        /** 聊天页 View 生命周期（只认 QQ 自己声明的那些）。 */
        private val PIE_LIFECYCLE = setOf(
            "onAttachedToWindow",
            "onDetachedFromWindow",
            "onFinishInflate",
            "onCreate",
            "onStart",
            "onResume",
            "onInit",
            "init",
            "onViewCreated",
            "onSetup",
            "onFirstShow",
        )

        private val HIDE_METHODS = setOf("onStop", "onPause", "onDetach")

        /** 手动同步入口（悬浮面板「立刻重载配置」）。 */
        @JvmStatic
        fun syncConfigNow(context: android.content.Context) = KuchiguseCore.syncConfigNow(context)
    }
}
