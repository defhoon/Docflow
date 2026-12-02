/**
 * 문서 등록 입력 검증 (SPEC-03 §5.3, §5.5, §5.6, §8.3). 서버 검증이 최종 기준이며 여기서는 사용성을 위한 사전 검사만 한다.
 * 제목·설명 문자 규칙은 [기존] 프로젝트 검증 함수(Backend `ProjectText`와 같은 규칙)를 재사용한다.
 */
import { isAllowedDescription, isAllowedName, trimEdges, trimEdgesToNull } from "@/features/projects/validation";

import type { DocumentStatus } from "./types";

export const TITLE_MAX_LENGTH = 200;
/** 문서 설명 최대 길이 (SPEC-09: 1,000 → 2,000자) */
export const DESCRIPTION_MAX_LENGTH = 2000;
/** 버전 정보(초기 버전 내용·변경사항) 최대 길이 (SPEC-09) */
export const VERSION_NOTE_MAX_LENGTH = 1000;
/** 20MiB = 20,971,520바이트 (SPEC-03 §5.6) */
export const MAX_FILE_BYTES = 20 * 1024 * 1024;
export const FILE_NAME_MAX_LENGTH = 255;
/** 직접 작성 본문 최대 길이 (SPEC-21, 서버 @Size와 같은 UTF-16 code unit 기준) */
export const BODY_MAX_LENGTH = 50_000;
export const ALLOWED_EXTENSIONS = ["pdf", "docx", "xlsx", "pptx"] as const;
/** 파일 선택 창 필터. 사용성 보조이며 서버가 내용으로 형식을 다시 확인한다. */
export const FILE_ACCEPT = ALLOWED_EXTENSIONS.map((extension) => `.${extension}`).join(",");

export const MESSAGES = {
  titleRequired: "문서 제목을 입력해 주세요.",
  titleTooLong: "문서 제목은 200자 이하로 입력해 주세요.",
  titleCharacters: "문서 제목에 사용할 수 없는 문자가 포함되어 있습니다.",
  descriptionTooLong: "설명은 2000자 이하로 입력해 주세요.",
  descriptionCharacters: "설명에 사용할 수 없는 문자가 포함되어 있습니다.",
  initialNoteTooLong: "초기 버전 내용은 1000자 이하로 입력해 주세요.",
  changeNoteTooLong: "변경사항은 1000자 이하로 입력해 주세요.",
  noteCharacters: "사용할 수 없는 문자가 포함되어 있습니다.",
  fileRequired: "파일을 선택해 주세요.",
  fileType: "PDF, DOCX, XLSX, PPTX 파일만 업로드할 수 있습니다.",
  fileEmpty: "빈 파일은 업로드할 수 없습니다.",
  fileTooLarge: "파일은 20MB 이하만 업로드할 수 있습니다.",
  fileNameTooLong: "파일 이름은 255자 이하여야 합니다.",
  bodyRequired: "본문을 입력해 주세요.",
  bodyTooLong: "본문은 50000자 이하로 입력해 주세요.",
  bodyCharacters: "본문에 사용할 수 없는 문자가 포함되어 있습니다.",
} as const;

/**
 * 직접 작성 본문 검증 (SPEC-21 §5.1). 서버와 같이 줄바꿈을 `\n`으로 통일하고 앞쪽 빈 줄·끝 공백을 지운 값을 기준으로
 * 필수 → 허용 문자(탭·줄바꿈 외 제어 문자 금지) → 길이 순으로 검사한다. 글꼴에 없는 글자는 서버가 판정한다.
 */
export function validateAuthoredBody(body: string): { value: string; error?: string } {
  const value = normalizeAuthoredBody(body);
  if (value.trim().length === 0) {
    return { value, error: MESSAGES.bodyRequired };
  }
  if (!isAllowedDescription(value)) {
    return { value, error: MESSAGES.bodyCharacters };
  }
  if (value.length > BODY_MAX_LENGTH) {
    return { value, error: MESSAGES.bodyTooLong };
  }
  return { value };
}

/** Backend `AuthoredBody.normalize`와 같은 규칙. 첫 줄 들여쓰기와 본문 안 빈 줄은 유지한다. */
export function normalizeAuthoredBody(body: string): string {
  const unified = body.replace(/\r\n?/g, "\n");
  const leading = /^(?:[^\S\n]*\n)*/.exec(unified)?.[0].length ?? 0;
  return unified.slice(leading).replace(/\s+$/u, "");
}

/**
 * 새 버전을 등록할 수 있는 문서 상태 (SPEC-07 FR-6: ACTIVE만). 화면 사용성 보조이며 최종 판정은 Backend가 한다.
 */
export function canUploadNewVersion(status: DocumentStatus): boolean {
  return status === "ACTIVE";
}

export type DocumentFieldErrors = Partial<Record<"title" | "description" | "versionNote" | "file", string>>;

export type DocumentInputValidation = {
  /** 서버에 보낼 정규화된 제목·설명·초기 버전 내용 */
  value: { title: string; description: string | null; versionNote: string | null };
  errors: DocumentFieldErrors;
};

/** 문서 설명 정규화·검증 (SPEC-09). 앞뒤 공백만 있으면 null(설명 없음). */
export function validateDescription(description: string | null | undefined): {
  value: string | null;
  error?: string;
} {
  const value = trimEdgesToNull(description);
  if (!isAllowedDescription(value)) {
    return { value, error: MESSAGES.descriptionCharacters };
  }
  if (value !== null && value.length > DESCRIPTION_MAX_LENGTH) {
    return { value, error: MESSAGES.descriptionTooLong };
  }
  return { value };
}

/**
 * 버전 정보 정규화·검증 (SPEC-09). v1은 '초기 버전 내용', v2 이상은 '변경사항'으로 안내한다. 길이는 서버(@Size)와 같은
 * UTF-16 code unit 기준이다.
 */
export function validateVersionNote(
  note: string | null | undefined,
  kind: "initial" | "change",
): { value: string | null; error?: string } {
  const value = trimEdgesToNull(note);
  if (!isAllowedDescription(value)) {
    return { value, error: MESSAGES.noteCharacters };
  }
  if (value !== null && value.length > VERSION_NOTE_MAX_LENGTH) {
    return { value, error: kind === "initial" ? MESSAGES.initialNoteTooLong : MESSAGES.changeNoteTooLong };
  }
  return { value };
}

/** 마지막 확장자(소문자)가 허용 목록에 있는지. `report.pdf.exe`는 `exe`로 판단한다. */
export function hasAllowedExtension(fileName: string): boolean {
  const dot = fileName.lastIndexOf(".");
  if (dot <= 0 || dot === fileName.length - 1) {
    return false;
  }
  const extension = fileName.slice(dot + 1).toLowerCase();
  return (ALLOWED_EXTENSIONS as readonly string[]).includes(extension);
}

export function validateFile(file: File | null): string | undefined {
  if (!file) {
    return MESSAGES.fileRequired;
  }
  if (!hasAllowedExtension(file.name)) {
    return MESSAGES.fileType;
  }
  if (file.name.length > FILE_NAME_MAX_LENGTH) {
    return MESSAGES.fileNameTooLong;
  }
  if (file.size === 0) {
    return MESSAGES.fileEmpty;
  }
  if (file.size > MAX_FILE_BYTES) {
    return MESSAGES.fileTooLarge;
  }
  return undefined;
}

/** 정규화 후 필수 → 허용 문자 → 길이(UTF-16 code unit) 순으로 검사한다. */
export function validateDocumentInput(
  title: string | null | undefined,
  description: string | null | undefined,
  file: File | null,
  versionNote: string | null | undefined = null,
): DocumentInputValidation {
  const normalizedTitle = trimEdges(title) ?? "";
  const descriptionResult = validateDescription(description);
  const noteResult = validateVersionNote(versionNote, "initial");
  const errors: DocumentFieldErrors = {};

  if (normalizedTitle.length === 0) {
    errors.title = MESSAGES.titleRequired;
  } else if (!isAllowedName(normalizedTitle)) {
    errors.title = MESSAGES.titleCharacters;
  } else if (normalizedTitle.length > TITLE_MAX_LENGTH) {
    errors.title = MESSAGES.titleTooLong;
  }

  if (descriptionResult.error) {
    errors.description = descriptionResult.error;
  }
  if (noteResult.error) {
    errors.versionNote = noteResult.error;
  }

  const fileError = validateFile(file);
  if (fileError) {
    errors.file = fileError;
  }

  return {
    value: { title: normalizedTitle, description: descriptionResult.value, versionNote: noteResult.value },
    errors,
  };
}
