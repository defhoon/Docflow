package com.docflow.authoring;

import static com.docflow.document.DocumentTestSupport.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.handler;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.docflow.authoring.controller.AuthoredDocumentController;
import com.docflow.document.DocumentApiHelper;
import com.docflow.document.DocumentTestFiles;
import com.docflow.document.DocumentTestSupport;
import com.docflow.user.domain.User;
import com.docflow.user.service.UserAccountService;
import tools.jackson.databind.json.JsonMapper;

/**
 * SPEC-21 직접 작성 API 통합 테스트 (실제 PostgreSQL, 보안 설정 활성, MockMvc). 생성된 PDF는 기존 업로드와 같은 경로로
 * 저장되므로 다운로드 API로 받아 내용을 확인한다.
 */
@DirtiesContext
@SpringBootTest
@AutoConfigureMockMvc
class AuthoredDocumentApiIntegrationTest {

	private static final String PASSWORD = "Correct-Horse-Battery-9";

	@DynamicPropertySource
	static void storage(DynamicPropertyRegistry registry) {
		DocumentTestSupport.registerStorage(registry);
	}

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private UserAccountService userAccountService;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	private final JsonMapper jsonMapper = JsonMapper.builder().build();

	private DocumentApiHelper api;

	private User owner;

	private User member;

	private User outsider;

	private Long projectId;

	@BeforeEach
	void setUp() {
		cleanUp();
		this.api = new DocumentApiHelper(this.mockMvc, this.jdbcTemplate);
		this.owner = this.userAccountService.createUser("owner@test.local", PASSWORD, "Owner");
		this.member = this.userAccountService.createUser("member@test.local", PASSWORD, "Member");
		this.outsider = this.userAccountService.createUser("outsider@test.local", PASSWORD, "Outsider");
		this.projectId = this.api.createProject(this.owner, "P1");
		this.api.addMember(this.projectId, this.member);
	}

	@AfterEach
	void cleanUp() {
		DocumentTestSupport.cleanDatabase(this.jdbcTemplate);
		DocumentTestSupport.cleanStorage();
	}

	// AC-AUTH-01: 구성원이 직접 작성으로 등록하면 PDF v1이 생기고 응답은 파일 업로드 등록과 같다
	@Test
	void memberCreatesAuthoredDocumentAsPdfVersionOne() throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("title", "  주간 회의록: 1/2주차?  ");
		body.put("body", "\n\n  들여쓴 첫 줄\n\n둘째 문단 English text.\n\n");
		body.put("description", "회의 기록");
		body.put("versionNote", "초안");

		String location = createAuthored(this.member, body).andExpect(status().isCreated())
			.andExpect(handler().handlerType(AuthoredDocumentController.class))
			.andExpect(jsonPath("$.title").value("주간 회의록: 1/2주차?"))
			.andExpect(jsonPath("$.description").value("회의 기록"))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.createdBy.id").value(this.member.getId()))
			.andExpect(jsonPath("$.latestVersion.versionNumber").value(1))
			.andExpect(jsonPath("$.latestVersion.originalFilename").value("주간 회의록_ 1_2주차_.pdf"))
			.andExpect(jsonPath("$.latestVersion.versionNote").value("초안"))
			.andReturn()
			.getResponse()
			.getHeader("Location");
		Long documentId = Long.valueOf(location.substring(location.lastIndexOf('/') + 1));

		Map<String, Object> version = this.jdbcTemplate.queryForMap(
				"SELECT content_type, original_filename, storage_key FROM document_versions WHERE document_id = ?",
				documentId);
		assertThat(version.get("content_type")).isEqualTo("application/pdf");
		assertThat(DocumentTestSupport.storedFiles()).containsExactly((String) version.get("storage_key"));
		assertThat(this.jdbcTemplate.queryForObject(
				"SELECT action FROM audit_logs WHERE document_id = ?", String.class, documentId))
			.isEqualTo("DOCUMENT_CREATED");

		String text = downloadText(documentId, 1);
		assertThat(text).contains("주간 회의록: 1/2주차?").contains("  들여쓴 첫 줄").contains("둘째 문단 English text.");
	}

	// AC-AUTH-02: 업로드 v1 → 직접 작성 v2 → 업로드 v3 → 직접 작성 v4 (네 가지 조합). 직접 작성 PDF 제목은 문서 제목
	@Test
	void mixesUploadedAndAuthoredVersionsInAnyOrder() throws Exception {
		Long documentId = this.api.createDocument(this.owner, this.projectId); // 업로드 v1 (제목 "문서")

		createAuthoredVersion(this.member, documentId, Map.of("body", "둘째 버전 본문", "versionNote", "직접 작성"))
			.andExpect(status().isCreated())
			.andExpect(header().string("Location", DocumentApiHelper.documentUrl(this.projectId, documentId)))
			.andExpect(jsonPath("$.latestVersion.versionNumber").value(2))
			.andExpect(jsonPath("$.latestVersion.originalFilename").value("문서.pdf"))
			.andExpect(jsonPath("$.latestVersion.versionNote").value("직접 작성"));
		this.api.uploadVersion(this.member, this.projectId, documentId).andExpect(status().isCreated())
			.andExpect(jsonPath("$.latestVersion.versionNumber").value(3));
		createAuthoredVersion(this.owner, documentId, Map.of("body", "넷째 버전"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.latestVersion.versionNumber").value(4))
			.andExpect(jsonPath("$.latestVersion.versionNote").doesNotExist());

		assertThat(downloadText(documentId, 2)).contains("문서").contains("둘째 버전 본문");
		assertThat(downloadText(documentId, 4)).contains("넷째 버전");
		assertThat(DocumentTestSupport.storedFiles()).hasSize(4);
	}

	// AC-AUTH-03: 비구성원 404, 미인증 401, CSRF 없음 403. 파일이 남지 않는다
	@Test
	void rejectsOutsiderUnauthenticatedAndMissingCsrf() throws Exception {
		Map<String, Object> body = Map.of("title", "제목", "body", "본문");
		createAuthored(this.outsider, body).andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("PROJECT_NOT_FOUND"));
		this.mockMvc
			.perform(post(authoredUrl()).contentType(MediaType.APPLICATION_JSON)
				.content(this.jsonMapper.writeValueAsString(body))
				.with(csrf()))
			.andExpect(status().isUnauthorized());
		this.mockMvc
			.perform(post(authoredUrl()).contentType(MediaType.APPLICATION_JSON)
				.content(this.jsonMapper.writeValueAsString(body))
				.with(as(this.member)))
			.andExpect(status().isForbidden());

		Long documentId = this.api.createDocument(this.owner, this.projectId);
		createAuthoredVersion(this.outsider, documentId, Map.of("body", "본문")).andExpect(status().isNotFound());
		assertThat(DocumentTestSupport.storedFiles()).hasSize(1);
		assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM documents", Integer.class)).isEqualTo(1);
	}

	// AC-AUTH-04: FINALIZED 문서에는 직접 작성 버전도 등록할 수 없다(409, 파일·버전 변화 없음)
	@Test
	void rejectsAuthoredVersionOnFinalizedDocument() throws Exception {
		Long documentId = this.api.createDocument(this.owner, this.projectId);
		DocumentTestSupport.finalizeDirectly(this.jdbcTemplate, documentId);

		createAuthoredVersion(this.owner, documentId, Map.of("body", "확정 후 시도")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("DOCUMENT_STATUS_CONFLICT"));
		createAuthoredVersion(this.owner, 999_999L, Map.of("body", "없는 문서")).andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("DOCUMENT_NOT_FOUND"));

		assertThat(DocumentTestSupport.storedFiles()).hasSize(1);
		assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM document_versions", Integer.class))
			.isEqualTo(1);
	}

	// AC-AUTH-08: 입력 검증(빈 본문·공백 본문·길이·제어 문자·지원하지 않는 글자)은 400 + 필드 오류이고 문서·파일이 생기지 않는다
	@Test
	void rejectsInvalidInputWithoutCreatingAnything() throws Exception {
		createAuthored(this.member, Map.of("title", "제목", "body", " \n\t \n")).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.fieldErrors[0].field").value("body"));
		createAuthored(this.member, Map.of("title", "   ", "body", "본문")).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.fieldErrors[0].field").value("title"));
		createAuthored(this.member, Map.of("title", "제목", "body", "가".repeat(50_001)))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.fieldErrors[0].field").value("body"));
		createAuthored(this.member, Map.of("title", "제목", "body", "제어\u0007문자")).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.fieldErrors[0].field").value("body"));
		createAuthored(this.member, Map.of("title", "제목", "body", "이모지 😀"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.fieldErrors[0].field").value("body"))
			.andExpect(jsonPath("$.fieldErrors[0].message").value(org.hamcrest.Matchers.containsString("U+1F600")));
		createAuthored(this.member, Map.of("title", "제목")).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.fieldErrors[0].field").value("body"));

		assertThat(DocumentTestSupport.storedFiles()).isEmpty();
		assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM documents", Integer.class)).isZero();
	}

	// 형식: JSON만 받는다 (multipart로 보내면 415)
	@Test
	void acceptsJsonOnly() throws Exception {
		this.mockMvc
			.perform(multipart(authoredUrl()).file(new MockMultipartFile("file", "a.pdf", "application/pdf",
					DocumentTestFiles.pdf()))
				.param("title", "제목")
				.param("body", "본문")
				.with(as(this.member))
				.with(csrf()))
			.andExpect(status().isUnsupportedMediaType());
	}

	private String authoredUrl() {
		return "/api/projects/" + this.projectId + "/documents/authored";
	}

	private ResultActions createAuthored(User user, Map<String, Object> body) throws Exception {
		return this.mockMvc.perform(post(authoredUrl()).contentType(MediaType.APPLICATION_JSON)
			.content(this.jsonMapper.writeValueAsString(body))
			.with(as(user))
			.with(csrf()));
	}

	private ResultActions createAuthoredVersion(User user, Long documentId, Map<String, Object> body)
			throws Exception {
		return this.mockMvc
			.perform(post(DocumentApiHelper.documentUrl(this.projectId, documentId) + "/versions/authored")
				.contentType(MediaType.APPLICATION_JSON)
				.content(this.jsonMapper.writeValueAsString(body))
				.with(as(user))
				.with(csrf()));
	}

	private String downloadText(Long documentId, int versionNumber) throws Exception {
		byte[] pdf = this.mockMvc
			.perform(get(DocumentApiHelper.documentUrl(this.projectId, documentId) + "/versions/" + versionNumber
					+ "/download")
				.with(as(this.owner)))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsByteArray();
		try (PDDocument document = Loader.loadPDF(pdf)) {
			return new PDFTextStripper().getText(document);
		}
	}

}
