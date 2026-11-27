<div align="center">

# qqkuchiguse

**为发出的 QQ 消息智能追加口癖与语气词处理的 Xposed / LSPosed 模块**

[![Build & Release](https://github.com/Luorily/qqkuchiguse/actions/workflows/build.yml/badge.svg)](https://github.com/Luorily/qqkuchiguse/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/Luorily/qqkuchiguse)](https://github.com/Luorily/qqkuchiguse/releases)
[![License: MPL-2.0](https://img.shields.io/badge/License-MPL--2.0-blue.svg)](LICENSE)
[![Xposed API 82+ / 101](https://img.shields.io/badge/Xposed-API%2082%2B%20%7C%20libxposed%20101-blue.svg)](https://github.com/libxposed/api)
[![Android 7.0+](https://img.shields.io/badge/Android-7.0%2B-3DDC84.svg)](https://developer.android.com/about/versions/7-0)

</div>

---

> **关于本仓库（Fork 增强版）**
> 本项目 Fork 自 [`fnyoat/qqkuchiguse`](https://github.com/fnyoat/qqkuchiguse)，在完整保留上游概率门控、口癖平衡与外显能力的基础上，重点针对**日常聊天的自然度**与 **QQ 原生设置交互体验**进行了深度二次开发：新增了**句末语气词智能识别/替换与实词防误伤引擎**、将模块设置**原生嵌入「QQ 设置 → 功能 → 通用」正下方**，并将全部配置页面重绘为**纯正的 QQ 原生 QUI 视觉风格**。

---

## 本分支特色功能

### 1. 原生嵌入 QQ「设置 → 通用」下方（彻底告别悬浮窗死锁）
- **原生列表融合**：通过拦截 QQNT `ConfigProvider`、`QUIListItemAdapter` 及存活适配器数据源，将 **`口癖设置`** 直接插入到 **「QQ → 设置 → 功能 → 通用」正下方**，与官方条目共享同一张圆角白卡、缩进细分割线与按压反馈。
- **自绘 QQ 线稿风图标**：遵循 QQ 设置页 `20dp` 单色圆角线稿规范，使用 Canvas 绘制「圆润猫耳聊天气泡 + 波浪符 `~`」矢量图标，自动适配日间、夜间及个性化装扮着色。
- **安心隐藏悬浮球**：关闭聊天界面的悬浮球后，随时可从 QQ 原生设置页重新进入模块配置，彻底解决原版关闭悬浮球后无法再次打开设置页的问题。
- **双风味全打通**：统一 `modern`（libxposed API 101）与 `legacy`（经典 Xposed API 82）的进程内 `ActProxy` 页面接管与资源注入，兼容 Android 7.0 ~ Android 16+。

### 2. 纯正 QQ 原生设置界面（QUI Design）
- **自动同步宿主主题**：顶栏动态读取 QQ 当前装扮的 `skin_header_bar_bg` 并采样色值同步系统状态栏，完美适配默认简洁白、夜间深色以及各类彩色个性化主题。
- **二级子页面架构**：告别冗长单页滚动，采用与 QQ「设置 / 通用」一致的无描边白底圆角分组卡、文字左对齐细分割线、`#0099FF` 胶囊开关与蓝色 `✓` 单选对勾列表。
- **即时生效免重启**：开关拨动、词表增删与退出页面时的输入框改动均自动原子落盘并刷新宿主内存缓存，无需反复杀进程重启 QQ。

### 3. 句末语气词智能识别、替换与防误伤规则
日常聊天中，许多句子本身已经带有情绪语气词（如 `你在干嘛呢？`、`好累啊！`、`走吧~`），若无脑在末尾追加口癖变成 `你在干嘛呢喵？`，读起来十分生硬违和。本分支专门引入了句末语气词引擎：

| 处理模式 | 转换示例（以口癖 `喵` 为例） | 行为说明 |
| :--- | :--- | :--- |
| **不处理跳过**（默认） | `你在干嘛呢？` → `你在干嘛呢？` | 保留原句情绪不追加后缀口癖，且分类阶段不抢占同条消息内其它正常分句的保底名额 |
| **替换为口癖** | `你在干嘛呢？` → `你在干嘛喵？`<br>`好啊啊啊！` → `好喵！` | 将句尾语气词（含单字连续叠词）直接替换为抽中的后缀口癖；若整句只是独立叹词（如 `啊？`、`唉`），自动原样保留不误改 |
| **照常追加**（关闭） | `你在干嘛呢？` → `你在干嘛呢喵？` | 忽略句末语气词，保持传统直接追加行为 |

- **可视化语气词标签云**：内置 `啊、呀、呢、吧、吗、嘛、啦、哦、喔、噢、哟、呐、哇、嘞、咯、喽、呗、捏、哒、吖、诶、欸、唉、哼、咦、耶` 等 26 个高频语气词，支持自由增删及 `的说`、`来着` 等多字语气词。
- **实词防误伤保护词库**：内置并支持自定义防误伤词表（默认保护 `网吧、酒吧、贴吧、干嘛、干吗、拿捏、唢呐、毛呢` 等 22 个固定词），确保：
  - `今晚去网吧！` → `今晚去网吧喵！`（不会被误判成语气词 `吧` 跳过）
  - `你在干嘛？` → `你在干嘛喵？`（替换模式下绝不会崩坏成 `你在干喵？`）
- **半角标点与混合表情精准剥离**：完整支持半角 `?`、`!`、`~`、`;` 与全角 `～`，以及句末标点与 Emoji 任意顺序交替（如 `好呀~😂`、`好呀😂~`），同时自动忽略纯标点消息（如 `???`、`~~~`）。

---

## 核心功能概览

- **加权前后缀与防连刷平衡**：支持多条前缀/后缀独立配置权重；内置**重复削减**（刚抽中的条目降权）与**饿死补涨**（连续未中按次数阶梯提权），让多条口癖自然交替出现。
- **多层命中概率与句长门控**：
  1. **总概率池**：支持数学表达式与 `rand` 随机变量；
  2. **句长衰减曲线**：达到门槛字数 100% 命中，短句按梯度平滑缩放（内置可视化曲线图）；
  3. **保底命中机制**：按保底比例 + 最小保底句数优先锁定长句；
  4. **工整对仗必中**：可选开启诗句/对仗句强制追加后缀；
  5. **短句密集自动降权**：分句密集时自动下调概率池防刷屏。
- **正文词语替换**：按序执行正文词汇替换（如默认 `怎么` → `怎喵`）。
- **图片与表情外显改写**：支持对「图片 / 动画表情 / 普通表情 / 表情泡泡」四类元素独立选择外显策略（跟随主表、使用外显公共口癖表、整条消息随机底句或单独关闭），自动将口癖嵌入括号内（如 `[图片喵]`），不覆盖手动输入的图文说明。
- **片段级安全过滤**：自动保护句中的 URL 链接与 API Key / Token / 口令片段（长度 ≥ 8 的已知密钥前缀、高熵串、纯数字长串等），既不损坏链接/密钥，也不连累同行其它正常分句；支持全局屏蔽关键词。
- **单聊 / 群聊独立黑白名单**：单聊与群聊各自独立选择白名单或黑名单模式，支持在聊天页悬浮球快捷面板中一键将当前会话加入/移出名单。
- **实时效果检测台**：在设置页内直接输入或点选示例短句，即时高亮预览口癖落点与各分句命中概率，且不消耗真实发送的平衡记账计数。

---

## 下载与安装

请前往 [GitHub Releases](https://github.com/Luorily/qqkuchiguse/releases) 页面下载最新版本的 APK，根据你的环境选择对应包体：

| 构建变体 | 文件名标识 | 系统要求 | 适用框架 |
| :--- | :--- | :--- | :--- |
| **Modern（推荐）** | `*-modern-release.apk` | Android 8.0+ (API 26+) | 支持现代 `libxposed API 101` 的 LSPosed 框架 |
| **Legacy（兼容）** | `*-legacy-release.apk` | Android 7.0+ (API 23+) | 经典 `Xposed API 82` 框架及老版本兼容环境 |

### 启用步骤
1. 安装下载好的 APK，打开 **LSPosed 管理器**，在「模块」列表中启用 **qqkuchiguse**。
2. 勾选作用域为 **QQ（`com.tencent.mobileqq`）**（模块内置静态作用域声明，请勿勾选无关应用）。
3. **强行停止并重新启动 QQ**。
4. 打开设置页（三种方式任选其一，永不失联）：
   - **QQ 原生设置入口**：打开 **QQ → 设置 → 功能（通用正下方） → 口癖设置**；
   - **LSPosed / 桌面模块跳转**：在 LSPosed 管理器模块页（或桌面图标）打开本应用，点击顶部 **「立即跳转打开口癖设置」** 即可自动拉起 QQ 并弹出配置页；
   - **聊天页悬浮球**：在聊天界面点击右下角悬浮球面板右上角的 `⚙` 齿轮。

---

## 配置文件与跨模块 API

### 配置文件路径
配置以单个原子写入的 JSON 文件存储在宿主 QQ 自有目录中，无需授予模块任何存储权限或 Root 权限：

```text
/sdcard/Android/data/com.tencent.mobileqq/files/qqkuchiguse/config.json
```

### 供其它 Xposed 模块调用的公开 API
同一宿主进程内的其它 Xposed 模块可直接调用 [`KuchiguseCore`](app/src/main/java/io/github/fnyoat/qqkuchiguse/hook/KuchiguseCore.kt) 复用完整口癖与语气词规则：

```kotlin
import io.github.fnyoat.qqkuchiguse.hook.KuchiguseCore

// 传入原文与会话 peerUid（未知可传 null）
val text1: String = KuchiguseCore.processText("你在干嘛呢？", sessionKey)

// 直接传入 QQ sendMsg 的 Contact 对象自动解析单聊/群聊与会话名单
val text2: String = KuchiguseCore.processTextOfContact("今晚去网吧！", contact)

// 获取当前栈顶聊天会话的 peerUid（请勿缓存返回值）
val currentKey: String? = KuchiguseCore.currentSessionKey()
```

---

## 源码构建

本项目使用 Gradle Kotlin DSL 构建（需 JDK 21 与 Android SDK 36）：

```bash
# 运行单元测试并构建双风味 Release APK
./gradlew :app:testLegacyDebugUnitTest :app:assembleLegacyRelease :app:assembleModernRelease
```

---

## 致谢与开源协议

- 上游原作者与仓库：[fnyoat/qqkuchiguse](https://github.com/fnyoat/qqkuchiguse)
- 二次开发与维护：[Luorily/qqkuchiguse](https://github.com/Luorily/qqkuchiguse)
- 本项目遵循 **[Mozilla Public License 2.0 (MPL-2.0)](LICENSE)** 开源协议，纯本地运行，不包含任何联网与遥测行为。
