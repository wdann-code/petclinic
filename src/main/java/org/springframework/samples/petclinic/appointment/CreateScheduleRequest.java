package org.springframework.samples.petclinic.appointment;

import java.time.LocalDateTime;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record CreateScheduleRequest(@NotNull @Positive Integer vetId, @NotNull LocalDateTime startTime,
		@NotNull LocalDateTime endTime) {
}
