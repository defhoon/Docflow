package com.docflow.authoring.pdf;

/**
 * 직접 작성한 내용을 PDF로 만들 수 없다(글꼴에 없는 글자, 쪽 수 상한 초과). {@code 400 VALIDATION_FAILED}와
 * {@code fieldErrors[field]}로 응답한다 (SPEC-21 §6). 메시지는 사용자에게 보여 줄 문구다.
 */
public class AuthoredTextRejectedException extends RuntimeException {

	private final String field;

	public AuthoredTextRejectedException(String field, String message) {
		super(message);
		this.field = field;
	}

	public String field() {
		return this.field;
	}

}
