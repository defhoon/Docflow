package com.docflow.authoring.service;

import java.io.UncheckedIOException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.docflow.authoring.dto.CreateAuthoredDocumentRequest;
import com.docflow.authoring.dto.CreateAuthoredVersionRequest;
import com.docflow.authoring.pdf.AuthoredPdfRenderer;
import com.docflow.document.dto.CreateDocumentRequest;
import com.docflow.document.dto.DocumentResponse;
import com.docflow.document.service.DocumentService;
import com.docflow.document.service.DocumentVersionService;
import com.docflow.global.error.BusinessException;
import com.docflow.global.error.ErrorCode;
import com.docflow.project.domain.Project;
import com.docflow.project.service.ProjectPermissionService;
import com.docflow.project.service.ProjectService;

/**
 * 직접 작성 → PDF 생성 → 기존 문서·버전 등록 (SPEC-21 §7).
 * <ol>
 * <li>사전 확인: 접근(404)·권한(403)·문서 ACTIVE(409). PDF를 만들기 전에 빠르게 실패한다.</li>
 * <li>PDF 생성: 동시 생성 수를 제한한다(초과하면 503 {@code DOCUMENT_GENERATION_BUSY}).</li>
 * <li>등록: 만든 PDF를 업로드 파일처럼 {@link DocumentService}·{@link DocumentVersionService}에 넘긴다. 권한·상태 재검증, 파일
 * 검증·저장, 트랜잭션, 실패 시 파일 보상, 활동 이력은 기존 경로 그대로다.</li>
 * </ol>
 * 이 서비스에는 트랜잭션을 두지 않는다(파일 저장 후 DB 트랜잭션을 시작하는 기존 규칙, SPEC-03 §7.2). 본문은 로그에 남기지 않는다.
 */
@Service
public class AuthoredDocumentService {

	private static final Logger log = LoggerFactory.getLogger(AuthoredDocumentService.class);

	/** 저장 파일명의 제목 부분 최대 길이(코드 포인트). 확장자를 더해도 파일명 상한 255자 안에 든다. */
	static final int MAX_FILENAME_STEM = 100;

	static final String FALLBACK_FILENAME_STEM = "document";

	private final ProjectService projectService;

	private final ProjectPermissionService projectPermissionService;

	private final DocumentService documentService;

	private final DocumentVersionService documentVersionService;

	private final AuthoredPdfRenderer renderer;

	private final Semaphore permits;

	private final long acquireTimeoutMillis;

	public AuthoredDocumentService(ProjectService projectService, ProjectPermissionService projectPermissionService,
			DocumentService documentService, DocumentVersionService documentVersionService,
			AuthoredPdfRenderer renderer, @Value("${docflow.authoring.max-concurrent:2}") int maxConcurrent,
			@Value("${docflow.authoring.acquire-timeout-ms:3000}") long acquireTimeoutMillis) {
		if (maxConcurrent < 1 || acquireTimeoutMillis < 0) {
			throw new IllegalArgumentException("docflow.authoring.max-concurrent must be >= 1 and timeout >= 0");
		}
		this.projectService = projectService;
		this.projectPermissionService = projectPermissionService;
		this.documentService = documentService;
		this.documentVersionService = documentVersionService;
		this.renderer = renderer;
		this.permits = new Semaphore(maxConcurrent);
		this.acquireTimeoutMillis = acquireTimeoutMillis;
	}

	public DocumentResponse create(Long projectId, Long sessionUserId, CreateAuthoredDocumentRequest request) {
		Project project = this.projectService.getAccessibleProject(projectId, sessionUserId);
		this.projectPermissionService.requireDocumentCreator(project, sessionUserId);

		byte[] pdf = render(request.title(), request.body());
		GeneratedPdfFile file = new GeneratedPdfFile(fileName(request.title()), pdf);
		DocumentResponse response = this.documentService.create(projectId, sessionUserId,
				new CreateDocumentRequest(request.title(), request.description(), request.versionNote(), file));
		log.info("Authored document created: projectId={}, documentId={}, pdfBytes={}", projectId, response.id(),
				pdf.length);
		return response;
	}

	public DocumentResponse createVersion(Long projectId, Long documentId, Long sessionUserId,
			CreateAuthoredVersionRequest request) {
		String title = this.documentVersionService.precheckNewVersion(projectId, documentId, sessionUserId);

		byte[] pdf = render(title, request.body());
		GeneratedPdfFile file = new GeneratedPdfFile(fileName(title), pdf);
		DocumentResponse response = this.documentVersionService.create(projectId, documentId, sessionUserId, file,
				request.versionNote());
		log.info("Authored version created: projectId={}, documentId={}, versionNumber={}, pdfBytes={}", projectId,
				documentId, response.latestVersion().versionNumber(), pdf.length);
		return response;
	}

	private byte[] render(String title, String body) {
		boolean acquired;
		try {
			acquired = this.permits.tryAcquire(this.acquireTimeoutMillis, TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new BusinessException(ErrorCode.DOCUMENT_GENERATION_BUSY);
		}
		if (!acquired) {
			throw new BusinessException(ErrorCode.DOCUMENT_GENERATION_BUSY);
		}
		try {
			return this.renderer.render(title, body);
		}
		catch (UncheckedIOException ex) {
			log.error("Authored PDF rendering failed", ex);
			throw new BusinessException(ErrorCode.DOCUMENT_GENERATION_FAILED);
		}
		finally {
			this.permits.release();
		}
	}

	/**
	 * 제목으로 저장용 파일명을 만든다. 경로·예약 문자({@code \ / : * ? " < > |})와 표시되지 않는 문자를 {@code _}·공백으로
	 * 바꾸고, 공백을 하나로 줄이고, {@value #MAX_FILENAME_STEM}자로 자른 뒤 {@code .pdf}를 붙인다. 남는 글자가 없으면
	 * {@value #FALLBACK_FILENAME_STEM}을 쓴다. 최종 검증은 기존 {@code DocumentFileName.of}가 한다.
	 */
	static String fileName(String title) {
		StringBuilder stem = new StringBuilder();
		boolean lastSpace = false;
		int count = 0;
		for (int i = 0; i < title.length() && count < MAX_FILENAME_STEM;) {
			int cp = title.codePointAt(i);
			i += Character.charCount(cp);
			int type = Character.getType(cp);
			boolean invisible = type == Character.CONTROL || type == Character.FORMAT
					|| type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR;
			if (Character.isWhitespace(cp) || Character.isSpaceChar(cp) || invisible) {
				if (!lastSpace && !stem.isEmpty()) {
					stem.append(' ');
					count++;
				}
				lastSpace = true;
				continue;
			}
			stem.appendCodePoint("\\/:*?\"<>|".indexOf(cp) >= 0 ? '_' : cp);
			lastSpace = false;
			count++;
		}
		String value = stem.toString().strip();
		// 점으로만 끝나는 이름은 일부 OS에서 문제가 되므로 끝의 점을 지운다.
		while (value.endsWith(".")) {
			value = value.substring(0, value.length() - 1).strip();
		}
		return (value.isEmpty() ? FALLBACK_FILENAME_STEM : value) + ".pdf";
	}

}
