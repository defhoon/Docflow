package com.docflow.authoring.service;

/** 테스트에서 패키지 전용 파일명 규칙에 접근한다. */
public final class AuthoredDocumentServiceAccess {

	private AuthoredDocumentServiceAccess() {
	}

	public static String fileName(String title) {
		return AuthoredDocumentService.fileName(title);
	}

}
