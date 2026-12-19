<div align="center">

# 🐾 qqkuchiguse · 赛博学猫叫口癖模块

**「人类总是学猫叫，这分明是文化挪用！」**

<img src="./%E4%BA%BA%E7%B1%BB%E6%80%BB%E6%98%AF%E5%AD%A6%E7%8C%AB%E5%8F%AB.jpg" width="210" alt="人类总是学猫叫，这分明是文化挪用！" />

给发出的 QQ 消息加一点猫叫。对熟人可以撒娇，工作群里安静，认真说话时随时发原文。

[![Build & Release](https://github.com/Luorily/qqkuchiguse/actions/workflows/build.yml/badge.svg)](https://github.com/Luorily/qqkuchiguse/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/Luorily/qqkuchiguse)](https://github.com/Luorily/qqkuchiguse/releases)
[![License: MPL-2.0](https://img.shields.io/badge/License-MPL--2.0-blue.svg)](LICENSE)
[![Android 6.0+](https://img.shields.io/badge/Android-6.0%2B-3DDC84.svg)](https://developer.android.com/about/versions/marshmallow)

**[下载最新版](https://github.com/Luorily/qqkuchiguse/releases/latest) · [更新记录](CHANGELOG.md) · [上游项目](https://github.com/fnyoat/qqkuchiguse)**

</div>

## 先试一句喵

打开 **QQ → 设置 → 口癖设置 → 试一句**。输入自己的话，或点一个示例。蓝色高亮显示加上的口癖和颜文字。换了主题后，高亮也会跟着换色。这里可以预览指定会话，不发送消息，不消耗「下一条发原文」，也不触发冷却或统计。

| 你打的字 | 可能发出的样子 |
| --- | --- |
| 刚收到你的消息，好开心呀！ | 刚收到你的消息，好开心喵～！ ◍˃ᵕ˂◍ |
| 你在干嘛呢？ | 你在干嘛喵？ ^⎚˕⎚^ |
| 想你啦 | 想你喵呜 |
| 好委屈啊 | 好委屈呜喵 ꒦ິᯅ꒦ິ |
| 晚安 | 晚安喵… ʢᴗ.ᴗʡᶻ |
| 我喜欢你www | 我喜欢你喵呜www |
| 好呀 😂 | 好喵～ 😂 |
| @猫猫 /签到 | @猫猫 /签到 |

上表采用后缀「喵」、替换句末语气词、只改最后一句和情绪口癖。「好呀」会触发开心的尾音「喵～」，手打的 😂 会保留。实际出现频率按你的设置抽签。

## v1.4.0 · 聊天时随手调

| 冷却与情绪口癖 | 会话风格 | 试一句 |
| :---: | :---: | :---: |
| <img src="docs/images/expressions.png" width="228" alt="冷却 8 秒，已开启情绪口癖及六种可编辑尾音" /> | <img src="docs/images/profiles.png" width="228" alt="单聊选撒娇，群聊只发原文，隐藏会话号码" /> | <img src="docs/images/preview.png" width="228" alt="预览只改最后一句，口癖和颜文字高亮" /> |

以上为 Android 模拟环境中的模块实测界面，演示配置已隐藏号码。手机字体、主题与 QQ 版本可能影响显示。

### 只让下一条保留原文

聊天时点 **[悬浮球](docs/images/panel.png) → 下一条发原文**。球变成橙色，这个聊天下一次发送时，文字、标点、排版、颜文字和图片说明都不改。发完自动恢复，切到其他聊天不会误用。发送前点「取消下一条原文」可以撤销。

这项操作按 QQ 的下一次非空发送回调生效。发图或发命令同样会用掉一次。模块在发送前处理，无法判断对方是否收到。想让整个会话一直安静，可以直接选「只发原文」。

### 为不同的聊天挑风格

从 **悬浮球 → 本会话风格** 直接选，或到 **口癖设置 → 会话风格** 手动填 QQ 号、群号。单聊和群聊分别保存，同号也互不影响。点已设置的会话可以修改或试一句。

| 风格 | 口癖总概率 | 颜文字概率 | 冷却 | 其他设置 |
| --- | ---: | ---: | ---: | --- |
| 跟随全局 | 全局 | 全局 | 全局 | 移除这个会话的单独设置 |
| 轻声 | 30% | 5% | 15 秒 | 只改末句，关闭情绪口癖 |
| 撒娇 | 85% | 35% | 5 秒 | 只改末句，替换语气词，开启情绪口癖 |
| 只发原文 | — | — | — | 保留整条原文，包括图片和表情说明 |
| 自定义 | 0–100% | 0–100% | 0–120 秒 | 可单独指定固定后缀、情绪口癖、末句模式和语气词处理 |

自定义时，数字和后缀留空就跟随全局设置。固定后缀会取代该会话正文的前后缀词表。所有风格都遵守模块总开关、会话名单和屏蔽词。关闭全局颜文字后，「撒娇」也不会追加颜文字。

### 连着发几条，少喵几声

打开 **冷却与情绪口癖 → 冷却时长**，填 `8` 秒，再把「冷却时保留的概率」设为 `20%`。同一会话的正文成功加入口癖后，8 秒内每条消息先按 20% 概率放行，再执行原来的抽签。假设原来每条能以 60% 概率加入口癖，冷却期间就约为 12%。没放行时整条发原文，计时不会延长。其他聊天不受影响。

- 时长填 `0` 关闭全局冷却，这是默认值。单独设置的会话仍可使用自己的时长。
- 保留概率填 `0%` 时，冷却期间始终发原文。填 `100%` 就保持原概率。
- 一条消息分好几句时，可在「抽签范围与排版」选择 **只改最后一句**。另外还有逐句抽签和整条共用一个口癖。

### 猫叫和颜文字都能看语气

**情绪口癖**默认关闭。开启后，仅对抽中的后缀「喵」生效。开心时用「喵～」，好奇时用「喵？」，委屈时用「呜喵」，困倦时用「喵…」，害羞时用「喵呜」，招呼时用「喵～」。点任一行可以修改，留空恢复默认。其他自定义口癖和图片外显沿用原来的词表。

**句尾颜文字**内置 38 个不同的表情。新装和从没有这项设置的版本升级时，默认开启，概率为 **20%**。只有消息末句实际加入口癖后才抽一次，每条最多一个，已有 Emoji、颜文字或 `www` 等装饰时不再叠加。可以调到 0–100%、整批编辑或恢复内置列表。每行一个，保留内部空格，自动去重。

「按语气挑选」和情绪口癖可分别开关。两者共用本地关键词和问号规则，不能完全理解上下文。自定义颜文字按中性处理。关闭「按语气挑选」可从整个表情库随机选，有多个候选时避开上一次抽中的表情。部分组合字符的显示取决于手机字体。

## 下载与安装

需要 Android 版 QQ 和可用的 Xposed 框架。两个 APK 选一个，升级时优先选用原来的版本。

| 安装包 | 最低系统 | 框架 |
| --- | --- | --- |
| [Modern · v1.4.0](https://github.com/Luorily/qqkuchiguse/releases/download/v1.4.0/qqkuchiguse-v1.4.0-modern-release.apk) | Android 8.0 | 支持 libxposed API 101 的现代 LSPosed |
| [Legacy · v1.4.0](https://github.com/Luorily/qqkuchiguse/releases/download/v1.4.0/qqkuchiguse-v1.4.0-legacy-release.apk) | Android 6.0 | 经典 Xposed API 82 |

1. 从 [Releases](https://github.com/Luorily/qqkuchiguse/releases/latest) 下载 APK。每版附带 `SHA256SUMS.txt`。
2. 安装后在框架中启用 **qqkuchiguse**，作用域勾选 QQ（`com.tencent.mobileqq`）。
3. 强行停止并重新打开 QQ。在 **设置 → 功能 → 通用** 下方找「口癖设置」。
4. 如果当前 QQ 版本没有显示入口，可点悬浮球齿轮，或从桌面图标、LSPosed 模块设置打开引导页，再点「立即跳转打开口癖设置」。

**升级说明**　v1.4.0 包含此前本地构建的 QQ 9.3.90.43625 启动和设置入口适配、颜文字及上游功能。从 v1.2.0 升级后，建议先到「试一句」检查常用说法。想保留原来的风格，可以在「句尾颜文字」关闭随机追加。

## 其他常用设置

| 入口 | 用法 |
| --- | --- |
| 句末语气词处理 | 「替换为口癖」把 `好啊啊啊！` 改成 `好喵！`。「不处理跳过」保留语气词结尾的句子。「照常追加」保留语气词再加后缀。保护词可避免误改「干嘛」「网吧」「拿捏」。 |
| 前后缀口癖词表 | 添加多个前缀或后缀，按权重抽签。可降低刚抽过的词条权重。 |
| 出现频率 | 总概率支持小数和表达式，例如 `0.6`。可以调整句长门槛、梯度、保底、对仗和密集时降频。 |
| 抽签范围与排版 | 设置按句或按条抽签、只改末句、尾部波浪号、自动补符号、换行和中西文空格。 |
| 正文词语替换 | 例如把「怎么」换成「怎喵」，支持自定义多条规则。 |
| 会话黑白名单 | 单聊和群聊各选白名单或黑名单。白名单只允许列入的会话，黑名单排除列入的会话。 |
| 内容安全与屏蔽词 | 默认保护 `@猫猫 /签到`、网址、IPv4、密钥、长随机串与标明用途的验证码等。支持仅处理含汉字的分句。整条屏蔽词可填「紧急」。只想阻止后缀和颜文字时，可将「收到」填入后缀禁用关键词。 |
| 图片与表情外显 | 可将 `[图片]` 改为 `[图片喵]`，分别配置图片、动画表情、普通表情和表情泡泡。默认遵守会话名单，可单独允许外显例外。 |
| 聊天悬浮球 | 调整开关、尺寸、透明度和号码隐私。悬浮球仅挂在 QQ 的聊天窗口。 |
| 主题配色 | 跟随 QQ，或从 10 种预设和自定义 `#RRGGBB` 中选择。 |
| 猫叫统计 | 默认关闭。可查看今天、近 7 天、近 30 天和累计改写数、前后缀、替换和颜文字次数。记录小时分布需单独开启。 |
| 关于 | 检查本次 QQ 启动后是否注册发送接口、收到回调、成功改写过文字。 |

### 手打的尾巴会保留

关闭情绪口癖、选择「替换为口癖」时，`我喜欢你www` → `我喜欢你喵www`，`好呀 😂` → `好喵 😂`。内置识别重复的 `w/h`、`2333`、`orz`、`QAQ`、`（确信）`、`.jpg`、`.png`、常见颜文字和连续 Emoji。纯装饰消息原样保留。完整列表见 [句尾识别词表](app/src/main/java/io/github/fnyoat/qqkuchiguse/engine/TailDecorations.kt)。

### 本地数据与隐私

- **配置**保存在 `/sdcard/Android/data/com.tencent.mobileqq/files/qqkuchiguse/config.json`。名单和单独设置的会话风格会存放会话标识。隐藏号码只影响显示，分享配置前请移除个人信息。
- **统计**保存在同目录的 `stats.json`，只含汇总数字和日期，没有聊天正文或会话标识。计数以发送前成功写回文本为准，不能确认送达。短时间写入会合并，强行结束进程可能丢失最后几秒的计数。重置配置不会清空统计，可在统计页单独清除。
- **冷却与下一条原文**使用 QQ 私有缓存中的固定大小临时表，只保存摘要、标记和计时值，QQ 主进程启动时清空。会话识别依赖 QQ 接口，未取得会话标识时不会借用其他会话的设置。
- 语气和颜文字匹配在本地完成。特殊字形可能因字体缺失而显示成方框，可在颜文字库里删除对应行。

## 开发与编译

本分支从 [fnyoat/qqkuchiguse v2.0](https://github.com/fnyoat/qqkuchiguse/tree/32d289b0779458de56919abf508cf21370ce3615) 移植了统计、主题配色、命令保护、IPv4 独立保护、仅中文、后缀禁用词、自定义句末符号和图片外显名单例外。保留 QQ 原生风格、聊天悬浮球、设置入口和句末语气词处理。

### 供其他 Xposed 模块使用

```kotlin
import io.github.fnyoat.qqkuchiguse.hook.KuchiguseCore

val text = KuchiguseCore.processText("你在干嘛呢？", sessionKey, isGroup)
val other = KuchiguseCore.processTextOfContact("今晚去网吧！", contact)
```

[这两个接口](app/src/main/java/io/github/fnyoat/qqkuchiguse/hook/KuchiguseCore.kt)会应用会话风格、名单、过滤和抽签。未改写时返回原文。临时原文、冷却和统计由实际发送回调处理。

### 本地编译

使用 JDK 21、Android SDK 36 和仓库自带的 Gradle Wrapper。

```bash
./gradlew :app:testLegacyDebugUnitTest :app:testModernDebugUnitTest :app:assembleLegacyRelease :app:assembleModernRelease
```

Windows 请使用 `gradlew.bat`。本地没有签名配置时使用调试签名。推送 `v*` 标签后，[发布流程](.github/workflows/build.yml)从 [CHANGELOG.md](CHANGELOG.md) 提取本版说明，构建两个 APK 和校验文件。

感谢 [fnyoat](https://github.com/fnyoat/qqkuchiguse) 提供上游项目。本分支由 [Luorily](https://github.com/Luorily/qqkuchiguse) 维护，遵循 [Mozilla Public License 2.0](LICENSE)。
