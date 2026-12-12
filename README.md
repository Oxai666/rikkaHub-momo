> **Fork 声明**：本项目是 [RikkaHub](https://github.com/rikkahub/rikkahub) 的分支，按上游的 **AGPL-3.0** 发布，保留上游版权声明（见 `LICENSE` / `NOTICE`）。
> 上游作者：[rikkahub](https://github.com/rikkahub)。上游的问题请提到上游仓库，本分支不代表上游。

<div align="center">
  <img src="docs/icon.png" width="112" alt="RikkaHub momo" />
  <h1>RikkaHub momo</h1>
  <p><b>你要的聊天手感，加一个真能碰到手机的 Agent 运行时。</b></p>
  <p>Android 8.0+ · arm64-v8a / x86_64 · Kotlin + Jetpack Compose · AGPL-3.0</p>

  <img src="https://img.shields.io/github/v/release/Oxai666/rikkaHub-momo?style=flat-square" />
  <img src="https://img.shields.io/github/downloads/Oxai666/rikkaHub-momo/total?style=flat-square" />
  <img src="https://img.shields.io/badge/Material%203-Expressive-6750A4?style=flat-square" />

  [下载 APK](../../releases) · [完整功能清单](docs/FEATURES.md) · [从源码构建](#从源码构建) · [常见问题](#常见问题) · [问题反馈](../../issues)
</div>

---

## 它是什么

一个 Android LLM 客户端。底座用 RikkaHub 3.4.0 的模块化架构（保留 `ui`、`material3`、`web`、`terminal`、`workspace` 等十四个模块），界面按 [FLIT](https://github.com/54xzh/FLIT) 的思路在 3.4.0 上重写，往内加了浏览器、系统级工具与 Agent 运行时。

同类产品通常只能选一边：工具面板做得足的，聊天区像遥控器；聊天手感好的，碰不到沙盒、Shizuku、root。这个分支两边都要——**23.1 万行里，一半是 agent，一半是手感。**

## 和上游比，独特在哪

每一条都标了上游有没有，避免你装完才发现「这不就是原版」：

- **内置浏览器 + CDP 调试**（上游没有）：多标签、地址栏、阅读模式提取，自实现 WebSocket 帧编解码后接 Chrome DevTools Protocol，可附着页面做检查与脚本执行
- **请求拦截与 Hook 注入**（上游没有）：命中规则可改写请求、读取响应体，事件走管线落入证据库
- **Shizuku / root / Termux / 虚拟屏**（上游没有）：四条独立的提权与执行通道，各配偏好页
- **Plan 模式与 Goal**（上游没有）：模型给出的计划会被解析成步骤条在对话里打勾，目标与模板跨会话跟进
- **子代理与运行恢复**（上游没有）：`SubAgentEngine` 并行派发，`AgentRun` 落库，进程被杀后重启接着跑
- **工具护栏**（上游没有）：硬命令拦截、凭据保护、DNS 守卫、token 预算、日志脱敏、审批白名单
- **自动化工作流**（上游没有）：19 种触发器配 14 种条件，线性动作或节点画布两种跑法，画布能拖能缩放、自动布局、40 步撤销
- **桌宠**（上游没有）：4 套素材包挂到系统悬浮窗，AI 干活时切工作动画，点一下、按住各放素材自带的动作
- **Root PTY**（上游没有）：`pty_open` 开出真 PTY，`vi`、`top` 能跑，多个会话分标签，随时可以接管
- **纯净模式**（上游没有）：只注册记忆、网络搜索、网页抓取，别的工具不进请求
- **双层胶囊输入栏**（上游是单层圆角容器）：外层 35dp 装工具键、内层 28dp 装输入区、8dp 抬升、按压 0.85 回弹、加号 45° 旋转、空态把发送键换成模型 logo
- **代码块收起只留标题栏**（上游是 10 行截断）：不截断也不留半行，展开就是全文
- **设置页分区卡片**（上游是分隔线列表）：标题 + 一行副标题 + 右侧取值

## 界面

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/chat.png" width="185" alt="聊天页：思考卡片、token 明细行、消息工具栏" /></td>
    <td align="center"><img src="docs/screenshots/input.png" width="185" alt="输入栏折叠面板：拍摄/图片/表情/文件四宫格，计划模式与目标" /></td>
    <td align="center"><img src="docs/screenshots/input-list.png" width="185" alt="同一面板下半部：网络搜索、工作区、MCP 服务器、扩展管理、压缩历史" /></td>
    <td align="center"><img src="docs/screenshots/settings.png" width="185" alt="设置页：分区卡片、右侧取值、通知卡" /></td>
    <td align="center"><img src="docs/screenshots/provider.png" width="185" alt="提供商详情：密钥池、Base URL、余额、胶囊保存条" /></td>
  </tr>
  <tr>
    <td align="center">思考卡片 + token 明细行<br/><code>961 tokens · 640 cached · 67 输出 · 146 tok/s</code></td>
    <td align="center">一个加号展开<br/>拍摄 / 图片 / 表情 / 文件</td>
    <td align="center">同一面板往下<br/>网络搜索 · 工作区 · MCP · 扩展 · 压缩历史</td>
    <td align="center">分区卡片流<br/>不用分隔线列表</td>
    <td align="center">密钥池 · 余额 · 胶囊保存条<br/>底部胶囊导航</td>
  </tr>
</table>

## 特性

### 浏览器，不只是打开网页

- **多标签 + 地址栏 + 搜索引擎**：站内切换、前进后退、缓存清理都在 App 内完成
- **CDP 附着**：自实现 WebSocket 帧编解码，接 Chrome DevTools Protocol 做检查与脚本执行
- **请求拦截与 Hook 注入**：命中规则可改请求、读响应体，事件走管线落进证据库
- **阅读模式与截图流式回传**：正文提取后喂回对话，页面截图按帧回传
- 共 7,272 行、41 个文件，分表层 / 协议层 / 注入层

### 真能动手的工具链

- **Shizuku**：以 shell 身份执行系统命令，含状态查询与用户服务
- **root**：`RootShell` 直接跑 su，配独立偏好页
- **Termux 会话**：持久会话执行，支持长任务与输出流
- **虚拟屏**：独立窗口管理，可与主界面并行操作
- **文件与网页**：文件管理、网页抓取、正文提取、历史记录搜索
- 共 9,510 行；工具从上游的约 30 个加到 118 个

### Agent 运行时

- **Plan 模式**：`ProposedPlanParser` 解析模型给出的计划，`PlanStepsBar` 在对话里逐步打勾，可切换协作模式
- **Goal**：目标与模板持久化，跨会话跟进
- **子代理**：`SubAgentEngine` 派发并行任务，结果回收进主线
- **运行恢复**：`AgentRun` 落库，进程被杀后重启接着跑
- **上下文压缩**：超限自动归档，历史可回溯
- 数据库 v37，含 34→35、35→36 手写迁移与 36→37 自动迁移

### 开了侧门，就配好闸门

- **硬命令拦截**（`HardlineCommandGuard`）、**文件凭据保护**（`FileCredentialGuard`）
- **DNS 守卫**（`GuardedDns`）、**token 预算**（`TokenBudgetTracker`）、**工具运行时限额**
- **敏感内容检测**、**日志脱敏**（`LogRedactor` + 已知密钥前缀表）
- **工具审批白名单**：一次授权可复用于同类调用

## 与上游的差异

| 维度 | RikkaHub 3.4.0 | 本分支 |
|---|---|---|
| 输入栏 | 单层圆角容器 | 双层胶囊 + 抬升 + 按压动效 |
| 浏览器 | 外链 / WebView 页 | 内置多标签 + CDP 调试 + Hook |
| 本地能力 | 工作区沙盒 | 追加 Shizuku / root / Termux / 虚拟屏 |
| Agent | 单轮工具调用 | Plan / Goal / 子代理 / 运行恢复 |
| 数据库 | v36 | v37（带迁移） |

## 下载

前往 [Releases](../../releases) 取最新 APK。

- 架构：`arm64-v8a`、`x86_64`
- 最低系统：Android 8.0（API 26）
- 目标 SDK：37

> ⚠️ **当前 `applicationId` 与官方 RikkaHub 相同、签名不同，两者无法共存。** 安装前请先备份数据并卸载官方版；逆向操作同理。

## 从源码构建

```bash
# 需要 JDK 21、Android SDK 37、Node 22 + pnpm
cd web-ui && pnpm install --frozen-lockfile && cd ..
./gradlew assembleGithubDebug
```

## 常见问题

**模型列表是空的？** 先在「提供商」里配好 Base URL 与密钥，再回「默认模型和提示词」选一次；模型清单随提供商刷新，不会自己出现。

**MCP 服务器不显示？** 检查是否已保存并启用，STDIO 类型的服务需要工作区已绑定；配置错误会在扩展管理里标红。

**提权工具报权限错误？** Shizuku 需要先在系统里启动服务并授权；root 通道需要 `su` 可用；Termux 会话依赖 Termux 本体安装。三者任一未就绪时，工具调用会被拦截而不是静默失败。

**装了没反应 / 打不开？** 先确认没有和官方版同时安装——同 `applicationId` 不同签名会互相覆盖。

## 安全与免责

root、Shizuku、Termux 都能改动系统状态。所有这类调用都要过审批卡片与上述闸门，但**最终授权由你决定**：不理解的命令不要放行。本仓库是个人向衍生版本，不代表上游。

## Built With

Kotlin · Jetpack Compose · Material 3 Expressive · Room · Paging · Media3 · Navigation 3 · HugeIcons Compose · haze（毛玻璃）· Apache SSHD（SFTP）· bettertext（Markdown 与代码高亮）

## 致谢

- [RikkaHub](https://github.com/rikkahub/rikkahub) — 架构与上游功能（AGPL-3.0）
- [FLIT](https://github.com/54xzh/FLIT)、[LastChat](https://github.com/Cocolalilal/LastChat) — 界面语言与思路来源
- material-color-utilities 移植、HugeIcons Compose

## 许可证

AGPL-3.0。保留上游版权声明，修改与分发须同样以 AGPL-3.0 开源。

## Roadmap

- [ ] 为 `WsFrameCodec` 与 `CdpFetchDecision` 补单元测试（当前全仓库 181 个测试，浏览器子系统尚无覆盖）
- [ ] 让 `AppShapes` 覆盖更多容器，统一圆角层级
- [ ] 工作流常驻触发服务：WiFi、蓝牙、亮灭屏这些动态触发器现在只在 App 进程活着时生效
- [ ] Root PTY 的空闲回收与会话时长上限（目前可以开多个、不设上限）
- [ ] 跟随上游 rebase 到最新 Compose 版本
