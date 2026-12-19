@echo off
chcp 936 >nul
title MC 后端打包
cd /d %~dp0backend
"%MVN%" -DskipTests package
echo 打包完成: backend\target\mc-panel-backend-*.jar
pause
