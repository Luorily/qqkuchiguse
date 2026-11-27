<div align="center">

# 🐾 qqkuchiguse · 赛博学猫叫口癖模块

**「人类总是学猫叫，这分明是文化挪用！」—— 但真的很上头喵~**

<img src="./%E4%BA%BA%E7%B1%BB%E6%80%BB%E6%98%AF%E5%AD%A6%E7%8C%AB%E5%8F%AB.jpg" width="240" alt="人类总是学猫叫，这分明是文化挪用！" />

<br />

*🎤 喵星驻球办严正交涉现场 —— 本项目致力于实现**全自动、高情商、不翻车**的人类 QQ 学猫叫工程*

[![Build & Release](https://github.com/Luorily/qqkuchiguse/actions/workflows/build.yml/badge.svg)](https://github.com/Luorily/qqkuchiguse/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/Luorily/qqkuchiguse)](https://github.com/Luorily/qqkuchiguse/releases)
[![License: MPL-2.0](https://img.shields.io/badge/License-MPL--2.0-blue.svg)](LICENSE)
[![Xposed API 82+ / 101](https://img.shields.io/badge/Xposed-API%2082%2B%20%7C%20libxposed%20101-blue.svg)](https://github.com/libxposed/api)
[![Android 7.0+](https://img.shields.io/badge/Android-7.0%2B-3DDC84.svg)](https://developer.android.com/about/versions/7-0)

</div>

---

> **🐱 关于这个「文化挪用」增强版（Fork 说明）**
>
> 本仓库 Fork 自 [`fnyoat/qqkuchiguse`](https://github.com/fnyoat/qqkuchiguse)。手打「喵」太累，传统无脑加「喵」又容易变成毫无感情的复读机（甚至把 `你在干嘛？` 翻车成恐怖的 `你在干嘛呢喵？`）。
>
> 为此，本分支专门围绕**日常高情商学猫叫**与 **QQ 原生无痕体验**做了深度改造：加入了**句末语气词智能偷换/跳过与实词防误伤引擎**、把开关偷偷藏进了 **「QQ 设置 → 功能 → 通用」正下方**，并将整个配置页重绘成了**和腾讯官方一模一样的 QQ 原生 QUI 界面**。

---

## ✨ 为什么这只赛博猫更聪明？（特色功能）

### 1. 😼 高情商「句末语气词」偷换术（告别人工智障感）
人类打字本来就爱带 `呢、吧、啊、呀、嘛、啦`。如果不管三七二十一直接在屁股后面硬塞一个 `喵`，就会出现 `你在干嘛呢喵？`、`好累啊喵！` 这种脚趾抠地的硅基生物语感。

本分支内置了专门的**句末语气词识别与防翻车引擎**，提供三档丝滑策略：

| 模式 | 人类原话 → 发出效果（以 `喵` 为例） | 猫猫心理活动 |
| :--- | :--- | :--- |
| **替换为口癖**（强推🔥） | `你在干嘛呢？` → **`你在干嘛喵？`**<br>`好啊啊啊！` → **`好喵！`** | 把人类的语气词（含单字连续叠词）直接偷换成猫叫，自然得像天生就会喵！遇到单独一句叹词（如 `啊？`、`唉`）还会自动手下留情不乱改。 |
| **不处理跳过** | `你在干嘛呢？` → **`你在干嘛呢？`** | 这句已经有情绪啦，本喵不抢戏；而且绝不占用同一条消息里其它正常句子的保底猫叫名额。 |
| **照常追加**（头铁模式） | `你在干嘛呢？` → **`你在干嘛呢喵？`** | 不管！人类语气词我也要，猫叫我也要！ |

- **🛡️ 实词防误伤护盾（拒绝社死翻车）**：
  内置并支持自定义防误伤固定词库（默认保护 `干嘛、干吗、网吧、酒吧、贴吧、拿捏、唢呐、毛呢` 等 22 个高频词）：
  - ✅ `你在干嘛？` → **`你在干嘛喵？`**（绝不会在替换模式下惨遭截肢变成 **`你在干喵？`**！）
  - ✅ `今晚去网吧！` → **`今晚去网吧喵！`**（绝不会把名词 `网吧` 的 `吧` 误判成语气词漏掉！）
- **🏷️ 可视化语气词标签云**：内置 `啊、呀、呢、吧、吗、嘛、啦、哦、喔、噢、哟、呐、哇、嘞、咯、喽、呗、捏、哒、吖、诶、欸、唉、哼、咦、耶` 等 26 个语气词，点一下就能增删，连 `的说`、`来着` 这种二次元多字尾音也能认出来。
- **🎭 标点与 Emoji 混合穿透**：不管是半角 `?!~;`、全角 `？！～`，还是 `好呀~😂`、`好呀😂~` 这种标点表情混搭，都能精准把 `喵` 塞在标点与表情前面；纯打问号 `???` 或波浪号 `~~~` 时自动闭嘴不捣乱。

---

### 2. 🐾 完美潜伏进 QQ 原生设置（三路入口，永不失联）
以前把聊天界面的悬浮球关掉后，想改设置就再也进不去了。现在你可以**放心关掉悬浮球**，深藏功与名：

- **入口一：原生嵌入「QQ → 设置 → 功能 → 通用」正下方**
  与官方的「消息通知 / 通用」住在同一张圆角白卡里，自带 Canvas 手搓的 **`20dp` 猫耳聊天气泡 + `~` 波浪线稿图标**，连深色模式和个性化彩色主题都能自动跟着变色，宛如 QQ 官方内置的「猫化开关」。
- **入口二：LSPosed / 桌面应用「一键直跳」保底按钮**
  万一未来某版 QQ 把设置页彻底大改版也不用慌——从 **LSPosed 管理器模块设置齿轮**（或桌面图标）打开本模块引导页，点击顶部的 **「立即跳转打开口癖设置」**，直接跨进程拉起 QQ 并秒弹配置页。
- **入口三：聊天界面快捷悬浮球**
  保留可拖拽聊天悬浮球，需要临时闭麦或拉黑当前群聊时点一下就能开关。

---

### 3. 🎨 像素级对齐的 QQ 原生 QUI 界面（全套跟随简洁主题色）
- **顶栏、开关与按钮全同步宿主主题**：自动读取当前 QQ 装扮与多彩简洁模式配色（薄荷青、经典蓝、樱花粉、星空紫、纯白简洁、暗夜深色通通自适应），不仅顶栏高度与「消息通知 / 通用」分毫不差，**胶囊开关、单选对勾 `✓`、操作按钮、标签云与概率曲线**也会自动变成同款主题色！
- **清爽二级菜单**：无描边白底圆角分组卡 + 缩进细分割线，改完自动原子落盘生效，**不用反复杀后台重启 QQ**。

---

## 🧰 全套「文化挪用」武器库

- **🎲 多词条加权轮换 & 防复读平衡**：可以同时养一堆口癖（`喵` 权重 5、`喵~` 权重 3、`喵呜` 权重 1、`nya~` 权重 1）。内置**刚抽中降权**与**久未抽中提权**算法，拒绝单调复读。
- **📈 句长概率曲线与保底机制**：
  - 支持数学公式总概率池、**句长衰减曲线**（短句少喵一点防刷屏，长句稳稳命中，自带可视化曲线图）；
  - **工整对仗必喵**：吟诗作对时自动全句齐喵（`床前明月光喵，疑是地上霜喵。`）。
- **🔄 正文偷梁换柱（词语替换）**：在正文里把 `怎么` 自动换成 `怎喵`、`什么` 换成 `什喵`、`大家` 换成 `大喵`。
- **🖼️ 连发表情包都在偷偷喵（外显改写）**：把消息列表预览里的 `[图片]`、`[动画表情]` 悄悄改成 **`[图片喵]`**、**`[猫猫祟祟探头]`**，而你自己手打的图文说明绝不覆盖。
- **🧑‍🏫 导师/老板面前一秒装回人类（独立黑白名单）**：单聊、群聊各自独立配置白名单或黑名单！工作群、相亲相爱一家人拉进黑名单，水群放进白名单，社会性死亡风险降为零。
- **🔒 链接与口令防咬坏**：自动识别句中的网址 URL、API Key、Token 与长串验证码，猫爪绝不碰坏正事链接。
- **🧪 实时效果试衣间（检测台）**：设置页内置实时检测台，点一下示例句子就能高亮预览哪句会喵、命中率多少，还不消耗真实发送计数。

---

## 📦 下载与食用指南

前往 [GitHub Releases](https://github.com/Luorily/qqkuchiguse/releases) 下载最新安装包：

| 口味选择 | 安装包名称 | 系统要求 | 适用框架 |
| :--- | :--- | :--- | :--- |
| **Modern（推荐）** | `*-modern-release.apk` | Android 8.0+ (API 26+) | 支持现代 `libxposed API 101` 的 LSPosed 框架 |
| **Legacy（兼容）** | `*-legacy-release.apk` | Android 7.0+ (API 23+) | 经典 `Xposed API 82` 框架及老机型兼容环境 |

### 四步变猫
1. 安装 APK，打开 **LSPosed 管理器** →「模块」→ 启用 **qqkuchiguse**。
2. 勾选作用域 **QQ（`com.tencent.mobileqq`）**。
3. **强行停止并重启一次 QQ**。
4. 打开 **QQ → 设置 → 功能 → 通用正下方的「口癖设置」**（或在 LSPosed 模块页点「立即跳转打开口癖设置」），开始愉快地文化挪用喵~

---

## 🔌 配置文件与跨模块联萌 API

### 本地配置文件路径
配置以单个 JSON 文件保存在 QQ 自有目录内，**无需授予任何存储权限或 Root 权限**：

```text
/sdcard/Android/data/com.tencent.mobileqq/files/qqkuchiguse/config.json
```

### 供其它 Xposed 模块调用的公开接口
如果你的其它模块（如自动回复、脚本插件）也想顺便学会猫叫，可直接调用 [`KuchiguseCore`](app/src/main/java/io/github/fnyoat/qqkuchiguse/hook/KuchiguseCore.kt)：

```kotlin
import io.github.fnyoat.qqkuchiguse.hook.KuchiguseCore

// 传入原文与会话 peerUid（未知可传 null），自动按当前配置完成语气词替换与加喵
val meow1: String = KuchiguseCore.processText("你在干嘛呢？", sessionKey)

// 直接传入 QQ sendMsg 的 Contact 对象，自动匹配单聊/群聊黑白名单
val meow2: String = KuchiguseCore.processTextOfContact("今晚去网吧！", contact)
```

---

## 🛠️ 本地编译

需要 JDK 21 与 Android SDK 36：

```bash
./gradlew :app:testLegacyDebugUnitTest :app:assembleLegacyRelease :app:assembleModernRelease
```

---

## 📜 致谢与开源协议

- 感谢上游原作者：[`fnyoat/qqkuchiguse`](https://github.com/fnyoat/qqkuchiguse)
- 学猫叫增强分支维护：[`Luorily/qqkuchiguse`](https://github.com/Luorily/qqkuchiguse)
- 开源协议：**[Mozilla Public License 2.0 (MPL-2.0)](LICENSE)** —— 纯本地单机运行，零联网、零遥测，放心喵喵叫（小猫抗议无效🐾）。
