package com.docflow.authoring.service;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;

import org.springframework.web.multipart.MultipartFile;

/**
 * 서버가 만든 PDF를 기존 업로드 경로(검증·저장·트랜잭션·보상·활동 이력)에 그대로 넘기기 위한 메모리 파일 (SPEC-21 결정 B3).
 * 크기는 렌더러의 쪽 수 상한으로 제한된다.
 */
final class GeneratedPdfFile implements MultipartFile {

	private final String originalFilename;

	private final byte[] content;

	GeneratedPdfFile(String originalFilename, byte[] content) {
		this.originalFilename = originalFilename;
		this.content = content;
	}

	@Override
	public String getName() {
		return "file";
	}

	@Override
	public String getOriginalFilename() {
		return this.originalFilename;
	}

	@Override
	public String getContentType() {
		return "application/pdf";
	}

	@Override
	public boolean isEmpty() {
		return this.content.length == 0;
	}

	@Override
	public long getSize() {
		return this.content.length;
	}

	@Override
	public byte[] getBytes() {
		return this.content.clone();
	}

	@Override
	public InputStream getInputStream() {
		return new ByteArrayInputStream(this.content);
	}

	@Override
	public void transferTo(File dest) throws IOException {
		Files.write(dest.toPath(), this.content);
	}

}
