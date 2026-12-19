# -*- coding: utf-8 -*-
"""更新部署说明：同步版本号、jar 名、追加变更记录"""
import os
import re

ROOT = os.path.dirname(os.path.abspath(__file__))
DOC = os.path.join(ROOT, "deploy", "宝塔部署说明.md")

pom = open(os.path.join(ROOT, "backend", "pom.xml"), encoding="utf-8").read()
VERSION = re.search(r"<artifactId>mc-panel-backend</artifactId>\s*<version>([^<]+)</version>", pom).group(1)

text = open(DOC, encoding="utf-8").read()

# 1. 统一 jar 文件名
text = re.sub(r"mc-panel-backend-\d+\.\d+\.\d+\.jar", f"mc-panel-backend-{VERSION}.jar", text)

# 2. 标题后加版本行
if "当前版本" not in text:
    text = text.replace(
        "面向宝塔 Linux 面板（CentOS / Ubuntu / Debian）。",
        f"**当前版本：v{VERSION}**\n\n面向宝塔 Linux 面板（CentOS / Ubuntu / Debian）。",
        1,
    )

# 3. 移除旧变更记录，重写
text = re.split(r"\n## 版本变更记录", text)[0].rstrip() + "\n"

text += f"""
## 版本变更记录

### v{VERSION}（2026-12-19）

**安全与合规**
- 移除代码中硬编码的第三方社区 API Key 默认值，改为只从环境变量 `MC_PANEL_MINLIGHT_KEY` 读取；未配置时相关功能给出明确提示，不影响其它功能
- 新增启动安全检查：仍在使用默认开发密钥 / 默认管理员密码时，启动日志会输出醒目警告
- 补充 README、LICENSE（MIT）、SECURITY.md 与「合规使用声明」，明确授权使用范围与免责条款

### v1.1.8（2026-11-07）

**修复**
- 命令实际执行成功却提示「命令执行失败」：`say`、`whitelist` 等命令 RCON 不返回响应体，原逻辑把空响应当成错误抛出。现在**无响应视为执行成功**，输出以服务器日志为准
- 控制台中文命令乱码（承接上一版）：命令改为文件传递 + PowerShell 强制 UTF-8 输出，中文参数与中文错误信息都不再乱码

### v1.1.6（2026-11-07）

**修复**
- 实际能连上却显示「连不通」：连接状态改为三态（正常 / 波动 / 不通），偶发失败不再直接标红，**连续 3 次失败**才判定不通；前端 15 秒轮询与后端缓存对齐
- Windows 服务器新建时端口被自动改成 3389（远程桌面端口）：改为统一默认 **22**（OpenSSH 标准端口）
- 中文实例目录经 PowerShell 传参导致的目录创建失败 / 资源采集失败：改用 SFTP 建目录、盘符直接解析，不再把中文路径拼进命令

**界面**
- 全局圆角升级（卡片 10px / 控件 8px / 标签 6px），统一按钮、输入框、弹窗、表格、标签页、树、进度条
- 卡片与弹窗加柔和阴影，表格表头与悬停底色统一
- 滚动条细化，登录页加背景层次与大卡片阴影
- 列表页与详情页头部加分隔线，指标卡改为带阴影的独立卡片

### v1.1.5（2026-11-06）

**新增**
- 界面「修改密码」：服务器列表右上角，输入原密码 + 新密码即可，不用再改环境变量
- 忘记密码自救开关：`MC_PANEL_ADMIN_RESET=true` 启动一次会强制把管理员密码重置为 `MC_PANEL_ADMIN_PASS` 的值（用完务必删掉该变量）

**说明**
- 管理员密码保存在数据库（H2）里，`MC_PANEL_ADMIN_PASS` 只在**首次建库**时生效；更新代码后改这个变量对已有账号无效
- 若更新后配置全丢，通常是工作目录变化导致 H2 创建了新库（`./data/mcpanel` 是相对路径），把旧 `data/` 目录拷回来即可

### v1.1.4（2026-10-30）

**修复**
- 控制台发送命令无响应也无报错：RCON 认证失败时脚本未检查返回码，静默输出空。现在会明确提示「RCON 密码错误」或「RCON 无响应，请确认 enable-rcon=true」
- **面板自动同步 RCON 配置**：巡检时读取 `server.properties` 里的 `rcon.password` / `rcon.port` / `enable-rcon` 并回填，解决"面板里填的密码和服务器实际不一致 → 命令发不出去"
- 实例识别/磁盘扫描过慢：核心判断改为复用一次目录列表结果，SFTP 往返从 10+ 次降到 3-4 次；磁盘信息改用 `wmic`（比 PowerShell 快一个量级）
- 在线玩家偶发消失：RCON 查询失败时保留上一次结果，不再清空列表

### v1.1.3（2026-10-27）

**修复**
- SFTP 通道打开偶发超时（`Failed to get operation result within specified timeout: 15000 msec`）：会话看似可用但子系统无响应，失败时自动重建会话并重试一次
- 磁盘信息显示空盘（A 盘、光驱 D 盘 `Free: null`）：过滤无容量驱动器，改为结构化返回（盘符 + 已用/可用 GB）
- 已有服务器启动：目录里存在 `start.bat` / `启动.bat` / `开服.bat` / `run.bat` 等启动脚本时，直接执行该脚本（WMI 启动，脱离 SSH 会话），不再重新生成
- 控制台日志路径：优先读 MC 原生的 `logs/latest.log`，没有才回退 `logs/console.log`
- 核心识别优先级：`.fabric` 目录 / `mods` 目录优先于残留的 `bukkit.yml`，避免换核心后把 Fabric 服误判成 Spigot

### v1.1.2（2026-10-27）

**修复（连接稳定性）**
- 控制台日志跟随线程在关闭页面后不退出，会一直每 1.5 秒新建一个 SFTP 连接，累计打满目标 sshd 的连接上限，表现为"有时通有时不通"
- 日志跟随改为**长连 SFTP 复用**、无订阅者时**自动退出**、轮询间隔 1.5 秒 → 3 秒
- 偶发一次探测失败不再立即标记「不通」，改为**连续 2 次失败**才切换状态
- 同一服务器的并发探测**串行化**，避免重复建连
- SSH 重试改为**递增退避**（400ms / 1200ms），避免快速重试把目标 sshd 打到限流

### v1.1.1（2026-10-27）

**修复**
- 磁盘信息 / 目录创建等操作超时（`Failed to get operation result within specified timeout`）：目标 Windows 服务器 PowerShell 加载 profile 过慢，相关命令统一加 `-NoProfile -NonInteractive`
- SSH exec 超时从 10 秒放宽到 20 秒，并给命令执行加 60 秒上限（之前卡住的命令会永久阻塞）
- 面板与 MC 服务器同机部署时，用公网 IP 连自己会触发 NAT 回环失败，请改用 `127.0.0.1` + 端口 `22`

### v1.1.0（2026-10-27）

**新增**
- 已有服务器自动接管：巡检实例目录，自动识别核心类型与版本（日志 > 特征文件 > jar 文件名），识别成功自动回填配置，无需重新开服
- 换核心：停服 → 备份旧 jar → 下载新核心 → 替换，世界/配置/插件目录全部保留，跨生态切换有确认提示
- 文件管理改为文件树，支持逐级展开、行内编辑/重命名/删除
- 文件编辑接入 Monaco 编辑器（VSCode 内核），支持 properties/yml/json/sh/ps1/java 等语法高亮
- 日志查询：选择日志文件、行数、关键词过滤、自动刷新
- 资源监控：进程 CPU / 内存 / 线程数 / 运行时长 + 系统内存 + 磁盘 + 在线玩家 ID
- 深色模式切换（跟随 localStorage 记忆）
- Minlight 社区对接：模组库/插件库在线搜索安装、游戏本体下载源
- 一键安装 Java（Windows 静默安装 Microsoft OpenJDK 21，Linux 走包管理器）
- OpenSSH 安装引导（首页连接不通时点击标签查看）

**优化**
- 状态检测从 22 秒降到 1 秒级：合并远程调用 + 结果缓存 + 玩家列表异步
- Java 路径持久化，消除 NAT 抖动导致的"未装 Java"误报
- 探测失败时沿用上次状态，不再误报"已停止"
- 控制台日志改 SFTP 直读 + 增量推送，按级别着色（INFO/WARN/ERROR/聊天/插件）
- Windows 启动改用 WMI（进程不随 SSH 会话结束被杀，之前会启动即消失）
- RCON 命令改在服务器本机执行（NAT 环境下公网无法直连内网 RCON）
- 列表页状态查询并发化

**修复**
- 上传大小限制：Spring 默认 1MB 导致上传服务端 jar/整合包失败 → 已放宽到 512MB
- 控制台 WebSocket 无鉴权 → 增加 JWT 校验
- H2 控制台生产环境暴露 → 默认关闭
- 未知路径返回 200 → 改为标准 404

### v1.0.0（初版）
- 服务器增删改查、SSH 连通性检测、状态与在线玩家
- 启停/重启/强杀、在线控制台（xterm.js）
- 文件浏览编辑、磁盘用量、server.properties 配置
- 备份恢复、插件模组管理、一键开服（Paper/Vanilla/Fabric）
"""

open(DOC, "w", encoding="utf-8").write(text)
print(f"部署说明已更新，版本 v{VERSION}，长度 {len(text)} 字符")
