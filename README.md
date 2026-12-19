# MC 服务器管理面板

基于 Spring Boot + Vue 3 的 Minecraft 服务器统一管理面板。在浏览器里完成多台 MC 服务器的 SSH 连接、启停控制、在线控制台、文件管理、配置编辑、备份恢复、插件/模组管理与开服部署。

[部署说明（宝塔）](./宝塔部署说明.md) · [安全策略](./SECURITY.md) · [MIT License](./LICENSE)

---

## 目录

- [功能特性](#功能特性)
- [架构](#架构)
- [技术栈](#技术栈)
- [快速开始（本地开发）](#快速开始本地开发)
- [配置项](#配置项)
- [部署到 Linux 服务器](#部署到-linux-服务器)
- [安全建议](#安全建议)
- [已知限制](#已知限制)
- [合规使用与免责声明](#合规使用与免责声明)
- [许可](#许可)

---

## 功能特性

| 模块 | 说明 |
|---|---|
| 服务器管理 | 增删改查、SSH 连通性检测、Windows / Linux 双平台、密码与私钥两种认证 |
| 运行状态 | 进程在线检测（三态：正常 / 波动 / 不通）、在线玩家列表、端口与 Java 版本 |
| 启停控制 | 启动、优雅停止、重启、强制停止；远程按服务器类型选择命令 |
| 在线控制台 | xterm.js 实时日志流 + 命令交互（RCON，支持 `say` 等无响应命令与中文参数） |
| 开服部署 | Paper / Vanilla / Fabric 一键安装，自动写 `eula.txt`、`server.properties` |
| 接管已有服务器 | 自动巡检实例目录识别核心与版本（日志 > 目录特征 > jar 名），已部署的不再要求重装；可一键换核心并保留世界/配置/插件 |
| 文件管理 | 文件树浏览器、在线编辑（Monaco 编辑器，语法高亮）、上传/下载、重命名、删除、新建目录 |
| 日志查询 | 按文件、行数、关键词过滤，自动刷新 |
| 资源监控 | 进程 CPU / 内存 / 线程数 / 运行时长、系统内存、磁盘占用、在线玩家 |
| 服务器配置 | 可视化编辑 `server.properties`，自动同步 RCON 配置 |
| 备份恢复 | 世界存档 / 完整实例备份与一键恢复（Linux） |
| 插件 / 模组 | `plugins/` 与 `mods/` 上传、启用/禁用、删除；支持对接 Minlight 社区在线安装（需配置密钥） |
| 体验 | 深浅色主题、响应式布局、LTE 友好的连接容错 |

## 架构

```
浏览器 (Vue 3 + Vite + Element Plus + xterm.js + Monaco)
    │ REST + WebSocket（JWT 鉴权）
    ▼
面板后端 (Spring Boot 3 + Apache MINA SSHD)
    │ SSH exec / SFTP / RCON
    ▼
被管理服务器 (Linux: OpenSSH + screen / Windows: OpenSSH + PowerShell)
```

- 面板自身只保存服务器登记信息与加密后的凭据（AES-256-GCM），不保存 Minecraft 存档。
- 所有远程操作通过 SSH / SFTP 完成；控制台日志通过 SFTP 读取，命令通过 RCON 发出。
- 数据存储使用内置 H2 文件数据库，单文件即可备份。

## 技术栈

| 层 | 技术 |
|---|---|
| 后端 | Java 21+、Spring Boot 3.5、Spring Data JPA、H2、Apache MINA SSHD、jjwt |
| 前端 | Vue 3、TypeScript、Vite、Element Plus、xterm.js、Monaco Editor |
| 协议 | SSH / SFTP / RCON / WebSocket |
| 部署 | 宝塔面板 + Supervisor + Nginx 反向代理（或任意 Linux + systemd） |

## 快速开始（本地开发）

环境要求：**JDK 21 或更高**、Maven 3.9+、Node.js 18+。

### 后端

```bash
cd backend
mvn spring-boot:run
```

监听 `http://localhost:9090`。

### 前端

```bash
cd frontend
npm install
npm run dev
```

访问 `http://localhost:5180`（开发服务器已把 `/api`、`/ws` 代理到 9090）。

### 默认账号（仅本地开发）

| 项 | 默认值 |
|---|---|
| 用户名 | `admin` |
| 密码 | `admin123` |

> 默认凭据仅用于本机首次体验。**部署到任何可被他人访问的环境前，必须通过环境变量修改**，详见下方「安全建议」。

### 生产构建

```bash
# 后端
cd backend && mvn -DskipTests clean package
# 产物：backend/target/mc-panel-backend-<版本>.jar

# 前端
cd frontend && npm run build
# 产物：frontend/dist/
```

## 配置项

通过环境变量覆盖（括号内为默认值）：

| 变量 | 说明 | 生产是否必须修改 |
|---|---|---|
| `MC_PANEL_JWT_SECRET` | 登录 Token 签名密钥（默认内置开发值） | 必须 |
| `MC_PANEL_CRYPTO_KEY` | 服务器凭据的 AES-256-GCM 加密主密钥（默认内置开发值） | 必须；**设置后不要再改**，否则已保存凭据无法解密 |
| `MC_PANEL_ADMIN_USER` | 初始管理员用户名（`admin`） | 建议修改 |
| `MC_PANEL_ADMIN_PASS` | 初始管理员密码（`admin123`），只在首次建库时生效 | 必须 |
| `MC_PANEL_ADMIN_RESET` | 设为 `true` 时启动强制重置密码为 `MC_PANEL_ADMIN_PASS`；用完立即删除 | 否 |
| `MC_PANEL_MINLIGHT_KEY` | Minlight 社区（minlight.top）接口密钥，用于模组库/插件库/游戏本体下载 | 可选；不配置则该部分功能不可用 |

其他可选配置（Spring 属性，可用 `--key=value` 传入）：

| 属性 | 默认 | 说明 |
|---|---|---|
| `server.port` | `9090` | 面板后端端口 |
| `server.address` | 全部网卡 | 建议设为 `127.0.0.1`，仅由 Nginx 反代 |
| `mcpanel.backup-dir` | `./data/backups` | 备份文件存放目录 |
| `mcpanel.jwt.expire-hours` | `168` | 登录有效期（小时） |

> 启动时若检测到仍在使用默认开发密钥/默认密码，日志会打印醒目警告；配置了 `MC_PANEL_MINLIGHT_KEY` 与否也可在日志确认。

## 部署到 Linux 服务器

完整步骤见 [宝塔部署说明.md](./宝塔部署说明.md)，核心流程：

1. 安装 JDK 21+；
2. 上传后端 jar 与前端 `dist/` 到服务器；
3. 通过 Supervisor / systemd 启动后端，设置环境变量；
4. 用 Nginx 托管 `dist/` 并反代 `/api/` 与 `/ws/`；
5. 配置 HTTPS（建议），限制管理端口访问来源。

## 安全建议

- **修改所有默认凭据**：`MC_PANEL_JWT_SECRET`、`MC_PANEL_CRYPTO_KEY`、`MC_PANEL_ADMIN_PASS` 使用随机值。
- **不要将 9090 端口暴露到公网**：后端监听 `127.0.0.1`，通过 Nginx 的 80/443 访问。
- **启用 HTTPS**：登录密码、SSH 凭据在面板与浏览器间传输必须走 TLS。
- **最小权限**：为面板连接远程服务器时使用专用低权限 SSH 账户（Linux 下仅授予对应实例目录权限），避免直接使用 root。
- **凭据保管**：不要将配置好的环境变量、服务器密码、私钥、API Key 提交到代码仓库或分享给他人；本仓库不包含任何真实凭据。
- **依赖与版本**：保持 JDK、Spring Boot、依赖库更新到安全版本；升级前备份 `data/` 目录。
- **访问控制**：建议在 Nginx 层加 IP 白名单、Basic 认证或仅限内网访问。

## 已知限制

- Windows 服务器的「备份 / 恢复」功能尚未实现（目前聚焦 Linux）。
- 文件在线编辑限制为 2MB 以内的文本文件。
- 私钥认证暂不支持带口令的私钥。
- 控制台日志跟随与远程命令依赖目标服务器开启 SSH（及 RCON）；RCON 需在 `server.properties` 中配置 `enable-rcon=true`、`rcon.password`、`rcon.port`。
- 仅支持 Minecraft **Java Edition** 服务器。

## 合规使用与免责声明

**请在使用前仔细阅读。**

1. **授权使用**：本面板是面向 Minecraft 服务器的运维管理工具，仅可用于你本人拥有、或已获得服务器所有者明确授权的机器与实例。使用本面板即视为你确认对纳入管理范围的每一台服务器具有合法管理权限。
2. **禁止用途**：禁止将本面板或其中的任何代码用于未授权访问、入侵计算机系统、攻击服务、批量控制他人主机、绕过安全措施或其他违反所在地法律法规的行为。因违反上述规定产生的一切后果由使用者自行承担。
3. **凭据与数据**：面板会加密保存你填写的服务器登录凭据，凭据与加密密钥的安全由使用者自行负责；请妥善保管主密钥并定期备份数据。
4. **无担保与责任限制**：本项目按「现状」（AS IS）提供，不附带任何明示或暗示的保证，包括但不限于适销性、特定用途适用性与不侵权。因使用或无法使用本项目导致的任何直接或间接损失（包括数据丢失、服务器停机、业务中断等），作者与贡献者不承担责任。
5. **第三方内容**：Minecraft 是 Mojang Synergies AB / Microsoft 的商标与产品，本项目与 Mojang / Microsoft 无任何关联，也未获得其赞助或认可。Minlight 社区等第三方服务的接口按其各自的服务条款使用；部分第三方角色扮演/插件/模组资源受其原作者许可限制。
6. **内容责任**：通过本面板安装、上传或分发的服务端核心、插件、模组、世界存档等内容的版权与合规性由使用者自行确认并承担相应责任。

完整条款以 [MIT License](./LICENSE) 为准。

## 许可

[MIT License](./LICENSE) © 2026 HeLeiawa
