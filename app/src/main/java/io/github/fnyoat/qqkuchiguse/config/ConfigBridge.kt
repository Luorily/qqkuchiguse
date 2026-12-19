/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.config

import android.content.Context
import android.os.FileObserver
import android.system.Os
import android.util.Log
import java.io.File

/**
 * 跨进程配置通道：一个 JSON 文件。子进程监听原子替换，发送时只读缓存。
 *
 * 文件位于 QQ 的 external files dir。启动时读入进程缓存，设置页保存或手动重载时更新缓存。
 */
object ConfigBridge {

    private const val TAG = "KuchiguseConfig"

    const val HOST_PACKAGE = "com.tencent.mobileqq"

    const val LISTS_ACTIVITY = "io.github.fnyoat.qqkuchiguse.SessionListsActivity"

    private const val DIR_NAME = "qqkuchiguse"
    private const val FILE_NAME = "config.json"

    /** 进程内缓存；null 表示还没在本次进程启动时读过盘。 */
    @Volatile
    private var cached: KuchiguseConfig? = null

    private var observer: FileObserver? = null

    /** 主进程在保存后直接更新缓存。QQ 子进程也可能收到 sendMsg，不能一直沿用启动时的风格。 */
    @Suppress("DEPRECATION")
    @Synchronized internal fun watchHostChanges(ctx: Context) {
        if (observer != null) return
        val dir = hostFile(ctx)?.parentFile ?: return
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return
        val app = ctx.applicationContext
        observer = object : FileObserver(dir.absolutePath, FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE or FileObserver.DELETE) {
            override fun onEvent(event: Int, path: String?) {
                if (path == FILE_NAME) runCatching { reloadResult(app) }
            }
        }.also { it.startWatching() }
    }

    /**
     * 当前进程是不是 QQ 宿主进程。
     *
     * 设置页从 QQ 进程里被拉起时为 true。此时 [appFile] 直接用宿主目录，读写都不需要
     * 任何权限，也就不存在「App 看得见、QQ 看不见」这类跨 uid 的错位。
     */
    fun inHostProcess(ctx: Context): Boolean =
        try {
            ctx.packageName == HOST_PACKAGE
        } catch (t: Throwable) {
            false
        }

    /** QQ 进程侧路径：用宿主自己的 external files dir，无需权限。 */
    fun hostFile(hostContext: Context): File? {
        val root = hostContext.getExternalFilesDir(null) ?: return null
        return File(File(root, DIR_NAME), FILE_NAME)
    }

    /** 设置页和名单页都使用所在进程的 external files dir。 */
    fun appFile(ctx: Context): File =
        hostFile(ctx) ?: throw IllegalStateException("not in the QQ process: " + ctx.packageName)

    fun parse(text: String?): KuchiguseConfig =
        if (text.isNullOrBlank()) KuchiguseConfig() else KuchiguseConfig.fromJson(text)

    /**
     * 读配置的三种结果，区别只有「默认值是不是该被当真」。
     *
     * 缺「所有文件访问权限」时 `File.exists()` 会因为看不见 QQ 的 Android/data 目录而
     * 返回 false，于是设置页静悄悄显示一份全是默认值的配置（maxLength=5），而 QQ 进程用
     * 自己的 getExternalFilesDir 读同一份文件、不需权限，实际用的是 10 —— 两边对不上还
     * 查不出来。所以必须把「还没配置过（默认值是对的）」和「读不到（默认值是骗人）」分开。
     */
    sealed interface Load {
        data class Ok(val cfg: KuchiguseConfig) : Load
        /** 文件确实不存在：第一次用，显示默认值没问题。 */
        data object Missing : Load
        /** 文件在（或应该在）但读不了：一般是缺 all-files access。 */
        data class Unreadable(val path: String, val cause: String) : Load
    }

    fun load(file: File?): Load {
        if (file == null) return Load.Missing
        val exists = try { file.exists() } catch (t: Throwable) { false }
        if (exists) {
            return try {
                Load.Ok(KuchiguseConfig.decode(file.readText()))
            } catch (t: Throwable) {
                Log.w(TAG, "read failed: ${file.absolutePath}", t)
                Load.Unreadable(file.absolutePath, t.toString())
            }
        }
        // 没看见这个文件：如果连父目录都读不了，那是权限问题而不是「还没配置过」。
        val parentReadable = try {
            // 首次保存前，QQ 的 files 目录存在，qqkuchiguse 子目录还未创建。
            val parent = file.absoluteFile.parentFile
            val existing = if (parent?.exists() == true) parent else parent?.parentFile
            existing != null && existing.isDirectory && existing.canRead() && existing.canExecute()
        } catch (t: Throwable) {
            false
        }
        return if (parentReadable) {
            Load.Missing
        } else {
            Log.w(TAG, "config dir not readable: ${file.absolutePath}")
            Load.Unreadable(file.absolutePath, "config dir not readable")
        }
    }
    fun read(file: File?): KuchiguseConfig = when (val r = load(file)) {
        is Load.Ok -> r.cfg
        else -> KuchiguseConfig.DEFAULT
    }

    fun write(file: File?, cfg: KuchiguseConfig): Boolean {
        if (file == null) return false
        return try {
            file.parentFile?.mkdirs()
            // 先写临时文件再 rename：rename 在同一目录内是原子的，这样即使写一半
            // 崩溃 / 掉电，磁盘上要么是旧配置要么是新配置，不会留下被截断的 JSON
            // —— 后者会被 fromJson 静默解析成「全默认」，等于把用户配置清空。
            val tmp = File.createTempFile("cfg-", ".tmp", file.absoluteFile.parentFile)
            try {
                tmp.writeText(cfg.toJson())
                Os.rename(tmp.absolutePath, file.absolutePath)
            } catch (failure: Throwable) {
                tmp.delete()
                throw failure
            }
            true
        } catch (t: Throwable) {
            Log.e(TAG, "write failed: ${file.absolutePath}", t)
            false
        }
    }

    /** 进程启动时调用一次：读盘并缓存。 */
    fun loadIntoCache(hostContext: Context): KuchiguseConfig {
        reloadResult(hostContext)
        return getCachedOrDefault()
    }

    internal fun reloadResult(ctx: Context): Load {
        val result = load(hostFile(ctx))
        when (result) {
            is Load.Ok -> cached = result.cfg
            Load.Missing -> cached = KuchiguseConfig.DEFAULT
            is Load.Unreadable -> Unit
        }
        return result
    }

    /** 用户手动同步：重新读盘并刷新缓存。 */
    fun reload(hostContext: Context): KuchiguseConfig = loadIntoCache(hostContext)

    /**
     * 取当前生效配置。**仅供 UI/手动同步**：若缓存为空会兜底读盘并填缓存。
     */
    fun current(hostContext: Context): KuchiguseConfig = cached ?: loadIntoCache(hostContext)

    /**
     * 仅供消息发送热路径：直接返回进程内缓存，**绝不读盘**。
     * 冷启动尚未读盘时返回内置默认配置。
     */
    fun getCachedOrDefault(): KuchiguseConfig = cached ?: KuchiguseConfig.DEFAULT

    /** hook 侧（QQ 进程内，用户在悬浮面板改动后）写配置并同步缓存。 */
    fun writeFromHost(hostContext: Context, cfg: KuchiguseConfig): Boolean {
        val ok = write(hostFile(hostContext), cfg)
        if (ok) cached = cfg
        return ok
    }

    /** App 侧（模块设置页）写配置。 */
    fun writeFromApp(ctx: Context, cfg: KuchiguseConfig): Boolean {
        val ok = write(appFile(ctx), cfg)
        // 设置页正常是从 QQ 里那颗齿轮拉起来的，所以它和 hook 在同一个进程、共用同一份
        // 缓存。这时候必须把缓存一起换掉：不然「已保存」弹出来，QQ 那边的 hook 还在用
        // 存盘前那份配置，白名单改了看着就像没生效。非宿主进程写的是另一个进程看不到的
        // 文件，不该碰缓存。
        if (ok && inHostProcess(ctx)) cached = cfg
        return ok
    }

    /** “恢复默认”：删掉配置文件并清缓存，下次读取回到内置默认值。 */
    fun delete(ctx: Context): Boolean =
        try {
            val file = appFile(ctx)
            val deleted = file.delete() || load(file) == Load.Missing
            if (deleted) cached = null
            deleted
        } catch (t: Throwable) {
            Log.w(TAG, "delete failed", t)
            false
        }
}
