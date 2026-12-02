# 검증용 고정 PDF 생성기 (#89). fixtures/에 이미 생성본이 있으므로 다시 만들 때만 쓴다.
# 필요: reportlab, 한글 글꼴(WenQuanYi Zen Hei). 사용: python3 make_fixtures.py fixtures
# 인물 이름은 가상의 예시다.
import sys, os
from reportlab.pdfgen import canvas
from reportlab.lib.pagesizes import A4
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
pdfmetrics.registerFont(TTFont("K", "/usr/share/fonts/truetype/wqy/wqy-zenhei.ttc", subfontIndex=0))
out = sys.argv[1]

def write(name, pages):
    c = canvas.Canvas(os.path.join(out, name), pagesize=A4)
    w, h = A4
    for lines in pages:
        y = h - 80
        for size, text in lines:
            c.setFont("K", size)
            c.drawString(70, y, text)
            y -= size * 2.1
        c.showPage()
    c.save()

base = [(20, "11월 정기 회의록"), (11, "회의 날짜: 2026-11-18"), (11, "참석자: 이도현, 한서연, 최준호"),
        (14, "1. 안건"), (11, "문서 협업 흐름을 점검하고 다음 배포 일정을 정한다."), (11, "버전별 피드백 정리 방식을 합의한다."),
        (14, "2. 결정 사항"), (11, "배포 예정일은 11월 25일로 한다."), (11, "참고: 지난 회의록은 공유 폴더에 있다."),
        (14, "3. 다음 할 일"), (11, "한서연: 요구사항 명세서 초안 작성"), (11, "최준호: 테스트 시나리오 정리")]
write("meeting-v1.pdf", [base])
v2 = list(base); v2[1] = (11, "회의 날짜: 2026-11-21")
write("meeting-v2.pdf", [v2])
v3 = list(v2); v3[1] = (11, "회의 날짜: 2026-11-25"); v3[7] = (11, "배포 예정일은 11월 30일로 한다.")
del v3[8]
v3.insert(6, (11, "UI/UX를 개선한다."))
appendix = [(14, "부록. 일정표"), (11, "11월 30일: 운영 배포"), (11, "12월 2일: 회고")]
more = [(14, "부록 2. 참고 링크"), (11, "디자인 시안과 테스트 결과는 프로젝트 문서에 첨부한다.")]
write("meeting-v3.pdf", [v3, appendix, more])
spec = [(20, "요구사항 명세서"), (14, "1. 기능 요구사항"), (11, "FR-1 문서 등록과 버전 관리"), (11, "FR-2 버전별 피드백"),
        (11, "FR-3 최종본 확정(영구 읽기 전용)"), (14, "2. 보안 요구사항"), (11, "SR-1 세션 기반 인증과 CSRF 보호")]
write("spec-v1.pdf", [spec])
spec2 = spec + [(11, "SR-2 프로젝트 구성원만 문서 접근")]
write("spec-v2.pdf", [spec2])
