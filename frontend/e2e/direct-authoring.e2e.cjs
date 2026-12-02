/* eslint-disable @typescript-eslint/no-require-imports -- 실행 환경의 playwright를 쓰는 Node 스크립트(CommonJS) */
// SPEC-21 직접 작성 실제 브라우저 검증 (Playwright). 실행 중인 Frontend·Backend와 시드 데이터가 필요하다.
// E2E_APP(기본 http://127.0.0.1:3000) E2E_EMAIL E2E_PASSWORD E2E_PROJECT(구성원인 프로젝트 ID)
// E2E_UPLOAD_PDF(업로드할 PDF 경로) E2E_OUT(캡처 폴더, 기본 ./e2e-out) node frontend/e2e/direct-authoring.e2e.cjs
const { chromium } = require("playwright");
const fs = require("fs");
const S = process.env.E2E_OUT || "e2e-out";
fs.mkdirSync(S, { recursive: true });
const APP = process.env.E2E_APP || "http://127.0.0.1:3000";
const seed = { project: process.env.E2E_PROJECT };
const UPLOAD_PDF = process.env.E2E_UPLOAD_PDF;
const results = [];
const check = (name, ok, extra = "") => { results.push({ name, ok, extra }); console.log((ok ? "PASS " : "FAIL ") + name + (extra ? " — " + extra : "")); };
(async () => {
  const b = await chromium.launch();
  const p = await b.newPage({ viewport: { width: 1440, height: 900 } });
  const errs = []; p.on("pageerror", (e) => errs.push(String(e))); p.on("console", (m) => m.type() === "error" && !m.text().includes("401") && errs.push(m.text()));
  await p.goto(APP + "/login");
  await p.fill("input[type=email]", process.env.E2E_EMAIL); await p.fill("input[type=password]", process.env.E2E_PASSWORD); await p.press("input[type=password]", "Enter");
  await p.waitForURL((u) => !u.pathname.startsWith("/login"));

  // 1. create screen: mode switch, preserve inputs
  await p.goto(`${APP}/projects/${seed.project}/documents/new`);
  await p.getByRole("group", { name: "등록 방식" }).waitFor();
  await p.screenshot({ path: S + "/1-create-upload.png" });
  await p.getByRole("button", { name: "직접 작성", exact: true }).click();
  await p.getByLabel("문서 제목").fill("14주차 회의록 (직접 작성)");
  const body = ["회의 개요", "", "  일시: 2026-12-02 / 장소: 온라인", "참석: 오너, 구성원 2명", "", "논의 내용 Discussion",
    "1. 직접 작성 기능은 서버에서 PDF를 만들어 기존 버전 흐름에 그대로 들어간다. ".repeat(4),
    "2. 긴단어테스트" + "가나다라마바사아자차카타파하".repeat(8), "", ...Array.from({ length: 70 }, (_, i) => `${i + 1}. 추가 항목 Item ${i + 1}: 버전 비교와 강조가 동작하는지 확인한다.`)].join("\n");
  await p.getByLabel("본문").fill(body);
  await p.getByRole("button", { name: "파일 업로드", exact: true }).click();
  await p.getByRole("button", { name: "직접 작성", exact: true }).click();
  check("mode switch preserves body", (await p.getByLabel("본문").inputValue()) === body);
  await p.screenshot({ path: S + "/2-create-write.png", fullPage: true });
  await p.getByRole("button", { name: "PDF로 만들어 등록" }).click();
  await p.waitForURL(/\/documents\/\d+$/, { timeout: 20000 });
  const docId = p.url().split("/").pop();
  check("redirected to detail", true, p.url());
  await p.waitForSelector("canvas", { timeout: 20000 });
  await p.waitForTimeout(2500);
  const pageInfo = await p.locator("body").innerText();
  check("viewer shows PDF pages", /\/\s*[2-9]/.test(pageInfo) || (await p.locator("canvas").count()) > 0);
  await p.screenshot({ path: S + "/3-detail-v1.png" });

  // text layer / selectable? check PDF.js text layer exists if implemented; otherwise download bytes
  const dl = await p.request.get(`${APP}/api/projects/${seed.project}/documents/${docId}/versions/1/download`);
  const bytes = await dl.body();
  check("download is PDF", dl.status() === 200 && bytes.slice(0, 5).toString() === "%PDF-", `${bytes.length} bytes`);
  fs.writeFileSync(S + "/authored-v1.pdf", bytes);

  // 2. new version via write mode
  await p.getByRole("button", { name: /새 버전/ }).first().click();
  await p.getByRole("button", { name: "직접 작성", exact: true }).click();
  const body2 = body.replace("참석: 오너, 구성원 2명", "참석: 오너, 구성원 3명").replace("1. 추가 항목 Item 1:", "1. 수정된 항목 Item 1:") + "\n\n결론: 다음 주 배포.";
  await p.getByLabel("새 버전 본문").fill(body2);
  await p.getByLabel("직전 버전 대비 변경사항 (선택)").fill("참석자 수정, 결론 추가");
  await p.screenshot({ path: S + "/4-version-modal.png" });
  await p.getByRole("button", { name: "새 버전 등록" }).click();
  await p.getByText(/최신 버전: v2/).waitFor({ timeout: 20000 });
  check("authored v2 registered", true);
  await p.waitForTimeout(1500);

  // 3. compare v1↔v2 (PDF + text)
  await p.goto(`${APP}/projects/${seed.project}/documents/${docId}/compare`);
  await p.waitForTimeout(6000);
  const cmpText = await p.locator("body").innerText();
  const m = cmpText.match(/(\d+)\s*개 변경|변경\s*(\d+)/);
  check("compare shows changes", /변경/.test(cmpText) && !/비교할 텍스트를 읽을 수 없/.test(cmpText), m ? m[0] : "");
  await p.screenshot({ path: S + "/5-compare-pdf.png" });
  await p.goto(`${APP}/projects/${seed.project}/documents/${docId}/compare?mode=text`);
  await p.waitForTimeout(4000);
  const t2 = await p.locator("body").innerText();
  check("text compare shows edited/added text", /구성원[\s\S]{0,20}3명/.test(t2) && t2.includes("결론: 다음 주 배포."));
  await p.screenshot({ path: S + "/6-compare-text.png" });

  // 4. upload v3 after authored (combination)
  await p.goto(`${APP}/projects/${seed.project}/documents/${docId}`);
  await p.getByRole("button", { name: /새 버전/ }).first().click();
  await p.locator("#document-version-file").setInputFiles(UPLOAD_PDF);
  await p.getByRole("button", { name: "새 버전 등록" }).click();
  await p.getByText(/최신 버전: v3/).waitFor({ timeout: 20000 });
  check("uploaded v3 after authored v2", true);

  // 5. validation: unsupported char (server)
  await p.goto(`${APP}/projects/${seed.project}/documents/new`);
  await p.getByRole("button", { name: "직접 작성", exact: true }).click();
  await p.getByLabel("문서 제목").fill("이모지 테스트");
  await p.getByLabel("본문").fill("이모지 😀 포함");
  await p.getByRole("button", { name: "PDF로 만들어 등록" }).click();
  await p.getByText(/U\+1F600/).waitFor({ timeout: 10000 });
  check("unsupported char error shown", true);
  await p.screenshot({ path: S + "/7-unsupported.png" });

  // 6. mobile
  await p.setViewportSize({ width: 390, height: 844 });
  await p.goto(`${APP}/projects/${seed.project}/documents/new`);
  await p.getByRole("button", { name: "직접 작성", exact: true }).click();
  await p.waitForTimeout(500);
  const overflow = await p.evaluate(() => document.documentElement.scrollWidth > innerWidth + 1);
  check("mobile no horizontal overflow", !overflow);
  await p.screenshot({ path: S + "/8-mobile.png", fullPage: true });

  const unexpected = errs.filter((e) => !e.includes("status of 400")); // 400 = 의도한 이모지 거부 응답
  check("no unexpected console/page errors", unexpected.length === 0, unexpected.slice(0, 3).join(" | "));
  fs.writeFileSync(S + "/results.json", JSON.stringify({ docId, results }, null, 2));
  await b.close();
  if (results.some((r) => !r.ok)) process.exitCode = 1;
})().catch((e) => { console.error("ERROR", e.message); process.exit(1); });
