package com.docflow.authoring.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.docflow.document.domain.DocumentVersion;
import com.docflow.project.domain.ProjectText;
import com.docflow.project.dto.ProjectDescriptionCharacters;

/**
 * 직접 작성으로 새 버전 등록 (JSON, SPEC-21 §6.2). PDF 제목은 문서 제목을 쓴다. 변경사항 규칙은 SPEC-09와 같다.
 */
public record CreateAuthoredVersionRequest(
		@NotBlank(message = "본문을 입력해 주세요.")
		@Size(max = CreateAuthoredDocumentRequest.MAX_BODY_LENGTH, message = "본문은 50000자 이하로 입력해 주세요.") @ProjectDescriptionCharacters String body,
		@Size(max = DocumentVersion.MAX_NOTE_LENGTH, message = "변경사항은 1000자 이하로 입력해 주세요.") @ProjectDescriptionCharacters String versionNote) {

	public CreateAuthoredVersionRequest {
		body = AuthoredBody.normalize(body);
		versionNote = ProjectText.trimEdgesToNull(versionNote);
	}

}
