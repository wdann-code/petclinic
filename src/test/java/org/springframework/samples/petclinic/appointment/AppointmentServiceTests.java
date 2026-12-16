package org.springframework.samples.petclinic.appointment;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.samples.petclinic.owner.PetRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AppointmentServiceTests {

	private final AppointmentRepository appointments = mock(AppointmentRepository.class);

	private final Clock clock = Clock.fixed(Instant.parse("2030-01-02T02:00:00Z"), ZoneId.of("Asia/Hong_Kong"));

	private final LocalDateTime now = LocalDateTime.of(2030, 1, 2, 10, 0);

	private final AppointmentService service = new AppointmentService(appointments, mock(ScheduleRepository.class),
			mock(PetRepository.class), clock);

	@Test
	void shouldReturnReloadedCancelledAppointment() {
		Appointment original = appointment(AppointmentStatus.BOOKED, now.plusHours(1));
		Appointment reloaded = appointment(AppointmentStatus.CANCELLED, now.plusHours(1));
		when(appointments.findById(1)).thenReturn(Optional.of(original), Optional.of(reloaded));
		when(appointments.updateStatusIfCurrent(1, AppointmentStatus.BOOKED, AppointmentStatus.CANCELLED))
			.thenReturn(1);
		assertThat(service.cancelAppointment(1)).isSameAs(reloaded);
		assertThat(original.getStatus()).isEqualTo(AppointmentStatus.BOOKED);
	}

	@Test
	void shouldRejectMissingAppointment() {
		when(appointments.findById(1)).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.cancelAppointment(1)).isInstanceOf(ResourceNotFoundException.class);
		verifyNoCancellation();
	}

	@Test
	void shouldRejectBothTerminalStates() {
		for (AppointmentStatus status : new AppointmentStatus[] { AppointmentStatus.CANCELLED,
				AppointmentStatus.COMPLETED }) {
			when(appointments.findById(1)).thenReturn(Optional.of(appointment(status, now.plusHours(1))));
			assertThatThrownBy(() -> service.cancelAppointment(1)).isInstanceOf(BusinessConflictException.class);
		}
		verifyNoCancellation();
	}

	@Test
	void shouldRejectAtStartAndAfterStart() {
		for (LocalDateTime start : new LocalDateTime[] { now, now.minusMinutes(1) }) {
			when(appointments.findById(1)).thenReturn(Optional.of(appointment(AppointmentStatus.BOOKED, start)));
			assertThatThrownBy(() -> service.cancelAppointment(1)).isInstanceOf(BusinessConflictException.class);
		}
		verifyNoCancellation();
	}

	@Test
	void shouldRejectWhenConditionalUpdateAffectsNoRows() {
		when(appointments.findById(1)).thenReturn(Optional.of(appointment(AppointmentStatus.BOOKED, now.plusHours(1))));
		when(appointments.updateStatusIfCurrent(1, AppointmentStatus.BOOKED, AppointmentStatus.CANCELLED))
			.thenReturn(0);
		assertThatThrownBy(() -> service.cancelAppointment(1)).isInstanceOf(BusinessConflictException.class);
		verify(appointments).findById(1);
	}

	@Test
	void shouldCompleteAtOrAfterEndAndReturnReloadedEntity() {
		for (LocalDateTime end : new LocalDateTime[] { now, now.minusSeconds(1) }) {
			Appointment original = appointment(AppointmentStatus.BOOKED, end.minusHours(1));
			Appointment reloaded = appointment(AppointmentStatus.COMPLETED, end.minusHours(1));
			when(appointments.findById(1)).thenReturn(Optional.of(original), Optional.of(reloaded));
			when(appointments.updateStatusIfCurrent(1, AppointmentStatus.BOOKED, AppointmentStatus.COMPLETED))
				.thenReturn(1);
			assertThat(service.completeAppointment(1)).isSameAs(reloaded);
			assertThat(original.getStatus()).isEqualTo(AppointmentStatus.BOOKED);
		}
	}

	@Test
	void shouldRejectCompletionBeforeEnd() {
		when(appointments.findById(1))
			.thenReturn(Optional.of(appointment(AppointmentStatus.BOOKED, now.minusHours(1).plusNanos(1))));
		assertThatThrownBy(() -> service.completeAppointment(1)).isInstanceOf(BusinessConflictException.class);
		verify(appointments, never()).updateStatusIfCurrent(1, AppointmentStatus.BOOKED, AppointmentStatus.COMPLETED);
	}

	@Test
	void shouldRejectMissingAppointmentOnCompletion() {
		when(appointments.findById(1)).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.completeAppointment(1)).isInstanceOf(ResourceNotFoundException.class);
		verify(appointments, never()).updateStatusIfCurrent(1, AppointmentStatus.BOOKED, AppointmentStatus.COMPLETED);
	}

	@Test
	void shouldRejectTerminalStatesOnCompletion() {
		for (AppointmentStatus status : new AppointmentStatus[] { AppointmentStatus.CANCELLED,
				AppointmentStatus.COMPLETED }) {
			when(appointments.findById(1)).thenReturn(Optional.of(appointment(status, now.minusHours(1))));
			assertThatThrownBy(() -> service.completeAppointment(1)).isInstanceOf(BusinessConflictException.class);
		}
		verify(appointments, never()).updateStatusIfCurrent(1, AppointmentStatus.BOOKED, AppointmentStatus.COMPLETED);
	}

	@Test
	void shouldRejectCompletionWhenConditionalUpdateAffectsNoRows() {
		when(appointments.findById(1))
			.thenReturn(Optional.of(appointment(AppointmentStatus.BOOKED, now.minusHours(1))));
		when(appointments.updateStatusIfCurrent(1, AppointmentStatus.BOOKED, AppointmentStatus.COMPLETED))
			.thenReturn(0);
		assertThatThrownBy(() -> service.completeAppointment(1)).isInstanceOf(BusinessConflictException.class);
		verify(appointments).findById(1);
	}

	@Test
	void shouldFindExistingAppointment() {
		Appointment expected = appointment(AppointmentStatus.CANCELLED, now.plusHours(1));
		when(appointments.findById(1)).thenReturn(Optional.of(expected));
		assertThat(service.findAppointment(1)).isSameAs(expected);
	}

	@Test
	void shouldRejectMissingAppointmentOnLookup() {
		when(appointments.findById(1)).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.findAppointment(1)).isInstanceOf(ResourceNotFoundException.class);
	}

	private Appointment appointment(AppointmentStatus status, LocalDateTime start) {
		Schedule schedule = new Schedule();
		schedule.setStartTime(start);
		schedule.setEndTime(start.plusHours(1));
		Appointment appointment = new Appointment();
		appointment.setId(1);
		appointment.setSchedule(schedule);
		appointment.setStatus(status);
		return appointment;
	}

	private void verifyNoCancellation() {
		verify(appointments, never()).updateStatusIfCurrent(1, AppointmentStatus.BOOKED, AppointmentStatus.CANCELLED);
	}

}
