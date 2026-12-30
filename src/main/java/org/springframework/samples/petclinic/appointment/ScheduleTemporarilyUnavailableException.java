package org.springframework.samples.petclinic.appointment;

/**
 * A bounded retry was exhausted or interrupted; not an ordinary business conflict.
 */
public class ScheduleTemporarilyUnavailableException extends RuntimeException {

	private final int attempts;

	public ScheduleTemporarilyUnavailableException(int attempts, Throwable cause) {
		super("排班创建暂时不可用，请稍后重试", cause);
		this.attempts = attempts;
	}

	public int getAttempts() {
		return this.attempts;
	}

}
