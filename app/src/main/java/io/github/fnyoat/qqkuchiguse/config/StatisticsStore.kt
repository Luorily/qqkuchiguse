/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.config

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import android.util.Log
import io.github.fnyoat.qqkuchiguse.engine.RewriteCounts
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 只统计已写入 QQ 消息元素的变化。一条多段消息只计一次。 */
internal data class Counts(
    val messages: Long = 0,
    val prefixes: Long = 0,
    val suffixes: Long = 0,
    val replacements: Long = 0,
    val kaomoji: Long = 0,
) {
    operator fun plus(other: Counts) = Counts(
        messages + other.messages, prefixes + other.prefixes, suffixes + other.suffixes,
        replacements + other.replacements, kaomoji + other.kaomoji,
    )

    fun toJson() = JSONObject().put("messages", messages).put("prefixes", prefixes)
        .put("suffixes", suffixes).put("replacements", replacements).put("kaomoji", kaomoji)

    companion object {
        fun read(o: JSONObject) = Counts(
            o.optLong("messages"), o.optLong("prefixes"), o.optLong("suffixes"),
            o.optLong("replacements"), o.optLong("kaomoji"),
        )
    }
}

internal class DailyStats(var counts: Counts = Counts(), val hours: LongArray = LongArray(24))

internal class StatsHistory {
    var total = Counts()
    val days = sortedMapOf<String, DailyStats>()

    fun add(day: String, changes: Counts, hour: Int?) {
        val entry = days.getOrPut(day) { DailyStats() }
        entry.counts += changes
        total += changes
        if (hour != null) entry.hours[hour] += changes.messages
    }

    fun merge(other: StatsHistory) {
        for ((date, day) in other.days) {
            add(date, day.counts, null)
            val hours = days.getValue(date).hours
            for (i in hours.indices) hours[i] += day.hours[i]
        }
    }

    /** 按本地日历补齐空白日期，跨月、跨年和夏令时切换都不能把 24 小时当作一天。 */
    fun snapshot(now: Calendar): StatsSnapshot {
        val calendar = now.clone() as Calendar
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = now.timeZone }
        calendar.add(Calendar.DAY_OF_MONTH, -29)
        val dates = List(30) {
            format.format(calendar.time).also { calendar.add(Calendar.DAY_OF_MONTH, 1) }
        }
        days.keys.retainAll(dates.toSet())
        val recent = dates.map { it to (days[it] ?: DailyStats()) }
        val week = LongArray(24)
        for ((_, day) in recent.takeLast(7)) {
            for (i in week.indices) week[i] += day.hours[i]
        }
        fun sum(n: Int) = recent.takeLast(n).fold(Counts()) { acc, (_, day) -> acc + day.counts }
        return StatsSnapshot(
            recent.last().second.counts, sum(7), sum(30), total,
            recent.map { (key, day) -> key to day.counts.messages },
            recent.last().second.hours.copyOf(), week,
        )
    }

    fun encode(): String {
        val byDay = JSONObject()
        for ((date, day) in days) {
            val row = day.counts.toJson()
            if (day.hours.any { it > 0 }) row.put("hours", JSONArray(day.hours.toList()))
            byDay.put(date, row)
        }
        return JSONObject().put("total", total.toJson()).put("days", byDay).toString()
    }

    companion object {
        fun decode(json: String): StatsHistory {
            val root = JSONObject(json)
            val history = StatsHistory()
            history.total = Counts.read(root.getJSONObject("total"))
            val days = root.getJSONObject("days")
            for (date in days.keys()) {
                val row = days.getJSONObject(date)
                val hours = row.optJSONArray("hours")
                history.days[date] = DailyStats(Counts.read(row), LongArray(24) { hours?.optLong(it) ?: 0L })
            }
            return history
        }
    }
}

internal data class StatsSnapshot(
    val today: Counts, val week: Counts, val month: Counts, val total: Counts,
    val days: List<Pair<String, Long>>, val todayByHour: LongArray, val weekByHour: LongArray,
)

/** 参考上游 v2.0 的合并写入。所有可变状态只在同一个后台线程访问，进程间用文件锁合并增量。 */
internal object StatisticsStore {
    private const val TAG = "KuchiguseStats"
    private val worker = Executors.newSingleThreadScheduledExecutor { job ->
        Thread(job, "KuchiguseStats").apply { isDaemon = true }
    }
    private var pending = StatsHistory()
    private var scheduled = false

    fun record(context: Context, changes: RewriteCounts, hourly: Boolean) {
        val now = System.currentTimeMillis()
        val app = context.applicationContext
        worker.execute {
            val date = Calendar.getInstance().apply { timeInMillis = now }
            val key = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(date.time)
            val counts = Counts(1, changes.prefixes.toLong(), changes.suffixes.toLong(),
                changes.replacements.toLong(), changes.kaomoji.toLong())
            pending.add(key, counts, if (hourly) date.get(Calendar.HOUR_OF_DAY) else null)
            if (!scheduled) {
                scheduled = true
                worker.schedule({
                    scheduled = false
                    if (pending.days.isNotEmpty()) transact(app, clear = false)
                }, 2, TimeUnit.SECONDS)
            }
        }
    }

    /** 打开统计页时同时提交尚未写入的计数。失败返回 null，保留待写增量和原文件。 */
    fun load(context: Context, clear: Boolean = false, onResult: (StatsSnapshot?) -> Unit) {
        val app = context.applicationContext
        worker.execute {
            val result = transact(app, clear)
            Handler(Looper.getMainLooper()).post { onResult(result) }
        }
    }

    private fun transact(context: Context, clear: Boolean): StatsSnapshot? = runCatching {
        val dir = checkNotNull(ConfigBridge.hostFile(context)?.parentFile)
        check(dir.isDirectory || dir.mkdirs() || dir.isDirectory)
        RandomAccessFile(File(dir, "stats.lock"), "rw").use { lock ->
            lock.channel.lock().use {
                val file = AtomicFile(File(dir, "stats.json"))
                if (clear) {
                    file.delete()
                    check(!file.baseFile.exists())
                    pending = StatsHistory()
                    return@runCatching StatsHistory().snapshot(Calendar.getInstance())
                }
                val history = if (file.baseFile.exists() || File(dir, "stats.json.bak").exists()) {
                    StatsHistory.decode(String(file.readFully(), Charsets.UTF_8))
                } else StatsHistory()
                history.merge(pending)
                val snapshot = history.snapshot(Calendar.getInstance())
                if (pending.days.isNotEmpty()) {
                    val bytes = history.encode().toByteArray(Charsets.UTF_8)
                    val out = file.startWrite()
                    try {
                        out.write(bytes)
                        file.finishWrite(out)
                    } catch (failure: Throwable) {
                        file.failWrite(out)
                        throw failure
                    }
                    pending = StatsHistory()
                }
                snapshot
            }
        }
    }.onFailure { Log.w(TAG, "Unable to update local statistics", it) }.getOrNull()
}
