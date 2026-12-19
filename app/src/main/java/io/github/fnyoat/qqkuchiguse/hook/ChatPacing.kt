/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.hook

import io.github.fnyoat.qqkuchiguse.config.ChatTarget
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.lang.ref.WeakReference
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.ArrayDeque
import kotlin.random.Random

/**
 * sendMsg 可能在 QQ 的不同进程重复触发。用 QQ 私有缓存里一块固定大小的共享内存，
 * 在一个短临界区内领取“下一条原文”，同时记住被跳过的消息。锁内不执行反射或消息改写。
 * 只保存会话/消息的摘要、单调时钟和标志位，不保存号码、原文或统计。主进程启动时清空。
 */
internal class ChatPacing private constructor(
    private val slots: ByteBuffer,
    private val channel: FileChannel?,
) : Closeable {
    constructor() : this(ByteBuffer.allocate(SIZE), null)

    enum class Decision { PASS, ORIGINAL, COOLING, REPEATED }

    // 消息 ID 尚未分配时，只按同进程内消息列表的身份去重。弱引用不延长消息的寿命。
    private class Skipped(val chat: Long, val time: Long, obj: Any) : WeakReference<Any>(obj)
    private val placeholders = ArrayDeque<Skipped>()

    val hasState: Boolean get() = slots.getLong(0) != 0L

    companion object {
        private const val CHATS = 256
        private const val RECENT = 128
        private const val ROW = 24 // key, lastAffix, pending
        private const val SKIPS = CHATS * ROW
        private const val SIZE = SKIPS + RECENT * 16 // messageKey, timestamp
        private const val REPEAT_MS = 120_000L

        fun shared(path: File, reset: Boolean): ChatPacing {
            val file = RandomAccessFile(path, "rw")
            try {
                if (file.length() < SIZE) file.setLength(SIZE.toLong())
                val channel = file.channel
                val buf = channel.map(FileChannel.MapMode.READ_WRITE, 0, SIZE.toLong())
                return ChatPacing(buf, channel).also { if (reset) it.clear() }
            } catch (t: Throwable) {
                file.close()
                throw t
            }
        }

        private fun key(chat: ChatTarget, id: Long? = null): Long {
            val text = (if (chat.isGroup) "g/" else "s/") + chat.key + (id?.let { "/$it" } ?: "")
            val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            return ByteBuffer.wrap(digest).long.let { if (it == 0L) 1L else it }
        }
    }

    // 同一个 JVM 内，两个 FileChannel 同时锁定同一区域会抛异常，先用进程内锁串行化。
    private inline fun <T> locked(block: () -> T): T = synchronized(ChatPacing::class.java) {
        if (channel == null) block() else channel.lock().use { block() }
    }

    override fun close() { channel?.close() }

    fun clear() = locked {
        placeholders.clear()
        for (i in 0 until SIZE step 8) slots.putLong(i, 0L)
    }

    /** 优先回收最早冷却的槽位，不覆盖还在等待的手动请求。 */
    private fun row(key: Long, create: Boolean): Int {
        var oldest = -1
        for (i in 0 until SKIPS step ROW) {
            val stored = slots.getLong(i)
            if (stored == key) return i
            if (stored == 0L) {
                if (!create) return -1
                oldest = i
                break
            }
            if (!create) continue
            if (slots.getLong(i + 16) == 0L &&
                (oldest < 0 || slots.getLong(i + 8) < slots.getLong(oldest + 8))) oldest = i
        }
        if (oldest >= 0) {
            slots.putLong(oldest, key)
            slots.putLong(oldest + 8, 0L)
            slots.putLong(oldest + 16, 0L)
        }
        return oldest
    }

    fun pending(chat: ChatTarget): Boolean {
        if (!hasState) return false
        val key = key(chat)
        return runCatching {
            locked {
                val i = row(key, false)
                i >= 0 && slots.getLong(i + 16) != 0L
            }
        }.getOrDefault(false)
    }

    fun setPending(chat: ChatTarget, enabled: Boolean): Boolean {
        val key = key(chat)
        return locked {
            val i = row(key, enabled)
            if (i >= 0) slots.putLong(i + 16, if (enabled) 1L else 0L)
            i >= 0 || !enabled
        }
    }

    /** 时间取 elapsedRealtime，手动调整系统日期不会延长冷却。 */
    fun onAffixed(chat: ChatTarget, now: Long) {
        val key = key(chat)
        locked {
            val i = row(key, true)
            if (i >= 0) slots.putLong(i + 8, now.coerceAtLeast(1L))
        }
    }

    fun decide(
        chat: ChatTarget,
        messageId: Long,
        now: Long,
        cooldownSeconds: Int,
        cooldownPercent: Int,
        random: Random = Random.Default,
        envelope: Any? = null,
    ): Decision {
        // 未启用冷却、也未使用过原文按钮的进程，不必每条消息都计算摘要或竞争文件锁。
        if (!hasState) return Decision.PASS
        val chatKey = key(chat)
        // 0 和 -1 可能是未分配的占位值，不能让它们把后续不同消息一起挡掉。
        val msgKey = if (messageId == 0L || messageId == -1L) 0L else key(chat, messageId)
        return locked {
            val i = row(chatKey, false)
            if (i < 0) return@locked Decision.PASS
            if (msgKey == 0L && envelope != null && placeholders.any {
                it.chat == chatKey && it.get() === envelope && now - it.time in 0L..REPEAT_MS
            }) return@locked Decision.REPEATED
            var oldest = SKIPS
            if (msgKey != 0L) for (j in SKIPS until SIZE step 16) {
                val time = slots.getLong(j + 8)
                if (slots.getLong(j) == msgKey && now - time in 0L..REPEAT_MS) return@locked Decision.REPEATED
                if (time < slots.getLong(oldest + 8)) oldest = j
            }
            val last = slots.getLong(i + 8)
            val decision = when {
                slots.getLong(i + 16) != 0L -> {
                    slots.putLong(i + 16, 0L)
                    Decision.ORIGINAL
                }
                last > 0L && now - last in 0L until (cooldownSeconds * 1000L) &&
                    random.nextInt(100) >= cooldownPercent -> Decision.COOLING
                else -> Decision.PASS
            }
            if (msgKey != 0L && decision != Decision.PASS) {
                slots.putLong(oldest, msgKey)
                slots.putLong(oldest + 8, now)
            } else if (decision != Decision.PASS && envelope != null) {
                if (placeholders.size >= RECENT) placeholders.removeFirst()
                placeholders.addLast(Skipped(chatKey, now, envelope))
            }
            decision
        }
    }
}
