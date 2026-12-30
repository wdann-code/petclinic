package org.springframework.samples.petclinic.appointment;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongUnaryOperator;

import org.springframework.stereotype.Component;

/**
 * Two bounded waits: 20-30ms then 40-50ms. Initial teaching parameters, not performance
 * tuning results.
 */
@Component
class ExponentialScheduleRetryBackoff implements ScheduleRetryBackoff {

	@FunctionalInterface
	interface Sleeper {

		void sleep(long millis) throws InterruptedException;

	}

	private final Sleeper sleeper;

	private final LongUnaryOperator jitter;

	ExponentialScheduleRetryBackoff() {
		this(Thread::sleep, bound -> ThreadLocalRandom.current().nextLong(bound));
	}

	ExponentialScheduleRetryBackoff(Sleeper sleeper, LongUnaryOperator jitter) {
		this.sleeper = sleeper;
		this.jitter = jitter;
	}

	@Override
	public void pauseBeforeRetry(int failedAttempt) throws InterruptedException {
		if (failedAttempt < 1 || failedAttempt > 2) {
			throw new IllegalArgumentException("Only failed attempts 1 and 2 may be followed by a retry");
		}
		long baseMillis = 20L << (failedAttempt - 1);
		this.sleeper.sleep(baseMillis + this.jitter.applyAsLong(11));
	}

}
