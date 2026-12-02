# 14주차 통합 검증 기록 (#87)

- 대상: #81(PR #84) 비교 뒤로 가기 수정 · #82(PR #85) AI 활성화 준비 · #83(PR #86) 직접 작성과 PDF 생성
- 일시: 2026-12-02 · 환경: Claude Code 클라우드(JDK 21 toolchain, PostgreSQL 16, Node 22, Chromium 헤드리스)
- 운영(Railway) 환경과 Windows 로컬은 검증하지 않았다. 실제 유료 Claude API는 호출하지 않았다(승인 대기).

## 1. 통합 코드

세 PR의 head를 `main`(`1075b3c`) 위에 로컬로 병합했다(충돌 없음, push하지 않음).

| PR | head |
| --- | --- |
| #84 `fix/81/compare-back-navigation` | `2d8d46e` |
| #85 `feat/82/ai-activation` | `7a46da1` |
| #86 `feat/83/direct-authoring` | `e29ed19` |

## 2. 자동 테스트 (통합 코드)

| 항목 | 명령 | 결과 |
| --- | --- | --- |
| Backend 전체 | `./gradlew test --rerun` (PostgreSQL 16) | 76 files / 521 tests, 실패 0, 건너뜀 0 |
| Frontend 타입 | `npx tsc --noEmit` | 오류 없음 |
| Frontend 린트 | `npm run lint` | 오류 없음 |
| Frontend 단위 | `npx vitest run` | 41 files / 338 tests 통과 |
| Frontend 빌드 | `npm run build` | 성공 |

요청 항목과 테스트 대응:

| 요청 항목 | 근거 테스트 |
| --- | --- |
| 신규 기능 단위·PDF 생성 | `AuthoredPdfRendererTest`(7), `AuthoredDocumentServiceTest`(11) |
| 한글 텍스트·좌표 추출 | `AuthoredPdfRendererTest.wrapsLongBodyAcrossPagesAndKeepsWordsExtractable`(기존 `PdfTextExtractor`로 단어·좌표 확인) |
| 권한 검증 | `AuthoredDocumentApiIntegrationTest`(비구성원 404·미인증 401·CSRF 403·FINALIZED 409) 및 기존 문서·버전 권한 테스트 |
| 트랜잭션·파일 일관성 | 직접 작성 실패 시 파일·문서가 남지 않음(API 테스트), 기존 `DocumentStorageIntegrationTest`·`DocumentVersionStorageIntegrationTest`(보상 삭제) |
| AI Mock 기반 | `FakeLlmClient`를 쓰는 기존 AI 통합 테스트, `AnthropicLlmClientParamsTest`·`AiPropertiesTest`·`AnalysisBudgetTest`(#82) |
| 등록 방식 전환·입력 검증 | `DocumentCreateForm.test.tsx`·`DocumentVersionUploadForm.test.tsx`의 SPEC-21 테스트 |
| 비교 뒤로 가기 회귀 | `PdfDocumentViewer.test.tsx`·`PdfComparison.test.tsx`의 #81 테스트 |

PR별 GitHub Actions 결과는 각 PR에 있다. #84 run 210, #86 run 211은 성공했다. #85는 run 206(push)이 성공했다. run 207(PR)은 Backend job이 테스트 전 단계(LibreOffice 설치)에서 35분 넘게 멈춰 취소 후 재실행했다.

## 3. 실제 브라우저 E2E (16개 시나리오)

### 3.1 실행 환경

- Backend: 통합 코드. AI 켜짐(`DOCFLOW_AI_ENABLED=true`, 키 자리에는 실제 키가 아닌 문자열). **LLM만 로컬 Stub으로 교체**했다. 테스트 클래스패스에만 둔 실행기(`StubLlmE2eApplication`, 커밋하지 않음, §5)가 `LlmClient` 빈을 고정 응답으로 바꾼다. Anthropic으로 나가는 요청은 없다.
- DB: 빈 스키마에서 Flyway V1~V12 적용 후, 실제 API로 시드했다(프로젝트 2, 문서 4, 버전·피드백 포함).
- Frontend: 통합 코드 `npm run build` 결과(standalone)를 `127.0.0.1:3000`에서 실행했다.
- 스크립트: [`frontend/e2e/week14-integration.e2e.cjs`](../frontend/e2e/week14-integration.e2e.cjs) (Playwright, 1440×900).

### 3.2 결과

| # | 시나리오 | 결과 | 확인 내용 |
| --- | --- | --- | --- |
| 1 | 로그인 | 통과 | 로그인 후 홈 이동 |
| 2 | 프로젝트 진입 | 통과 | 프로젝트 상세·문서 탭 |
| 3 | 파일 업로드 방식 문서 등록 | 통과 | PDF 업로드 → 상세 이동, 뷰어 표시 |
| 4 | 직접 작성 방식 문서 등록 | 통과 | "직접 작성" → 제목·본문 → "PDF로 만들어 등록" → 상세 이동 |
| 5 | 생성 PDF 미리보기·다운로드 | 통과 | 2쪽 표시, 다운로드는 `%PDF-`로 시작, `attachment` |
| 6 | 피드백 작성 | 통과 | v1 피드백 등록 후 목록 표시 |
| 7 | 직접 작성 방식 새 버전 등록 | 통과 | 새 버전 모달 "직접 작성" → v2 |
| 8 | 텍스트 기반 버전 비교 | 통과 | 변경 3개, 수정 문구·추가 문단 표시 |
| 9 | PDF 하이라이트 비교 | 통과 | 강조 5개(수정 2건 × 양쪽 + 추가 1건) |
| 10 | 변경사항 탐색·동기 스크롤 | 통과 | "다음 변경" 2회, 왼쪽 스크롤 비율 0.400 → 오른쪽 0.400 |
| 11 | 뒤로 가기 | 통과 | 브라우저 뒤로·앞으로·앱 내 "문서로 돌아가기" 후 오류 화면 없음, 뷰어 다시 그려짐 |
| 12 | 비교 페이지 반복 진입·이탈 | 통과 | 5회 왕복(뒤로·앱 내 링크 번갈아) 후 정상 |
| 13 | 최종본 확정 | 통과 | 확인 체크 → v2 최종 확정 |
| 14 | FINALIZED 읽기 전용 | 통과 | 새 버전·확정·피드백 입력 숨김, 직접 작성 새 버전 API 409, 피드백 API 409, 비교·뒤로 정상 |
| 15 | AI 문서 요약 | 통과 **(Stub)** | 설정에서 동의 체크 전 "켜기" 비활성 → 동의 후 켜기. AI 요약 탭에 Stub 요약 표시 |
| 16 | AI 변경사항 요약 | 통과 **(Stub)** | AI 변경 요약 탭에 Stub 요약과 변경 번호(#1·#3) 연결 표시 |
| — | 예상 외 콘솔·페이지 오류 | 0건 | 의도한 409(확정 후 거부 확인)·401(로그인 전 세션 확인)은 제외 |

같은 스크립트를 두 번 실행했다(DB 초기화 후 1회, 같은 DB에서 커밋용 스크립트로 1회). 두 번 모두 16/16 통과했다.

- 15·16번은 화면·상태 흐름(동의, 요청, 비동기 처리, 결과 표시)을 Stub으로 확인한 것이다. **요약 품질, 환각 여부, 실제 비용은 확인하지 않았다.** 실제 API 검증 계획은 SPEC-20 §6에 있다(4회 호출, 최대 약 $0.70, 승인 후).

### 3.3 화면 캡처

| 직접 작성 등록 | 생성 PDF 미리보기 |
| --- | --- |
| ![](evidence/week14/int-04-authoring.png) | ![](evidence/week14/int-05-preview.png) |
| 텍스트 비교 | PDF 강조 비교 |
| ![](evidence/week14/int-08-text.png) | ![](evidence/week14/int-09-pdf.png) |
| 변경 탐색·동기 스크롤 | 뒤로 가기 후 문서 상세 |
| ![](evidence/week14/int-10-nav.png) | ![](evidence/week14/int-11-back.png) |
| 최종 확정 | AI 설정(동의 후 켜짐) |
| ![](evidence/week14/int-13-finalized.png) | ![](evidence/week14/int-15a-ai-settings.png) |
| AI 문서 요약 (Stub) | AI 변경 요약 (Stub) |
| ![](evidence/week14/int-15-ai-summary.png) | ![](evidence/week14/int-16-ai-change.png) |

## 4. 미검증 항목

| 항목 | 사유 |
| --- | --- |
| 실제 Claude API 문서 요약·변경 요약(품질, 환각, 비용) | 유료 호출 승인 대기 |
| 운영(Railway) 환경 동작, 운영 데이터 호환 실측 | 배포 승인 전 |
| Windows 로컬 브라우저 | 클라우드 세션에서 실행 불가 |
| Office 문서 미리보기 | 운영 정책상 꺼짐, 이번 검증에서도 끔 |
| 동시 다중 사용자 부하 | 범위 밖. 직접 작성 동시 생성 제한은 단위 테스트로만 확인 |

## 5. 부록: 로컬 Stub LLM 실행기 (커밋하지 않음)

`backend/src/test/java/com/docflow/e2e/StubLlmE2eApplication.java`에 임시로 두고 `bootTestRun`으로 실행했다. 실행 후 삭제했다. 운영 코드는 바꾸지 않았다.

```java
@Configuration(proxyBeanMethods = false)
@Import(DocflowApplication.class)
public class StubLlmE2eApplication {
	public static void main(String[] args) { SpringApplication.run(StubLlmE2eApplication.class, args); }

	@Bean @Primary
	LlmClient stubLlmClient() {
		return (request) -> {
			Map<String, Object> props = (Map<String, Object>) request.jsonSchema().get("properties");
			String json = props.containsKey("overview")
					? "{\"overview\":\"[STUB] …\",\"added\":[…],\"deleted\":[],\"modified\":[…],\"keyChanges\":[],\"significance\":{…}}"
					: "{\"summary\":\"[STUB] …\",\"keyPoints\":[…],\"keyFacts\":[]}";
			return new LlmResponse(json, "stub-model", 1200, 150);
		};
	}
}
```

## 6. AI 비활성 운영 상태 재검증 (#91, 2026-12-02)

운영을 `DOCFLOW_AI_ENABLED=false`·API 키 없이 배포하기로 하여, AI 요약 영역을 숨기지 않고 "준비 중"으로 보여 주도록 바꾼 뒤(#91) 같은 16개 시나리오를 다시 실행했다.

- Backend: main(`bef7e9a`) bootJar, `DOCFLOW_AI_ENABLED=false`, 키 없음. Frontend: #91 브랜치 production build.
- 스크립트: `E2E_AI_MODE=off node frontend/e2e/week14-integration.e2e.cjs` (15·16번이 준비 중 영역을 확인)
- 결과: 2회 실행(빈 DB 1회, 같은 DB 새 프로젝트 1회) 모두 16/16 통과, 예상 외 콘솔 오류 0.
  - 15·16: "AI 요약 기능은 현재 준비 중입니다." 표시, 생성 버튼 비활성, 클릭해도 요약 요청(POST) 0건, "API 키" 등 내부 정보 미표시, "AI 생성" 배지 미표시
  - DB `document_analyses` 0건, Backend 로그의 분석 작업 실행 0건(외부 AI 호출 없음)

| 문서 상세 AI 요약 (준비 중) | 비교 AI 변경 요약 (준비 중) |
| --- | --- |
| ![](evidence/week14/ai-off-15-summary-preparing.png) | ![](evidence/week14/ai-off-16-change-preparing.png) |
