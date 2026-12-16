package org.springframework.samples.petclinic.appointment;

import java.time.LocalDateTime;

public record ScheduleDto(Integer id, Integer vetId, LocalDateTime startTime, LocalDateTime endTime) {
}
