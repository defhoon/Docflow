package com.docflow.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.docflow.analysis.service.AiProperties;

/** #82: 초기 운영 기본값, 사고 깊이 검증, API 키 비노출. */
class AiPropertiesTest {

	private static AiProperties props(Boolean enabled, String apiKey, String effort) {
		return new AiProperties(enabled, apiKey, null, null, null, null, null, null, null, null, null, null, null, null,
				null, null, effort);
	}

	@Test
	void defaultsMatchInitialOperatingLimits() {
		AiProperties properties = props(null, null, null);

		assertThat(properties.enabled()).isFalse();
		assertThat(properties.available()).isFalse();
		assertThat(properties.model()).isEqualTo("claude-sonnet-5-5");
		assertThat(properties.effort()).isEqualTo("medium");
		assertThat(properties.projectDailyCalls()).isEqualTo(20);
		assertThat(properties.globalDailyCalls()).isEqualTo(50);
		assertThat(properties.monthlyBudgetMicros()).isEqualTo(5_000_000L);
		// Claude Sonnet 5.5 단가($2 / $10 per MTok): 입력 100만 + 출력 10만 토큰 = 3 USD
		assertThat(properties.costMicros(1_000_000, 100_000)).isEqualTo(3_000_000L);
	}

	@Test
	void requiresServiceSwitchAndKey() {
		assertThat(props(true, null, null).available()).isFalse();
		assertThat(props(false, "sk-test", null).available()).isFalse();
		assertThat(props(true, " sk-test ", null).available()).isTrue();
	}

	@Test
	void normalizesAndValidatesEffort() {
		assertThat(props(null, null, " LOW ").effort()).isEqualTo("low");
		assertThatThrownBy(() -> props(null, null, "fastest")).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void neverPrintsApiKey() {
		assertThat(props(true, "sk-ant-secret-value", null).toString()).doesNotContain("sk-ant-secret-value").contains("***");
	}

}
