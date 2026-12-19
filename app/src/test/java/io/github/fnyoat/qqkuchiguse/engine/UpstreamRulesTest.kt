/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.engine

import io.github.fnyoat.qqkuchiguse.config.AffixItem
import io.github.fnyoat.qqkuchiguse.config.AffixKind
import io.github.fnyoat.qqkuchiguse.config.KuchiguseConfig
import io.github.fnyoat.qqkuchiguse.config.PanguMode
import io.github.fnyoat.qqkuchiguse.config.Replacement
import io.github.fnyoat.qqkuchiguse.config.TailParticleMode
import org.junit.Assert.*
import org.junit.Test

class UpstreamRulesTest {
    private val cfg = KuchiguseConfig(
        kaomojiEnabled = false, maxLength = 1, tailParticleMode = TailParticleMode.REPLACE,
    )

    private fun check(input: String, expected: String, config: KuchiguseConfig = cfg) {
        assertEquals(input, expected, KuchiguseEngine.process(input, config) ?: input)
        assertEquals(input, expected, KuchiguseEngine.previewChunks(input, config).joinToString("") { it.result })
    }

    @Test fun commandsAndBlockedWordsPreventAllFormatting() {
        val strong = cfg.copy(botChinesePeriod = true, panguMode = PanguMode.WHOLE_MESSAGE, blockKeywords = listOf("别动"))
        for (text in listOf("@猫猫 /查询 QQ消息", "@/help", "@bot/test", "试一试。@机器人\u2005/天气", "别动QQ消息")) {
            check(text, text, strong)
        }
        check("@同学 你好", "@同学 你好喵")
        check("@猫猫 /天气", "@猫猫 /天气喵", cfg.copy(commandIgnore = false))
        assertFalse(KuchiguseEngine.looksLikeCommand("访问 foo@bar.com/path"))
        assertFalse(KuchiguseEngine.looksLikeCommand("https://example.com/@kitty/gallery"))
    }

    @Test fun ipv4AndDomainsAreIndependentAndPathsStayReadable() {
        val ip = "192.168.0.1:443/path?q=1"
        val domain = "example.com/path"
        for (s in listOf(ip, domain, "http://$ip", "$domain $ip", "请看 $ip", "a.example.com/192.168.0.1")) {
            check(s, s)
        }
        check(ip, ip, cfg.copy(ignoreUrl = false))
        check(domain, domain, cfg.copy(ignoreIpv4 = false))
        check("3.14.15.9", "3.14.15.9喵", cfg.copy(ignoreIpv4 = false))
        check("example.com", "example.com喵", cfg.copy(ignoreUrl = false))
        check("http://$ip 看这里", "http://$ip 看这里喵")
    }

    @Test fun chineseOnlyAndSuffixExclusionsDoNotStealGuarantees() {
        val basic = cfg.copy(strongIgnoreChineseOnly = true, suffixBlockKeywords = listOf("收到", "不用改"))
        check("ok，123。中文OK！", "ok，123。中文OK喵！", basic)
        check("收到。收到www！不用改😂？", "收到。收到www！不用改😂？", basic)
        check("收到呀！", "收到呀！", basic)
        check("明天见，我觉得这句话不用改。", "明天见喵，我觉得这句话不用改。",
            basic.copy(stability = 0.0, stabilityMinGuaranteed = 1, maxLength = 10000))
        val mixed = basic.copy(affixes = listOf(AffixItem(AffixKind.PREFIX, "喵"), AffixItem(AffixKind.SUFFIX, "咪")))
        check("收到！", "喵收到！", mixed)
    }

    @Test fun lineEndingIsCustomAndIndependentOfAffixProbability() {
        val lines = cfg.copy(botChinesePeriod = true, botPeriod = "～！", lineEndsSentence = true)
        check("你好 \r\n晚安\n真的吗？", "你好喵～！ \r\n晚安喵～！\n真的喵？", lines)
        check("你好\n晚安", "你好～！\n晚安～！", lines.copy(probabilityExpr = "0"))
        check("你好\n晚安", "你好\n晚安～！", lines.copy(affixes = emptyList(), lineEndsSentence = false))
        check("你好", "你好喵。", lines.copy(botPeriod = " "))
        check("晚安", "晚安喵！", lines.copy(botPeriod = "！", affixTailTilde = true))
        check("https://example.com", "https://example.com", lines)
        for (period in listOf("啾", "啾！", "～！", "☆")) {
            check("晚安", "晚安喵$period", lines.copy(botPeriod = period))
            check("晚安喵$period", "晚安喵$period", lines.copy(botPeriod = period))
        }
    }

    @Test fun replacementsLeaveProtectedSpansIntact() {
        val replace = cfg.copy(replacements = listOf(Replacement("cat", "猫"), Replacement("怎么", "怎喵")))
        check("https://example.com/cat 看cat", "https://example.com/cat 看猫喵", replace)
        check("检查 192.168.0.1/cat 的地址", "检查 192.168.0.1/cat 的地址喵", replace)
        check("检查 ghp_cat123456 是否可用", "检查 ghp_cat123456 是否可用喵", replace)
    }

    @Test fun explicitAssignmentsAndShortCodesKeepTheirExactContents() {
        val guarded = cfg.copy(replacements = listOf(Replacement("cat", "猫")), botChinesePeriod = true,
            panguMode = PanguMode.WHOLE_MESSAGE, kaomojiEnabled = true, kaomojiProbability = 100)
        for (text in listOf("password=cat", "token = cat123", "Authorization: Bearer cat",
                "验证码：1234", "你的取件码是 456789", "提取码 cat1", "请用 api_key=cat")) {
            check(text, text, guarded)
        }
        check("用 token=cat 试试cat", "用 token=cat 试试猫喵", guarded.copy(
            botChinesePeriod = false, kaomojiEnabled = false))
        check("验证码：1234", "验证码：1234喵", cfg.copy(ignoreRandomLike = false))
    }
}
