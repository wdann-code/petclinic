package org.springframework.samples.petclinic.appointment;

/**
 * Wait only after a failed transaction has finished. Unit tests can replace this strategy
 * without sleeping.
 */
@FunctionalInterface
public interface ScheduleRetryBackoff {

	/**
	 * @param failedAttempt the just-failed attempt, starting at 1; never called after
	 * exhaustion
	 */
	void pauseBeforeRetry(int failedAttempt) throws InterruptedException;

}
