/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.engine

import io.github.fnyoat.qqkuchiguse.config.AffixItem
import io.github.fnyoat.qqkuchiguse.config.AffixKind
import io.github.fnyoat.qqkuchiguse.config.CaptionKind
import io.github.fnyoat.qqkuchiguse.config.KaomojiCatalog
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig
import io.github.fnyoat.qqkuchiguse.config.Mood
import io.github.fnyoat.qqkuchiguse.config.PanguMode
import io.github.fnyoat.qqkuchiguse.config.Scope
import io.github.fnyoat.qqkuchiguse.config.TailParticleMode
import io.github.fnyoat.qqkuchiguse.util.MathExprEvaluator
import kotlin.random.Random
import kotlin.math.roundToInt

/**
 * 核心消息转换引擎：分句 → 三道概率门控（总概率池 / 句长门槛 / 对仗强制）→ 加权随机贴一个
 * 前/后缀。纯 URL、纯 emoji、疑似随机串组成的句子可配置忽略。
 */
object KuchiguseEngine {

    /**
     * 句子边界：`。（）！？…，` 加换行。**只认全角**，ASCII `,` `.` `!` `?` 不切句
     * （`hello, i love you` 一个口癖，`hello，i love you` 两个）；连续 ≥2 个 `.` / `．` 是例外，
     * 那是省略号，按 [DOT_RUN_LIMIT] 切。必须含换行：否则上一行的密钥
     * 会把后面那行正常的话一起拖下水。用 when 而非字符串常量：两张表迟早不同步，而漏一个标点
     * 会同时弄乱切句和口癖位置。
     */
    private fun isChunkBoundary(c: Char): Boolean = when (c) {
        '。', '（', '）', '！', '？', '…', '，', '\n', '\r' -> true
        else -> false
    }

    private const val DOT_RUN_LIMIT = 2

    /** 句尾波浪号。只在最后一句的口癖后面补，见 [KuchiguseConfig.affixTailTilde]。 */
    private const val TAIL_TILDE = "~"

    /**
     * 句号补在口癖**之后**（「我爱你喵。」），再加波浪号就是「我爱你喵~。」——整条收尾只容得下一
     * 个符号，所以两者互斥；同开时波浪号静默失效，界面上看不出来。
     */
    private fun tailTildeEnabled(cfg: KuchiguseConfig): Boolean =
        cfg.affixTailTilde && !cfg.botChinesePeriod

    // 合并搜索时先匹配完整网址，避免子路径里的 IP 再次命中，产生重叠的遮罩区间。
    private const val PATH = "(?::[0-9]{1,5})?(?:[/?#][a-z0-9_.~:/?#\\[\\]@!$&'()*+,;=%-]*)?"
    private const val DOMAIN = "(?:https?://\\S+|ftp://\\S+|(?:www\\.|\\b)[a-z0-9][a-z0-9-]*(?:\\.[a-z0-9-]+)*\\.[a-z]{2,}\\b$PATH)"
    private const val IPV4 = "\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b$PATH"
    private val domains = Regex("(?i)$DOMAIN")
    private val ips = Regex("(?i)$IPV4")
    private val links = Regex("(?i)$DOMAIN|$IPV4")

    private fun linkRegex(cfg: KuchiguseConfig): Regex? = when {
        cfg.ignoreUrl && cfg.ignoreIpv4 -> links
        cfg.ignoreUrl -> domains
        cfg.ignoreIpv4 -> ips
        else -> null
    }

    // 避开邮箱和网址中的 @。QQ 在提及和命令之间也可能插入不换行空格或四分之一全角空格。
    private val command = Regex("(?:^|[^a-zA-Z0-9_./@-])@[^@\\s\\p{Zs}/]{0,64}[\\s\\p{Zs}]*/")

    fun looksLikeCommand(text: String): Boolean =
        '@' in text && '/' in text && command.containsMatchIn(text)

    internal fun blockedMessage(text: String, cfg: KuchiguseConfig): Boolean =
        hitsBlockKeyword(text, cfg) || (cfg.commandIgnore && looksLikeCommand(text))

    private fun blocksSuffix(core: String, cfg: KuchiguseConfig): Boolean =
        cfg.suffixBlockKeywords.any { it.isNotEmpty() && core.endsWith(it) }

    /**
     * 图片 / 表情 / 平底锅的外显描述。返回要写进字段的整串，null 表示这个元素不该动。
     *
     * 就是「底句 + 口癖」（`[图片] 喵`）。底句由调用方给：元素上已经有自己的说明就用那一句，
     * 没有就取 QQ 自己那句默认占位符（见 `QqPlaceholder`）——**不是**写死的 `image`，也不是
     * 文件名，QQ 从来不显示文件名。用户能改的只有后面接什么。
     *
     * 抽签没中就返回 null，也就是**一个字都不写**：底句保持 QQ 自己的（或者用户自己写的那句），
     * 不该因为没抽到口癖就把底句换成别的。
     *
     * 幂等：sendMsg 在主进程和子进程都 hook，同一张图会被处理不止一次，所以
     * [origin] 里已经接过口癖就放过（见 [alreadyGlued]），不会叠成「喵喵」。
     *
     * 这里**不**走 [process]：那套会替换词、补句号、判对仗、截长度，每一样作用在这一行字上都是
     * 错的。抽签闸门仍然共用（见 [drawCaptionAffix]），所以概率、名单、屏蔽词跟发消息时是
     * 一个口径。
     *
     * [kind] 决定这一类自己怎么配：关掉没有、底句换不换、口癖用哪张表，见
     * [KuchiguseConfig.captionEnabled] / [KuchiguseConfig.affixesFor]。图片、动画表情、普通表情、
     * 表情泡泡是四类，各选各的档位；档位选「用公共口癖表」的四类共用一张表，不是各自一份。
     */
    fun imageCaption(cfg: KuchiguseConfig, kind: CaptionKind, base: String, origin: String?): String? {
        if (!cfg.captionEnabled(kind)) return null
        if (base.isBlank()) return null
        if (hitsBlockKeyword(base, cfg) || (!origin.isNullOrEmpty() && hitsBlockKeyword(origin, cfg))) return null
        val list = cfg.affixesFor(kind)
        if (!origin.isNullOrEmpty() && alreadyGlued(origin, list)) return null
        val affix = drawCaptionAffix(list, cfg, base) ?: return null
        glueInsideBrackets(base, affix)?.let { return it }
        return glueAffix(
            base,
            affix.text,
            atEnd = affix.kind == AffixKind.SUFFIX,
            spaceCjkLatin = cfg.panguMode != PanguMode.OFF,
            spaceLatinLatin = cfg.affixSpaceLatinLatin,
        )
    }

    /**
     * 图片/表情的随机底句：抽中就返回那句话，没抽中返回 null，让调用方退回 QQ 自己那句。
     *
     * [gateText] 是这条消息当前的底句（QQ 那句占位符，或元素上自己写的说明），闸门就拿它来判，
     * 跟 [imageCaption] 判的是同一句，所以屏蔽词、概率是一个口径：把「图片」屏蔽了，两边都不动。
     *
     * 刻意不调 [pruneAffixMisses]：那份计数是按整张表 retain 的，拿底句这张临时表去裁会把
     * 口癖的计数全删掉。记账键是 kind+文本，底句表用完即弃也不影响它跨发送累积。
     *
     * 模块总开关和这一类自己的开关都在这里先判一遍：底句抽出来最后还是要过 [imageCaption]
     * 才写得进去，先判是省掉一次白抽，语义上也跟写入口径一致。
     *
     * 底句和口癖是两次独立抽签：这里抽底句，[imageCaption] 再抽口癖，两次都过才既换底句又
     * 带口癖；底句没抽中时口癖仍可能接在 QQ 那句上，所以「出字」的概率不等于单看这处。
     */
    fun randomCaptionBase(cfg: KuchiguseConfig, kind: CaptionKind, gateText: String): String? {
        if (!cfg.enabled) return null
        // 只有「随机底句（整条消息）」这一档才抽，其余三档底句照 QQ 原样
        if (!cfg.captionRandomBase(kind)) return null
        if (hitsBlockKeyword(gateText, cfg)) return null
        val pool = cfg.basesFor(kind).mapNotNull { t -> t.trim().takeIf { it.isNotEmpty() } }
        if (pool.isEmpty()) return null
        val items = pool.map { AffixItem(AffixKind.SUFFIX, it, 100) }
        val plan = ChunkPlan(
            raw = gateText,
            forced = false,
            ignored = false,
            dots = 0.0,
            operable = true,
            lenProb = cfg.lengthProbability(gateText.length),
        )
        val plans = listOf(plan)
        finishPlans(plans, cfg, poolProbability(cfg, plans, gateText))
        if (!shouldProcess(plan)) return null
        val picked = pickAffix(items, cfg.affixRepeatPenalty)?.text ?: return null
        // 抽中的那句自己命中屏蔽词就不用了，退回 QQ 那句，而不是把屏蔽词发出去。
        return if (hitsBlockKeyword(picked, cfg)) null else picked
    }

    /**
     * 屏蔽词判定，[process] 和外显描述共用一份，免得两处口径不一样。
     *
     * 每条消息都会过这里，所以走下标而不是 `any {}`：后者对 List 也要先 `iterator()`，等于
     * 每条消息白扔一个迭代器（blockKeywords 为空时也是）。
     */
    private fun hitsBlockKeyword(text: String, cfg: KuchiguseConfig): Boolean {
        val words = cfg.blockKeywords
        for (i in words.indices) {
            val w = words[i]
            if (w.isNotEmpty() && text.contains(w)) return true
        }
        return false
    }

    /**
     * 括号占位符把口癖塞进括号里：`[图片]` 接 `喵` 得 `[图片喵]`，不是 `[图片]喵`。
     *
     * QQ 那句默认描述整个就是一对括号，括号外再挂东西看着像多说了半句。凑不齐成对的 `[...]`
     * 就返回 null，退回 [glueAffix] 按原样接在后面，不硬塞。
     */
    private fun glueInsideBrackets(base: String, affix: AffixItem): String? {
        val text = affix.text
        if (text.isEmpty()) return null
        val body = base.trim()
        if (body.length < 2 || !body.startsWith("[") || !body.endsWith("]")) return null
        return if (affix.kind == AffixKind.PREFIX) {
            "[" + text + body.substring(1)
        } else {
            body.substring(0, body.length - 1) + text + "]"
        }
    }

    /**
     * 字段里是不是已经接过口癖了。sendMsg 在主进程和子进程都被 hook，同一张图会被处理不止一次，
     * 第二次读到的值已经带着口癖，不挡住就会叠成「[图片喵]喵」。
     *
     * 塞进括号之后整句以 `]` 收尾，所以括号内也要认，只看结尾会漏。
     */
    private fun alreadyGlued(origin: String, items: List<AffixItem>): Boolean {
        if (origin.isEmpty()) return false
        val body = origin.trim()
        val close = body.lastIndexOf(']')
        val inner = if (body.startsWith("[") && close > 0) body.substring(1, close) else null
        return items.any { a ->
            val t = a.text
            if (t.isEmpty()) return@any false
            val atStart = a.kind == AffixKind.PREFIX
            if (inner != null) {
                if (atStart) inner.startsWith(t) else inner.endsWith(t)
            } else if (atStart) {
                body.startsWith(t)
            } else {
                body.endsWith(t)
            }
        }
    }

    /**
     * 抽一个口癖，闸门跟发送时是同一套：概率池 → 保底名额 → 掷骰子 → 记账
     * （[poolProbability] / [finishPlans] / [shouldProcess] / [pickAffix]）。
     * 少了的只有替换、补句号、对仗、截长度那几步 —— 它们对一行描述没有意义。
     *
     * 刻意**不**走 [isIgnorable]：那一套是给正文用的「整句只是个链接就别碰」，而这里算的是
     * 一行短标签，判成不可处理只会让这个开关白开。
     */
    private fun drawCaptionAffix(items: List<AffixItem>, cfg: KuchiguseConfig, base: String): AffixItem? {
        if (items.isEmpty()) return null
        pruneAffixMisses(items)
        val text = base.trim()
        val plan = ChunkPlan(
            raw = base,
            forced = false,
            ignored = false,
            dots = 0.0,
            operable = true,
            lenProb = cfg.lengthProbability(text.length),
        )
        val plans = listOf(plan)
        finishPlans(plans, cfg, poolProbability(cfg, plans, base))
        if (!shouldProcess(plan)) return null
        return pickAffix(items, cfg.affixRepeatPenalty)?.takeIf { it.text.isNotEmpty() }
    }

    /** 正文转换。没有变化时返回 null。图片外显和预览都不会记入发送统计。 */
    fun process(text: String, cfg: KuchiguseConfig): String? =
        processElement(text, cfg, allowKaomoji = true)

    /** QQ 可能把一条消息拆成多个元素，只有真正位于末尾的文本允许抽颜文字。 */
    internal fun processElement(
        text: String,
        cfg: KuchiguseConfig,
        allowKaomoji: Boolean,
        counts: RewriteCounts? = null,
    ): String? = rewrite(text, cfg, allowKaomoji, counts, previews = null)

    private fun rewrite(
        text: String,
        cfg: KuchiguseConfig,
        allowKaomoji: Boolean,
        counts: RewriteCounts?,
        previews: MutableList<ChunkPreview>?,
    ): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        if (!cfg.enabled || blockedMessage(trimmed, cfg) || hasCustomFace(trimmed, cfg)) {
            if (previews != null) for (raw in splitSentences(text)) {
                previews.add(ChunkPreview(raw, 0.0, false, true, false, raw))
            }
            return null
        }

        val plans = classifyChunks(splitSentences(trimmed), cfg)
        if (cfg.affixes.isNotEmpty()) {
            val forced = plans.any { it.forced }
            val pool = poolProbability(cfg, plans, trimmed, forced)
            if (forced || Random.nextDouble() < pool) {
                finishPlans(plans, cfg, pool)
                if (previews == null) pruneAffixMisses(cfg.affixes)
                rewritePlans(plans, cfg, counts, preview = previews != null)
            } else if (previews != null) {
                for (plan in plans) if (plan.operable) plan.dots = pool
            }
        }

        // 补标点不依赖抽签。改写后再补，避免自定义的多字符句末符号被切分、替换或挤到口癖前面。
        for ((i, plan) in plans.withIndex()) {
            if (cfg.botChinesePeriod && (i == plans.lastIndex ||
                    (cfg.lineEndsSentence && plan.raw.last().let { it == '\r' || it == '\n' }))) {
                plan.result = appendPeriod(plan.raw, plan.result, cfg)
            }
            if (cfg.panguMode == PanguMode.WHOLE_MESSAGE) plan.result = panguSpaces(plan.result, cfg)
        }
        if (allowKaomoji && cfg.kaomojiEnabled && cfg.kaomojiProbability > 0) {
            appendKaomoji(plans, cfg, counts, preview = previews != null)
        }

        // 只改消息内容。尤其是 @ 元素后的前导空格和行末换行，应当原样交还 QQ。
        val start = text.indexOfFirst { !it.isWhitespace() }
        val lead = text.substring(0, start)
        val trail = text.substring(start + trimmed.length)
        val out = buildString(text.length) {
            for ((i, plan) in plans.withIndex()) {
                val before = if (i == 0) lead else ""
                val after = if (i == plans.lastIndex) trail else ""
                append(before).append(plan.result).append(after)
                previews?.add(ChunkPreview(
                    before + plan.raw + after, plan.dots, plan.forced, plan.ignored,
                    plan.result != plan.raw, before + plan.result + after, plan.affix, plan.kaomoji,
                ))
            }
        }
        return out.takeIf { it != text }
    }

    /** 用户手打的自定义表情可能紧贴正文、末尾还带标点。纯字母的自定义项不要误伤单词。 */
    private fun hasCustomFace(text: String, cfg: KuchiguseConfig): Boolean {
        if (cfg.kaomojiList === KaomojiCatalog.faces) return false
        val unpunctuated = text.trimEnd { isTrailingPunct(it) || it.isWhitespace() }
        return cfg.kaomojiList.any { face ->
            if (face.isEmpty() || face in KaomojiCatalog.moods) return@any false
            val end = when {
                text.endsWith(face) -> text.length
                unpunctuated.endsWith(face) -> unpunctuated.length
                else -> return@any false
            }
            end == face.length || text[end - face.length - 1].isWhitespace() || face.any { !it.isLetterOrDigit() }
        }
    }

    private fun appendKaomoji(
        plans: List<ChunkPlan>,
        cfg: KuchiguseConfig,
        counts: RewriteCounts?,
        preview: Boolean,
    ) {
        // 重复的全角标点可能各占一段。只允许越过标点，不能把前一句的表情放到后一句或链接后面。
        val last = plans.lastOrNull { !isPunctPlaceholder(it.raw) } ?: return
        if (last.affix == null) return
        val body = last.result.trimEnd()
        val end = trailingDecorStart(body)
        if (end == 0 || !body[end - 1].isLetterOrDigit()) return
        if ((end until body.length).any { !isTrailingPunct(body[it]) && !body[it].isWhitespace() }) return
        if (endsProtected(body.substring(0, end), cfg) || last.suffixBlocked) return
        val face = Kaomoji.draw(last.raw, cfg, preview) ?: return
        plans.last().apply {
            result += " $face"
            kaomoji = face
        }
        if (counts != null) counts.kaomoji++
    }

    /** 有没有这个类型的口癖。走下标遍历，`any {}` 对 List 也会取迭代器。 */
    private fun hasKind(items: List<AffixItem>, kind: AffixKind): Boolean {
        for (i in items.indices) if (items[i].kind == kind) return true
        return false
    }

    /**
     * 总概率池：先读配置，密集时再自动压一档。发送和预览必须算出同一个数，否则预览上标的百分比和
     * 实际抽签对不上。
     */
    private fun poolProbability(
        cfg: KuchiguseConfig,
        plans: List<ChunkPlan>,
        trimmed: String,
        hasForcedCouplet: Boolean = false,
    ): Double {
        var prob = parseProbability(cfg.probabilityExpr)
        if (!cfg.lengthAutoAdjustPool) return prob
        if (hasForcedCouplet) return prob
        var operable = 0
        for (p in plans) if (p.operable) operable++
        if (operable < 5) return prob
        val totalChars = trimmed.length
        val expectedOps = prob * operable
        if (totalChars > 0 && expectedOps / totalChars >= 0.4) prob *= 0.8
        return prob
    }

    /** 一个 chunk 的全部排版结论。[dots] 可变，好让 [finishPlans] 就地填概率。 */
    private class ChunkPlan(
        val raw: String,
        val forced: Boolean,
        val ignored: Boolean,
        var dots: Double = 0.0,
        /** 纯标点块没有正文可贴，折进 [operable]；算一次存下来，别在三处重复逐字符判断。 */
        val operable: Boolean = false,
        /** `cfg.lengthProbability(句长)`，以前在同一句上算三遍（eligible、dots、保底排序）。 */
        val lenProb: Double = 0.0,
        val suffixBlocked: Boolean = false,
    ) {
        var result: String = raw
        var affix: AffixItem? = null
        var kaomoji: String? = null
    }

    /**
     * 每个 chunk 的分类，**整个流水线只跑一遍**（isCoupletLike 要数汉字、isIgnorable 要跑 URL 正则，
     * 都不便宜）。统一在 trim 过的句身上判定：这两个判定对首尾空白都不敏感。
     */
    private fun classifyChunks(chunks: List<String>, cfg: KuchiguseConfig): List<ChunkPlan> {
        val plans = ArrayList<ChunkPlan>(chunks.size)
        val hasPrefix = hasKind(cfg.affixes, AffixKind.PREFIX)
        val finalOnly = cfg.scope == Scope.LAST_SENTENCE
        val last = if (finalOnly) chunks.indexOfLast { !isPunctPlaceholder(it) && trailingDecorStart(it.trim()) > 0 } else -1
        for ((index, raw) in chunks.withIndex()) {
            if (finalOnly && index != last) {
                plans.add(ChunkPlan(raw, forced = false, ignored = true))
                continue
            }
            val text = raw.trim()
            val forced = cfg.antithesisEnabled && isCoupletLike(text)
            val suffixBlocked = cfg.suffixBlockKeywords.isNotEmpty() && blocksSuffix(sentenceCore(text), cfg)
            val blocked = !hasPrefix && (suffixBlocked || isSuffixBlockedByParticle(text, cfg))
            val ignored = (!forced && isIgnorable(text, cfg)) || blocked
            plans.add(
                ChunkPlan(
                    raw = raw,
                    forced = forced && !blocked,
                    suffixBlocked = suffixBlocked,
                    ignored = ignored,
                    dots = 0.0,
                    operable = !forced && !ignored && !isPunctPlaceholder(text) &&
                        trailingDecorStart(text) > 0,
                    lenProb = cfg.lengthProbability(text.length),
                ),
            )
        }
        return plans
    }

    /**
     * 填命中概率和保底名额。必须整段跑在 [shouldProcess] 的掷骰子之前——中间插一次随机调用会让预览
     * 抽到和实际发送不同的口癖。名额按 `guaranteeCap` 封顶（句长够得着 `maxLength`），否则短句也
     * 保底，看着像「每句都加喵」。
     */
    private fun finishPlans(
        plans: List<ChunkPlan>,
        cfg: KuchiguseConfig,
        poolProb: Double,
    ): List<ChunkPlan> {
        var operableCount = 0
        var eligible = 0
        var best: ChunkPlan? = null
        for (p in plans) {
            p.dots = when {
                p.forced -> 1.0
                p.operable -> poolProb * p.lenProb
                else -> 0.0
            }
            if (!p.operable) continue
            operableCount++
            if (p.lenProb == 1.0) eligible++
            if (best == null || p.lenProb > best.lenProb) best = p
        }
        if (best == null) return plans

        // 稳定性 = stability × 可操作句数 + minGuaranteed。stability <= 0 表示关掉，只留保底数。
        val expectedOps = poolProb * operableCount
        val stability = if (cfg.stability.isFinite() && cfg.stability > 0) cfg.stability else 0.0
        // 保底按「够长」的句子数封顶：长度概率打满（字数 >= maxLength）才配拿保底。一条都够不着时
        // 留 1 个，保证消息不会被整条跳过——否则 maxLength=10 时 6 个字的中文短句也会保底。
        val guaranteeCap = maxOf(eligible, 1)
        var remaining = ((expectedOps * stability).roundToInt().toLong() + cfg.stabilityMinGuaranteed)
            .coerceAtMost(guaranteeCap.toLong()).toInt()
        if (remaining <= 0) return plans
        if (eligible == 0) {
            best.dots = 1.0
            return plans
        }
        // 名额至多等于满概率句数，按原文顺序分给这些句子即可，同概率时先出现的优先。
        for (p in plans) {
            if (p.operable && p.lenProb == 1.0) {
                p.dots = 1.0
                if (--remaining == 0) break
            }
        }
        return plans
    }

    private fun shouldProcess(plan: ChunkPlan): Boolean {
        if (plan.forced) return true
        if (!plan.operable) return false
        return plan.dots > 0 && Random.nextDouble() < plan.dots
    }

    /** 发送与预览共用概率、词条和排版逻辑。只有实际发送会更新防复读计数。 */
    private fun rewritePlans(
        plans: List<ChunkPlan>,
        cfg: KuchiguseConfig,
        counts: RewriteCounts?,
        preview: Boolean,
    ) {
        val tildeAt = if (tailTildeEnabled(cfg)) plans.indexOfLast { it.operable } else -1
        var shared: AffixItem? = null
        var lockedKind: AffixKind? = null
        for ((i, plan) in plans.withIndex()) {
            if (!shouldProcess(plan)) continue
            if (plan.suffixBlocked && (shared?.kind ?: lockedKind) == AffixKind.SUFFIX) continue
            val kind = if (plan.suffixBlocked) AffixKind.PREFIX else lockedKind
            val affix = shared ?: if (preview) pickWeighted(cfg.affixes, cfg.affixRepeatPenalty, kind)
                else pickAffix(cfg.affixes, cfg.affixRepeatPenalty, kind)
            if (affix == null || affix.text.isEmpty()) continue
            if (cfg.scope == Scope.WHOLE_MESSAGE) shared = affix
            else if (!cfg.allowPrefixSuffixTogether) lockedKind = affix.kind
            plan.result = rewriteSentence(plan, affix, cfg, tailTilde = i == tildeAt && !plan.suffixBlocked, counts)
            if (counts != null) when (plan.affix?.kind) {
                AffixKind.PREFIX -> counts.prefixes++
                AffixKind.SUFFIX -> counts.suffixes++
                null -> Unit
            }
        }
    }

    private fun isPunctPlaceholder(s: String): Boolean {
        val t = s.trim()
        if (t.isEmpty()) return true
        // 字符集逐字枚举——扩成区间会把全角字母数字（Ａ、０）也判成纯标点。
        // 含半角 ? ! ~ . , ; 与全角 ～，防止纯「???」「!!!」「~~~」被贴上口癖。
        for (c in t) {
            val ok = when (c) {
                '。', '！', '？', '…', '（', '）', ' ', '「', '」', '、', '，', '；',
                '!', '?', '~', '～', '.', '．', ',', ';' -> true
                else -> false
            }
            if (!ok) return false
        }
        return true
    }

    // 句尾标点字符表：含全角与常见半角句末标点（! ? ~ ～ ; 等），使「你在干嘛呢?」「好呀~」
    // 的后缀口癖与句末语气词判定都能准确落在标点之前。
    private fun isTrailingPunct(c: Char): Boolean = when (c) {
        '。', '！', '？', '…', '（', '）', '，', '；', '.', '．', '!', '?', '~', '～', ';' -> true
        else -> false
    }

    private fun isSpaceOrTab(c: Char): Boolean = c == ' ' || c == '\t'

    private fun isLineTerminator(c: Char): Boolean =
        c == '\n' || c == '\r' || c == '\u0085' || c == '\u2028' || c == '\u2029'

    /** 末尾那一个行终止符有多长（0/1/2），没有就是 0。`\r\n` 算两个，且只认这个顺序。 */
    private fun finalTerminatorLen(s: String, n: Int): Int {
        if (n >= 2 && s[n - 2] == '\r' && s[n - 1] == '\n') return 2
        if (n > 0 && isLineTerminator(s[n - 1])) return 1
        return 0
    }

    /** 向前跳过空格和制表符，返回其前标点串的起点。没有标点时返回 -1。 */
    private fun punctRunEndingAt(s: String, anchor: Int): Int {
        var i = anchor
        while (i > 0 && isSpaceOrTab(s[i - 1])) i--
        var j = i
        while (j > 0 && isTrailingPunct(s[j - 1])) j--
        return if (j == i) -1 else j
    }

    /** 末尾标点可带空格和制表符，也可紧靠最后一个行终止符。返回值不含行终止符。 */
    fun trailingPunct(s: String): String {
        val anchor = s.length - finalTerminatorLen(s, s.length)
        val start = punctRunEndingAt(s, anchor)
        return if (start >= 0) s.substring(start, anchor) else ""
    }

    /** 按用户原来的句尾决定是否补标点，避免对口癖自身、链接、已有表情重复补符号。 */
    private fun appendPeriod(raw: String, result: String, cfg: KuchiguseConfig): String {
        val head = raw.trimEnd()
        if (head.isEmpty() || !head.last().isLetterOrDigit()) return result
        val period = cfg.botPeriod.ifBlank { "。" }
        if (head.endsWith(period) || trailingDecorStart(head) < head.length ||
            isIgnorable(head, cfg) || endsProtected(head, cfg)) return result
        val end = result.trimEnd()
        if (end.endsWith(period) || (cfg.emotionalEnabled && end.lastOrNull()?.let(::isTrailingPunct) == true)) return result
        return end + period + result.substring(end.length)
    }

    /**
     * 口癖与正文之间要不要补空格，只在贴口癖的那一个接缝上调用。中文↔英文看 [spaceCjkLatin]，英文↔英文
     * 看 [spaceLatinLatin]；中文↔中文两边都不管。任一边已是空白或标点就不补。
     */
    private fun needsSpace(
        left: Char,
        right: Char,
        spaceCjkLatin: Boolean,
        spaceLatinLatin: Boolean,
    ): Boolean {
        if (left.isWhitespace() || right.isWhitespace()) return false
        if (!left.isLetterOrDigit() || !right.isLetterOrDigit()) return false
        val leftCjk = isCjkChar(left)
        val rightCjk = isCjkChar(right)
        if (leftCjk != rightCjk) return spaceCjkLatin
        if (!leftCjk) return spaceLatinLatin
        return false
    }

    /**
     * 整条消息扫一遍，汉字和西文相接处补空格（「这是QQ消息」→「这是 QQ 消息」）。
     *
     * 两边都是汉字不补（「你好喵」），有一边是标点、空白、emoji 也不补（「你好，喵」）。
     * 链接整段跳过：开了忽略链接时，`example.com中文` 这种贴着域名的中文不能被拆开，
     * 否则用户看到的是坏掉的网址。
     */
    private fun panguSpaces(text: String, cfg: KuchiguseConfig): String {
        if (text.length < 2) return text
        val protected = protectedMask(text, cfg)
        val sb = StringBuilder(text.length + 8)
        sb.append(text[0])
        for (i in 1 until text.length) {
            if (protected?.get(i) != true && protected?.get(i - 1) != true && panguNeedsSpace(text[i - 1], text[i])) sb.append(' ')
            sb.append(text[i])
        }
        return sb.toString()
    }

    private fun panguNeedsSpace(left: Char, right: Char): Boolean {
        if (left.isWhitespace() || right.isWhitespace()) return false
        val leftCjk = isCjkChar(left)
        if (leftCjk == isCjkChar(right)) return false
        return (if (leftCjk) right else left).isLetterOrDigit()
    }

    /** 汉字与假名，不含中文标点。 */
    private fun isCjkChar(c: Char): Boolean {
        val cp = c.code
        return cp in 0x3040..0x30FF || cp in 0x3400..0x4DBF ||
            cp in 0x4E00..0x9FFF || cp in 0xF900..0xFAFF
    }

    /** 把 [affix] 接到 [text] 的 [atEnd]，按两个开关各管一种接缝补空格。 */
    private fun glueAffix(
        text: String,
        affixText: String,
        atEnd: Boolean,
        spaceCjkLatin: Boolean,
        spaceLatinLatin: Boolean,
    ): String {
        if (text.isEmpty() || affixText.isEmpty()) return if (atEnd) text + affixText else affixText + text
        val (left, right) = if (atEnd) {
            text[text.length - 1] to affixText[0]
        } else {
            affixText[affixText.length - 1] to text[0]
        }
        val spaced = needsSpace(left, right, spaceCjkLatin, spaceLatinLatin)
        return when {
            atEnd && spaced -> "$text $affixText"
            atEnd -> text + affixText
            spaced -> "$affixText $text"
            else -> affixText + text
        }
    }

    /**
     * 这句话是不是已经贴过口癖了。**两端都要看**，只查一端的话第一遍贴前缀、第二遍抽到后缀就变成
     * 一句话前后各挂一个。**对所有已配置口癖查**，不只这次抽中的——sendMsg 在主进程和子进程都被
     * hook，同一条消息会被处理不止一次。
     */
    private fun alreadyGlued(sentence: String, body: String, cfg: KuchiguseConfig): Boolean {
        if (sentence.isEmpty()) return false
        // 自定义句末符号可以包含文字（如「啾！」）。二次处理也要看见它前面的口癖。
        val periodBody = if (cfg.botChinesePeriod) stripTrailingDecor(cfg.botPeriod).first else ""
        val stem = if (periodBody.isEmpty()) body else body.removeSuffix(periodBody).trimEnd()
        if (cfg.emotionalEnabled && cfg.affixes.any { it.kind == AffixKind.SUFFIX && it.text == "喵" }) {
            for (mood in Mood.entries) {
                val variant = cfg.moodSuffix(mood)
                val plain = sentenceCore(variant)
                if (sentence.endsWith(variant) || (plain.isNotEmpty() &&
                        (body.endsWith(plain) || stem.endsWith(plain)))) return true
            }
        }
        for (a in cfg.affixes) {
            val t = a.text
            if (t.isEmpty()) continue
            if (sentence.startsWith(t) || body.endsWith(t) || stem.endsWith(t) || sentence.endsWith(t)) return true
            val plain = stripTrailingDecor(t).first
            if (plain.isNotEmpty() && plain != t && (body.endsWith(plain) || stem.endsWith(plain))) return true
            if (plain.isEmpty()) {
                val start = sentence.lastIndexOf(t)
                if (start >= 0 && stripTrailingDecor(sentence.substring(start + t.length)).first.isBlank()) return true
            }
        }
        return false
    }

    /**
     * 把一条预览切成 前导空白 / 句身 / 尾部空白。界面必须先摘出这三段再拼，否则「%」会被拼到换行
     * 之后、显示到下一行，口癖也会因为尾巴挂着换行而定位不到。
     */
    fun splitChunkWhitespace(raw: String): Triple<String, String, String> {
        val bodyStart = raw.indexOfFirst { !it.isWhitespace() }
        val bodyEnd = raw.indexOfLast { !it.isWhitespace() } + 1
        if (bodyStart < 0 || bodyEnd <= bodyStart) return Triple(raw, "", "")
        return Triple(raw.substring(0, bodyStart), raw.substring(bodyStart, bodyEnd), raw.substring(bodyEnd))
    }

    /**
     * 把 [affix] 贴到 [raw] 上，句读之外的前后空白留在原位（切出来的每句都带着自己的分隔符，
     * 只有句身该被改写）。真实发送和预览都走这一个函数。
     *
     * [tailTilde] 为真时在口癖后补波浪号：只有最后一句会传 true，且必须真的贴上了口癖才传 ——
     * 波浪号跟着口癖，没中签的句子不加。
     */
    private fun rewriteSentence(
        plan: ChunkPlan,
        affix: AffixItem,
        cfg: KuchiguseConfig,
        tailTilde: Boolean,
        counts: RewriteCounts?,
    ): String {
        val raw = plan.raw
        val body = raw.trim()
        if (body.isEmpty()) return raw
        val result = transformSentence(body, plan, affix, cfg, tailTilde, counts)
        if (body.length == raw.length) return result
        val start = raw.indexOfFirst { !it.isWhitespace() }
        return raw.substring(0, start) + result + raw.substring(start + body.length)
    }

    private fun transformSentence(
        sentence: String,
        plan: ChunkPlan,
        affix: AffixItem,
        cfg: KuchiguseConfig,
        tailTilde: Boolean,
        counts: RewriteCounts?,
    ): String {
        val s = applyReplacements(sentence, cfg, counts)
        val core = sentenceCore(s)
        val decor = s.substring(core.length)
        if (core.isBlank() || alreadyGlued(s, core, cfg)) return s
        if (affix.kind == AffixKind.PREFIX) {
            // 句首就是链接或密钥的话，前缀贴上去等于改写了它，这个句子放弃。
            if (startsProtected(s, cfg)) return s
            plan.affix = affix
            val glued = glueAffix(
                s,
                affix.text,
                atEnd = false,
                spaceCjkLatin = cfg.panguMode != PanguMode.OFF,
                spaceLatinLatin = cfg.affixSpaceLatinLatin,
            )
            // 前缀在句首，「紧跟口癖」没意义，所以波浪号落在句尾。
            return if (tailTilde) glued + TAIL_TILDE else glued
        }
        // 句末正好是链接或密钥，后缀不能贴上去。
        if (endsProtected(core, cfg) || blocksSuffix(core, cfg)) return s

        // 句末语气词处理（如「你在干嘛呢？」「好累啊~」）。
        val targetBody = when (cfg.tailParticleMode) {
            TailParticleMode.OFF -> core
            TailParticleMode.SKIP -> {
                if (matchTailParticle(core, cfg) != null) return s
                core
            }
            TailParticleMode.REPLACE -> {
                val match = matchTailParticle(core, cfg)
                if (match == null) {
                    core
                } else {
                    // 纯叹词（如单独一句「啊？」「唉」「哦」）剥掉语气词后没有主干，不强行替换成「喵？」
                    if (match.stem.isEmpty() || endsProtected(match.stem, cfg)) return s
                    if (alreadyGlued(s, match.stem, cfg)) {
                        return match.stem + (if (tailTilde) TAIL_TILDE else "") + decor
                    }
                    match.stem
                }
            }
        }

        if (blocksSuffix(targetBody, cfg)) return s
        val finalAffix = emotionalSuffix(affix, sentence, decor, cfg)
        plan.affix = finalAffix
        // 波浪号紧跟口癖，也就是在句尾标点和 emoji 前面。用户自己敲的标点、表情留在原位。
        val glued = glueAffix(
            targetBody,
            finalAffix.text,
            atEnd = true,
            spaceCjkLatin = cfg.panguMode != PanguMode.OFF,
            spaceLatinLatin = cfg.affixSpaceLatinLatin,
        )
        val extraTilde = tailTilde && !isTrailingPunct(glued.last()) &&
            !decor.trimStart().startsWith("~") && !decor.trimStart().startsWith("～")
        return glued + (if (extraTilde) TAIL_TILDE else "") + decor
    }

    /** 仅替换已经抽中的「喵」。手写的标点和词表里其他口癖优先，图片不参与。 */
    private fun emotionalSuffix(
        affix: AffixItem, sentence: String, decor: String, cfg: KuchiguseConfig,
    ): AffixItem {
        if (!cfg.emotionalEnabled || affix.text != "喵") return affix
        val mood = Kaomoji.moodOf(sentence)
        if (mood == Mood.NEUTRAL) return affix
        val variant = cfg.moodSuffix(mood)
        if (variant.isBlank() || hitsBlockKeyword(variant, cfg)) return affix
        val plain = variant.trimEnd(::isTrailingPunct)
        if (plain.isBlank()) return affix
        val extra = variant.substring(plain.length)
        val existing = decor.trimStart()
        // 用户输入的问号、波浪号和省略号原样保留，不叠成「喵？？」「喵～~」。
        val usePlain = existing.isNotEmpty() && (
            extra.any { it == '?' || it == '？' || it == '…' } ||
                (extra.any { it == '~' || it == '～' } && existing.any { it == '~' || it == '～' }) ||
                (extra.any { it == '!' || it == '！' } && existing.first() in "!！") ||
                (extra.any { it == '.' || it == '。' } && existing.first() in ".。") ||
                (extra.isNotEmpty() && existing.startsWith(extra))
            )
        return affix.copy(text = if (usePlain) plain else variant)
    }

    /**
     * 剥离句末连续交替出现的标点与 emoji（如 `？😂`、`😂~`、`！！`），返回 `(句干, 尾部装饰)`。
     * 确保无论是「呢？😂」还是「呢😂？」都能准确剥到「呢」字上，后缀口癖也始终落在标点与表情之前。
     */
    fun stripTrailingDecor(s: String): Pair<String, String> {
        val end = trailingDecorStart(s)
        return s.substring(0, end) to s.substring(end)
    }

    /** 把正文和表情间的空白留在口癖后面，例如「好呀 😂」替换为「好喵 😂」。 */
    private fun sentenceCore(s: String): String = s.substring(0, trailingDecorStart(s)).trimEnd()

    private fun trailingDecorStart(s: String): Int {
        var end = s.length
        while (end > 0) {
            val textStart = TailDecorations.startBefore(s, end)
            if (textStart < end) {
                end = textStart
                while (end > 0 && isSpaceOrTab(s[end - 1])) end--
                continue
            }
            val anchor = end - finalTerminatorLen(s, end)
            // 逐个剥离标点，让完整的「（笑）」先于结尾右括号被识别。
            var punctEnd = anchor
            while (punctEnd > 0 && isSpaceOrTab(s[punctEnd - 1])) punctEnd--
            if (punctEnd > 0 && isTrailingPunct(s[punctEnd - 1])) {
                val wrapped = TailDecorations.startBefore(s, punctEnd)
                end = if (wrapped < punctEnd) wrapped else punctEnd - 1
            } else {
                if (anchor != end) break
                val emojiStart = trailingEmojiStart(s, punctEnd)
                if (emojiStart == punctEnd) break
                end = emojiStart
            }
        }
        return end
    }

    /** 句末语气词匹配结果：[stem] 为去掉句末语气词后的句干，[particleSpan] 为被剥离的语气词片段。 */
    data class TailParticleMatch(val stem: String, val particleSpan: String)

    /**
     * 识别 [core]（已剥去句尾标点与 emoji 的句干）是否以配置的语气词收尾。
     *
     * - 按长度优先匹配最长的语气词（如同时配了「的说」与「说」，优先命中「的说」）；
     * - 若命中单字语气词，连带剥离紧邻的叠字（如「好啊啊啊」→ 句干「好」+ 语气词「啊啊啊」）；
     * - 若 [core] 以 [KuchiguseConfig.tailProtectedWords] 中的保护词收尾（如「网吧」「酒吧」「干嘛」），
     *   且保护词长于语气词，则视为固定实词，返回 null 不触发语气词规则。
     */
    fun matchTailParticle(core: String, cfg: KuchiguseConfig): TailParticleMatch? {
        if (cfg.tailParticleMode == TailParticleMode.OFF) return null
        if (core.isEmpty() || cfg.tailParticles.isEmpty()) return null
        var matched: String? = null
        val particles = cfg.tailParticles
        for (i in particles.indices) {
            val p = particles[i]
            if (p.isEmpty() || !core.endsWith(p)) continue
            if (matched == null || p.length > matched.length) {
                matched = p
            }
        }
        val p = matched ?: return null

        val protectedWords = cfg.tailProtectedWords
        for (i in protectedWords.indices) {
            val w = protectedWords[i]
            if (w.length > p.length && core.endsWith(w)) {
                return null
            }
        }

        var stemEnd = core.length - p.length
        if (p.length == 1) {
            val ch = p[0]
            while (stemEnd > 0 && core[stemEnd - 1] == ch) {
                stemEnd--
            }
        }
        return TailParticleMatch(
            stem = core.substring(0, stemEnd),
            particleSpan = core.substring(stemEnd),
        )
    }

    /** 该分句在纯后缀配置下是否会因句末语气词规则而放弃贴口癖（用于分类阶段不抢占保底名额）。 */
    private fun isSuffixBlockedByParticle(trimmedSentence: String, cfg: KuchiguseConfig): Boolean {
        if (cfg.tailParticleMode == TailParticleMode.OFF || trimmedSentence.isEmpty()) return false
        val s = applyReplacements(trimmedSentence, cfg)
        val core = sentenceCore(s)
        if (core.isEmpty() || alreadyGlued(s, core, cfg)) return false
        val match = matchTailParticle(core, cfg) ?: return false
        return when (cfg.tailParticleMode) {
            TailParticleMode.SKIP -> true
            TailParticleMode.REPLACE -> match.stem.isEmpty() || endsProtected(match.stem, cfg)
            TailParticleMode.OFF -> false
        }
    }

    fun trailingEmojiRun(text: String): String = text.substring(trailingEmojiStart(text, text.length))

    private fun trailingEmojiStart(text: String, endExclusive: Int): Int {
        var end = endExclusive
        while (end > 0) {
            val cp = text.codePointBefore(end)
            if (!isEmojiCodePoint(cp) && cp != 0x200D) break
            end -= Character.charCount(cp)
        }
        return end
    }

    private fun emojiRunEnd(text: String, start: Int): Int {
        var i = start
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (!isEmojiCodePoint(cp)) break
            i += Character.charCount(cp)
            while (i < text.length) {
                val n = text.codePointAt(i)
                if (n == 0xFE0F || n == 0xFE0E || n == 0x200D || n in 0x1F3FB..0x1F3FF) {
                    i += Character.charCount(n)
                } else break
            }
        }
        return i
    }

    private fun isEmojiCodePoint(cp: Int): Boolean {
        return (cp in 0x1F000..0x1FAFF) ||
            (cp in 0x2600..0x27BF) ||
            (cp in 0x2B00..0x2BFF) ||
            (cp in 0x1F1E6..0x1F1FF) ||
            (cp in 0x1F3FB..0x1F3FF) ||
            cp == 0xFE0F || cp == 0xFE0E ||
            cp == 0x00A9 || cp == 0x00AE
    }

    /** 正文替换与整条盘古排版也要绕开受保护片段。无命中时不分配遮罩。 */
    private fun protectedMask(text: String, cfg: KuchiguseConfig): BooleanArray? {
        var mask: BooleanArray? = null
        fun mark(start: Int, end: Int) {
            val marked = mask ?: BooleanArray(text.length).also { mask = it }
            marked.fill(true, start, end)
        }
        if (mayContainUrl(text)) linkRegex(cfg)?.findAll(text)?.forEach { mark(it.range.first, it.range.last + 1) }
        if (cfg.ignoreRandomLike) forSecretTokens(text, ::mark)
        return mask
    }

    private fun applyReplacements(text: String, cfg: KuchiguseConfig, counts: RewriteCounts? = null): String {
        if (cfg.replacements.none { it.from.isNotEmpty() && it.from in text && it.from != it.to }) return text
        val mask = protectedMask(text, cfg)
        val end = trailingDecorStart(text)
        fun replacePart(part: String): String {
            var s = part
            for (r in cfg.replacements) {
                if (r.from.isEmpty() || r.from == r.to || r.from !in s) continue
                if (counts != null) {
                    var i = s.indexOf(r.from)
                    while (i >= 0) {
                        counts.replacements++
                        i = s.indexOf(r.from, i + r.from.length)
                    }
                }
                s = s.replace(r.from, r.to)
            }
            return s
        }
        if (mask == null) return replacePart(text.substring(0, end)) + text.substring(end)
        return buildString(text.length) {
            var first = 0
            while (first < end) {
                var until = first + 1
                while (until < end && mask[until] == mask[first]) until++
                if (mask[first]) append(text, first, until) else append(replacePart(text.substring(first, until)))
                first = until
            }
            append(text, end, text.length)
        }
    }

    /**
     * 分句。边界：。！？…，全角括号、连续点号（≥2）、emoji 串后有文字。emoji 留在左侧，使后缀落在
     * emoji 之前。
     */
    fun splitSentences(text: String): List<String> {
        val chunks = mutableListOf<String>()
        val curBuf = StringBuilder()
        var bodyEnd = -1
        var i = 0
        while (i < text.length) {
            val decorationEnd = TailDecorations.endAt(text, i)
            if (decorationEnd > i) {
                curBuf.append(text, i, decorationEnd)
                i = decorationEnd
                continue
            }
            if (isEmojiCodePoint(text.codePointAt(i))) {
                val runEnd = emojiRunEnd(text, i)
                // 整串一次走完，避免逐个表情反复扫描剩余文本或拆开 ZWJ 组合。
                if (bodyEnd < 0) bodyEnd = sentenceCore(text).length
                val endsChunk = curBuf.isNotEmpty() && runEnd < bodyEnd && !isChunkBoundary(text[runEnd]) &&
                    TailDecorations.endAt(text, runEnd) == runEnd
                curBuf.append(text, i, runEnd)
                if (endsChunk) {
                    chunks.add(curBuf.toString())
                    curBuf.setLength(0)
                }
                i = runEnd
                continue
            }
            val c = text[i]
            if (c == '.' || c == '．') {
                var j = i
                while (j < text.length && (text[j] == '.' || text[j] == '．')) j++
                if (j - i >= DOT_RUN_LIMIT) {
                    curBuf.append(text, i, j)
                    if (curBuf.isNotEmpty()) { chunks.add(curBuf.toString()); curBuf.setLength(0) }
                    i = j
                    continue
                }
                curBuf.append(c)
                i++
                continue
            }
            if (isChunkBoundary(c)) {
                curBuf.append(c)
                if (curBuf.isNotEmpty()) { chunks.add(curBuf.toString()); curBuf.setLength(0) }
            } else {
                curBuf.append(c)
            }
            i++
        }
        if (curBuf.isNotEmpty()) chunks.add(curBuf.toString())
        return chunks
    }

    /**
     * 概率表达式求值，夹在 0..1，按表达式字符串缓存（一条消息处理中配置不会变）。表达式是用户手写的，
     * 两件事要兜住：算错（除零、括号不配对）退回 1.0，不悄悄变成 100%；夹到 1 之后检测器至少显示
     * 真实的 100%，而不是一路传下去的 5000%。
     */
    private fun parseProbability(expr: String): Double {
        if (expr.isBlank()) return 1.0
        val key = expr.trim()
        lastProb.get()?.let { if (it.expr == key) return it.value }
        val v = try { MathExprEvaluator.evaluate(key) } catch (_: Throwable) { 1.0 }
        val clamped = v.coerceIn(0.0, 1.0)
        lastProb.set(ProbCache(key, clamped))
        return clamped
    }

    private data class ProbCache(val expr: String, val value: Double)

    // 一次求值结果必须整体可读：expr 和 value 分成两个字段的话，两个线程交叉写就会
    // 读到「A 的表达式配 B 的值」，概率凭空变一次。
    private val lastProb = java.util.concurrent.atomic.AtomicReference<ProbCache?>(null)

    /** 每个 affix 连续没被选中的次数。key 是 kind+text，配置里删掉的残留计数会在下次抽取时清掉。 */
    private val affixMisses = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** 上一次真正抽中的那条，[pickAffix] 记账时写。[pickWeighted] 只读它，不遍历 affixMisses。 */
    @Volatile
    private var lastPicked: String? = null

    /** 连续 [AFFIX_STARVE_THRESHOLD] 次没被选中后，进入「饿了就猛涨」的那一段。 */
    private const val AFFIX_STARVE_THRESHOLD = 5

    /**
     * 加权随机选一个前/后缀（互斥）。刚被选中的按 [repeatPenaltyPercent] 降权；连续没被选中的按饿死
     * 次数涨权，未达 [AFFIX_STARVE_THRESHOLD] 时 +25%/次，达到后 +200%/次。权重现算，下限 1 保证
     * 只有一个 affix、或降权到 0 时也挑得出东西。
     *
     * [onlyKind] 非空时只在该类型里挑，权重置 0 的条目等价于不在候选集里（抽签循环减到负数就
     * 返回，所以永远选不到它们）。
     */
    fun pickWeighted(
        items: List<AffixItem>,
        repeatPenaltyPercent: Double = 0.0,
        onlyKind: AffixKind? = null,
    ): AffixItem? {
        if (items.isEmpty()) return null
        if (items.size == 1) return items[0].takeIf { onlyKind == null || it.kind == onlyKind }
        val penalty = (repeatPenaltyPercent / 100.0).coerceIn(0.0, 0.99)
        val last = lastPicked
        var lastMatch: AffixItem? = null
        val weights = IntArray(items.size) { i ->
            val a = items[i]
            if (onlyKind != null && a.kind != onlyKind) {
                0
            } else {
                lastMatch = a
                val key = a.streakKey
                val base = a.weight.coerceAtLeast(1).toDouble()
                val misses = (affixMisses[key] ?: 0).coerceAtLeast(0)
                var factor = if (misses >= AFFIX_STARVE_THRESHOLD) {
                    1.0 + (misses - AFFIX_STARVE_THRESHOLD + 1) * 2.0
                } else {
                    1.0 + misses * 0.25
                }
                if (last != null && key == last) factor *= 1.0 - penalty
                (base * factor).toInt().coerceAtLeast(1)
            }
        }
        val total = weights.sumOf { it.toLong() }
        if (total == 0L) return null
        var r = Random.nextLong(total)
        for (i in items.indices) {
            r -= weights[i]
            if (r < 0) return items[i]
        }
        // 循环里必然返回（r 从 [0,total) 减完必然变负），这里是兜底：类型过滤时要退回**匹配**
        // 的最后一条，跟以前过滤完取 `.last()` 的口径一致。
        return lastMatch
    }

    /**
     * 真正发送用的抽取：挑中即记账（清零、其余 +1）。[pickWeighted] 本身不改计数，好让预览可反复调用。
     *
     * [onlyKind] 的语义跟 [pickWeighted] 一致：不在候选集里的条目计数**不动**——以前是先 filter
     * 出候选集再记账，被滤掉的那些自然碰不到。
     */
    @Synchronized
    fun pickAffix(
        items: List<AffixItem>,
        repeatPenaltyPercent: Double,
        onlyKind: AffixKind? = null,
    ): AffixItem? {
        val picked = pickWeighted(items, repeatPenaltyPercent, onlyKind) ?: return null
        // 固定后缀不参与轮换，也不能覆盖其他会话全局词表的上次抽签结果。
        if (items.size == 1) return picked
        val key = picked.streakKey
        for (i in items.indices) {
            val a = items[i]
            if (onlyKind != null && a.kind != onlyKind) continue
            if (a.streakKey == key) {
                affixMisses[key] = 0
            } else {
                val k = a.streakKey
                affixMisses[k] = (affixMisses[k] ?: 0) + 1
            }
        }
        lastPicked = key
        return picked
    }

    /** 丢弃已从配置里删掉的 affix 的计数。只在拿到完整列表时调用。 */
    private fun pruneAffixMisses(items: List<AffixItem>) {
        if (items.size == 1 || affixMisses.isEmpty()) return
        affixMisses.keys.retainAll(items.mapTo(mutableSetOf()) { it.streakKey })
    }

    /** 配置里增删 affix 后调用，避免旧计数影响新配置。 */
    fun resetAffixStreaks() {
        affixMisses.clear()
        lastPicked = null
    }

    /**
     * 判定「这句话里没有能承载口癖的正文」。链接和密钥保护的是那一段而非整句：先把受保护的片段挖掉，
     * 剩下还有字母或汉字就正常处理（`transformSentence` 里另有一道「口癖不许贴在受保护片段上」），什么
     * 都不剩才整句跳过。两个开关都关时保持原样，不凭这条多拦句子。
     */
    fun isIgnorable(sentence: String, cfg: KuchiguseConfig): Boolean {
        if (sentence.isBlank()) return true
        if (cfg.ignoreEmoji && isEmojiOnly(sentence)) return true
        if (cfg.strongIgnoreChineseOnly && !hasCjk(sentence)) return true
        if (!cfg.ignoreUrl && !cfg.ignoreIpv4 && !cfg.ignoreRandomLike) return false
        var rest = sentence
        var masked = false
        // 遮罩惰性：扫到第一个匹配才建串，一个都没匹配上就返回同一引用，调用方靠 `!==` 判定。
        if (cfg.ignoreUrl || cfg.ignoreIpv4) {
            val next = maskUrls(rest, cfg)
            if (next !== rest) {
                rest = next
                masked = true
            }
        }
        if (cfg.ignoreRandomLike) {
            val next = maskSecretTokens(rest)
            if (next !== rest) {
                rest = next
                masked = true
            }
        }
        // 什么都没保护到就照旧处理，别拿「必须有正文」这条凭空虚拦用户句子
        // （比如关掉密钥过滤后的一串手机号，以前是照改的）。
        if (!masked) return false
        return !hasProse(rest)
    }

    /**
     * 这段文本**可能**含链接吗？用来在跑 [linkRegex] 之前先挡掉绝大多数扫描。
     *
     * [linkRegex] 那个正则没有可用的字面前缀，每条分支都要逐位置试；而绝大多数聊天内容
     * （「今天天气不错啊」）压根没有任何链接，扫完什么也没得到，纯白花时间。
     *
     * 判据是**单方向的**：没有 `:` 也没有 `.` 时**一定**不含链接 —— 逐条看正则的分支，
     * `https?://` / `ftp://` 要 `:`，裸域名和 IP 要 `.`，没有例外。反过来不成立：
     * 有 `.` 未必是链接（「e.g.」「版本1.2」都不是），所以这里只当放行闸，不当判定。
     *
     * 实测（干净中文 chunk）：正则整趟 1.43 µs，这个闸 0.10 µs。
     */
    private fun mayContainUrl(s: String): Boolean =
        s.indexOf(':') >= 0 || s.indexOf('.') >= 0

    /**
     * URL 片段替换成空格；**一个都没匹配上就返回原串本身**（引用相同），调用方据此判断。语义同
     * `linkRegex.replace(s, " ")`，区别只在扫几趟。
     */
    private fun maskUrls(s: String, cfg: KuchiguseConfig): String {
        if (!mayContainUrl(s)) return s
        var sb: StringBuilder? = null
        var copied = 0
        for (m in linkRegex(cfg)!!.findAll(s)) {
            if (sb == null) sb = StringBuilder(s.length)
            sb.append(s, copied, m.range.first)
            sb.append(' ')
            copied = m.range.last + 1
        }
        sb ?: return s
        sb.append(s, copied, s.length)
        return sb.toString()
    }

    /** 挖掉所有受保护的 token，只留其余；一个都没挖到就返回原串本身。与 [maskUrls] 同理。 */
    private fun maskSecretTokens(s: String): String {
        var sb: StringBuilder? = null
        var copied = 0
        forSecretTokens(s) { start, end ->
            val out = sb ?: StringBuilder(s.length).also { sb = it }
            out.append(s, copied, start).append(' ')
            copied = end
        }
        return sb?.append(s, copied, s.length)?.toString() ?: s
    }

    // 等号、冒号和空格不是普通 token 的一部分。先完整保护显式赋值和标明用途的短码。
    private val namedSecret = Regex(
        """(?i)(?<![a-z0-9_])(?:password|passwd|pwd|secret|token|api[_-]?key|access_token|refresh_token|authorization)[ \t]*[:=：][ \t]*(?:bearer[ \t]+)?[^\s，。！？；]+""" +
            """|(?:验证码|取件码|提取码)[ \t]*(?:是|为|[:=：])?[ \t]*[a-zA-Z0-9-]{4,}"""
    )

    private inline fun forSecretTokens(s: String, visit: (Int, Int) -> Unit) {
        var from = 0
        if ('=' in s || ':' in s || '：' in s || '码' in s) {
            for (m in namedSecret.findAll(s)) {
                scanTokens(s, from, m.range.first, visit)
                from = m.range.last + 1
                visit(m.range.first, from)
            }
        }
        scanTokens(s, from, s.length, visit)
    }

    private inline fun scanTokens(s: String, from: Int, until: Int, visit: (Int, Int) -> Unit) {
        var i = from
        while (i < until) {
            if (!isTokenChar(s[i])) { i++; continue }
            val start = i++
            while (i < until && isTokenChar(s[i])) i++
            if (i - start >= 8 && isRandomLike(s.substring(start, i))) visit(start, i)
        }
    }

    private fun isTokenChar(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '-'

    /** 还有没有能承载口癖的正文：至少要有一个字母或一个汉字，纯数字和标点不算。 */
    private fun hasProse(s: String): Boolean {
        for (i in s.indices) {
            val c = s[i]
            if (c in 'a'..'z' || c in 'A'..'Z') return true
            if (isCjkCp(s.codePointAt(i))) return true
        }
        return false
    }

    /**
     * 口癖要塞进去的位置是不是正好是受保护的片段。句末正好是链接、句首正好是密钥的话，贴上去就等于
     * 把口癖粘在密钥/链接上，这种情况宁可不加。
     */
    private fun endsProtected(text: String, cfg: KuchiguseConfig): Boolean {
        if (text.isEmpty()) return false
        if ((cfg.ignoreUrl || cfg.ignoreIpv4) && mayContainUrl(text)) {
            for (m in linkRegex(cfg)!!.findAll(text)) {
                if (m.range.last == text.length - 1) return true
            }
        }
        if (cfg.ignoreRandomLike) forSecretTokens(text) { _, end -> if (end == text.length) return true }
        return false
    }

    private fun startsProtected(text: String, cfg: KuchiguseConfig): Boolean {
        if (text.isEmpty()) return false
        if ((cfg.ignoreUrl || cfg.ignoreIpv4) && mayContainUrl(text)) {
            // 只问「有没有一段从 0 开始」，那就看**第一个**匹配就够：匹配从左往右给且互不
            // 重叠，首个不贴着 0 的话后面更不可能贴着 0。
            val first = linkRegex(cfg)!!.find(text)
            if (first != null && first.range.first == 0) return true
        }
        if (cfg.ignoreRandomLike) forSecretTokens(text) { start, _ -> return start == 0 }
        return false
    }

    /**
     * 判定「这句里带着密钥/口令」，这种句子不能加口癖：往 API key 后面接一个「喵」，那条 key 当场就
     * 废了。门槛是**长度 >= 8**（口令的通用下限），判据作用在按非字母数字切出的 token 上，命中任一
     * 条即整句跳过——混在一句中文里的密钥同样不能碰：
     * - 已知前缀：`sk-`、`ghp_`、`github_pat_`、`xoxb-`、`AKIA`、`AIza`、`eyJ`、`password=`、`token=`
     * - 十六进制：>= 8 位、全在 `[0-9a-f]`、且数字和字母都有（否则 `facade` 被误杀）
     * - 字母/数字类别切换 >= 4 次：`deadbeefcafe1234`、base64 片段。真人写的词内部几乎不切换
     * - 字母 >= 3 且无元音：`xkcd7f9zq`（元音表里有 y，见 [VOWELS]）
     * - 纯数字 >= 8 位：手机号、卡号、IMEI
     * - >= 2 个符号且数字字母都有：`P@ssw0rd!`
     * - 同一字符连续 >= 6，或键盘同一行连续 >= 5：`aaaaaaaa`、`asdfghjkl`
     * 已知会漏 `correcthorsebatterystaple` 这类纯小写口令（要判它得靠词典或真算熵）。宁可放过也不
     * 误伤正常句子——误伤的代价是用户真发的话没加口癖。
     */
    fun isRandomLike(sentence: String): Boolean {
        val t = sentence.trim()
        if (t.length < 8) return false
        // 已知前缀直接在「去掉空白的整句」上找：`_` `-` 是密钥里的分隔符，按 token 切会把 `ghp_xxx`
        // 拆成两段、前缀永远匹配不上。用 contains 而非 startsWith，是让 `password=xxx` 出现在句中
        // 也能命中；`token is expensive` 不带等号，不会命中。
        val compact = buildString(t.length) {
            for (c in t) if (!c.isWhitespace()) append(c.lowercaseChar())
        }
        for (pfx in SECRET_PREFIXES) if (compact.contains(pfx)) return true
        // 纯非中文、无空格、带真·符号、又有数字又有字母 —— `P@ssw0rd!x` 这种。符号表特意
        // 不含 `.` / `-` / `/`，否则 `Python3.11`、`readme.txt`、`application/json` 全被误杀。
        if (!hasCjk(t) && !hasWhitespace(t) && hasLetter(t) && hasDigit(t) &&
            t.any { it in PASSWORD_SYMBOLS }
        ) return true
        for (token in alnumTokens(t)) {
            if (token.length < 8) continue
            if (hasSecretPrefix(token)) return true
            if (isHexBlob(token)) return true
            if (classTransitions(token) >= 4) return true
            var letters = 0
            var digits = 0
            var symbols = 0
            var hasVowel = false
            for (c in token) {
                when {
                    c in 'a'..'z' || c in 'A'..'Z' -> {
                        letters++
                        if (VOWELS.indexOf(c.lowercaseChar()) >= 0) hasVowel = true
                    }
                    c in '0'..'9' -> digits++
                    else -> symbols++
                }
            }
            if (letters >= 3 && !hasVowel) return true
            if (digits == token.length) return true
            if (symbols >= 2 && digits > 0 && letters > 0) return true
        }
        if (longestRunOfSame(t) >= 6) return true
        if (longestKeyboardRowRun(t) >= 5) return true
        return false
    }

    // 元音表。**`y` 算元音**：英语里没有 aeiou 的真词基本都靠 y 撑着（rhythm / crypt / myth）。
    private const val VOWELS = "aeiouy"

    /** 已知密钥/令牌前缀。命中即判定，和长度无关（调用方已经保证 >= 8）。 */
    private val SECRET_PREFIXES = listOf(
        "sk-", "sk_", "sk_live_", "pk_live_", "rk_live_", "whsec_",
        "ghp_", "gho_", "ghu_", "ghs_", "github_pat_", "glpat-",
        "xoxb-", "xoxp-", "xoxa-", "xapp-",
        "akia", "asia", "aiza", "ya29.", "eyj", "bearer ",
        "password=", "passwd=", "pwd=", "secret=", "token=", "apikey=",
        "api_key=", "access_token=", "refresh_token=", "authorization:",
    )

    private val KEYBOARD_ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm", "1234567890")

    private fun hasSecretPrefix(token: String): Boolean {
        val lower = token.lowercase()
        for (p in SECRET_PREFIXES) if (lower.startsWith(p)) return true
        return false
    }

    // 十六进制串：全在 `[0-9a-f]` 且数字字母都有。「都有」这条是给纯字母词留活路，只要求全 hex 会把
    // `facade` 判成密钥。
    private fun isHexBlob(token: String): Boolean {
        var digits = 0
        var letters = 0
        for (c in token) {
            when {
                c in '0'..'9' -> digits++
                c in 'a'..'f' || c in 'A'..'F' -> letters++
                else -> return false
            }
        }
        return digits > 0 && letters > 0
    }

    // 口令里真会出现的符号。**故意不含** `.` `-` `/`：那三个在版本号、文件名、路径里太常见。
    private const val PASSWORD_SYMBOLS = "@!#$%^&*_+=?~"

    /** CJK 统一表意文字（含扩展 A）。 */
    private fun isCjkCp(cp: Int): Boolean =
        cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF

    // 按分隔符切段。段内保留 `_` 和 `-`，因为 `ghp_`、`sk-`、`xoxb-` 的前缀紧跟本体，切开就废了。
    private fun alnumTokens(s: String): List<String> {
        val out = ArrayList<String>(4)
        val sb = StringBuilder()
        for (c in s) {
            if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '-') {
                sb.append(c)
            } else if (sb.isNotEmpty()) {
                out.add(sb.toString()); sb.setLength(0)
            }
        }
        if (sb.isNotEmpty()) out.add(sb.toString())
        return out
    }

    private fun hasCjk(s: String): Boolean {
        for (i in s.indices) if (isCjkCp(s.codePointAt(i))) return true
        return false
    }

    private fun hasWhitespace(s: String): Boolean {
        for (i in s.indices) if (s[i].isWhitespace()) return true
        return false
    }

    private fun hasLetter(s: String): Boolean = s.any { it in 'a'..'z' || it in 'A'..'Z' }

    private fun hasDigit(s: String): Boolean = s.any { it in '0'..'9' }

    /** 字母/数字之间的切换次数：`deadbeefcafe1234` 很多次，`congratulations` 是 0 次。 */
    private fun classTransitions(token: String): Int {
        var n = 0
        var prevIsLetter = false
        for (i in token.indices) {
            val isLetter = token[i] in 'a'..'z' || token[i] in 'A'..'Z'
            if (i > 0 && isLetter != prevIsLetter) n++
            prevIsLetter = isLetter
        }
        return n
    }

    private fun longestRunOfSame(s: String): Int {
        var best = 0
        var run = 0
        var prev = ' '
        for (c in s) {
            run = if (c == prev) run + 1 else 1
            prev = c
            if (run > best) best = run
        }
        return best
    }

    // 键盘同一行上的连续按键，字母键序按 PC QWERTY。大小写都要看，所以先转小写。
    private fun longestKeyboardRowRun(s: String): Int {
        var best = 0
        val lower = s.lowercase()
        var i = 0
        while (i < lower.length) {
            for (row in KEYBOARD_ROWS) {
                if (row.indexOf(lower[i]) < 0) continue
                var run = 1
                var j = i + 1
                while (j < lower.length) {
                    val a = row.indexOf(lower[j - 1])
                    val b = row.indexOf(lower[j])
                    if (b < 0 || kotlin.math.abs(b - a) != 1) break
                    run++
                    j++
                }
                if (run > best) best = run
                break
            }
            i++
        }
        return best
    }

    /**
     * 除 emoji、标点、空白之外还有没有真文字。只要一个是否的答案，所以直接扫出布尔值、遇第一个正
     * 文字符就早退——绕道拼字符串再 `isBlank()` 会按字符数分配。
     */
    fun isEmojiOnly(strippedishText: String): Boolean = !hasProseAfterEmoji(strippedishText)

    private fun hasProseAfterEmoji(text: String): Boolean {
        val n0 = text.length
        var i = 0
        while (i < n0) {
            val cp = text.codePointAt(i)
            val len = Character.charCount(cp)
            if (isEmojiCodePoint(cp)) {
                i += len
                while (i < n0) {
                    val n = text.codePointAt(i)
                    if (n == 0xFE0F || n == 0xFE0E || n == 0x200D || n in 0x1F3FB..0x1F3FF) {
                        i += Character.charCount(n)
                    } else break
                }
                continue
            }
            if (isPunctPlaceholderCp(cp) || Character.isWhitespace(cp)) { i += len; continue }
            return true
        }
        return false
    }

    private fun isPunctPlaceholderCp(cp: Int): Boolean {
        return cp in 0x3000..0x303F || cp in 0xFF01..0xFF65 ||
            cp == '。'.code || cp == '，'.code || cp == '！'.code || cp == '？'.code || cp == '…'.code ||
            cp == '\u2026'.code || cp == '\uFF0E'.code || cp == '.'.code
    }

    data class ChunkPreview(
        val text: String,
        val probability: Double,
        val forced: Boolean,
        val ignored: Boolean,
        val hit: Boolean,
        val result: String,
        /**
         * 这一条预览实际用的是哪个口癖。必须由引擎如实报上来，不能让界面自己再抽一次猜位置：逐句
         * 模式下每句各抽一次，界面那次独立的抽签对不上就会出现「加上了却没染色」。
         */
        val affix: AffixItem? = null,
        val kaomoji: String? = null,
    )

    /** 预览用同一条改写路径，只读发送历史，不记录统计。 */
    fun previewChunks(text: String, cfg: KuchiguseConfig): List<ChunkPreview> = buildList {
        rewrite(text, cfg, allowKaomoji = true, counts = null, previews = this)
    }

    /**
     * 检测工整对仗句：按中文逗号/顿号/分号分割，至少两段，相邻两段字数相等、各段 2..12 字、中文字符
     * 占比 ≥ 66%。例：「床前明月光，疑是地上霜」（5-5）。
     */
    fun isCoupletLike(sentence: String): Boolean {
        var lengths = IntArray(8)
        var n = 0
        var total = 0
        var chinese = 0
        val n0 = sentence.length
        var segStart = 0
        var segChinese = 0
        var idx = 0
        while (idx <= n0) {
            val atEnd = idx == n0
            if (!atEnd && COUPLET_SEPARATORS.indexOf(sentence[idx]) < 0) {
                if (isCjkCp(sentence.codePointAt(idx))) segChinese++
                idx++
                continue
            }
            // 段尾标点和空白不计入字数，等价于 trim() + trimEnd(标点)
            var end = idx
            while (end > segStart && isCoupletTrimChar(sentence[end - 1])) end--
            var start = segStart
            while (start < end && sentence[start].isWhitespace()) start++
            val len = end - start
            if (len > 0) {
                if (n == lengths.size) lengths = lengths.copyOf(n * 2)
                lengths[n++] = len
                total += len
                chinese += segChinese
            }
            segStart = idx + 1
            segChinese = 0
            idx++
        }
        if (n < 2 || total == 0) return false
        if (chinese.toDouble() / total < 0.66) return false
        if (n % 2 != 0) return false
        var i = 0
        while (i < n) {
            if (lengths[i] != lengths[i + 1]) return false
            if (lengths[i] !in 2..12) return false
            i += 2
        }
        return true
    }

    /** 对仗分句的分隔符，与拆分用的分隔符集合保持一致。 */
    private const val COUPLET_SEPARATORS = ",，、；;"

    /** 段尾要剥掉的标点：句读 + 分隔符本身 + 空白。 */
    private fun isCoupletTrimChar(c: Char): Boolean =
        c.isWhitespace() || COUPLET_SEPARATORS.indexOf(c) >= 0 ||
            c == '。' || c == '！' || c == '？' || c == '…'
}

/**
 * 按 [key] 缓存一次抽签结果，**null 也算一次结果**：只要这个 key 抽过（哪怕抽出来是 null）
 * 就不再抽第二次，返回缓存里的那个值。
 *
 * 不能用 `getOrPut`：它只在现有值非 null 时才跳过，缓存住一个 null 的话每回都会重新调
 * [draw]，「整条消息同类型只抽一次底句」就落空，而且每次重抽还会推进随机数。
 */
internal fun <K, V> MutableMap<K, V?>.cachedDraw(key: K, draw: () -> V?): V? {
    if (containsKey(key)) return get(key)
    return draw().also { put(key, it) }
}

/** 只在用户启用统计时分配。记录实际写入的变化，不带会话信息和正文。 */
internal class RewriteCounts {
    var prefixes = 0
    var suffixes = 0
    var replacements = 0
    var kaomoji = 0

    fun add(other: RewriteCounts) {
        prefixes += other.prefixes
        suffixes += other.suffixes
        replacements += other.replacements
        kaomoji += other.kaomoji
    }
}
