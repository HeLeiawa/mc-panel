@echo off
chcp 936 >nul
title MC 服务器管理面板 - 后端
echo ============================================
echo   正在启动后端服务 (端口 9090)...
echo ============================================
cd /d %~dp0backend
"%MVN%" spring-boot:run
pause
