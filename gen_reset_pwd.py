import os

BAT = r"""@echo off
chcp 936 >nul
title 重置 Windows 账户密码（OpenSSH 登录用）
setlocal enabledelayedexpansion

echo ==================================================
echo   OpenSSH 用 Windows 账户认证
echo   重置账户密码 = 重置 SSH 登录密码
echo   改完立即生效，不需要重启 sshd
echo ==================================================
echo.

net session >nul 2>&1
if errorlevel 1 (
    echo [错误] 需要管理员权限：请右键本文件 - 以管理员身份运行
    echo.
    pause
    exit /b 1
)

echo 当前本机账户：
echo ----------------------------------------------
net user | findstr /V /C:"命令成功完成" /C:"The command completed"
echo ----------------------------------------------
echo.

set "USERNAME_INPUT="
set /p "USERNAME_INPUT=请输入要重置的用户名（直接回车 = administrator）: "
if "!USERNAME_INPUT!"=="" set "USERNAME_INPUT=administrator"

net user "!USERNAME_INPUT!" >nul 2>&1
if errorlevel 1 (
    echo.
    echo [错误] 用户 "!USERNAME_INPUT!" 不存在，请检查上面的账户列表
    echo.
    pause
    exit /b 1
)

echo.
net user "!USERNAME_INPUT!" | findstr /C:"帐户启用" /C:"Account active"
echo.

set "PWD1="
set "PWD2="
set /p "PWD1=请输入新密码: "
set /p "PWD2=请再次输入新密码: "

if not "!PWD1!"=="!PWD2!" (
    echo.
    echo [错误] 两次输入的密码不一致
    echo.
    pause
    exit /b 1
)

if "!PWD1!"=="" (
    echo.
    echo [错误] 密码不能为空
    echo.
    pause
    exit /b 1
)

echo.
echo 正在重置密码...
net user "!USERNAME_INPUT!" "!PWD1!" >nul 2>&1
if errorlevel 1 (
    echo [提示] 密码可能不满足复杂度要求，尝试放宽限制后重试...
    net user "!USERNAME_INPUT!" "!PWD1!" /passwordchg:yes /expires:never >nul 2>&1
    if errorlevel 1 (
        echo.
        echo [失败] 重置失败。常见原因：
        echo        1. 密码太短（默认要求 8 位以上）
        echo        2. 缺少复杂度（需含大写/小写/数字/符号中至少 3 类）
        echo        3. 包含了用户名
        echo.
        echo 查看当前密码策略： net accounts
        echo.
        pause
        exit /b 1
    )
)

echo.
echo [完成] 已重置 "!USERNAME_INPUT!" 的密码
echo.

net user "!USERNAME_INPUT!" | findstr /C:"密码上次设置" /C:"Password last set"
net user "!USERNAME_INPUT!" | findstr /C:"密码过期" /C:"Password expires"

echo.
echo ----------------------------------------------
echo 接下来可以这样验证：
echo   本机测试： ssh !USERNAME_INPUT!@127.0.0.1
echo   面板登录：用新密码在面板里重新保存该服务器
echo ----------------------------------------------
echo.

sc query sshd | findstr /C:"STATE"
echo.
echo 如果 SSH 仍提示密码错误，检查是否关闭了密码认证：
echo   findstr /I "PasswordAuthentication" "%ProgramData%\ssh\sshd_config"
echo   应为 PasswordAuthentication yes，改完需 Restart-Service sshd
echo.
pause
"""

out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "deploy", "reset-windows-password.bat")
os.makedirs(os.path.dirname(out), exist_ok=True)
# 关键：.bat 必须用 GBK/CP936 写盘，UTF-8 中文会让 cmd 解析错行
with open(out, "wb") as f:
    f.write(BAT.replace("\n", "\r\n").encode("gbk", errors="replace"))
print("已生成:", out)
print("编码: GBK(CP936)，可直接在 Windows 服务器上双击/右键管理员运行")
