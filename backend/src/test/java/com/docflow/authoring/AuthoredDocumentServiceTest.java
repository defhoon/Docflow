package com.docflow.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.docflow.authoring.dto.CreateAuthoredDocumentRequest;
import com.docflow.authoring.dto.CreateAuthoredVersionRequest;
import com.docflow.authoring.pdf.AuthoredPdfRenderer;
import com.docflow.authoring.service.AuthoredDocumentService;
import com.docflow.authoring.service.AuthoredDocumentServiceAccess;
import com.docflow.document.service.DocumentService;
import com.docflow.document.service.DocumentVersionService;
import com.docflow.document.validation.DocumentFileName;
import com.docflow.global.error.BusinessException;
import com.docflow.global.error.ErrorCode;
import com.docflow.project.service.ProjectPermissionService;
import com.docflow.project.service.ProjectService;

/**
 * SPEC-21 서비스 단위 테스트: 파일명 정규화, 동시 생성 제한(503), 렌더링 실패(500), 사전 확인 실패 시 PDF를 만들지 않음.
 */
class AuthoredDocumentServiceTest {

	private final ProjectService projectService = mock(ProjectService.class);

	private final ProjectPermissionService permissionService = mock(ProjectPermissionService.class);

	private final DocumentService documentService = mock(DocumentService.class);

	private final DocumentVersionService versionService = mock(DocumentVersionService.class);

	private final AuthoredPdfRenderer renderer = mock(AuthoredPdfRenderer.class);

	private AuthoredDocumentService service(int maxConcurrent, long timeoutMillis) {
		return new AuthoredDocumentService(this.projectService, this.permissionService, this.documentService,
				this.versionService, this.renderer, maxConcurrent, timeoutMillis);
	}

	@ParameterizedTest
	@CsvSource(delimiterString = "=>", value = { "주간 회의록=>주간 회의록.pdf",
			"a/b\\c:d*e?f\"g<h>i|j=>a_b_c_d_e_f_g_h_i_j.pdf", "'  여러   공백\t제목  '=>여러 공백 제목.pdf",
			"끝에 점...=>끝에 점.pdf", "...=>document.pdf", "..=>document.pdf",
			"\u200B\u200B=>document.pdf" })
	void buildsSafeFileNameFromTitle(String title, String expected) {
		String fileName = AuthoredDocumentServiceAccess.fileName(title);
		assertThat(fileName).isEqualTo(expected);
		assertThat(DocumentFileName.of(fileName).value()).isEqualTo(expected); // 기존 파일명 검증 통과
	}

	@Test
	void truncatesLongTitleForFileName() {
		String fileName = AuthoredDocumentServiceAccess.fileName("가".repeat(200));
		assertThat(fileName).isEqualTo("가".repeat(100) + ".pdf");
		assertThat(DocumentFileName.of(fileName).value()).hasSizeLessThanOrEqualTo(DocumentFileName.MAX_LENGTH);
	}

	// 동시 생성 수를 넘으면 503 DOCUMENT_GENERATION_BUSY, 저장 경로로 넘어가지 않는다
	@Test
	void rejectsWhenConcurrentGenerationLimitIsReached() throws Exception {
		CountDownLatch rendering = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		when(this.renderer.render(anyString(), anyString())).thenAnswer((invocation) -> {
			rendering.countDown();
			release.await(5, TimeUnit.SECONDS);
			return new byte[] { 1 };
		});
		AuthoredDocumentService service = service(1, 0);
		CreateAuthoredDocumentRequest request = new CreateAuthoredDocumentRequest("제목", "본문", null, null);
		ExecutorService executor = Executors.newSingleThreadExecutor();
		try {
			executor.submit(() -> service.create(1L, 1L, request));
			assertThat(rendering.await(5, TimeUnit.SECONDS)).isTrue();

			assertThatThrownBy(() -> service.create(1L, 1L, request)).isInstanceOf(BusinessException.class)
				.extracting((ex) -> ((BusinessException) ex).errorCode())
				.isEqualTo(ErrorCode.DOCUMENT_GENERATION_BUSY);
		}
		finally {
			release.countDown();
			executor.shutdown();
			executor.awaitTermination(5, TimeUnit.SECONDS);
		}
		verify(this.documentService, org.mockito.Mockito.times(1)).create(any(), any(), any());
	}

	// 렌더링 I/O 실패는 500 DOCUMENT_GENERATION_FAILED이고 저장하지 않는다
	@Test
	void mapsRenderingFailureToGenerationFailed() {
		when(this.renderer.render(anyString(), anyString()))
			.thenThrow(new UncheckedIOException(new IOException("boom")));

		assertThatThrownBy(() -> service(2, 0).create(1L, 1L,
				new CreateAuthoredDocumentRequest("제목", "본문", null, null)))
			.isInstanceOf(BusinessException.class)
			.extracting((ex) -> ((BusinessException) ex).errorCode())
			.isEqualTo(ErrorCode.DOCUMENT_GENERATION_FAILED);
		verify(this.documentService, never()).create(any(), any(), any());
	}

	// 사전 확인(권한·상태)에 실패하면 PDF를 만들지 않는다
	@Test
	void doesNotRenderWhenPrecheckFails() {
		when(this.versionService.precheckNewVersion(1L, 2L, 3L))
			.thenThrow(new BusinessException(ErrorCode.DOCUMENT_STATUS_CONFLICT));

		assertThatThrownBy(
				() -> service(2, 0).createVersion(1L, 2L, 3L, new CreateAuthoredVersionRequest("본문", null)))
			.isInstanceOf(BusinessException.class);
		verify(this.renderer, never()).render(anyString(), anyString());
	}

}
