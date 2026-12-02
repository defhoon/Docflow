# ADR-0013: 직접 작성 PDF 생성 (PDFBox + 내장 Pretendard TTF)

- 상태: 승인 (2026-12-02, 14주차 요청: "Spring Boot와 Apache PDFBox를 활용하는 방식을 우선 검토", 외부 PDF 서비스 금지, 의존성 추가 지양, DB 스키마 변경 지양)
- Issue: #83 (SPEC-21)

## 결정

1. **생성 위치·라이브러리**: Backend에서 기존 의존성 Apache PDFBox 3.0.5로 PDF를 만든다. 새 라이브러리·외부 서비스·별도 프로세스를 쓰지 않는다.
2. **글꼴**: Pretendard 1.3.9(SIL OFL 1.1) `Pretendard-Regular.ttf`·`Pretendard-SemiBold.ttf`(합계 약 5.4MB)를 `backend/src/main/resources/fonts/pretendard/`에 라이선스 전문(`OFL-LICENSE.txt`)과 함께 커밋한다. 프런트엔드(ADR-0012)와 같은 글꼴·버전이라 화면과 PDF의 글자 모양이 같다. 수정하지 않고 PDF에 부분 집합으로만 내장하므로 OFL 조건(Reserved Font Name, 단독 판매 금지)을 위반하지 않는다.
3. **배포 호환**: 글꼴이 JAR 클래스패스 리소스이므로 Railway 컨테이너에 OS 글꼴·패키지를 설치할 필요가 없다. 환경 변수 추가 없음.
4. **텍스트 기반**: `PDType0Font`(CID, Identity-H) 부분 집합 + ToUnicode. PDF.js 표시·선택, PDFBox 텍스트·좌표 추출(SPEC-10), 비교·강조(SPEC-12·13), AI 요약(SPEC-11·14)이 업로드 PDF와 같게 동작한다. GSUB(합자)는 끈다(성능, 글리프-글자 1:1).
5. **저장 경로 재사용**: 만든 PDF를 메모리 `MultipartFile`로 기존 등록·새 버전 서비스에 넘긴다. 저장·트랜잭션·보상·감사 로직을 중복 구현하지 않는다. DB 스키마 변경 없음.
6. **글꼴에 없는 글자**: 대체 글꼴로 바꾸거나 지우지 않고 400으로 거부한다(조용한 내용 손실 방지).

## 고려한 대안

| 대안 | 채택하지 않은 이유 |
| --- | --- |
| 브라우저에서 PDF 생성(jsPDF·pdf-lib 등) | 새 npm 의존성. 서버가 받은 파일을 다시 신뢰 검증해야 하고, 글꼴(수 MB)을 사용자 브라우저가 받아야 한다 |
| HTML→PDF(OpenHTMLtoPDF, 헤드리스 Chromium, LibreOffice) | 새 의존성 또는 무거운 외부 프로세스. 운영은 LibreOffice 변환을 끈 상태(ADR-0007) |
| OS 글꼴(Noto CJK 등) 사용 | Railway 이미지에 패키지 설치 필요, 환경마다 결과가 달라짐 |
| Pretendard 가변 글꼴 1개 / Regular 1개만 | PDFBox는 가변 축을 지원하지 않는다. Regular 하나로 제목을 쓰면 제목 구분이 약하다(2.7MB 절약 대비 품질 차이로 SemiBold 포함) |
| 정적 서브셋(KS X 1001 2,350자) TTF | 2,350자 밖 한글 음절이 표시되지 않아 거부 사례가 늘어남 |
| 원본 본문을 DB에 저장 | 이전 본문 불러오기에 필요하지만 스키마 변경. 후속 제안(SPEC-21 §9) |

## 영향

- 저장소·JAR 크기 약 5.4MB 증가. 실행 시 힙에 글꼴 바이트 약 5.4MB를 상주시킨다.
- 생성 PDF 크기는 사용한 글자 종류에 비례한다(부분 집합).
- GSUB을 끄므로 합자(fi 등)가 그려지지 않는다. 본문 표시·추출에는 영향 없다.
