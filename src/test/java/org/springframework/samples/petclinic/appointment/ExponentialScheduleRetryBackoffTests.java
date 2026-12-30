package org.springframework.samples.petclinic.appointment;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExponentialScheduleRetryBackoffTests {

	@Test
	void appliesExponentialWaitWithBoundedJitterWithoutRealSleeping() throws Exception {
		List<Long> delays = new ArrayList<>();
		var backoff = new ExponentialScheduleRetryBackoff(delays::add, bound -> bound - 1);
		backoff.pauseBeforeRetry(1);
		backoff.pauseBeforeRetry(2);
		assertThat(delays).containsExactly(30L, 50L);
	}

	@Test
	void supportsTheLowerJitterBoundary() throws Exception {
		List<Long> delays = new ArrayList<>();
		var backoff = new ExponentialScheduleRetryBackoff(delays::add, bound -> 0);
		backoff.pauseBeforeRetry(1);
		backoff.pauseBeforeRetry(2);
		assertThat(delays).containsExactly(20L, 40L);
	}

	@Test
	void neverWaitsAfterExhaustionOrForAnInvalidAttempt() {
		List<Long> delays = new ArrayList<>();
		var backoff = new ExponentialScheduleRetryBackoff(delays::add, bound -> 0);
		for (int attempt : new int[] { 0, 3, Integer.MAX_VALUE }) {
			assertThatThrownBy(() -> backoff.pauseBeforeRetry(attempt)).isInstanceOf(IllegalArgumentException.class);
		}
		assertThat(delays).isEmpty();
	}

	@Test
	void propagatesInterruptedWaitToTheCoordinator() {
		InterruptedException interruption = new InterruptedException("stop");
		var backoff = new ExponentialScheduleRetryBackoff(delay -> {
			throw interruption;
		}, bound -> 0);
		assertThatThrownBy(() -> backoff.pauseBeforeRetry(1)).isSameAs(interruption);
	}

}
