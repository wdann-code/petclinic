package org.springframework.samples.petclinic.appointment;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.samples.petclinic.vet.VetRepository;
import org.springframework.samples.petclinic.vet.Vet;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

class ScheduleServiceTests {

	private final Clock clock = Clock.fixed(Instant.parse("2030-01-02T02:00:00Z"), ZoneId.of("Asia/Hong_Kong"));

	private final LocalDateTime now = LocalDateTime.of(2030, 1, 2, 10, 0);

	private final ScheduleRepository schedules = mock(ScheduleRepository.class);

	private final VetRepository vets = mock(VetRepository.class);

	private final ScheduleService service = new ScheduleService(schedules, vets, clock);

	@Test
	void shouldRejectEqualOrReversedEndTimeBeforeAccessingDatabase() {
		LocalDateTime start = now.plusHours(1);
		assertThatThrownBy(() -> service.createSchedule(1, start, start)).isInstanceOf(InvalidRequestException.class);
		assertThatThrownBy(() -> service.createSchedule(1, start, start.minusMinutes(1)))
			.isInstanceOf(InvalidRequestException.class);
		verifyNoInteractions(vets, schedules);
	}

	@Test
	void shouldRejectStartAtCurrentTime() {
		assertThatThrownBy(() -> service.createSchedule(1, now, now.plusHours(1)))
			.isInstanceOf(InvalidRequestException.class);
		verifyNoInteractions(vets, schedules);
	}

	@Test
	void shouldRejectPastStartEvenWhenEndIsInFuture() {
		assertThatThrownBy(() -> service.createSchedule(1, now.minusMinutes(1), now.plusHours(1)))
			.isInstanceOf(InvalidRequestException.class);
		verifyNoInteractions(vets, schedules);
	}

	@Test
	void shouldRejectMissingVetBeforeCheckingOverlap() {
		when(vets.findByIdForUpdate(1)).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.createSchedule(1, now.plusHours(1), now.plusHours(2)))
			.isInstanceOf(ResourceNotFoundException.class);
		verifyNoInteractions(schedules);
	}

	@Test
	void shouldRejectMissingVetInBothLookupModes() {
		when(vets.findById(1)).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.findSchedules(1, false)).isInstanceOf(ResourceNotFoundException.class);
		assertThatThrownBy(() -> service.findSchedules(1, true)).isInstanceOf(ResourceNotFoundException.class);
		verifyNoInteractions(schedules);
	}

	@Test
	void shouldQueryAllSchedulesWhenRequested() {
		when(vets.findById(1)).thenReturn(Optional.of(new Vet()));
		List<Schedule> result = List.of(new Schedule());
		when(schedules.findByVet_Id(1)).thenReturn(result);
		assertThat(service.findSchedules(1, false)).isSameAs(result);
		verify(schedules).findByVet_Id(1);
		verifyNoMoreInteractions(schedules);
	}

	@Test
	void shouldQueryAvailableWithFixedTimeWithoutFallingBackOnEmpty() {
		when(vets.findById(1)).thenReturn(Optional.of(new Vet()));
		when(schedules.findAvailableSchedules(1, now, AppointmentStatus.BOOKED)).thenReturn(List.of());
		assertThat(service.findSchedules(1, true)).isEmpty();
		verify(schedules).findAvailableSchedules(1, now, AppointmentStatus.BOOKED);
		verifyNoMoreInteractions(schedules);
	}

}
