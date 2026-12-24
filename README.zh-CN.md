# HomeHub Android 与统一中枢网关

[![CI](https://github.com/Jasonatafricanow/HomeHub-Android/actions/workflows/ci.yml/badge.svg)](https://github.com/Jasonatafricanow/HomeHub-Android/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-Jetpack%20Compose%20%C2%B7%20API%2026%2B-3DDC84)](app/build.gradle.kts)
[![Version](https://img.shields.io/badge/Version-v1.5.21-0A66C2)](app/build.gradle.kts)

[English](README.md) | 简体中文 · Web 控制台搭档：**[home-console](https://github.com/Jasonatafricanow/home-console)** · [llms.txt](llms.txt)

**面向自托管个人 AI 系统栈的原生 Android 中枢客户端 + 单入口反向代理网关（`nas-gateway/`）——一把管理员令牌、手机扫码授权桌面登录（`v1.5.21`）、局域网 ↔ Tailscale 自动容灾，下游密钥绝不暴露给移动端 WebView。**

在 NAS / 家庭服务器上同时部署多个 AI 智能体、任务工作台、旁路代理、健康数据服务与远程桌面后，手机端最容易沦为一堆跨网即失效的书签、重复登录和难用的小屏网页。**HomeHub** 用单一认证网关（`nas-gateway/`）统一收口，并配套暖纸/暖墨双主题的 Jetpack Compose 原生客户端，把实时对话、扫码登录、审批接管、noVNC 远程桌面、手环蓝牙/Health Connect 同步与 4 款桌面小组件融为一体。

<p align="center">
  <img src="docs/images/homehub-gateway-demo.gif" alt="HomeHub 统一中枢网关实机演示：暖纸与暖墨扫码挑战登录与 13 项服务统一门户" width="880">
</p>

<p align="center">
  <img src="docs/images/homehub-android-architecture.svg" alt="零散手机书签与 HomeHub Android + 统一中枢网关对比" width="880">
</p>

## 核心优势

| 单令牌 + 扫码授权（`v1.5.21`） | 5-Tab 原生 Compose 客户端 | 桌面小组件与边缘同步 |
| :---: | :---: | :---: |
| **1 把 Owner Token** 免二次登录直通全栈 · **CameraX 扫码登录**（`gateway 1.3.4` 挑战认证）· HttpOnly Cookie + 服务端密钥注入 | **工作台 · 智能体 SSE · 代理 · 闭环架构 · 更多** · **局域网 ↔ Tailscale 自动容灾** · 应用内 **noVNC** 远程接管 | **4 款桌面小组件**（待办 `2x3`/`2x1`、手环 `4x2`、代理转轮 `2x2`）· **Health Connect** 增量同步 · **BLE 手环桥** · fnOS FPK 门户包 |

## 核心功能

### 5-Tab 原生客户端（`app/`）
- **工作台（Workbench）**：原生交付验收卡片、审批/人类答复、NOW/NEXT 今日队列、体检建议，折叠屏/平板自动启用左右分栏。
- **智能体（Agent）**：保活原生 SSE 对话，支持多智能体切换（标题与标签跟随网关配置）、流式 Markdown（表格/代码块）、交互式治理卡片（付款/凭据审批、桌面接管、保险柜直填、工作台高敏确认、差事进度）与 8 项管理抽屉。
- **旁路代理（Proxy）**：原生控制 Mihomo 规则/全局/直连模式、按设备切换出口节点、延迟观测与完整面板嵌入。
- **闭环架构（Architecture）**：多机执行器实时在线状态、闭环阶段看板、卡点处理与一键拉起应用内 noVNC 画面。
- **更多（More）**：记忆图谱、心智运行时观察窗、健康检视台、FluxDown 下载管理、可配置外部管理面板、Health Connect 定时增量同步、BLE 手环桥与运动轨迹导入。
- **扫码登录（`v1.5.21`）**：内置 CameraX + ZXing 扫码器，配合 `nas-gateway` 挑战-响应协议，手机一键授权桌面浏览器免输 Owner Token 登录。

### 桌面小组件与深链快捷方式
- **今日待办（`2×3`）** & **紧凑待办（`2×1`）**：实时展示 NOW 焦点与下一项任务，支持一键完成与快速记入。
- **手环与健康（`4×2`）**：电量、步数、心率、睡眠概览与一键喝水打卡。
- **代理切换转轮（`2×2`）**：在桌面直接滚动切换设备与出口策略。
- **深链与 App Links**：支持 `zhongshu://`、`homehub://` 与网关 `/open/*` 桥接页，内置白名单校验与路径穿越拦截。

## 快速开始

### 1. 部署统一网关（`nas-gateway/`）

```bash
cd nas-gateway
cp .env.example .env
cp compose.example.yaml compose.local.yaml
# 编辑 .env，填入局域网/Tailscale 地址、服务端口和挂载路径
docker compose -f compose.local.yaml up -d
```

全部可配置环境变量见 [nas-gateway/.env.example](nas-gateway/.env.example)。如需验证 fnOS 门户包（FPK）：

```bash
python nas-gateway/portal/build_fpk.py --verify
```

### 2. 构建 Android 客户端（`app/`）

`AndroidManifest.xml` 中的 App Links 域名与 IP 已通过 Gradle `manifestPlaceholders` 参数化（默认 `hub.example.ts.net`、`198.51.100.10`、`hub.local`），可通过 `-P` 或 `~/.gradle/gradle.properties` 覆盖：

```bash
./gradlew assembleRelease \
  -PHUB_TAILSCALE_HOST=my-nas.tailnet.ts.net \
  -PHUB_TAILSCALE_IP=100.64.0.10 \
  -PHUB_LAN_HOST=192.168.1.10
```

运行单元测试与网关测试：

```bash
./gradlew testDebugUnitTest
pytest nas-gateway/
```

## 进阶工程文档与安全边界

- **[系统架构、安全模型与坦诚工程边界](docs/ARCHITECTURE_AND_BOUNDARIES.md)** — 扫码挑战协议（`gateway 1.3.4`）、局域网 ↔ Tailscale 容灾状态机、单令牌 `HttpOnly` 会话隔离、深链校验、CI 测试矩阵与当前公开边界。
- **[网关环境变量模板](nas-gateway/.env.example)** — 全部可配置的服务地址、标签与凭据挂载路径。

## 开源协议

[MIT](LICENSE)
