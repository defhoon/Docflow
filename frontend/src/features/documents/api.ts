import { apiRequest, type UploadProgress } from "@/lib/api-client";

import type { CreateAuthoredDocumentInput, CreateDocumentInput, DocumentDetail, DocumentSummary } from "./types";

function documentsPath(projectId: string): string {
  return `/api/projects/${encodeURIComponent(projectId)}/documents`;
}

/** 문서와 v1을 multipart 요청 하나로 등록한다 (SPEC-03 §6.3). */
export function createDocument(
  projectId: string,
  input: CreateDocumentInput,
  onUploadProgress?: (progress: UploadProgress) => void,
): Promise<DocumentDetail> {
  const form = new FormData();
  form.append("title", input.title);
  if (input.description !== null) {
    form.append("description", input.description);
  }
  if (input.versionNote !== null) {
    form.append("versionNote", input.versionNote);
  }
  form.append("file", input.file);
  return apiRequest<DocumentDetail>(documentsPath(projectId), { method: "POST", body: form, onUploadProgress });
}

/** 직접 작성한 본문으로 문서를 등록한다 (SPEC-21 §6.1). 서버가 PDF를 만들어 v1으로 저장한다. */
export function createAuthoredDocument(projectId: string, input: CreateAuthoredDocumentInput): Promise<DocumentDetail> {
  return apiRequest<DocumentDetail>(`${documentsPath(projectId)}/authored`, { method: "POST", body: input });
}

/** 직접 작성한 본문으로 새 버전을 등록한다 (SPEC-21 §6.2). PDF 제목은 문서 제목이다. */
export function createAuthoredVersion(
  projectId: string,
  documentId: string,
  body: string,
  versionNote: string | null = null,
): Promise<DocumentDetail> {
  return apiRequest<DocumentDetail>(`${documentsPath(projectId)}/${encodeURIComponent(documentId)}/versions/authored`, {
    method: "POST",
    body: { body, versionNote },
  });
}

/** 서버 정렬(`created_at DESC, id DESC`)을 그대로 사용한다. */
export function fetchDocuments(projectId: string): Promise<DocumentSummary[]> {
  return apiRequest<DocumentSummary[]>(documentsPath(projectId));
}

/**
 * 기존 문서에 새 버전을 등록한다 (SPEC-04 §6.3). 직전 버전 대비 변경사항은 선택 입력이다(SPEC-09). 응답은 갱신된 문서
 * 상세다.
 */
export function createDocumentVersion(
  projectId: string,
  documentId: string,
  file: File,
  versionNote: string | null = null,
  onUploadProgress?: (progress: UploadProgress) => void,
): Promise<DocumentDetail> {
  const form = new FormData();
  form.append("file", file);
  if (versionNote !== null) {
    form.append("versionNote", versionNote);
  }
  return apiRequest<DocumentDetail>(`${documentsPath(projectId)}/${encodeURIComponent(documentId)}/versions`, {
    method: "POST",
    body: form,
    onUploadProgress,
  });
}

/** 문서 설명을 바꾼다 (SPEC-09). `null`이면 설명을 지운다. ACTIVE 문서만 가능하며 응답은 갱신된 문서 상세다. */
export function updateDocumentDescription(
  projectId: string,
  documentId: string,
  description: string | null,
): Promise<DocumentDetail> {
  return apiRequest<DocumentDetail>(`${documentsPath(projectId)}/${encodeURIComponent(documentId)}`, {
    method: "PATCH",
    body: { description },
  });
}

export function fetchDocument(projectId: string, documentId: string): Promise<DocumentDetail> {
  return apiRequest<DocumentDetail>(`${documentsPath(projectId)}/${encodeURIComponent(documentId)}`);
}
