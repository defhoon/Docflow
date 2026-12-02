package com.docflow.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.docflow.authoring.pdf.AuthoredPdfRenderer;
import com.docflow.authoring.pdf.AuthoredTextRejectedException;
import com.docflow.extraction.domain.ExtractionStatus;
import com.docflow.extraction.pdf.ExtractedText;
import com.docflow.extraction.pdf.PdfExtractionLimits;
import com.docflow.extraction.pdf.PdfExtractionOutcome;
import com.docflow.extraction.pdf.PdfTextExtractor;

/**
 * SPEC-21 PDF 생성 (AC-AUTH-05~08). 생성한 PDF를 PDFBox로 다시 열어 쪽 크기·글꼴 내장·텍스트를 확인하고, 기존 추출기(SPEC-10)로
 * 단어·좌표가 나오는지 확인한다.
 */
class AuthoredPdfRendererTest {

	private static AuthoredPdfRenderer renderer;

	@TempDir
	Path tempDir;

	@BeforeAll
	static void setUp() {
		renderer = new AuthoredPdfRenderer();
	}

	// AC-AUTH-05: A4, 텍스트 기반, 글꼴 부분 집합 내장, 메타데이터 제목
	@Test
	void rendersA4TextPdfWithEmbeddedSubsetFonts() throws IOException {
		byte[] pdf = renderer.render("주간 회의록 Weekly", "안녕하세요. DocFlow 직접 작성 테스트입니다.\n두 번째 줄 second line.");

		try (PDDocument document = Loader.loadPDF(pdf)) {
			assertThat(document.getNumberOfPages()).isEqualTo(1);
			PDRectangle box = document.getPage(0).getMediaBox();
			assertThat(box.getWidth()).isEqualTo(PDRectangle.A4.getWidth());
			assertThat(box.getHeight()).isEqualTo(PDRectangle.A4.getHeight());
			assertThat(document.getDocumentInformation().getTitle()).isEqualTo("주간 회의록 Weekly");
			PDPage page = document.getPage(0);
			for (var name : page.getResources().getFontNames()) {
				PDFont font = page.getResources().getFont(name);
				assertThat(font.isEmbedded()).isTrue();
				assertThat(font.getName()).matches("[A-Z]{6}\\+Pretendard-.*"); // 부분 집합 접두어
			}
			String text = new PDFTextStripper().getText(document);
			assertThat(text).contains("주간 회의록 Weekly")
				.contains("안녕하세요. DocFlow 직접 작성 테스트입니다.")
				.contains("두 번째 줄 second line.");
		}
	}

	// AC-AUTH-06: 긴 본문은 자동 줄바꿈·여러 쪽, 기존 추출기로 단어와 쪽 안의 좌표가 나온다
	@Test
	void wrapsLongBodyAcrossPagesAndKeepsWordsExtractable() throws IOException {
		String paragraph = "문서 협업 흐름에서 버전별 피드백을 남기고 최종 버전을 확정합니다. Version feedback workflow keeps history. ";
		StringBuilder body = new StringBuilder();
		for (int i = 1; i <= 60; i++) {
			body.append(i).append("번째 문단 ").append(paragraph.repeat(3)).append("\n\n");
		}
		byte[] pdf = renderer.render("긴 문서", body.toString());
		Path file = Files.write(this.tempDir.resolve("long.pdf"), pdf);

		PdfExtractionOutcome outcome = new PdfTextExtractor(
				new PdfExtractionLimits(300, 200_000, Duration.ofSeconds(30)))
			.extract(file);

		assertThat(outcome.status()).isEqualTo(ExtractionStatus.EXTRACTED);
		assertThat(outcome.pageCount()).isGreaterThan(3);
		ExtractedText text = outcome.text();
		String joined = text.words().stream().map(ExtractedText.Word::text).collect(Collectors.joining(" "));
		assertThat(joined).contains("60번째").contains("확정합니다.").contains("workflow");
		for (ExtractedText.Word word : text.words()) {
			ExtractedText.Page page = text.pages().get(word.page());
			float[] b = word.box(); // [x1, y1, x2, y2]
			assertThat(b).isNotNull();
			assertThat(b[0]).isGreaterThanOrEqualTo(0f).isLessThan(b[2]);
			assertThat(b[1]).isGreaterThanOrEqualTo(0f).isLessThan(b[3]);
			assertThat(b[2]).isLessThanOrEqualTo(page.width());
			assertThat(b[3]).isLessThanOrEqualTo(page.height());
		}
		// 모든 단어가 마지막 쪽까지 이어진다
		assertThat(text.words().get(text.words().size() - 1).page()).isEqualTo(outcome.pageCount() - 1); // 0부터 센다
	}

	// AC-AUTH-06: 한 줄보다 긴 단어(공백 없는 문자열)는 글자 단위로 나누되 내용을 잃지 않는다
	@Test
	void breaksVeryLongWordWithoutLosingCharacters() throws IOException {
		String longWord = "가나다라마바사아자차카타파하".repeat(20) + "ABCDEFGHIJ".repeat(30);
		byte[] pdf = renderer.render("긴 단어", longWord);

		try (PDDocument document = Loader.loadPDF(pdf)) {
			String text = new PDFTextStripper().getText(document);
			String withoutBreaks = text.replace("\r", "").replace("\n", "").replace("긴 단어", "");
			assertThat(withoutBreaks).isEqualTo(longWord);
		}
	}

	// AC-AUTH-07: 줄바꿈·빈 줄(문단)·들여쓰기 유지, 탭은 공백, 분해된 한글은 완성형으로
	@Test
	void keepsLineBreaksAndNormalizesWhitespace() throws IOException {
		String decomposed = "한글"; // "한글" (NFD)
		byte[] pdf = renderer.render("형식", "첫 줄\n\n셋째 줄\tTAB\n" + decomposed + "​끝");

		try (PDDocument document = Loader.loadPDF(pdf)) {
			List<String> lines = new PDFTextStripper().getText(document).lines().toList();
			assertThat(lines).containsSubsequence("형식", "첫 줄", "셋째 줄    TAB", "한글끝");
		}
	}

	// AC-AUTH-08: 글꼴에 없는 글자는 바꾸지 않고 거부하며 어떤 글자인지 알려 준다
	@Test
	void rejectsCharactersMissingFromFont() {
		assertThatThrownBy(() -> renderer.render("제목", "이모지 😀 포함"))
			.isInstanceOf(AuthoredTextRejectedException.class)
			.satisfies((ex) -> {
				AuthoredTextRejectedException rejected = (AuthoredTextRejectedException) ex;
				assertThat(rejected.field()).isEqualTo("body");
				assertThat(rejected.getMessage()).contains("U+1F600");
			});
		assertThatThrownBy(() -> renderer.render("제목 😀", "본문"))
			.isInstanceOf(AuthoredTextRejectedException.class)
			.extracting((ex) -> ((AuthoredTextRejectedException) ex).field())
			.isEqualTo("title");
	}

	// AC-AUTH-08: 쪽 수 상한, 보이지 않는 글자만 있는 본문
	@Test
	void rejectsTooManyPagesAndInvisibleOnlyBody() {
		String manyLines = "줄\n".repeat(AuthoredPdfRenderer.MAX_PAGES * 50);
		assertThatThrownBy(() -> renderer.render("제목", manyLines)).isInstanceOf(AuthoredTextRejectedException.class)
			.hasMessageContaining(AuthoredPdfRenderer.MAX_PAGES + "쪽");
		assertThatThrownBy(() -> renderer.render("제목", "​​"))
			.isInstanceOf(AuthoredTextRejectedException.class)
			.extracting((ex) -> ((AuthoredTextRejectedException) ex).field())
			.isEqualTo("body");
	}

	// 성능 참고: 최대 길이(50,000자) 본문도 생성된다 (상한 안에서 시간·크기 확인용)
	@Test
	void rendersMaximumLengthBody() throws IOException {
		String chunk = "가나다라 마바사 아자차카 타파하 ABC def 123. ";
		String body = chunk.repeat(50_000 / chunk.length());
		long started = System.nanoTime();
		byte[] pdf = renderer.render("최대 길이", body);
		long millis = (System.nanoTime() - started) / 1_000_000;

		try (PDDocument document = Loader.loadPDF(pdf)) {
			assertThat(document.getNumberOfPages()).isLessThanOrEqualTo(AuthoredPdfRenderer.MAX_PAGES);
		}
		assertThat(pdf.length).isLessThan(20 * 1024 * 1024);
		System.out.printf("max body: pages-checked, bytes=%d, millis=%d%n", pdf.length, millis);
	}

}
