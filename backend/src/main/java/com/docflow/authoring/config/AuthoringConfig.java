package com.docflow.authoring.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.docflow.authoring.pdf.AuthoredPdfRenderer;

/** 직접 작성 PDF 렌더러 등록 (SPEC-21). 글꼴은 시작 시 한 번 읽는다. */
@Configuration(proxyBeanMethods = false)
public class AuthoringConfig {

	@Bean
	AuthoredPdfRenderer authoredPdfRenderer() {
		return new AuthoredPdfRenderer();
	}

}
