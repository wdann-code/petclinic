package org.springframework.samples.petclinic.appointment;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AppointmentRestController {

	private final AppointmentService appointments;

	public AppointmentRestController(AppointmentService appointments) {
		this.appointments = appointments;
	}

	@PostMapping("/api/appointments")
	public ResponseEntity<AppointmentDto> createAppointment(@Valid @RequestBody CreateAppointmentRequest request) {
		Appointment appointment = appointments.createAppointment(request.petId(), request.scheduleId());
		AppointmentDto dto = new AppointmentDto(appointment.getId(), appointment.getPet().getId(),
				appointment.getSchedule().getId(), appointment.getStatus());
		return ResponseEntity.status(HttpStatus.CREATED).body(dto);
	}

	@GetMapping("/api/appointments/{id}")
	public ResponseEntity<AppointmentDto> getAppointment(@PathVariable("id") Integer appointmentId) {
		Appointment appointment = appointments.findAppointment(appointmentId);
		AppointmentDto dto = new AppointmentDto(appointment.getId(), appointment.getPet().getId(),
				appointment.getSchedule().getId(), appointment.getStatus());
		return ResponseEntity.ok(dto);
	}

	@PostMapping("/api/appointments/{id}/cancel")
	public ResponseEntity<AppointmentDto> cancelAppointment(@PathVariable("id") Integer appointmentId) {

		Appointment appointment = appointments.cancelAppointment(appointmentId);
		AppointmentDto dto = new AppointmentDto(appointment.getId(), appointment.getPet().getId(),
				appointment.getSchedule().getId(), appointment.getStatus());
		return ResponseEntity.ok(dto);
	}

	@PostMapping("/api/appointments/{id}/complete")
	public ResponseEntity<AppointmentDto> completeAppointment(@PathVariable("id") Integer appointmentId) {
		Appointment appointment = appointments.completeAppointment(appointmentId);
		AppointmentDto dto = new AppointmentDto(appointment.getId(), appointment.getPet().getId(),
				appointment.getSchedule().getId(), appointment.getStatus());
		return ResponseEntity.ok(dto);
	}

}
