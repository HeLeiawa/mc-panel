# -*- coding: utf-8 -*-
"""生成 GBK 编码的 Windows 开发启动脚本，避免 bat 里 UTF-8 中文导致的乱码/退出问题。"""
import os

MVN = "mvn"

scripts = {
    "start-backend.bat": f"""@echo off
chcp 936 >nul
title MC 服务器管理面板 - 后端
echo ============================================
echo   正在启动后端服务 (端口 9090)...
echo ============================================
cd /d %~dp0backend
"%MVN%" spring-boot:run
pause
""",
    "start-frontend.bat": """@echo off
chcp 936 >nul
title MC 服务器管理面板 - 前端
echo ============================================
echo   正在启动前端开发服务器 (端口 5180)...
echo   启动后访问 http://localhost:5180
echo   默认账号 admin / admin123（仅本地开发）
echo ============================================
cd /d %~dp0frontend
npm run dev
pause
""",
    "build-backend.bat": f"""@echo off
chcp 936 >nul
title MC 后端打包
cd /d %~dp0backend
"%MVN%" -DskipTests package
echo 打包完成: backend\\target\\mc-panel-backend-*.jar
pause
""",
}

base = os.path.dirname(os.path.abspath(__file__))
for name, content in scripts.items():
    path = os.path.join(base, name)
    with open(path, "wb") as f:
        f.write(content.encode("gbk"))
    print("written", name, len(content.encode("gbk")), "bytes")
