# 실제 Claude API 검증 도구 (SPEC-20 §6, Issue #89)

승인된 범위: **요청 4건**(문서 요약 2, 변경 요약 2), 예상 $0.10~0.25, 최대 $0.70.

## 1. API 키 준비 (사용자)

1. Claude Console에서 이 검증 전용 키를 발급한다. 가능하면 Console의 해당 워크스페이스에 사용 한도(spend limit, 예: $1)를 건다.
2. Claude Code 클라우드 환경에 **환경 변수**로 넣는다: 세션 제목 표시줄의 환경 메뉴 → 편집 → 환경 변수
   - 이름: `DOCFLOW_VERIFY_ANTHROPIC_API_KEY`
   - 값: 발급한 키
3. 새 세션을 시작한다(환경 변수는 새 세션부터 적용된다).
4. 검증이 끝나면 환경 변수를 지우고 Console에서 키를 폐기한다.

주의:

- Anthropic 호스트(api.anthropic.com)용 키는 "네트워크 비밀(Network secrets)"로 넣을 수 없다. 환경 변수만 가능하며, 그 환경을 쓰는 세션의 명령은 값을 읽을 수 있다.
- 이름을 `ANTHROPIC_API_KEY`로 두지 않는다. Claude Code 자체가 그 이름을 인증에 쓸 수 있어 세션 과금 경로가 바뀔 위험이 있다. 스크립트는 Backend 프로세스에만 `ANTHROPIC_API_KEY`로 넘긴다.
- 키를 채팅·코드·커밋·로그·문서에 남기지 않는다. 스크립트는 키를 출력하지 않는다.

## 2. 실행 (저장소 루트)

```sh
scripts/ai-verification/run-backend.sh        # 터미널 1 (또는 백그라운드). 검증 전용 DB를 새로 만든다
node scripts/ai-verification/verify.mjs       # 터미널 2. Backend가 뜬 뒤 실행
```

- 필요: PostgreSQL 16(로컬), JDK 25 또는 21, Node 22.
- 키 없이 흐름만 점검: `VERIFY_DRY_RUN=1 scripts/ai-verification/run-backend.sh` + `VERIFY_DRY_RUN=1 node scripts/ai-verification/verify.mjs`
  (유효하지 않은 키라서 인증 실패 응답만 받는다. 과금 없음)

## 3. 호출 상한 (초과 방지)

| 장치 | 값 |
| --- | --- |
| 하루 호출 수(프로젝트·전체) | 4 |
| 시도 횟수 | 1 (재시도 없음) |
| 월 추정 예산 | $0.70 |
| 자동 요약 | 문서를 모두 올린 뒤 AI를 켠다(켠 뒤 올린 PDF만 자동 요약). 켠 직후 자동 작업이 있으면 중단 |
| 요청 전 확인 | DB의 누적 호출이 4 이상이면 다음 요청을 보내지 않음 |

최대 비용 근거: 호출당 입력 약 3천 토큰 × $2/MTok + 최대 출력 16,000 토큰 × $10/MTok ≈ $0.17, 4회 ≈ $0.67.

## 4. 결과

`/tmp/docflow-aiverify/out/`에 저장된다.

- `results.json`: 요청별 상태, 실제 모델, 입력·출력 토큰, 추정 비용, 서버 처리 시간, 클라이언트 응답 시간, 요약 본문
- `compare.json`: 비교 알고리즘의 실제 변경 목록(Diff)
- `authored-body.txt`: 직접 작성 원문

원문·Diff 대조 기준은 `expected.md`에 있다. 판정은 SPEC-20 §9에 기록한다.

## 파일

| 파일 | 내용 |
| --- | --- |
| `fixtures/*.pdf` | 회의록 v1~v3(v3는 3쪽), 요구사항 v1~v2. 인물 이름은 가상 |
| `make_fixtures.py` | 고정 PDF 재생성(reportlab, WenQuanYi 글꼴 필요) |
| `run-backend.sh` | 검증 전용 DB·상한 설정으로 Backend 실행 |
| `verify.mjs` | 업로드 → AI 켜기 → 4건 요청 → 결과·토큰·비용 기록 |
| `jdk21.init.gradle` | JDK 25가 없을 때 21 toolchain으로 빌드 |
