# -*- coding: utf-8 -*-
"""打包部署包：后端 jar + 前端 dist + 部署文档 + 启动脚本（自动读取版本号）"""
import os
import re
import shutil
import zipfile
from datetime import date

ROOT = os.path.dirname(os.path.abspath(__file__))
DEPLOY = os.path.join(ROOT, "deploy")
DIST = os.path.join(ROOT, "frontend", "dist")


def read_version() -> str:
    pom = os.path.join(ROOT, "backend", "pom.xml")
    text = open(pom, encoding="utf-8").read()
    m = re.search(r"<artifactId>mc-panel-backend</artifactId>\s*<version>([^<]+)</version>", text)
    if not m:
        raise SystemExit("[错误] 无法从 pom.xml 读取版本号")
    return m.group(1)


VERSION = read_version()
JAR = os.path.join(ROOT, "backend", "target", f"mc-panel-backend-{VERSION}.jar")

if not os.path.exists(JAR):
    raise SystemExit(f"[错误] 找不到 {JAR}，请先 mvn package")
if not os.path.exists(DIST):
    raise SystemExit("[错误] 找不到前端 dist，请先 npm run build")

KEEP = {"宝塔部署说明.md", "start.sh", "nginx.conf.example"}
for name in os.listdir(DEPLOY):
    p = os.path.join(DEPLOY, name)
    if name in KEEP:
        continue
    if os.path.isdir(p):
        shutil.rmtree(p)
    else:
        os.remove(p)

# 清掉旧版本 jar，避免 start.sh 通配符选错
for name in os.listdir(DEPLOY):
    if name.startswith("mc-panel-backend-") and name.endswith(".jar"):
        os.remove(os.path.join(DEPLOY, name))

shutil.copy2(JAR, os.path.join(DEPLOY, os.path.basename(JAR)))
shutil.copytree(DIST, os.path.join(DEPLOY, "dist"))

out = os.path.join(ROOT, f"mc-panel-deploy-v{VERSION}-{date.today().isoformat()}.zip")
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    for base, _dirs, files in os.walk(DEPLOY):
        for f in files:
            full = os.path.join(base, f)
            rel = os.path.relpath(full, DEPLOY)
            z.write(full, os.path.join("mc-panel-deploy", rel))

size = os.path.getsize(out) / 1024 / 1024
print(f"版本: v{VERSION}")
print(f"打包完成: {out}")
print(f"大小: {size:.1f} MB")
with zipfile.ZipFile(out) as z:
    names = z.namelist()
    print(f"文件数: {len(names)}")
    for n in names[:8]:
        print("  " + n)
