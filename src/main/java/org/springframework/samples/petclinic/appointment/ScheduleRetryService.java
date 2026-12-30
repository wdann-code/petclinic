package org.springframework.samples.petclinic.appointment;

import java.time.LocalDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Coordinates bounded retries outside the business transaction. Each call to the injected
 * ScheduleService crosses its transaction proxy, including commit or rollback.
 */
@Service
public class ScheduleRetryService {

	private static final Logger logger = LoggerFactory.getLogger(ScheduleRetryService.class);

	private final ScheduleService schedules;

	private final ScheduleRetryPolicy policy;

	private final ScheduleRetryBackoff backoff;

	public ScheduleRetryService(ScheduleService schedules, ScheduleRetryPolicy policy, ScheduleRetryBackoff backoff) {
		this.schedules = schedules;
		this.policy = policy;
		this.backoff = backoff;
	}

	@Transactional(propagation = Propagation.NEVER)
	public Schedule createSchedule(Integer vetId, LocalDateTime startTime, LocalDateTime endTime) {
		int maxAttempts = policy.maxAttempts();
		RuntimeException lastFailure = null;
		for (int attempt = 1; attempt <= maxAttempts; attempt++) {
			try {
				return schedules.createSchedule(vetId, startTime, endTime);
			}
			catch (RuntimeException failure) {
				if (!policy.isRetryable(failure)) {
					throw failure;
				}
				lastFailure = failure;
				logger.warn("Schedule creation failed: category=MYSQL_DEADLOCK, attempt={}/{}, vetId={}", attempt,
						maxAttempts, vetId);
				if (attempt < maxAttempts) {
					try {
						backoff.pauseBeforeRetry(attempt);
					}
					catch (InterruptedException interruption) {
						Thread.currentThread().interrupt();
						logger.warn("Schedule retry stopped: category=INTERRUPTED, attempt={}, vetId={}", attempt,
								vetId);
						throw new ScheduleTemporarilyUnavailableException(attempt, interruption);
					}
				}
			}
		}
		throw new ScheduleTemporarilyUnavailableException(maxAttempts, lastFailure);
	}

}
