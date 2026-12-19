package com.mcpanel.util;

import com.mcpanel.entity.Server;

/**
 * 生成远程启动脚本（Windows PowerShell / Linux bash），内置 Java 路径探测，
 * 避免 Windows MSI 安装后 sshd 进程 PATH 未刷新导致找不到 java 的问题。
 */
public final class StartScriptBuilder {

    private StartScriptBuilder() {
    }

    public static String fileName(Server s) {
        return "WINDOWS".equals(s.getOsType()) ? "start.ps1" : "start.sh";
    }

    public static String build(Server s) {
        int mem = parseMemory(s.getMemory());
        String jarName = (s.getJarFile() == null || s.getJarFile().isEmpty()) ? "server.jar" : s.getJarFile();
        String javaArgs = s.getJavaArgs() == null ? "" : s.getJavaArgs().trim();
        if ("WINDOWS".equals(s.getOsType())) {
            String dir = s.getInstanceDir().replace('/', '\\');
            String argsPart = javaArgs.isEmpty() ? "" : javaArgs + " ";
            String javaDetect;
            String cached = s.getJavaPath();
            if (cached != null && !cached.isEmpty()) {
                javaDetect = "$java = '" + cached.replace('/', '\\') + "'\r\n"
                        + "if (-not (Test-Path $java)) { $java = $null }\r\n";
            } else {
                javaDetect = "$java = (Get-Command java -ErrorAction SilentlyContinue).Source\r\n";
            }
            return "$ErrorActionPreference = 'Stop'\r\n"
                    + "$dir = '" + dir + "'\r\n"
                    + javaDetect
                    + "if (-not $java) {\r\n"
                    + "  $cand = Get-ChildItem 'C:\\Program Files\\Microsoft\\jdk-*\\bin\\java.exe',"
                    + "'C:\\Program Files\\Eclipse Adoptium\\jdk-*\\bin\\java.exe',"
                    + "'C:\\Program Files\\Java\\jdk*\\bin\\java.exe' -ErrorAction SilentlyContinue | Select-Object -First 1\r\n"
                    + "  if ($cand) { $java = $cand.FullName }\r\n"
                    + "}\r\n"
                    + "if (-not $java) { Write-Error 'JAVA_NOT_FOUND'; exit 1 }\r\n"
                    + "New-Item -ItemType Directory -Force -Path \"$dir\\logs\" | Out-Null\r\n"
                    + "$lines = @('@echo off', ('cd /d \"' + $dir + '\"'), ('\"' + $java + '\" -Xms" + mem
                    + "M -Xmx" + mem + "M " + argsPart + "-jar " + jarName + " nogui >> \"' + $dir + '\\logs\\console.log\" 2>&1'))\r\n"
                    + "[IO.File]::WriteAllLines((Join-Path $dir 'run.bat'), $lines, [Text.Encoding]::ASCII)\r\n"
                    + "Invoke-CimMethod -ClassName Win32_Process -MethodName Create -Arguments @{ CommandLine = ('cmd /c \"'"
                    + " + (Join-Path $dir 'run.bat') + '\"') } | Out-Null\r\n"
                    + "Write-Host 'STARTED'\r\n";
        }
        return "#!/bin/bash\n"
                + "cd '" + s.getInstanceDir() + "' || exit 1\n"
                + "JAVA=java\n"
                + "if ! command -v java >/dev/null 2>&1; then\n"
                + "  for c in /usr/lib/jvm/*/bin/java; do JAVA=\"$c\"; break; done\n"
                + "fi\n"
                + "mkdir -p logs\n"
                + "\"$JAVA\" -Xms" + mem + "M -Xmx" + mem + "M " + javaArgs + " -jar '" + jarName + "' nogui >> logs/console.log 2>&1\n";
    }

    private static int parseMemory(String memory) {
        try {
            return Integer.parseInt(memory.trim());
        } catch (Exception e) {
            return 2048;
        }
    }
}
