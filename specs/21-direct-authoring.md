# SPEC-21 직접 작성과 PDF 자동 생성 (Direct Authoring)

- Issue: #83 · 브랜치: `feat/83/direct-authoring` (main 기준)
- 상태: 구현 완료 (PR 리뷰 대기). 운영 미배포
- 결정 기록: [ADR-0013](../docs/adr/0013-authored-pdf-generation.md) · 의존: SPEC-03(등록)·04(새 버전)·07(확정)·09(설명·버전 정보)·10(텍스트 추출)·12·13(비교·강조)·19(등록 화면)

## 1. 배경: 사용자 피드백 → 문제 정의 → 요구사항

| 단계 | 내용 |
| --- | --- |
| 사용자 피드백 | "문서를 등록하기 위해 외부에서 파일을 직접 준비하고 업로드해야 하는 방식만 제공된다면 서비스 이용의 진입장벽이 높은 것 같다." (14주차 요청에 전달된 의견의 취지 정리, 인터뷰 원문 아님) |
| 문제 정의 | 짧은 문서도 외부 프로그램에서 작성 → 파일 저장 → 업로드해야 한다. 등록 전 준비 작업이 서비스 밖에서 일어나 첫 사용과 반복 버전 등록의 부담이 크다 |
| 요구사항 | (R1) 등록 화면에서 "파일 업로드 \| 직접 작성"을 고른다 (R2) 제목·본문·설명(선택), 줄바꿈·문단, 검증, 글자 수 (R3) 서버가 PDF를 만들어 기존 문서 시스템에 저장하고 상세로 이동 (R4) 새 버전에도 같은 방식, 업로드↔직접 작성 4가지 조합 (R5) 방식 전환 시 입력 유지 (R6) 기존 권한·상태 정책 유지 (R7) 생성 PDF가 미리보기·비교·강조·AI 요약에서 업로드 PDF와 똑같이 동작 |
| 해결 방안 | 서버에서 PDFBox(기존 의존성)와 저장소에 포함한 Pretendard 글꼴로 텍스트 기반 A4 PDF를 만들고, 그 PDF를 **기존 업로드 경로**(검증·저장·트랜잭션·보상·활동 이력)에 그대로 넘긴다(§7). DB 스키마 변경 없음 |
| 구현·검증 | §6~§8 구현, §10 검증 기록 |

## 2. 범위

- In
  - 문서 등록 화면·새 버전 모달의 등록 방식 선택(`Segmented`), 직접 작성 입력(본문·글자 수)
  - API 2개(§6), PDF 생성(§5), 동시 생성 제한, 오류 처리
- Out (사용자 지시로 제외)
  - 실시간 공동 편집, WYSIWYG, 이미지·표·글자 서식, 외부 편집기, 자동 저장, 외부 PDF 서비스
- 후속 제안 (이번 MVP 제외, §9)
  - 이전 직접 작성 버전의 본문을 불러와 수정

## 3. 화면 동작

1. 등록 방식 기본값은 "파일 업로드"(기존 동작 그대로). "직접 작성"을 고르면 파일 입력 대신 본문 입력이 보인다.
2. 제목·설명·초기 버전 내용은 두 방식이 공유한다. 파일·본문은 각자 보관되어 방식을 오가도 사라지지 않는다. 파일 이름으로 제목 채우기(SPEC-19)는 업로드 방식에서만 동작한다.
3. 본문 입력: 여러 줄, 글자 수 `n / 50,000자`, 안내 "줄바꿈과 빈 줄(문단 구분)이 그대로 PDF에 반영됩니다. 이미지·표·글자 서식은 지원하지 않습니다."
4. 제출 버튼은 직접 작성일 때 "PDF로 만들어 등록". 요청 중에는 입력·방식 전환·제출이 막히고 "PDF를 만들어 등록하는 중입니다..."를 표시한다(중복 제출 방지, 기존 `submittingRef` 규칙).
5. 성공: 문서 상세(`/projects/{p}/documents/{d}`)로 이동. 새 버전은 기존과 같이 모달을 닫고 새 최신 버전을 선택하며 토스트를 띄운다.
6. 실패: 입력을 유지한다. 필드 오류(`fieldErrors[body]` 등)는 해당 입력 아래, 503·500은 폼 상단 안내 + 다시 시도.
7. 새 버전 모달의 직접 작성은 본문·변경사항만 받는다. PDF 제목은 문서 제목이다.

## 4. 입력 규칙

| 필드 | 규칙 | 오류 |
| --- | --- | --- |
| title | 필수, 200자, 기존 제목 문자 규칙(SPEC-03) | 400 `fieldErrors[title]` |
| body | 필수(공백만이면 없음), 정규화 후 50,000자(UTF-16), 제어 문자는 탭·줄바꿈만 | 400 `fieldErrors[body]` |
| description / versionNote | 기존 SPEC-09 규칙(2,000 / 1,000자) | 400 해당 필드 |
| 글꼴에 없는 글자(이모지 등) | 바꾸거나 지우지 않고 거부, 글자와 코드 포인트를 최대 10개 안내 | 400 `fieldErrors[body\|title]` |
| PDF 100쪽 초과(빈 줄만 많은 본문 등) | 거부 | 400 `fieldErrors[body]` |

### 4.1 정규화

- 본문(DTO): 줄바꿈 `\r\n`·`\r` → `\n`, 앞쪽의 공백뿐인 줄과 끝쪽 공백을 지운다. 첫 줄 들여쓰기와 본문 안 빈 줄은 유지한다. Frontend도 같은 규칙으로 사전 검사한다.
- 렌더링: 줄마다 NFC(분해된 한글 자모 → 완성형), 탭 → 공백 4칸, 공백 구분자(NBSP 등) → 공백, 보이지 않는 서식·제어 문자(폭 없는 공백, 양방향 제어 등) 제거, 줄 끝 공백 제거. 제거 후 보이는 글자가 없으면 400 "본문을 입력해 주세요."

## 5. PDF 형식

| 항목 | 값 |
| --- | --- |
| 크기·여백 | A4(595.28×841.89pt), 사방 20mm |
| 제목 | Pretendard SemiBold 18pt, 줄 간격 1.4, 아래 회색 0.5pt 구분선 |
| 본문 | Pretendard Regular 11pt, 줄 간격 1.6 |
| 줄바꿈 | 입력 줄바꿈 유지, 빈 줄은 한 줄 높이로 유지. 긴 줄은 공백 단위로 감싸고, 한 줄보다 긴 단어는 글자 단위로 나눈다 |
| 쪽 | 차면 다음 쪽. 쪽 번호·머리말 없음(추출 시 머리말 오인 방지) |
| 텍스트 | `PDType0Font` 부분 집합 내장 + ToUnicode → 선택·검색·추출 가능. GSUB(합자) 끔: 글리프와 글자가 1:1 |
| 메타데이터 | Title=문서 제목, Creator `DocFlow`, Producer `DocFlow (Apache PDFBox)`, Lang `ko` |
| 파일명 | 제목에서 `\ / : * ? " < > \|` → `_`, 공백 정리, 100자 자름, 끝의 점 제거, 비면 `document` + `.pdf`. 최종 검증은 기존 `DocumentFileName.of` |

## 6. API

### 6.1 `POST /api/projects/{projectId}/documents/authored`

- `Content-Type: application/json` (그 외 415), CSRF 필수, 세션 인증(401).
- 요청 `{ "title", "body", "description"?, "versionNote"? }` → `201 Created`, `Location: /api/projects/{p}/documents/{d}`, 본문은 파일 업로드 등록과 같은 `DocumentResponse`.

### 6.2 `POST /api/projects/{projectId}/documents/{documentId}/versions/authored`

- 요청 `{ "body", "versionNote"? }` → `201 Created`, `Location`은 문서 상세, 본문은 새 버전 등록과 같은 `DocumentResponse`.

### 6.3 오류

| 상황 | 응답 |
| --- | --- |
| 비구성원·없는 프로젝트 | 404 `PROJECT_NOT_FOUND` |
| 없는 문서 | 404 `DOCUMENT_NOT_FOUND` |
| 권한 없음 | 403 `ACCESS_DENIED` (현재 OWNER·MEMBER 모두 등록 가능, 기존 정책 그대로) |
| FINALIZED 문서에 새 버전 | 409 `DOCUMENT_STATUS_CONFLICT` |
| 입력 오류 | 400 `VALIDATION_FAILED` + `fieldErrors` |
| 동시 생성 수 초과(기본 2개, 3초 대기) | 503 `DOCUMENT_GENERATION_BUSY` |
| PDF 생성 I/O 실패 | 500 `DOCUMENT_GENERATION_FAILED` |
| 저장·DB 실패 | 기존 업로드와 같음(파일 보상, SPEC-03 §7.2) |

## 7. 처리 순서와 일관성

1. 사전 확인: 접근(404) → 권한(403) → (새 버전) 문서 존재·ACTIVE(409). PDF를 만들기 전에 실패시킨다. 새 버전은 `DocumentVersionService.precheckNewVersion`(기존 `create`의 사전 확인을 꺼낸 메서드)을 쓴다.
2. PDF 생성: `Semaphore`로 동시 생성 수를 제한한다(`docflow.authoring.max-concurrent`, 기본 2 / `acquire-timeout-ms`, 기본 3000). 생성은 메모리에서만 하며 파일을 쓰지 않는다.
3. 등록: 만든 바이트를 메모리 `MultipartFile`로 감싸 기존 `DocumentService.create` / `DocumentVersionService.create`에 넘긴다. 따라서 권한·상태 재검증(행 잠금 후), PDF 구조 검증, 20MB 상한, 저장, DB 트랜잭션, 롤백 시 파일 삭제, 활동 이력(`DOCUMENT_CREATED`/`VERSION_CREATED`)이 업로드와 같다.
4. 생성 후 텍스트 추출·비교·AI 요약은 업로드 PDF와 같은 흐름이다(별도 표시 없음).
5. 중복 제출: Frontend가 요청 중 제출을 막는다. 서버는 멱등 키가 없으므로(스키마 변경 없음) 두 요청이 모두 도착하면 업로드와 같이 두 건이 등록된다.
6. 본문 내용은 로그에 남기지 않는다(문서 ID·PDF 크기만).

## 8. 자원 보호

| 위험 | 대응 |
| --- | --- |
| 긴 본문 | 50,000자 + 100쪽 상한. 측정: 50,000자 본문 생성 60~380ms(클라우드, JIT 예열 전후), PDF 약 17KB(글자 종류가 적은 본문) |
| 동시 요청 | 동시 생성 2개, 초과 503 |
| 글꼴 로딩 | 시작 시 TTF 2개(약 5.4MB)를 메모리에 한 번 읽고, 문서마다 바이트에서 파싱(FontBox 객체 공유 안 함) |
| JSON 본문 크기 | 별도 바이트 상한 없음(다른 JSON API와 같음). Tomcat 기본 설정을 따른다. 알려진 제약으로 기록 |

## 9. 후속 제안: 이전 버전 본문 불러오기

- 현재 원본 본문을 저장하지 않는다(스키마 변경 없음 원칙). 불러오려면 (a) 추출 텍스트(`document_version_texts`)로 복원하거나 (b) 원본 본문을 저장할 컬럼·테이블을 추가해야 한다.
- (a)는 줄바꿈·들여쓰기·빈 줄이 정확히 복원되지 않고(추출은 단어·줄 단위), 업로드 PDF와 구분도 필요하다. (b)는 Flyway 마이그레이션이 필요하다.
- 제안: (b) `document_version_sources(version_id PK/FK, body TEXT)`를 추가하고 직접 작성 버전에만 기록, 새 버전 모달에 "이전 버전 본문 불러오기" 제공. 별도 Issue로 승인 후 진행.

## 10. Acceptance Criteria

| ID | 기준 | 테스트 |
| --- | --- | --- |
| AC-AUTH-01 | 구성원이 직접 작성으로 등록하면 PDF v1이 저장되고 응답·활동 이력이 업로드와 같으며, 내려받은 PDF에 제목·본문(들여쓰기 포함)이 있다 | `AuthoredDocumentApiIntegrationTest` |
| AC-AUTH-02 | 업로드↔직접 작성 4가지 조합으로 버전이 이어지고, 직접 작성 PDF 제목은 문서 제목이다 | 〃, 브라우저 검증 |
| AC-AUTH-03 | 비구성원 404, 미인증 401, CSRF 없음 403이며 파일·문서가 생기지 않는다 | 〃 |
| AC-AUTH-04 | FINALIZED 문서에는 직접 작성 새 버전도 409이고 파일·버전이 늘지 않는다 | 〃, `AuthoredDocumentServiceTest`(사전 확인 실패 시 생성 안 함) |
| AC-AUTH-05 | 생성 PDF는 A4, 글꼴 부분 집합 내장, 메타데이터 제목, 텍스트 추출 가능 | `AuthoredPdfRendererTest` |
| AC-AUTH-06 | 긴 본문은 자동 줄바꿈·여러 쪽이고 기존 추출기(SPEC-10)로 단어·좌표가 쪽 안에서 나온다. 긴 단어는 글자 단위로 나뉘되 내용이 보존된다 | 〃 |
| AC-AUTH-07 | 줄바꿈·빈 줄·들여쓰기 유지, 탭·NFD·폭 없는 문자 정규화 | 〃 |
| AC-AUTH-08 | 빈·공백 본문, 길이 초과, 제어 문자, 글꼴에 없는 글자, 100쪽 초과는 400 필드 오류이며 아무것도 생기지 않는다 | 〃, `AuthoredDocumentApiIntegrationTest` |
| AC-AUTH-09 | 등록 화면 기본은 파일 업로드, 직접 작성으로 바꾸면 본문·글자 수가 보이고 파일 입력이 숨는다 | `DocumentCreateForm.test.tsx` |
| AC-AUTH-10 | 방식을 바꿔도 제목·본문·파일·선택 입력이 유지된다 | 〃, 브라우저 검증 |
| AC-AUTH-11 | 직접 작성 제출은 정규화된 값을 JSON으로 보내고 성공하면 상세로 이동한다 | 〃 |
| AC-AUTH-12 | 클라이언트 검증 실패는 요청하지 않고, 서버 `fieldErrors[body]`는 본문 아래에 표시한다 | 〃 |
| AC-AUTH-13 | 생성 중 입력·전환·제출이 막히고 503은 안내하며 입력을 유지한다. 동시 생성 초과는 503, 생성 실패는 500이고 저장하지 않는다 | 〃, `AuthoredDocumentServiceTest` |
| AC-AUTH-14 | 새 버전 모달: 직접 작성으로 본문·변경사항을 보내고 방식 전환 시 입력이 유지된다 | `DocumentVersionUploadForm.test.tsx` |
| AC-AUTH-15 | 새 버전 모달: 빈 본문은 요청하지 않고, 409·400 body를 안내한다 | 〃 |
| AC-AUTH-16 | 생성 PDF가 실제 앱에서 미리보기·버전 비교(PDF 강조·텍스트)에 정상 표시된다 | 브라우저 검증 |

## 11. 검증 기록

환경: Claude Code 클라우드(JDK 21 toolchain, PostgreSQL 16, Node 22, Chromium 헤드리스). GitHub Actions CI는 PR에서 확인한다. Windows·운영 환경 미검증.

| 항목 | 명령·방법 | 결과 |
| --- | --- | --- |
| Backend 신규 | `./gradlew test --tests 'com.docflow.authoring.*'` | 24 tests 통과 (렌더러 7, 서비스 11, API 6) |
| Backend 전체 | `./gradlew test` | 73 files / 511 tests, 실패 0 |
| Frontend | `npm test` | 41 files / 336 tests 통과 |
| 타입·린트·빌드 | `tsc --noEmit`, `eslint src`, `npm run build` | 통과 |
| 실제 앱 | local Backend + standalone Frontend, 1440×900·390×844, 스크립트 11개 확인 | 11/11 통과: 방식 전환 입력 유지, 등록 후 상세 이동, 미리보기 3쪽 표시, 다운로드 PDF, 직접 작성 v2, 비교 변경 3건(수정 2·추가 1, 쪽 위치 표시), 텍스트 비교, 업로드 v3, 이모지 거부 안내, 모바일 가로 넘침 없음, 예상 외 콘솔 오류 없음 |

- 발견·수정: PDFBox가 글꼴의 GSUB(합자) 규칙을 `showText`마다 다시 계산해 50,000자 본문 생성에 약 8초가 걸렸다. 한글 완성형·라틴 문자는 치환이 필요 없으므로 GSUB을 꺼 60~380ms로 줄였다(같은 환경 반복 측정).
- 브라우저 콘솔의 400 1건은 이모지 거부 확인용 요청의 의도된 응답이다.
