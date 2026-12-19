#!/usr/bin/env bash
set -euo pipefail

JDK_HOME="${JDK_HOME:-}"
JAR_PATH="${JAR_PATH:-target/IntelliConnect-1.8-SNAPSHOT.jar}"
MOCK_LLM_URL="${MOCK_LLM_URL:-http://127.0.0.1:18089}"
SERVER_PORT="${SERVER_PORT:-8080}"
XMS="${XMS:-1g}"
XMX="${XMX:-2g}"

usage() {
  cat <<'EOF'
Usage: ./scripts/loadtest/start-backend-loadtest.sh [options]

Options:
  --jdk-home <path>      Explicit JDK 21 home directory (defaults to $JAVA_HOME or PATH)
  --jar <path>           Path to built JAR (default: target/IntelliConnect-1.8-SNAPSHOT.jar)
  --mock-llm-url <url>   Mock LLM base URL (default: http://127.0.0.1:18089)
  --port <port>          Backend server port (default: 8080)
  --xms <size>           JVM -Xms (default: 1g)
  --xmx <size>           JVM -Xmx (default: 2g)
  -h, --help             Show this help message
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --jdk-home)
      JDK_HOME="$2"
      shift 2
      ;;
    --jar)
      JAR_PATH="$2"
      shift 2
      ;;
    --mock-llm-url)
      MOCK_LLM_URL="$2"
      shift 2
      ;;
    --port)
      SERVER_PORT="$2"
      shift 2
      ;;
    --xms)
      XMS="$2"
      shift 2
      ;;
    --xmx)
      XMX="$2"
      shift 2
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      usage >&2
      exit 1
      ;;
  esac
done

JAVA_BIN=""
if [[ -n "$JDK_HOME" ]]; then
  if [[ -x "$JDK_HOME/bin/java" ]]; then
    JAVA_BIN="$JDK_HOME/bin/java"
  else
    echo "Java executable not found at $JDK_HOME/bin/java. Check --jdk-home." >&2
    exit 1
  fi
elif [[ -n "${JAVA_HOME:-}" && -x "${JAVA_HOME}/bin/java" ]]; then
  JAVA_BIN="${JAVA_HOME}/bin/java"
elif command -v java >/dev/null 2>&1; then
  JAVA_BIN="$(command -v java)"
fi

if [[ -z "$JAVA_BIN" ]]; then
  echo "JDK 21 not found. Set JAVA_HOME, add java to PATH, or pass --jdk-home explicitly." >&2
  exit 1
fi

if [[ ! -f "$JAR_PATH" ]]; then
  echo "JAR not found at $JAR_PATH. Build first with: ./mvnw clean package -DskipTests" >&2
  exit 1
fi

echo "[LoadTest Backend] Starting with $JAVA_BIN (Xms=$XMS, Xmx=$XMX, MockLLM=$MOCK_LLM_URL)"

exec "$JAVA_BIN" \
  "-Xms${XMS}" \
  "-Xmx${XMX}" \
  "-XX:+UseG1GC" \
  -jar "$JAR_PATH" \
  "--server.port=${SERVER_PORT}" \
  "--ai.dashscope-base-url=${MOCK_LLM_URL}" \
  "--ai.dashscope-key=mock-loadtest-key" \
  "--ai.decision-model.base-url=${MOCK_LLM_URL}" \
  "--ai.decision-model.key=mock-loadtest-key" \
  "--ai.custom-llm-provider-url=${MOCK_LLM_URL}" \
  "--ai.custom-key=mock-loadtest-key" \
  "--ai.sandbox.enabled=false" \
  "--rodak.mqtt.enabled=false"
