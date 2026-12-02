/* eslint-disable @typescript-eslint/no-require-imports -- 실행 환경의 playwright를 쓰는 Node 스크립트(CommonJS) */
// 14주차 통합 E2E 16개 시나리오 (#87). 실제 Frontend + Backend + PostgreSQL, 시드 데이터(docs/week14-verification.md §3) 필요.
// AI 시나리오(15·16)는 응답에 "[STUB]"이 들어 있는 로컬 Stub LLM 실행기를 전제로 한다(실제 API 아님).
// E2E_AI_MODE=off이면 AI 비활성 운영 상태로 보고 "준비 중" 영역과 요청 없음을 확인한다(#91).
// E2E_APP E2E_EMAIL E2E_PASSWORD E2E_PROJECT E2E_UPLOAD_PDF E2E_OUT node frontend/e2e/week14-integration.e2e.cjs
const { chromium } = require("playwright");
const fs = require("fs");
const OUT = process.env.E2E_OUT || "e2e-out";
fs.mkdirSync(OUT, { recursive: true });
const APP = process.env.E2E_APP || "http://127.0.0.1:3000";
const P = process.env.E2E_PROJECT;
const UPLOAD_PDF = process.env.E2E_UPLOAD_PDF;
const results = [];
async function scenario(no, name, fn) {
  const t = Date.now();
  try { const extra = (await fn()) || ""; results.push({ no, name, ok: true, extra, ms: Date.now() - t }); console.log(`PASS ${no}. ${name}${extra ? " — " + extra : ""}`); }
  catch (e) { results.push({ no, name, ok: false, extra: e.message.split("\n")[0], ms: Date.now() - t }); console.log(`FAIL ${no}. ${name} — ${e.message.split("\n")[0]}`); await page.screenshot({ path: `${OUT}/fail-${no}.png` }).catch(() => {}); }
}
const assert = (c, m) => { if (!c) throw new Error(m); };
let page;
(async () => {
  const b = await chromium.launch();
  page = await b.newPage({ viewport: { width: 1440, height: 900 } });
  const p = page;
  const errs = [];
  p.on("pageerror", (e) => errs.push("pageerror: " + e)); p.on("console", (m) => m.type() === "error" && errs.push(m.text()));
  const shot = (n) => p.screenshot({ path: `${OUT}/${n}.png` });
  const noCrash = async () => { const t = await p.locator("body").innerText(); assert(!/couldn.t load|문제가 발생|Application error/i.test(t), "error page shown"); };
  let uploadedId, authoredId;

  await scenario(1, "로그인", async () => {
    await p.goto(APP + "/login");
    await p.fill("input[type=email]", process.env.E2E_EMAIL); await p.fill("input[type=password]", process.env.E2E_PASSWORD); await p.press("input[type=password]", "Enter");
    await p.waitForURL((u) => !u.pathname.startsWith("/login"), { timeout: 15000 });
    return new URL(p.url()).pathname;
  });
  await scenario(2, "프로젝트 진입", async () => {
    await p.goto(APP + "/projects"); await p.locator(`a[href="/projects/${P}"]`).first().click();
    await p.waitForURL(new RegExp(`/projects/${P}$`)); await p.getByRole("tab", { name: "문서" }).waitFor();
    await shot("02-project"); return "문서 목록 표시";
  });
  await scenario(3, "파일 업로드 방식 문서 등록", async () => {
    await p.goto(`${APP}/projects/${P}/documents/new`);
    await p.locator("#document-file").setInputFiles(UPLOAD_PDF);
    await p.getByLabel("문서 제목").fill("통합검증 업로드 문서");
    await p.getByRole("button", { name: "문서 등록" }).click();
    await p.waitForURL(/\/documents\/\d+$/, { timeout: 20000 }); uploadedId = p.url().split("/").pop();
    await p.locator("canvas").first().waitFor({ timeout: 20000 }); await noCrash(); return `documentId=${uploadedId}`;
  });
  const body1 = ["주간 회의록", "", "참석: 오너, 구성원 2명", "안건: 직접 작성 기능 점검", "", ...Array.from({ length: 60 }, (_, i) => `${i + 1}. 확인 항목 ${i + 1}: 미리보기와 비교가 정상 동작한다.`)].join("\n");
  await scenario(4, "직접 작성 방식 문서 등록", async () => {
    await p.goto(`${APP}/projects/${P}/documents/new`);
    await p.getByRole("button", { name: "직접 작성", exact: true }).click();
    await p.getByLabel("문서 제목").fill("통합검증 직접 작성 회의록");
    await p.getByLabel("본문").fill(body1);
    await shot("04-authoring");
    await p.getByRole("button", { name: "PDF로 만들어 등록" }).click();
    await p.waitForURL(/\/documents\/\d+$/, { timeout: 20000 }); authoredId = p.url().split("/").pop();
    return `documentId=${authoredId}`;
  });
  await scenario(5, "생성 PDF 미리보기·다운로드", async () => {
    await p.locator("canvas").first().waitFor({ timeout: 20000 }); await p.waitForTimeout(1500);
    const pages = await p.locator("body").innerText(); const m = pages.match(/\/\s*(\d+)\s*\n/);
    const dl = await p.request.get(`${APP}/api/projects/${P}/documents/${authoredId}/versions/1/download`);
    const bytes = await dl.body(); assert(dl.status() === 200 && bytes.slice(0, 5).toString() === "%PDF-", "download not PDF");
    assert((dl.headers()["content-disposition"] || "").includes("attachment"), "not attachment");
    await shot("05-preview"); return `pages=${m ? m[1] : "?"}, ${bytes.length} bytes, attachment`;
  });
  await scenario(6, "피드백 작성", async () => {
    const box = p.getByLabel(/v1에 피드백 남기기/); await box.fill("통합 검증 피드백: 2명 → 3명으로 수정 바랍니다.");
    await p.getByRole("button", { name: /피드백 등록/ }).click();
    await p.getByText("통합 검증 피드백: 2명 → 3명으로 수정 바랍니다.").first().waitFor({ timeout: 10000 }); return "v1 피드백 1건";
  });
  await scenario(7, "직접 작성 방식 새 버전 등록", async () => {
    await p.getByRole("button", { name: /새 버전/ }).first().click();
    await p.getByRole("dialog").getByRole("button", { name: "직접 작성", exact: true }).click();
    await p.getByLabel("새 버전 본문").fill(body1.replace("구성원 2명", "구성원 3명").replace("3. 확인 항목 3:", "3. 수정된 항목 3:") + "\n\n결론: 다음 주 운영 배포 검토.");
    await p.getByLabel("직전 버전 대비 변경사항 (선택)").fill("피드백 반영");
    await p.getByRole("button", { name: "새 버전 등록" }).click();
    await p.getByText(/최신 버전: v2/).waitFor({ timeout: 20000 }); return "v2";
  });
  await scenario(8, "텍스트 기반 버전 비교", async () => {
    await p.goto(`${APP}/projects/${P}/documents/${authoredId}/compare?base=1&target=2&mode=text`); await p.waitForTimeout(4000);
    const t = await p.locator("body").innerText();
    assert(/구성원[\s\S]{0,20}3명/.test(t) && t.includes("결론: 다음 주 운영 배포 검토."), "text diff missing"); await shot("08-text"); await noCrash();
    const m = t.match(/변경\s*(\d+)개/); return `변경 ${m ? m[1] : "?"}개`;
  });
  await scenario(9, "PDF 하이라이트 비교", async () => {
    await p.goto(`${APP}/projects/${P}/documents/${authoredId}/compare?base=1&target=2`); await p.waitForTimeout(6000);
    const marks = await p.locator("[id^=pdf-][id*=-change-]").count();
    assert(marks >= 4, `highlights ${marks}`);
    await shot("09-pdf"); await noCrash(); assert((await p.locator("canvas").count()) >= 2, "canvases missing"); return `강조 요소 ${marks}개`;
  });
  await scenario(10, "변경사항 탐색·동기 스크롤", async () => {
    const before = await p.locator("body").innerText(); const pos1 = (before.match(/(\d+)\s*\/\s*(\d+)/) || [])[0];
    await p.getByRole("button", { name: "다음 변경" }).click(); await p.waitForTimeout(800);
    await p.getByRole("button", { name: "다음 변경" }).click(); await p.waitForTimeout(1200);
    const scrolls = p.locator("[data-pdf-viewport]");
    assert((await scrolls.count()) >= 2, "two viewports expected");
    await scrolls.nth(0).evaluate((el) => { el.scrollTop = 0; }); await p.waitForTimeout(400);
    await scrolls.nth(0).evaluate((el) => { el.scrollTop = el.scrollHeight * 0.4; el.dispatchEvent(new Event("scroll")); }); await p.waitForTimeout(800);
    const [a, bb] = await Promise.all([scrolls.nth(0).evaluate((el) => el.scrollTop / el.scrollHeight), scrolls.nth(1).evaluate((el) => el.scrollTop / el.scrollHeight)]);
    assert(Math.abs(a - bb) < 0.05, `sync off: ${a.toFixed(3)} vs ${bb.toFixed(3)}`);
    await shot("10-nav"); return `현재 위치 표시 ${pos1 || "-"}→ 다음 2회, 스크롤 비율 ${a.toFixed(3)}/${bb.toFixed(3)}`;
  });
  await scenario(11, "뒤로 가기", async () => {
    await p.goto(`${APP}/projects/${P}/documents/${authoredId}`); await p.locator("canvas").first().waitFor({ timeout: 15000 });
    await p.getByRole("link", { name: /버전 비교/ }).click(); await p.waitForURL(/compare/); await p.waitForTimeout(3000);
    await p.goBack(); await p.waitForURL(new RegExp(`/documents/${authoredId}(\\?|$)`)); await p.waitForTimeout(2500);
    await noCrash(); assert((await p.locator("canvas").count()) > 0, "viewer not rendered after back");
    await p.goForward(); await p.waitForTimeout(2500); await noCrash();
    await p.getByRole("link", { name: "문서로 돌아가기" }).click(); await p.waitForTimeout(2500); await noCrash();
    assert((await p.locator("canvas").count()) > 0, "viewer not rendered after in-app back"); await shot("11-back"); return "브라우저 뒤로·앞으로·앱 내 뒤로";
  });
  await scenario(12, "반복적인 비교 페이지 진입·이탈", async () => {
    for (let i = 0; i < 5; i++) {
      await p.getByRole("link", { name: /버전 비교/ }).click(); await p.waitForURL(/compare/); await p.waitForTimeout(1500); await noCrash();
      if (i % 2) await p.goBack(); else await p.getByRole("link", { name: "문서로 돌아가기" }).click();
      await p.waitForTimeout(1500); await noCrash();
    }
    assert((await p.locator("canvas").count()) > 0, "viewer missing after loops"); return "5회 왕복";
  });
  const AI_OFF = process.env.E2E_AI_MODE === "off";
  if (AI_OFF) {
    // AI 비활성화 운영 상태(#91): 영역·설명·비활성 버튼·준비 중 안내만 있고 요청은 나가지 않는다.
    const aiRequests = [];
    p.on("request", (r) => { if (/\/summary(\?|$)/.test(r.url()) && r.method() === "POST") aiRequests.push(r.url()); });
    await scenario(15, "AI 문서 요약 영역 (AI 비활성)", async () => {
      await p.goto(`${APP}/projects/${P}/documents/${authoredId}?v=2`); await p.getByRole("tab", { name: "AI 요약" }).click();
      await p.getByText("AI 요약 기능은 현재 준비 중입니다.").waitFor({ timeout: 15000 });
      const btn = p.getByRole("button", { name: "AI 요약 만들기" }); assert(await btn.isDisabled(), "button enabled");
      await btn.click({ force: true }).catch(() => {}); await p.waitForTimeout(800);
      const body = await p.locator("body").innerText(); assert(!/API 키|ANTHROPIC/i.test(body), "internal info shown");
      assert(aiRequests.length === 0, `AI POST ${aiRequests.length}`); await shot("15-ai-preparing"); return "준비 중 안내, 버튼 비활성, 요청 0건";
    });
    await scenario(16, "AI 변경 요약 영역 (AI 비활성)", async () => {
      await p.goto(`${APP}/projects/${P}/documents/${authoredId}/compare?base=1&target=2`); await p.waitForTimeout(3000);
      await p.getByRole("tab", { name: "AI 변경 요약" }).click();
      await p.getByText("AI 요약 기능은 현재 준비 중입니다.").waitFor({ timeout: 15000 });
      const btn = p.getByRole("button", { name: "AI 변경 요약 만들기" }); assert(await btn.isDisabled(), "button enabled");
      await btn.click({ force: true }).catch(() => {}); await p.waitForTimeout(800);
      assert(aiRequests.length === 0, `AI POST ${aiRequests.length}`); await shot("16-ai-change-preparing"); return "준비 중 안내, 버튼 비활성, 요청 0건";
    });
  } else {
    await scenario(15, "AI 문서 요약 (Stub)", async () => {
      await p.goto(`${APP}/projects/${P}?tab=settings`); await p.waitForTimeout(1500);
      const settingsTab = p.getByRole("tab", { name: "설정" }); if (await settingsTab.count()) await settingsTab.click();
      const on = p.getByRole("button", { name: "AI 기능 켜기" });
      if (await on.count()) { assert(await on.isDisabled(), "enable must need consent"); await p.getByLabel(/외부 AI 서비스로 전송된다는 점/).check(); await on.click(); await p.getByRole("button", { name: "AI 기능 끄기" }).waitFor(); }
      await shot("15a-ai-settings");
      await p.goto(`${APP}/projects/${P}/documents/${authoredId}?v=2`); await p.getByRole("tab", { name: "AI 요약" }).click();
      const make = p.getByRole("button", { name: "AI 요약 만들기" }); if (await make.count()) await make.click();
      await p.getByText(/\[STUB\] 직접 작성한 회의록/).waitFor({ timeout: 60000 }); await shot("15-ai-summary"); return "Stub 응답 표시(실제 API 아님)";
    });
    await scenario(16, "AI 변경사항 요약 (Stub)", async () => {
      await p.goto(`${APP}/projects/${P}/documents/${authoredId}/compare?base=1&target=2`); await p.waitForTimeout(3000);
      await p.getByRole("tab", { name: "AI 변경 요약" }).click();
      const make = p.getByRole("button", { name: "AI 변경 요약 만들기" }); if (await make.count()) await make.click();
      await p.getByText(/\[STUB\] 참석자 수와/).waitFor({ timeout: 60000 }); await shot("16-ai-change"); return "Stub 응답 표시(실제 API 아님)";
    });
  }
  await scenario(13, "최종본 확정", async () => {
    await p.goto(`${APP}/projects/${P}/documents/${authoredId}`); await p.getByRole("button", { name: /최종본 확정/ }).click();
    const d = p.getByRole("dialog"); await d.getByLabel("되돌릴 수 없다는 것을 확인했습니다.").check();
    await d.getByRole("button", { name: /v2 최종 확정/ }).click(); await p.getByText(/최종 확정/).first().waitFor(); await p.waitForTimeout(1500);
    await shot("13-finalized"); return "v2 확정";
  });
  await scenario(14, "FINALIZED 읽기 전용", async () => {
    await p.reload(); await p.waitForTimeout(2500);
    assert((await p.getByRole("button", { name: /^새 버전/ }).count()) === 0, "new version button visible");
    assert((await p.getByRole("button", { name: /최종본 확정/ }).count()) === 0, "finalize button visible");
    assert((await p.getByLabel(/피드백 남기기/).count()) === 0, "feedback input visible");
    const csrf = (await p.context().cookies()).find((c) => c.name === "XSRF-TOKEN")?.value;
    const r1 = await p.request.post(`${APP}/api/projects/${P}/documents/${authoredId}/versions/authored`, { data: { body: "확정 후" }, headers: { "X-XSRF-TOKEN": csrf } });
    const r2 = await p.request.post(`${APP}/api/projects/${P}/documents/${authoredId}/versions/2/feedbacks`, { data: { content: "확정 후" }, headers: { "X-XSRF-TOKEN": csrf } });
    assert(r1.status() === 409 && r2.status() === 409, `api ${r1.status()}/${r2.status()}`);
    await p.goto(`${APP}/projects/${P}/documents/${authoredId}/compare?base=1&target=2`); await p.waitForTimeout(3000); await noCrash();
    await p.goBack(); await p.waitForTimeout(2000); await noCrash();
    return "UI 숨김, 직접 작성 새 버전 409, 피드백 409, 비교·뒤로 정상";
  });
  // 409 = 확정 후 의도한 거부 확인, 401 = 로그인 전 세션 확인 요청(정상)
  const unexpected = errs.filter((e) => !/status of (409|401)/.test(e));
  results.push({ no: 0, name: "예상 외 콘솔·페이지 오류 없음", ok: unexpected.length === 0, extra: unexpected.slice(0, 3).join(" | ") });
  console.log((unexpected.length ? "FAIL" : "PASS") + " console errors: " + unexpected.length + (unexpected.length ? " " + unexpected.slice(0, 3).join(" | ") : ""));
  fs.writeFileSync(OUT + "/results.json", JSON.stringify({ uploadedId, authoredId, results }, null, 2));
  if (results.some((r) => !r.ok)) process.exitCode = 1;
  await b.close();
})().catch((e) => { console.error("ERROR", e); process.exit(1); });
