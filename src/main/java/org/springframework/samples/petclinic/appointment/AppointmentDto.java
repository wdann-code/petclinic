package org.springframework.samples.petclinic.appointment;

public record AppointmentDto(Integer id, Integer petId, Integer scheduleId, AppointmentStatus status) {
}
