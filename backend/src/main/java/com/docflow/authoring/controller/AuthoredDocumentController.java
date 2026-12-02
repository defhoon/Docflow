package com.docflow.authoring.controller;

import java.net.URI;

import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.docflow.auth.security.AuthenticatedUser;
import com.docflow.authoring.dto.CreateAuthoredDocumentRequest;
import com.docflow.authoring.dto.CreateAuthoredVersionRequest;
import com.docflow.authoring.service.AuthoredDocumentService;
import com.docflow.document.dto.DocumentResponse;

/**
 * 직접 작성 API (SPEC-21 §6). 서버가 PDF를 만들어 기존 문서·버전으로 등록한다. 응답은 파일 업로드 등록과 같다.
 */
@RestController
@RequestMapping("/api/projects/{projectId}/documents")
public class AuthoredDocumentController {

	private final AuthoredDocumentService authoredDocumentService;

	public AuthoredDocumentController(AuthoredDocumentService authoredDocumentService) {
		this.authoredDocumentService = authoredDocumentService;
	}

	@PostMapping(path = "/authored", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<DocumentResponse> create(@AuthenticationPrincipal AuthenticatedUser principal,
			@PathVariable Long projectId, @Valid @RequestBody CreateAuthoredDocumentRequest request) {
		DocumentResponse created = this.authoredDocumentService.create(projectId, principal.getId(), request);
		return ResponseEntity.created(URI.create("/api/projects/" + projectId + "/documents/" + created.id()))
			.body(created);
	}

	@PostMapping(path = "/{documentId}/versions/authored", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<DocumentResponse> createVersion(@AuthenticationPrincipal AuthenticatedUser principal,
			@PathVariable Long projectId, @PathVariable Long documentId,
			@Valid @RequestBody CreateAuthoredVersionRequest request) {
		DocumentResponse updated = this.authoredDocumentService.createVersion(projectId, documentId,
				principal.getId(), request);
		return ResponseEntity.created(URI.create("/api/projects/" + projectId + "/documents/" + documentId))
			.body(updated);
	}

}
