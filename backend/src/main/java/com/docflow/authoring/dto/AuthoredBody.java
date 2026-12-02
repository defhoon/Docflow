package com.docflow.authoring.dto;

/**
 * 본문 정규화 (SPEC-21 §5.1). 줄바꿈을 {@code \n}으로 통일하고, 앞쪽의 빈 줄과 끝쪽의 공백·빈 줄만 지운다. 첫 줄의 들여쓰기와
 * 본문 안의 빈 줄(문단 구분)은 유지한다.
 */
final class AuthoredBody {

	private AuthoredBody() {
	}

	static String normalize(String body) {
		if (body == null) {
			return null;
		}
		String unified = body.replace("\r\n", "\n").replace('\r', '\n');
		int start = 0;
		// 앞쪽의 공백뿐인 줄을 건너뛴다.
		for (int i = 0; i < unified.length(); i++) {
			char c = unified.charAt(i);
			if (c == '\n') {
				start = i + 1;
			}
			else if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)) {
				break;
			}
		}
		int end = unified.length();
		while (end > start && (Character.isWhitespace(unified.charAt(end - 1)) || Character.isSpaceChar(unified.charAt(end - 1)))) {
			end--;
		}
		return unified.substring(start, end);
	}

}
