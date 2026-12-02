/* eslint-disable @typescript-eslint/no-require-imports -- 실행 환경의 playwright를 쓰는 Node 스크립트(CommonJS) */
// #81 회귀 검증(실제 브라우저): 문서 상세 → 버전 비교 → 뒤로 가기.
// 실행: 실제 Backend·Frontend를 띄운 뒤
//   E2E_APP=http://127.0.0.1:3000 E2E_EMAIL=... E2E_PASSWORD=... E2E_ACTIVE_DOC=/projects/1/documents/4 \
//   E2E_FINAL_DOC=/projects/1/documents/3 node e2e/compare-back-navigation.e2e.cjs
// Playwright는 저장소 의존성이 아니다(실행 환경에 설치된 playwright를 쓴다). CI에는 같은 원인을 재현하는 Vitest 테스트가 있다.
const { chromium } = require("playwright");

const APP = process.env.E2E_APP || "http://127.0.0.1:3000";
const { E2E_EMAIL, E2E_PASSWORD } = process.env;
const ACTIVE = process.env.E2E_ACTIVE_DOC;
const FINAL = process.env.E2E_FINAL_DOC;
if (!E2E_EMAIL || !E2E_PASSWORD || !ACTIVE || !FINAL) {
  throw new Error("E2E_EMAIL, E2E_PASSWORD, E2E_ACTIVE_DOC, E2E_FINAL_DOC are required");
}

const results = [];
const check = (name, pass, detail = "") => {
  results.push({ name, pass });
  console.log(`${pass ? "PASS" : "FAIL"} ${name}${detail ? " — " + detail : ""}`);
};

(async () => {
  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 1440, height: 900 } });
  const errors = [];
  page.on("pageerror", (e) => errors.push(e.message));
  const crashed = async () => (await page.getByText("This page couldn’t load").count()) > 0 || errors.length > 0;
  const workspaceOk = async () => {
    await page.getByRole("toolbar", { name: "문서 보기 도구" }).waitFor({ timeout: 15000 });
    return (await page.getByRole("list", { name: "버전 목록" }).count()) === 1 && !(await crashed());
  };
  const openCompare = async () => {
    await page.getByRole("link", { name: "버전 비교" }).click();
    await page.waitForURL(/\/compare/);
    await page.locator("[data-viewer-scroll], [role=tabpanel]").first().waitFor({ timeout: 15000 });
  };

  await page.goto(APP + "/login");
  await page.fill("input[type=email]", E2E_EMAIL);
  await page.fill("input[type=password]", E2E_PASSWORD);
  await page.press("input[type=password]", "Enter");
  await page.waitForURL((u) => !u.pathname.startsWith("/login"));

  // 1) 브라우저 뒤로 가기 — PDF 모드
  await page.goto(APP + ACTIVE);
  await workspaceOk();
  await openCompare();
  await page.goBack();
  check("브라우저 뒤로 가기(PDF 모드)", await workspaceOk(), errors.join(" | "));

  // 2) 브라우저 뒤로 가기 — 텍스트 모드
  await openCompare();
  await page.getByRole("button", { name: "텍스트" }).click();
  await page.waitForURL(/mode=text/);
  // 보기 방식 전환은 주소를 바꾸기만(replace) 하므로 뒤로 가기 한 번이면 문서로 돌아간다.
  await page.goBack();
  check("브라우저 뒤로 가기(텍스트 모드)", await workspaceOk(), errors.join(" | "));

  // 3) 서비스 내부 뒤로 가기
  await openCompare();
  await page.getByRole("link", { name: "문서로 돌아가기" }).first().click();
  check("서비스 내부 뒤로 가기", await workspaceOk(), errors.join(" | "));

  // 4) 비교 페이지에 직접 접근 → 내부 뒤로 가기
  await page.goto(APP + ACTIVE + "/compare?mode=text");
  await page.getByRole("link", { name: "문서로 돌아가기" }).first().click();
  check("직접 접근 후 서비스 내부 뒤로 가기", (await workspaceOk()) && /\?v=\d+/.test(page.url()), page.url());

  // 5) 반복 진입·이탈
  let repeatOk = true;
  for (let i = 0; i < 5; i++) {
    await openCompare();
    await page.waitForTimeout(500);
    await page.goBack();
    repeatOk = repeatOk && (await workspaceOk());
  }
  check("비교 페이지 반복 진입·이탈 5회", repeatOk, errors.join(" | "));

  // 6) 뒤로 간 뒤 앞으로 가기(비교 화면 재표시)
  await openCompare();
  await page.goBack();
  await workspaceOk();
  await page.goForward();
  await page.waitForURL(/\/compare/);
  await page.locator("#pdf-target-page-1").waitFor({ timeout: 15000 });
  check("앞으로 가기로 비교 화면 재표시", !(await crashed()), errors.join(" | "));
  await page.goBack();

  // 7) 회귀: 버전 선택·피드백 탭
  await workspaceOk();
  await page.getByRole("list", { name: "버전 목록" }).getByRole("button").nth(1).click();
  const switched = await workspaceOk();
  check("뒤로 간 뒤 버전 선택·미리보기·피드백 탭 동작", switched && (await page.getByRole("tab", { name: /피드백/ }).count()) === 1);

  // 8) FINALIZED 문서
  await page.goto(APP + FINAL);
  await workspaceOk();
  await openCompare();
  await page.goBack();
  check("FINALIZED 문서 비교 → 뒤로 가기", (await workspaceOk()) && (await page.getByText(/최종본으로 확정되었습니다/).count()) === 1, errors.join(" | "));

  await browser.close();
  const failed = results.filter((r) => !r.pass).length;
  console.log(`\n${results.length - failed}/${results.length} passed`);
  process.exit(failed === 0 ? 0 : 1);
})();
