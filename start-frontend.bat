@echo off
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
