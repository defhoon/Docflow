package com.docflow.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.docflow.analysis.repository.AnalysisRepository;
import com.docflow.analysis.service.AiProperties;
import com.docflow.analysis.service.AnalysisBudget;

/** #82: 초기 운영 상한(프로젝트 하루 20회, 전체 하루 50회, 월 5 USD)으로 호출 전에 막는지 확인한다. */
class AnalysisBudgetTest {

	private final AnalysisRepository repository = mock(AnalysisRepository.class);

	private AnalysisBudget budget;

	@BeforeEach
	void setUp() {
		AiProperties defaults = new AiProperties(true, "sk-test", null, null, null, null, null, null, null, null, null,
				null, null, null, null, null, null);
		this.budget = new AnalysisBudget(this.repository, defaults);
		when(this.repository.projectCallsSince(eq(1L), any())).thenReturn(0L);
		when(this.repository.globalCallsSince(any())).thenReturn(0L);
		when(this.repository.globalCostMicrosSince(any())).thenReturn(0L);
	}

	@Test
	void allowsWithinLimits() {
		assertThat(this.budget.allows(1L, 1, 100_000)).isTrue();
	}

	@Test
	void stopsAtProjectDailyLimit() {
		when(this.repository.projectCallsSince(eq(1L), any())).thenReturn(20L);
		assertThat(this.budget.allows(1L, 1, 0)).isFalse();
	}

	@Test
	void stopsAtGlobalDailyLimitEvenForAnotherProject() {
		when(this.repository.globalCallsSince(any())).thenReturn(49L);
		assertThat(this.budget.allows(1L, 1, 0)).isTrue();
		assertThat(this.budget.allows(1L, 2, 0)).isFalse();
	}

	@Test
	void stopsWhenEstimatedCostWouldExceedMonthlyBudget() {
		when(this.repository.globalCostMicrosSince(any())).thenReturn(4_900_000L);
		assertThat(this.budget.allows(1L, 1, 100_000)).isTrue();
		assertThat(this.budget.allows(1L, 1, 100_001)).isFalse();
	}

}
