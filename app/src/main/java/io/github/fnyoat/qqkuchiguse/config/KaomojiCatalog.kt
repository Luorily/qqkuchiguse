/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.config

import io.github.fnyoat.qqkuchiguse.config.Mood.*

enum class Mood(val title: String, val defaultSuffix: String) {
    NEUTRAL("日常", "喵"),
    HAPPY("开心", "喵～"),
    SLEEPY("困倦", "喵…"),
    SAD("委屈", "呜喵"),
    CURIOUS("好奇", "喵？"),
    SHY("害羞", "喵呜"),
    WAVE("招呼", "喵～"),
}

/** 原样保留组合符号和内部空格。按用户给出的顺序排列，重复的第 34、35 项只留一次。 */
internal object KaomojiCatalog {
    val moods = linkedMapOf(
        "ต ᳐ ᷇ᵕ ᷆ ᳐ต੭" to WAVE,
        "^⎚˕⎚^" to CURIOUS,
        "⦁֊⦁꧞" to NEUTRAL,
        "՞⩌⌯⩌՞" to CURIOUS,
        "ᶻ 𝗓" to SLEEPY,
        "´⚰︎˵ಣ" to SAD,
        "⌯oᴗ<⌯ಣ" to HAPPY,
        "ฅ´ ꄃ ฅ՞" to SHY,
        "ʕ̯•͡ˑ͓•̯᷅ʔ" to SAD,
        "ᕱ⑅ᕱ" to NEUTRAL,
        "꒦ິ^꒦ິ" to SAD,
        "˶╹ꇴ╹˶" to HAPPY,
        "ᐞ･֊･ᐞฅ" to WAVE,
        "๑'~'๑" to CURIOUS,
        "ɞ ̖́-" to NEUTRAL,
        "ฅ˙Ⱉ˙ฅ" to CURIOUS,
        "•̩̩̩̩ᯅ•̩̩̩̩" to SAD,
        "⌯'ᵕ'⌯" to NEUTRAL,
        "^−☆" to HAPPY,
        "ʚ˃ ᵕ ˂ ɞ" to HAPPY,
        "ʚ✞ɞ" to NEUTRAL,
        "◍˃ᵕ˂◍" to HAPPY,
        "˃̶͈ ꇴ ˂̶͈" to HAPPY,
        "૮ ˃̵ ֊ ˂̵ ა" to HAPPY,
        "ᐡ•͈ ·̭ •͈ᐡ" to SHY,
        "꒦ິᯅ꒦ິ" to SAD,
        "˶ᵒ ᵕ ˂˶" to HAPPY,
        "ʢᴗ.ᴗʡᶻ" to SLEEPY,
        "ᯠ _ ̫ _ ̥ ᯄ" to SAD,
        "૮₍ っ ̫-₎ა" to SLEEPY,
        "^ ̫ _ ̥`" to SAD,
        "₍^˶-𖥦-˵^₎੭" to SLEEPY,
        "૮₍ •᎔•₎ა" to NEUTRAL,
        "₍˄ ₗ ̫ ₗ ˄₎◞ ̑̑" to WAVE,
        "꩜ᯅ꩜" to CURIOUS,
        "ʢ˶ᵒ ᵕ ˂˶ʡᶻ" to SLEEPY,
        "₍៸៸᳐⁃𖥦⁃៸៸᳐ ₎ฅ" to WAVE,
        "՞˵ •ᴗ• ˵՞" to SHY,
    )
    val faces = moods.keys.toList()
}
