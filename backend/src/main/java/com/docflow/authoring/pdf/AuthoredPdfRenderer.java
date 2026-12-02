package com.docflow.authoring.pdf;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.fontbox.ttf.CmapLookup;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

/**
 * 직접 작성한 제목·본문을 텍스트 기반 A4 PDF로 만든다 (SPEC-21 §5, ADR-0013). Spring에 의존하지 않는 순수 컴포넌트다.
 * <ul>
 * <li>글꼴: 저장소에 포함한 Pretendard(OFL)를 {@link PDType0Font} 부분 집합으로 내장한다. ToUnicode가 함께 기록되어 PDF.js
 * 표시·텍스트 선택, PDFBox 텍스트·좌표 추출(비교·강조·AI)이 가능하다.</li>
 * <li>배치: 줄바꿈은 그대로 줄을 나누고, 빈 줄은 문단 간격으로 남긴다. 긴 줄은 공백 단위로 감싸고, 한 줄보다 긴 단어는 글자
 * 단위로 나눈다. 쪽이 차면 다음 쪽으로 넘긴다.</li>
 * <li>글꼴에 없는 글자는 바꾸거나 지우지 않고 {@link AuthoredTextRejectedException}으로 거부한다(내용 손실 방지).</li>
 * </ul>
 * 글꼴 파일은 클래스 로딩 시 한 번만 읽어 메모리에 두고, 문서마다 그 바이트로 새로 파싱한다(FontBox 객체는 스레드 안전이 보장되지
 * 않으므로 공유하지 않는다).
 */
public class AuthoredPdfRenderer {

	/** 쪽 수 상한. 빈 줄만 많은 본문 등으로 쪽이 과도하게 늘어나는 것을 막는다(텍스트 추출 상한 300쪽보다 작게). */
	public static final int MAX_PAGES = 100;

	static final String REGULAR_FONT = "fonts/pretendard/Pretendard-Regular.ttf";

	static final String TITLE_FONT = "fonts/pretendard/Pretendard-SemiBold.ttf";

	/** 오류 메시지에 보여 줄 지원하지 않는 글자 수 상한. */
	private static final int MAX_REPORTED_CHARACTERS = 10;

	private static final PDRectangle PAGE_SIZE = PDRectangle.A4;

	/** 여백 20mm. */
	private static final float MARGIN = 56.7f;

	private static final float TITLE_SIZE = 18f;

	private static final float TITLE_LEADING = TITLE_SIZE * 1.4f;

	private static final float BODY_SIZE = 11f;

	private static final float BODY_LEADING = BODY_SIZE * 1.6f;

	/** 제목과 본문 사이 간격(구분선 포함). */
	private static final float TITLE_GAP = 20f;

	private static final int TAB_WIDTH = 4;

	private final byte[] regularFont;

	private final byte[] titleFont;

	public AuthoredPdfRenderer() {
		this.regularFont = readResource(REGULAR_FONT);
		this.titleFont = readResource(TITLE_FONT);
	}

	/**
	 * PDF를 만든다.
	 * @param title 문서 제목(필수, 정규화 끝난 값)
	 * @param body 본문(필수, 정규화 끝난 값)
	 * @return PDF 바이트
	 * @throws AuthoredTextRejectedException 글꼴에 없는 글자가 있거나 쪽 수 상한을 넘을 때
	 */
	public byte[] render(String title, String body) {
		String normalizedTitle = normalizeLine(title);
		List<String> bodyLines = normalizeBody(body);
		if (bodyLines.stream().allMatch(String::isBlank)) {
			// 폭 없는 문자 등 보이지 않는 글자만 있는 본문
			throw new AuthoredTextRejectedException("body", "본문을 입력해 주세요.");
		}
		try (PDDocument document = new PDDocument();
				TrueTypeFont regularTtf = parse(this.regularFont);
				TrueTypeFont titleTtf = parse(this.titleFont)) {
			requireSupported("title", normalizedTitle, titleTtf);
			requireSupported("body", String.join("\n", bodyLines), regularTtf);

			PDType0Font regular = PDType0Font.load(document, regularTtf, true);
			PDType0Font semiBold = PDType0Font.load(document, titleTtf, true);
			float width = PAGE_SIZE.getWidth() - 2 * MARGIN;
			List<String> titleLines = wrap(normalizedTitle, new Measure(semiBold, TITLE_SIZE), width);
			List<String> lines = new ArrayList<>();
			Measure bodyMeasure = new Measure(regular, BODY_SIZE);
			for (String line : bodyLines) {
				lines.addAll(wrap(line, bodyMeasure, width));
			}
			requirePageLimit(titleLines.size(), lines.size());

			Writer writer = new Writer(document);
			for (String line : titleLines) {
				writer.line(semiBold, TITLE_SIZE, TITLE_LEADING, line);
			}
			writer.rule(TITLE_GAP);
			for (String line : lines) {
				writer.line(regular, BODY_SIZE, BODY_LEADING, line);
			}
			writer.close();

			PDDocumentInformation info = document.getDocumentInformation();
			info.setTitle(normalizedTitle);
			info.setCreator("DocFlow");
			info.setProducer("DocFlow (Apache PDFBox)");
			info.setCreationDate(Calendar.getInstance());
			document.getDocumentCatalog().setLanguage("ko");

			ByteArrayOutputStream out = new ByteArrayOutputStream();
			document.save(out);
			return out.toByteArray();
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Failed to render authored PDF", ex);
		}
	}

	/** 줄바꿈을 {@code \n}으로 통일하고 줄 단위로 나눈다. 각 줄은 {@link #normalizeLine(String)}을 거친다. */
	static List<String> normalizeBody(String body) {
		String unified = body.replace("\r\n", "\n").replace('\r', '\n');
		List<String> lines = new ArrayList<>();
		for (String line : unified.split("\n", -1)) {
			lines.add(normalizeLine(line));
		}
		return lines;
	}

	/**
	 * 한 줄을 정규화한다: NFC(분해된 한글 자모를 완성형으로), 탭 → 공백 4칸, 공백 구분자(NBSP 등) → 공백, 보이지 않는 서식
	 * 문자(폭 없는 공백·양방향 제어 등)와 제어 문자 제거. 줄 끝 공백은 지운다.
	 */
	static String normalizeLine(String line) {
		String nfc = Normalizer.normalize(line, Normalizer.Form.NFC);
		StringBuilder out = new StringBuilder(nfc.length());
		nfc.codePoints().forEach((cp) -> {
			int type = Character.getType(cp);
			if (cp == '\t') {
				out.append(" ".repeat(TAB_WIDTH));
			}
			else if (type == Character.SPACE_SEPARATOR) {
				out.append(' ');
			}
			else if (type == Character.CONTROL || type == Character.FORMAT || type == Character.LINE_SEPARATOR
					|| type == Character.PARAGRAPH_SEPARATOR) {
				// 표시되지 않는 문자는 제거한다.
			}
			else {
				out.appendCodePoint(cp);
			}
		});
		int end = out.length();
		while (end > 0 && out.charAt(end - 1) == ' ') {
			end--;
		}
		return out.substring(0, end);
	}

	/**
	 * 공백 단위로 감싼다. 줄 첫머리의 들여쓰기 공백은 유지하고, 줄을 넘길 때 경계의 공백은 버린다. 한 줄 폭보다 긴 단어는 글자
	 * 단위로 나눈다. 빈 줄은 빈 문자열 한 줄이 된다.
	 */
	static List<String> wrap(String line, Measure measure, float width) {
		List<String> result = new ArrayList<>();
		if (line.isEmpty()) {
			result.add("");
			return result;
		}
		StringBuilder current = new StringBuilder();
		float currentWidth = 0;
		int i = 0;
		int length = line.length();
		while (i < length) {
			// 다음 조각: 공백 묶음 또는 공백이 아닌 단어
			int start = i;
			boolean space = line.charAt(i) == ' ';
			while (i < length && (line.charAt(i) == ' ') == space) {
				i++;
			}
			String token = line.substring(start, i);
			float tokenWidth = measure.width(token);
			if (space) {
				if (current.isEmpty() && !result.isEmpty()) {
					continue; // 넘겨진 줄의 첫머리 공백은 버린다.
				}
				if (currentWidth + tokenWidth > width) {
					// 공백이 줄 끝을 넘으면 줄을 넘긴다(공백 자체는 버린다).
					result.add(current.toString());
					current.setLength(0);
					currentWidth = 0;
					continue;
				}
				current.append(token);
				currentWidth += tokenWidth;
				continue;
			}
			if (currentWidth + tokenWidth <= width) {
				current.append(token);
				currentWidth += tokenWidth;
				continue;
			}
			if (!current.isEmpty() && tokenWidth <= width) {
				result.add(stripTrailingSpaces(current));
				current.setLength(0);
				current.append(token);
				currentWidth = tokenWidth;
				continue;
			}
			// 한 줄보다 긴 단어: 남은 폭부터 글자 단위로 채운다.
			for (int offset = 0; offset < token.length();) {
				int cp = token.codePointAt(offset);
				String glyph = new String(Character.toChars(cp));
				float glyphWidth = measure.width(glyph);
				if (currentWidth + glyphWidth > width && !current.isEmpty()) {
					result.add(stripTrailingSpaces(current));
					current.setLength(0);
					currentWidth = 0;
				}
				current.append(glyph);
				currentWidth += glyphWidth;
				offset += Character.charCount(cp);
			}
		}
		if (!current.isEmpty() || result.isEmpty()) {
			result.add(stripTrailingSpaces(current));
		}
		return result;
	}

	private static String stripTrailingSpaces(StringBuilder text) {
		int end = text.length();
		while (end > 0 && text.charAt(end - 1) == ' ') {
			end--;
		}
		return text.substring(0, end);
	}

	private static void requireSupported(String field, String text, TrueTypeFont font) throws IOException {
		CmapLookup cmap = font.getUnicodeCmapLookup();
		Set<Integer> missing = new LinkedHashSet<>();
		text.codePoints().filter((cp) -> cp != '\n').forEach((cp) -> {
			if (cmap.getGlyphId(cp) == 0) {
				missing.add(cp);
			}
		});
		if (!missing.isEmpty()) {
			String shown = missing.stream()
				.limit(MAX_REPORTED_CHARACTERS)
				.map((cp) -> new String(Character.toChars(cp)) + String.format("(U+%04X)", cp))
				.collect(Collectors.joining(", "));
			String more = missing.size() > MAX_REPORTED_CHARACTERS ? " 외 " + (missing.size() - MAX_REPORTED_CHARACTERS) + "자"
					: "";
			throw new AuthoredTextRejectedException(field,
					"PDF로 만들 수 없는 글자가 있습니다: " + shown + more + ". 해당 글자를 지우거나 바꿔 주세요.");
		}
	}

	private static void requirePageLimit(int titleLines, int bodyLines) {
		float usable = PAGE_SIZE.getHeight() - 2 * MARGIN;
		float firstPageBody = usable - titleLines * TITLE_LEADING - TITLE_GAP;
		int perPage = (int) Math.floor(usable / BODY_LEADING);
		int onFirst = Math.max(0, (int) Math.floor(firstPageBody / BODY_LEADING));
		int remaining = Math.max(0, bodyLines - onFirst);
		int pages = 1 + (remaining + perPage - 1) / perPage;
		if (pages > MAX_PAGES) {
			throw new AuthoredTextRejectedException("body",
					"본문이 너무 깁니다. PDF " + MAX_PAGES + "쪽 이내가 되도록 줄여 주세요.");
		}
	}

	/**
	 * 글꼴을 파싱한다. GSUB(합자 등 글리프 치환)는 끈다: 완성형 한글·라틴 문자는 치환 없이 그릴 수 있고, 켜 두면 PDFBox가
	 * {@code showText}마다 치환 규칙을 다시 계산해 긴 본문에서 수 초가 걸린다(측정: 50,000자 약 8초). 글리프와 글자가 1:1로
	 * 대응하므로 텍스트 추출도 단순해진다.
	 */
	private static TrueTypeFont parse(byte[] font) throws IOException {
		TrueTypeFont ttf = new TTFParser().parse(new RandomAccessReadBuffer(font));
		ttf.setEnableGsub(false);
		return ttf;
	}

	private static byte[] readResource(String path) {
		try (InputStream in = AuthoredPdfRenderer.class.getClassLoader().getResourceAsStream(path)) {
			if (in == null) {
				throw new IllegalStateException("Font resource not found: " + path);
			}
			return in.readAllBytes();
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Failed to read font resource: " + path, ex);
		}
	}

	/** 글자 폭 측정(포인트). 같은 글자를 반복 측정하지 않도록 렌더링 한 번 동안 캐시한다. */
	static final class Measure {

		private final PDType0Font font;

		private final float size;

		private final Map<Integer, Float> cache = new HashMap<>();

		Measure(PDType0Font font, float size) {
			this.font = font;
			this.size = size;
		}

		float width(String text) {
			float total = 0;
			for (int i = 0; i < text.length();) {
				int cp = text.codePointAt(i);
				total += this.cache.computeIfAbsent(cp, this::measure);
				i += Character.charCount(cp);
			}
			return total;
		}

		private float measure(int cp) {
			try {
				return this.font.getStringWidth(new String(Character.toChars(cp))) / 1000f * this.size;
			}
			catch (IOException ex) {
				throw new UncheckedIOException(ex);
			}
		}

	}

	/** 위에서 아래로 줄을 쓰고, 쪽이 차면 새 쪽을 연다. */
	private static final class Writer {

		private final PDDocument document;

		private PDPageContentStream stream;

		private float y;

		Writer(PDDocument document) throws IOException {
			this.document = document;
			newPage();
		}

		void line(PDType0Font font, float size, float leading, String text) throws IOException {
			if (this.y - leading < MARGIN) {
				newPage();
			}
			this.y -= leading;
			if (!text.isEmpty()) {
				this.stream.beginText();
				this.stream.setFont(font, size);
				this.stream.newLineAtOffset(MARGIN, this.y + (leading - size) / 2);
				this.stream.showText(text);
				this.stream.endText();
			}
		}

		void rule(float gap) throws IOException {
			float lineY = this.y - gap / 2;
			this.stream.setStrokingColor(0.85f, 0.85f, 0.85f);
			this.stream.setLineWidth(0.5f);
			this.stream.moveTo(MARGIN, lineY);
			this.stream.lineTo(PAGE_SIZE.getWidth() - MARGIN, lineY);
			this.stream.stroke();
			this.y -= gap;
		}

		void close() throws IOException {
			this.stream.close();
		}

		private void newPage() throws IOException {
			if (this.stream != null) {
				this.stream.close();
			}
			PDPage page = new PDPage(PAGE_SIZE);
			this.document.addPage(page);
			this.stream = new PDPageContentStream(this.document, page);
			this.y = PAGE_SIZE.getHeight() - MARGIN;
		}

	}

}
