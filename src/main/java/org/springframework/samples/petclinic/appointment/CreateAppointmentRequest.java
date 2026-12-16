package org.springframework.samples.petclinic.appointment;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record CreateAppointmentRequest(@NotNull @Positive Integer petId, @NotNull @Positive Integer scheduleId) {
}
