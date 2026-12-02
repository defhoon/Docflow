#!/usr/bin/env bash
# SPEC-20 §6 실제 API 검증용 로컬 Backend (#89). 저장소 루트에서 실행: scripts/ai-verification/run-backend.sh
#
# - API 키는 환경 변수 DOCFLOW_VERIFY_ANTHROPIC_API_KEY에서만 읽고, Backend 프로세스에만 ANTHROPIC_API_KEY로 넘긴다.
#   키를 출력·파일·로그에 쓰지 않는다. (ANTHROPIC_API_KEY라는 이름으로 세션 환경에 두지 않는 이유: README 참고)
# - 호출 상한을 앱 설정으로 강제한다: 하루 4회(프로젝트·전체), 재시도 없음(시도 1회), 월 추정 예산 $0.70.
# - VERIFY_DRY_RUN=1이면 유효하지 않은 키로 실행한다(인증 실패 응답만 받으므로 과금 없음, 흐름 점검용).
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
DB=${VERIFY_DB:-docflow_aiverify}
STORE=${VERIFY_STORAGE:-/tmp/docflow-aiverify/storage}
LOG=${VERIFY_LOG:-/tmp/docflow-aiverify/backend.log}
DB_PASSWORD=${VERIFY_DB_PASSWORD:-docflow-verify}

if [ "${VERIFY_DRY_RUN:-0}" = 1 ]; then
  KEY="dry-run-invalid-key"
else
  KEY="${DOCFLOW_VERIFY_ANTHROPIC_API_KEY:?DOCFLOW_VERIFY_ANTHROPIC_API_KEY 환경 변수가 없습니다 (README 참고)}"
fi

# 1) 로컬 PostgreSQL: 실행·검증 전용 역할(docflow_verify)·빈 DB 준비 (매번 새로 만든다)
if ! su postgres -c "psql -tAc 'select 1'" >/dev/null 2>&1; then
  service postgresql start >/dev/null
fi
su postgres -c "psql -q" <<SQL
DO \$\$ BEGIN
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'docflow_verify') THEN CREATE ROLE docflow_verify LOGIN; END IF;
END \$\$;
ALTER ROLE docflow_verify PASSWORD '${DB_PASSWORD}';
DROP DATABASE IF EXISTS ${DB};
CREATE DATABASE ${DB} OWNER docflow_verify;
SQL
rm -rf "$STORE"; mkdir -p "$STORE" "$(dirname "$LOG")"

# 2) 키 없이 JAR 빌드 (JDK 25가 없으면 JDK 21 toolchain으로)
cd "$ROOT/backend"
INIT=()
if ! java -version 2>&1 | grep -q '"25'; then INIT=(--init-script "$ROOT/scripts/ai-verification/jdk21.init.gradle"); fi
./gradlew -q --no-daemon "${INIT[@]}" bootJar -x test
JAR=$(ls build/libs/*-SNAPSHOT.jar)

# 3) Backend 실행: 키는 이 프로세스의 환경에만 둔다
echo "Backend 시작: DB=$DB, 로그=$LOG (Ctrl+C로 종료)"
env DB_URL="jdbc:postgresql://localhost:5432/${DB}" DB_USERNAME=docflow_verify DB_PASSWORD="$DB_PASSWORD" \
  DEV_SEED_PASSWORD=verify-pass-1234 DOCFLOW_STORAGE_DIR="$STORE" DOCFLOW_ALLOW_INSECURE_COOKIES=true \
  DOCFLOW_AI_ENABLED=true ANTHROPIC_API_KEY="$KEY" \
  java -jar "$JAR" --spring.profiles.active=local \
    --docflow.ai.max-attempts=1 \
    --docflow.ai.project-daily-calls=4 \
    --docflow.ai.global-daily-calls=4 \
    --docflow.ai.monthly-budget-usd=0.70 \
    --docflow.ai.worker.initial-delay-ms=2000 \
    --docflow.ai.worker.poll-interval-ms=2000 \
  > "$LOG" 2>&1
