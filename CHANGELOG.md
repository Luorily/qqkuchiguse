# Changelog

本项目遵循 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 规范与 [语义化版本 2.0.0](https://semver.org/lang/zh-CN/)。

## [1.1.2] - 2026-11-27

### Added
- **全局适配 QQ 简洁模式多彩主题色**：胶囊开关（`QUISwitch` 紧凑比例）、单选对勾 `✓`、主次操作按钮、标签云、会话分组标签与句长概率曲线均动态读取并跟随宿主 QQ 当前简洁主题色（如薄荷青、樱花粉、星空紫、经典蓝及夜间模式），告别固定蓝色。

### Fixed
- **彻底解决设置入口置顶漂浮问题，真正嵌入「功能」组最底部**：定位到 QQ 9.1+ / 9.2.30+ 中 `NewSettingConfigProvider`（混淆类名 `setting.main.b`）返回的 `ItemProcessorGroup` 内部子项为无明文字段的 `AbstractItemProcessor` 子类，现通过基类同包反射精准定位唯一的原生 `SimpleItemProcessor`（兼容 4 参与 5 参 `tianshuPath` 构造器）并直接插入 `title == "功能"` 分组末尾（紧跟「通用」下方），同时彻底移除 `RecyclerView` 顶部悬浮叠放卡片。
- **修复设置页顶栏高度偏高问题**：消除非全面屏穿透窗口下 `DecorView` 已消费状态栏高度后顶栏仍重复叠加 `status_bar_height` 的双倍内边距问题，并将导航栏高度收敛至 `42dp`，与 QQ 原生二级设置页（如「消息通知 / 通用」）顶栏高度像素级对齐。

### Docs
- **更新猫叫口癖主题趣味版 `README.md`**：加入「人类总是学猫叫，这分明是文化挪用！」配图与场景化示例说明。

## [1.1.1] - 2026-11-27

### Added
- **LSPosed 模块设置与桌面应用一键直跳保底入口**：在 `AndroidManifest.xml` 中注册 `de.robv.android.xposed.category.MODULE_SETTINGS`，并在模块引导页（`DebugActivity`）顶部新增「立即跳转打开口癖设置」按钮；通过宿主冷启动 Intent 标记、`onNewIntent` 热启动拦截与前台高优定向广播三路联动，支持直接从 LSPosed 管理器或桌面图标一键拉起 QQ 并打开口癖设置页，彻底杜绝极端情况下宿主 UI 改版导致无法进入配置页的问题。

### Fixed
- **修复新版 QQNT 设置页「功能 → 通用」下方入口丢失问题**：
  - 兼容 `Group` 内部使用 `List` / `ArrayList`（而非仅 `Array`）存储子项的结构；
  - 支持识别 `0x7f......` 整型 `R.string` 字符串资源 ID、`kotlin.Lazy` 延迟包装及泛型擦除后的 `Object` 子配置字段；
  - 支持沿 `MainSettingFragment` 继承链与成员变量自动发现混淆后的 `ConfigProvider`，并补齐存活 `QUIListItemAdapter`（含 `ListAdapter` / `AsyncListDiffer` 拍平列表）动态补注入与多层级视图兜底。
- **加强点击回调绑定安全性**：校验 `Function0` 泛型签名并返回 `kotlin.Unit`，避免误覆盖曝光/可见性回调引发异常。

## [1.1.0] - 2026-11-27

### Added
- **QQ 原生设置入口嵌入**：在「QQ → 设置 → 功能 → 通用」正下方原生插入「口癖设置」入口，解决关闭聊天悬浮球后无法再次打开设置界面的问题。
- **自绘 QQ 线稿风专属图标**：新增 `QqKuchiguseIconDrawable`，按 QQ 设置页统一的 `20dp` 单色圆角线稿规范绘制猫耳聊天气泡与波浪符图标，支持日夜模式与个性化主题着色。
- **句末语气词智能处理引擎**：
  - 新增 `TailParticleMode` 三档规则：**不处理跳过（`SKIP`）**、**替换为口癖（`REPLACE`）**、**照常追加（`OFF`）**；
  - 支持单字叠词连带剥离（如 `好啊啊啊！` → `好喵！`）与独立叹词保护（如单独一句 `啊？`、`唉` 不误替换）；
  - 内置 26 个常见句末语气词，支持可视化流式标签云自由增删与多字语气词（如 `的说`、`来着`）；
  - 内置并支持自定义 22 个防误伤固定实词保护（如 `网吧、酒吧、贴吧、干嘛、拿捏、唢呐`），防止将 `你在干嘛？` 错误替换为 `你在干喵？`；
  - 跳过模式下自动在分类阶段排除该分句，避免抢占同条消息中其它正常分句的保底命中名额。
- **单元测试与自动化发布流水线**：新增 `TailParticleEngineTest` 覆盖句末语气词全场景，并在 GitHub Actions 中支持标签触发自动发布携带 SHA-256 校验文件的双风味 Release。

### Changed
- **纯正 QQ 原生 QUI 风格界面重构**：将设置页、会话名单页与引导页全面重构为 QQ 原生设置风格（动态同步宿主 `skin_header_bar_bg` 主题顶栏与状态栏、无描边圆角白卡、缩进细分割线、`#0099FF` 胶囊开关、蓝色对勾单选列表及二级子页面导航），支持修改后自动落盘并刷新宿主缓存。
- **双风味进程内页面代理统一**：将 `ActProxy` 提升至公共源码集，补齐 Android 7.0 ~ 16+ 的 `IActivityManager` / `IActivityTaskManager` 启动代理兼容，打通 `legacy` 与 `modern` 变体。

### Fixed
- 修复半角标点（`?`、`!`、`~`、`;`）及句尾标点与 Emoji 混合出现（如 `好呀~😂`、`好呀😂~`）时后缀落点错位的问题，并拦截纯标点消息（`???`、`~~~`）。
- 修复上游设置页点击口癖卡片「删除」按钮误弹编辑框，以及实时检测台预览前未同步输入框最新数值的问题。

## [1.0.0] - Upstream Baseline

- 初始 Fork 自上游 [`fnyoat/qqkuchiguse`](https://github.com/fnyoat/qqkuchiguse) v1.0。
