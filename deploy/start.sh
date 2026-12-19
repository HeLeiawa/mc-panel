#!/bin/bash
# MC 服务器管理面板 · 启动脚本
# 用法：chmod +x start.sh && ./start.sh
# 宝塔 Supervisor 里可直接用 ./start.sh 作为启动命令

cd "$(dirname "$0")" || exit 1

# 必填环境变量检查（默认开发凭据仅供本机体验，禁止直接用于生产）
MISSING=""
[ -z "$MC_PANEL_JWT_SECRET" ] && MISSING="$MISSING MC_PANEL_JWT_SECRET"
[ -z "$MC_PANEL_CRYPTO_KEY" ] && MISSING="$MISSING MC_PANEL_CRYPTO_KEY"
[ -z "$MC_PANEL_ADMIN_PASS" ] && MISSING="$MISSING MC_PANEL_ADMIN_PASS"

if [ -n "$MISSING" ]; then
  echo "[错误] 缺少必填环境变量:$MISSING"
  echo "请先设置后再启动，例如："
  echo "  export MC_PANEL_JWT_SECRET=\$(openssl rand -hex 32)"
  echo "  export MC_PANEL_CRYPTO_KEY=\$(openssl rand -hex 32)"
  echo "  export MC_PANEL_ADMIN_PASS='你的管理员密码'"
  echo "  export MC_PANEL_ADMIN_USER=admin"
  echo "注意：MC_PANEL_CRYPTO_KEY 设置后不要再修改，否则已保存的服务器凭据将无法解密。"
  exit 1
fi

JAVA_BIN="${JAVA_BIN:-java}"
if ! command -v "$JAVA_BIN" >/dev/null 2>&1; then
  echo "[错误] 未找到 java，请先安装 JDK 21（java -version 确认版本）"
  exit 1
fi

# 自动匹配 jar，升级版本时无需改本脚本
JAR=$(ls -1 mc-panel-backend-*.jar 2>/dev/null | head -1)
if [ -z "$JAR" ]; then
  echo "[错误] 未找到 mc-panel-backend-*.jar"
  exit 1
fi

echo "[启动] $JAR"
exec "$JAVA_BIN" -Xms256m -Xmx512m \
  -XX:+UseG1GC \
  -Dfile.encoding=UTF-8 \
  -jar "$JAR" \
  --server.port="${MC_PANEL_PORT:-9090}"
