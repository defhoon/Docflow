// SPEC-20 §6 실제 Claude API 검증 (#89). run-backend.sh로 띄운 로컬 Backend에 대해 실행한다.
//   node scripts/ai-verification/verify.mjs            (실제 검증: 정확히 4회 요청)
//   VERIFY_DRY_RUN=1 node scripts/ai-verification/verify.mjs   (Models 확인 생략, 흐름 점검)
//
// 순서: 문서를 모두 올린 뒤 AI를 켠다(켠 뒤 올린 PDF만 자동 요약되므로 자동 호출이 생기지 않는다).
// 그다음 요약 2건·변경 요약 2건만 요청한다. 호출 수·비용 상한은 Backend 설정이 강제한다(run-backend.sh).
// 결과는 VERIFY_OUT(기본 /tmp/docflow-aiverify/out)에 저장한다. API 키를 출력하거나 저장하지 않는다.
import { execFileSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";

const API = process.env.VERIFY_API || "http://localhost:8080";
const OUT = process.env.VERIFY_OUT || "/tmp/docflow-aiverify/out";
const DB = process.env.VERIFY_DB || "docflow_aiverify";
const DRY = process.env.VERIFY_DRY_RUN === "1";
const FIX = new URL("./fixtures/", import.meta.url).pathname;
const MODEL = "claude-sonnet-5-5";
const MAX_CALLS = 4;
fs.mkdirSync(OUT, { recursive: true });

const jar = {};
const cookie = () => Object.entries(jar).map(([k, v]) => `${k}=${v}`).join("; ");
async function req(method, p, body, form) {
  const headers = { Cookie: cookie(), Accept: "application/json" };
  if (jar["XSRF-TOKEN"]) headers["X-XSRF-TOKEN"] = jar["XSRF-TOKEN"];
  if (body && !form) headers["Content-Type"] = "application/json";
  const res = await fetch(API + p, { method, headers, body: form ? body : body ? JSON.stringify(body) : undefined });
  for (const c of res.headers.getSetCookie()) {
    const [kv] = c.split(";");
    const i = kv.indexOf("=");
    jar[kv.slice(0, i)] = kv.slice(i + 1);
  }
  const text = await res.text();
  if (!res.ok) throw new Error(`${method} ${p} → ${res.status} ${text.slice(0, 300)}`);
  return text ? JSON.parse(text) : null;
}
function pdf(name, fields = {}) {
  const f = new FormData();
  for (const [k, v] of Object.entries(fields)) f.append(k, v);
  f.append("file", new Blob([fs.readFileSync(FIX + name)], { type: "application/pdf" }), name);
  return f;
}
function sql(query) {
  return execFileSync("psql", ["-h", "localhost", "-U", "docflow_verify", "-d", DB, "-At", "-F", "\t", "-c", query], {
    env: { ...process.env, PGPASSWORD: process.env.VERIFY_DB_PASSWORD || "docflow-verify" },
  }).toString().trim();
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// 0) 모델 사용 가능 확인 (Models API, 과금 없음). 키는 헤더로만 쓰고 출력하지 않는다.
if (!DRY) {
  const key = process.env.DOCFLOW_VERIFY_ANTHROPIC_API_KEY;
  if (!key) throw new Error("DOCFLOW_VERIFY_ANTHROPIC_API_KEY 환경 변수가 없습니다");
  const r = await fetch(`https://api.anthropic.com/v1/models/${MODEL}`, { headers: { "x-api-key": key, "anthropic-version": "2023-06-01" } });
  const body = await r.json().catch(() => ({}));
  console.log(`Models API: ${r.status} ${body.id ?? body.error?.type ?? ""}`);
  if (r.status !== 200) throw new Error("모델을 확인하지 못해 중단합니다 (호출 0회)");
}

// 1) 로그인·준비 (AI 꺼진 상태에서 모든 문서를 올린다)
await req("GET", "/api/auth/csrf");
await req("POST", "/api/auth/login", { email: "author@docflow.local", password: "verify-pass-1234" });
await req("GET", "/api/auth/csrf");
const project = await req("POST", "/api/projects", { name: "AI 실제 검증", description: "SPEC-20 §6" });
const D = `/api/projects/${project.id}/documents`;
const meeting = await req("POST", D, pdf("meeting-v1.pdf", { title: "11월 정기 회의록" }), true);
await req("POST", `${D}/${meeting.id}/versions`, pdf("meeting-v2.pdf"), true);
await req("POST", `${D}/${meeting.id}/versions`, pdf("meeting-v3.pdf"), true);
const spec = await req("POST", D, pdf("spec-v1.pdf", { title: "요구사항 명세서" }), true);
await req("POST", `${D}/${spec.id}/versions`, pdf("spec-v2.pdf"), true);
const authoredBody = [
  "주간 개발 회의록",
  "",
  "일시: 2026년 12월 2일 오후 2시",
  "참석: 기획 1명, 개발 2명",
  "",
  "1. 진행 상황",
  "직접 작성 기능 구현을 마쳤고 통합 검증 16개 시나리오를 통과했다.",
  "AI 요약 기능은 실제 API 검증을 앞두고 있다.",
  "",
  "2. 결정 사항",
  "운영 배포는 백업 확인 후 진행한다.",
  "AI 월 예산은 5달러, 프로젝트별 하루 20회로 시작한다.",
  "",
  "3. 다음 할 일",
  "운영 배포 후 기존 문서와 피드백이 유지되는지 확인한다.",
].join("\n");
const authored = await req("POST", `${D}/authored`, { title: "주간 개발 회의록 (직접 작성)", body: authoredBody });

// 텍스트 추출이 끝날 때까지 기다린다(비교 API가 성공하면 추출 완료)
const compare = {};
for (const [name, doc, base, target] of [["meeting", meeting.id, 2, 3], ["spec", spec.id, 1, 2]]) {
  for (let i = 0; ; i++) {
    try { compare[name] = await req("GET", `${D}/${doc}/compare?base=${base}&target=${target}`); break; }
    catch (e) { if (i > 30) throw e; await sleep(2000); }
  }
}
fs.writeFileSync(path.join(OUT, "compare.json"), JSON.stringify(compare, null, 2));
fs.writeFileSync(path.join(OUT, "authored-body.txt"), authoredBody);

// 2) AI 켜기(동의) — 이후 새 버전을 올리지 않는다
await req("PUT", `/api/projects/${project.id}/ai-settings`, { enabled: true, consent: true });
await sleep(5000);
const auto = Number(sql(`SELECT count(*) FROM document_analyses WHERE project_id = ${project.id}`));
if (auto !== 0) throw new Error(`AI를 켠 뒤 자동 작업 ${auto}건이 생겨 중단합니다`);

// 3) 정확히 4건 요청
const jobs = [
  { id: "S1", kind: "summary", label: "회의록 v3 요약(3쪽)", path: `${D}/${meeting.id}/versions/3/summary` },
  { id: "S2", kind: "summary", label: "직접 작성 PDF 요약", path: `${D}/${authored.id}/versions/1/summary` },
  { id: "C1", kind: "change", label: "회의록 v2→v3 변경 요약", path: `${D}/${meeting.id}/compare/summary?base=2&target=3` },
  { id: "C2", kind: "change", label: "요구사항 v1→v2 변경 요약", path: `${D}/${spec.id}/compare/summary?base=1&target=2` },
];
for (const job of jobs) {
  const used = Number(sql("SELECT COALESCE(SUM(api_calls), 0) FROM document_analyses"));
  if (used >= MAX_CALLS) { console.log(`호출 ${used}회로 상한에 도달해 ${job.id}부터 요청하지 않습니다`); break; }
  job.requestedAt = Date.now();
  job.accepted = await req("POST", job.path);
  // 하나씩 끝까지 기다린다(동시 호출 없음)
  for (;;) {
    await sleep(2000);
    const r = await req("GET", job.path);
    if (r.status === "COMPLETED" || r.status === "FAILED") {
      job.response = r;
      job.clientLatencyMs = Date.now() - job.requestedAt;
      break;
    }
    if (Date.now() - job.requestedAt > 300000) { job.response = r; job.timeout = true; break; }
  }
  console.log(`${job.id} ${job.label}: ${job.response.status}${job.response.errorCode ? " " + job.response.errorCode : ""} (${job.clientLatencyMs ?? "-"}ms)`);
}

// 4) DB 기록(실제 모델·토큰·추정 비용·처리 시간)
const rows = sql(`SELECT a.analysis_type, d.title, v.version_number, COALESCE(b.version_number, 0), a.status, a.attempts, a.api_calls,
  a.model, a.input_tokens, a.output_tokens, a.cost_micros, COALESCE(a.error_code, ''),
  COALESCE(EXTRACT(EPOCH FROM (a.completed_at - a.started_at)) * 1000, 0)::bigint
  FROM document_analyses a JOIN documents d ON d.id = a.document_id JOIN document_versions v ON v.id = a.version_id
  LEFT JOIN document_versions b ON b.id = a.base_version_id ORDER BY a.id`).split("\n").filter(Boolean).map((line) => {
  const [type, title, version, base, status, attempts, calls, model, input, output, cost, error, serverMs] = line.split("\t");
  return { type, title, version: +version, base: +base || null, status, attempts: +attempts, calls: +calls, model, inputTokens: +input, outputTokens: +output, costUsd: +cost / 1e6, error, serverMs: +serverMs };
});
const total = rows.reduce((a, r) => ({ calls: a.calls + r.calls, input: a.input + r.inputTokens, output: a.output + r.outputTokens, cost: a.cost + r.costUsd }), { calls: 0, input: 0, output: 0, cost: 0 });
fs.writeFileSync(path.join(OUT, "results.json"), JSON.stringify({ dryRun: DRY, project: project.id, jobs, rows, total }, null, 2)); // 키는 담지 않는다
console.table(rows.map((r) => ({ type: r.type, doc: `${r.title} v${r.base ? r.base + "→" : ""}${r.version}`, status: r.status, calls: r.calls, model: r.model, in: r.inputTokens, out: r.outputTokens, usd: r.costUsd.toFixed(4), ms: r.serverMs, error: r.error })));
console.log(`합계: 호출 ${total.calls}회, 입력 ${total.input}, 출력 ${total.output} 토큰, 추정 $${total.cost.toFixed(4)}`);
console.log(`결과 파일: ${OUT}/results.json, compare.json`);
