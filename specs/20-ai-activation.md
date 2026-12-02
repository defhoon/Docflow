# SPEC-20 AI 요약 기능 운영 활성화 준비 (AI Activation)

- Issue: #82 · 브랜치: `feat/82/ai-activation` (main 기준)
- 상태: 구현·로컬 검증 완료(PR 리뷰 대기). **실제 유료 API 호출 미실행(사용자 승인 대기)**, 운영 미활성화
- 관련: SPEC-11(AI 문서 요약), SPEC-14(AI 변경 요약), [ADR-0009](../docs/adr/0009-ai-analysis-claude.md) 변경 절

## 1. 목적

이미 구현된 AI 문서 요약·변경 요약을 실제 사용자가 쓸 수 있도록 설정·비용·보안·오류 처리를 점검하고, 실제 API 검증 계획을 준비한다.

## 2. 점검 결과

| 항목 | 결과 | 근거 |
| --- | --- | --- |
| SDK·요청 형식 | 적합 | 공식 Java SDK 3.8.0, 구조화 출력(JSON Schema). thinking 비활성화·temperature·강제 `tool_choice`를 보내지 않음(현행 Sonnet 5.5가 400으로 거부하는 형식). 단위 테스트로 고정 |
| 모델 | `claude-sonnet-5-5` 유지 | 공식 모델·가격표(2026-12-02 확인)에 존재, $2 / $10 per MTok. 실제 계정에서의 사용 가능 여부는 키 등록 후 Models API(무료)로 확인(§6 1단계) |
| 사고 토큰 비용 | **개선** | Sonnet 5.5는 사고가 기본으로 켜져 있고 사고 토큰은 출력 요금으로 청구된다. 기본 effort가 `high`라 요약에 과하다 → `docflow.ai.effort` 추가(기본 `medium`) |
| 비용·호출 상한 | **기본값 변경** | 월 5 USD / 프로젝트 하루 20회 / 전체 하루 50회(이전 20 / 50 / 300). 호출 전에 최대 출력 토큰 기준 추정 비용으로 예약 확인 |
| API 키 | 적합 | 환경 변수 `ANTHROPIC_API_KEY`만 사용, 로그·응답·`toString`에 노출하지 않음(테스트) |
| 프로젝트 동의 | 적합 | Owner만 켤 수 있고, 켤 때 외부 전송 동의(`consent: true`) 필수, 서비스 스위치·키가 없으면 켤 수 없음(기존 테스트) |
| 비동기·중복 방지 | 적합 | PostgreSQL 작업 큐(`SKIP LOCKED`), 같은 버전·버전 쌍은 한 건만 생성, 진행 중 요청은 현재 상태 반환(기존 테스트) |
| 재시도·타임아웃·오류 | 적합 | SDK 재시도 0회, 작업 큐가 최대 3회(30초부터 2배). 429·5xx·408·연결 오류만 재시도, 400·401·403·404·거부·출력 잘림은 즉시 실패. 요청 시간 제한 180초 |
| 거부(refusal) | 적합 | `stop_reason=refusal` 처리 + 서버 측 대체(`fallbacks: "default"`) |
| AI 비활성화 | 적합 | 서비스·프로젝트가 꺼져 있으면 API를 부르지 않고 화면도 AI 탭을 숨김(기존 테스트, SPEC-16·17) |

## 3. 변경 내용

1. `docflow.ai.effort`(`DOCFLOW_AI_EFFORT`, `low|medium|high|xhigh|max`, 기본 `medium`) → `output_config.effort`. 잘못된 값이면 기동 실패.
2. 초기 운영 기본값: `DOCFLOW_AI_MONTHLY_BUDGET_USD=5`, `DOCFLOW_AI_PROJECT_DAILY_CALLS=20`, `DOCFLOW_AI_GLOBAL_DAILY_CALLS=50`.
3. 요청 본문 생성(`AnthropicLlmClient.buildParams`)을 분리해 형식을 단위 테스트한다.

## 4. 모델 선정

| 모델 | 단가(입력/출력, per MTok) | 장점 | 단점 |
| --- | --- | --- | --- |
| **Claude Sonnet 5.5 (선정, 기본)** | $2 / $10 | 한글 문서의 구조화 추출·근거 인용에 충분한 품질, 서버 측 거부 대체(`fallbacks: "default"`) 지원, 기존 승인(ADR-0009)과 같음 | Haiku보다 비쌈 |
| Claude Haiku 5.5 | $0.10 / $0.50 (10만 토큰 이하) | 약 20배 저렴 | 서버 측 거부 대체 없음(`DOCFLOW_AI_REFUSAL_FALLBACK=false` 필요), 근거 인용·누락 없는 추출 품질은 실제 검증 필요 |
| Claude Opus 5.5 | $4 / $20 | 최고 품질 | 2배 비용, 요약 작업에는 과함 |

- 선택 이유: 품질 기준(원문에 없는 정보 생성 금지, 근거 쪽 번호·인용)을 우선하고, 비용은 effort `medium`과 호출 상한으로 통제한다. Haiku 5.5는 실제 검증에서 품질이 충분하면 설정만 바꿔 전환할 수 있다(코드 변경 없음, 단가 변수도 함께 변경).

## 5. 비용 관리

- **애플리케이션 상한(앱 내부):** 호출 전에 "누적 추정 비용 + 이번 요청 최대 추정 비용 ≤ 월 상한"을 확인한다.
  - 추정 비용은 설정 단가 × (추정 입력 + 최대 출력 토큰)입니다.
  - 넘으면 API를 부르지 않고 `QUOTA_EXCEEDED`로 실패합니다.
  - 실제 청구와 다를 수 있습니다. 토큰 추정 오차, 거부 대체로 다른 모델이 응답한 경우, 단가 설정 오류 때문입니다.
- **Anthropic 측 결제 한도:** Console의 사용 한도(spend limit)와 선불 크레딧은 Anthropic이 강제하는 실제 상한입니다. 앱 버그나 설정 실수가 있어도 이 금액을 넘지 않습니다.
- **권장:** 둘을 함께 씁니다. 예를 들어 앱 상한 5 USD, Console 한도 10 USD로 둡니다.

## 6. 실제 API 검증 계획 (사용자 승인 후 실행)

| 단계 | 내용 | 예상 비용 |
| --- | --- | --- |
| 1 | 키 등록 후 Models API로 `claude-sonnet-5-5` 사용 가능 확인 | 무료 |
| 2 | 문서 요약 2건: 한글 회의록 PDF(3쪽), 직접 작성으로 생성한 PDF(SPEC-21) | 건당 최대 약 $0.17(입력 약 3천 토큰 + 최대 출력 16,000 토큰 기준), 실제는 약 $0.02~0.06 예상 |
| 3 | 변경 요약 2건: 회의록 v2→v3(추가 6·삭제 1·수정 2), 요구사항 v1→v2 | 건당 최대 약 $0.17, 실제 약 $0.02~0.05 예상 |
| 합계 | 4회 호출 | **최대 약 $0.70, 예상 $0.10~0.25** |

확인 항목:
- **문서 요약:** 핵심 내용과 주요 항목(쪽 번호·인용)이 원문과 일치하는지, 원문에 없는 정보를 만들지 않는지, 한글 표현이 자연스러운지
- **변경 요약:** 근거 변경 번호가 실제 비교 결과(diff)에만 연결되는지, 추가·삭제·수정의 종류와 값(예: 25일→30일)이 맞는지, 없는 변경을 만들지 않는지
- **결과 기록:** 실제 모델명(`message.model`)과 토큰·비용 기록이 앱 추정치와 맞는지

## 7. Railway 환경 변수 설정 안내 (운영 반영 시, 사용자 승인 후)

| 변수 | 값 |
| --- | --- |
| `ANTHROPIC_API_KEY` | Console에서 발급한 키(**Sealed** 변수) |
| `DOCFLOW_AI_ENABLED` | `true` |
| `DOCFLOW_AI_MONTHLY_BUDGET_USD` / `DOCFLOW_AI_PROJECT_DAILY_CALLS` / `DOCFLOW_AI_GLOBAL_DAILY_CALLS` | 생략(기본 5 / 20 / 50) |
| `DOCFLOW_AI_MODEL` / `DOCFLOW_AI_EFFORT` | 생략(기본 `claude-sonnet-5-5` / `medium`) |

Backend 재배포 후 프로젝트 Owner가 설정 탭에서 외부 전송에 동의하고 AI를 켭니다. 그 프로젝트에서만 동작합니다.

## 8. Acceptance Criteria

| ID | 기준 | 테스트 |
| --- | --- | --- |
| AC-AI-01 | 요청 본문이 구조화 출력·effort를 지정하고 거부되는 형식을 보내지 않는다 | `AnthropicLlmClientParamsTest` |
| AC-AI-02 | 기본값이 초기 운영 기준이며 잘못된 effort는 거부한다. API 키를 출력하지 않는다 | `AiPropertiesTest` |
| AC-AI-03 | 프로젝트·전체 일일 호출, 월 예산 상한을 넘기 전에 막는다 | `AnalysisBudgetTest`, `DocumentSummaryIntegrationTest` |
| AC-AI-04 | 기존 AI 테스트(동의·비활성화·재시도·중복·근거 검증)가 통과한다 | `DocumentSummaryIntegrationTest`(14), `ChangeSummaryIntegrationTest`(6) |
| AC-AI-05 | 실제 API로 문서 요약·변경 요약이 성공하고 §6 확인 항목을 만족한다 | **미실행(승인 대기)** |

## 9. 검증 기록

환경: Claude Code 클라우드(JDK 21 toolchain, PostgreSQL 16).
- `AiPropertiesTest` 4, `AnthropicLlmClientParamsTest` 2, `AnalysisBudgetTest` 4, `DocumentSummaryIntegrationTest` 14, `ChangeSummaryIntegrationTest` 6: 모두 통과(가짜 `LlmClient`, 실제 호출 없음)
- 실제 Claude API 호출: 하지 않음
