package com.docflow.authoring.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.docflow.document.domain.Document;
import com.docflow.document.domain.DocumentVersion;
import com.docflow.document.dto.DocumentTitleCharacters;
import com.docflow.project.domain.ProjectText;
import com.docflow.project.dto.ProjectDescriptionCharacters;

/**
 * 직접 작성으로 문서 등록 (JSON, SPEC-21 §6.1). 제목·설명·버전 정보 규칙은 파일 업로드 등록(SPEC-03·09)과 같다. 본문은
 * 필수이며 최대 {@value #MAX_BODY_LENGTH}자다. 제어 문자는 탭·줄바꿈만 허용한다.
 */
public record CreateAuthoredDocumentRequest(
		@NotBlank(message = "문서 제목을 입력해 주세요.")
		@Size(max = 200, message = "문서 제목은 200자 이하로 입력해 주세요.") @DocumentTitleCharacters String title,
		@NotBlank(message = "본문을 입력해 주세요.")
		@Size(max = MAX_BODY_LENGTH, message = "본문은 50000자 이하로 입력해 주세요.") @ProjectDescriptionCharacters String body,
		@Size(max = Document.MAX_DESCRIPTION_LENGTH, message = "설명은 2000자 이하로 입력해 주세요.") @ProjectDescriptionCharacters String description,
		@Size(max = DocumentVersion.MAX_NOTE_LENGTH, message = "초기 버전 내용은 1000자 이하로 입력해 주세요.") @ProjectDescriptionCharacters String versionNote) {

	public static final int MAX_BODY_LENGTH = 50_000;

	public CreateAuthoredDocumentRequest {
		title = ProjectText.trimEdges(title);
		body = AuthoredBody.normalize(body);
		description = ProjectText.trimEdgesToNull(description);
		versionNote = ProjectText.trimEdgesToNull(versionNote);
	}

}
