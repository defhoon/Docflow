package com.docflow.analysis.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;

/**
 * #82: 실제 API 호출 없이 요청 본문 형식을 검증한다. 현재 모델(Claude Sonnet 5.5 등)이 400으로 거부하는 형식(thinking 비활성화,
 * temperature, 강제 tool_choice)을 보내지 않고, 구조화 출력·사고 깊이·거부 대체를 지정하는지 확인한다.
 */
class AnthropicLlmClientParamsTest {

	private static final LlmRequest REQUEST = new LlmRequest("claude-sonnet-5-5", "system", "user",
			Map.of("type", "object", "properties", Map.of(), "additionalProperties", false), 16_000);

	@Test
	void buildsStructuredOutputWithEffortAndNoRejectedFields() {
		MessageCreateParams params = AnthropicLlmClient.buildParams(REQUEST, true, "medium");

		assertThat(params.model().asString()).isEqualTo("claude-sonnet-5-5");
		assertThat(params.maxTokens()).isEqualTo(16_000);
		OutputConfig output = params.outputConfig().orElseThrow();
		assertThat(output.effort()).contains(OutputConfig.Effort.MEDIUM);
		assertThat(output.format()).isPresent();
		assertThat(params.thinking()).isEmpty();
		// temperature는 SDK(3.8.0)에서 이미 제거되어 보낼 수 없다.
		assertThat(params.toolChoice()).isEmpty();
		assertThat(params._additionalBodyProperties()).containsEntry("fallbacks", JsonValue.from("default"));
		assertThat(params._headers().values("anthropic-beta")).isEqualTo(List.of(AnthropicLlmClient.FALLBACK_BETA));
	}

	@Test
	void omitsRefusalFallbackWhenDisabled() {
		// Claude Haiku 5.5 등 서버 측 대체를 지원하지 않는 모델로 바꿀 때 DOCFLOW_AI_REFUSAL_FALLBACK=false로 끈다.
		MessageCreateParams params = AnthropicLlmClient.buildParams(REQUEST, false, "low");

		assertThat(params._additionalBodyProperties()).doesNotContainKey("fallbacks");
		assertThat(params._headers().values("anthropic-beta")).isEmpty();
		assertThat(params.outputConfig().orElseThrow().effort()).contains(OutputConfig.Effort.LOW);
	}

}
