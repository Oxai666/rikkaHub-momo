# rikkaHub-momo

Agent 级 Android LLM 客户端。基于 [RikkaHub](https://github.com/rikkahub/rikkahub) 的架构二次开发，界面语言参考 [FLIT](https://github.com/54xzh/FLIT)。

- **界面**：双层胶囊输入栏、按压回弹、可收起代码块、分区卡片式设置页
- **浏览器**：内置多标签浏览器，CDP 附着、请求拦截、阅读模式提取
- **工具链**：Shizuku / root / Termux / 虚拟屏 / 文件管理 / 网页抓取
- **Agent**：Plan 模式、Goal、子代理、运行中断恢复
- **护栏**：硬命令拦截、凭据保护、DNS 守卫、token 预算、日志脱敏

## 安装

从 [Releases](../../releases) 下载 APK，需要 Android 8.0+ / arm64-v8a。

> ⚠️ 当前 `applicationId` 与官方 RikkaHub 相同，签名不同，无法共存，安装前请先卸载官方版。

## 从源码构建

\`\`\`bash
cd web-ui && pnpm install --frozen-lockfile && cd ..
./gradlew assembleGithubDebug
\`\`\`

## 致谢

- [RikkaHub](https://github.com/rikkahub/rikkahub) — 架构与上游功能（AGPL-3.0）
- [FLIT](https://github.com/54xzh/FLIT)、[LastChat](https://github.com/Cocolalilal/LastChat) — 界面语言与思路来源

## 许可证

AGPL-3.0，保留上游版权声明。上游问题请提到上游仓库。
