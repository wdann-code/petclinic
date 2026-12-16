package org.springframework.samples.petclinic.appointment;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.samples.petclinic.owner.Pet;
import org.springframework.samples.petclinic.owner.PetType;
import org.springframework.samples.petclinic.vet.Vet;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Opt-in real MySQL tests. All fixtures are created within each rolled-back test
 * transaction. No initialization scripts or concurrency tests.
 */
@DataJpaTest(properties = { "spring.sql.init.mode=never", "spring.jpa.hibernate.ddl-auto=none" })
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("mysql")
@EnabledIfSystemProperty(named = "petclinic.mysql.mapping", matches = "true")
@Import({ AppointmentService.class, AppointmentServiceMySqlTests.TimeConfiguration.class })
class AppointmentServiceMySqlTests {

	@TestConfiguration(proxyBeanMethods = false)
	static class TimeConfiguration {

		@Bean
		Clock fixedClock() {
			return Clock.fixed(Instant.parse("2030-01-02T02:00:00Z"), ZoneId.of("Asia/Hong_Kong"));
		}

	}

	@Autowired
	private AppointmentService service;

	@Autowired
	private AppointmentRepository appointments;

	@Autowired
	private EntityManager entityManager;

	private final LocalDateTime now = LocalDateTime.of(2030, 1, 2, 10, 0);

	private Pet pet;

	private Schedule schedule;

	@BeforeEach
	void createIsolatedFixtures() {
		Vet vet = new Vet();
		vet.setFirstName("Booking");
		vet.setLastName("Fixture");
		entityManager.persist(vet);
		PetType type = new PetType();
		type.setName("booking-fixture");
		entityManager.persist(type);
		pet = new Pet();
		pet.setName("BookingFixture");
		pet.setBirthDate(LocalDate.of(2020, 1, 1));
		pet.setType(type);
		entityManager.persist(pet);
		schedule = new Schedule();
		schedule.setVet(vet);
		schedule.setStartTime(now.plusHours(1));
		schedule.setEndTime(now.plusHours(2));
		entityManager.persist(schedule);
		entityManager.flush();
	}

	@Test
	void shouldPersistBookedAppointmentAndGeneratedColumn() {
		Appointment created = service.createAppointment(pet.getId(), schedule.getId());
		entityManager.flush();
		entityManager.clear();
		Appointment loaded = appointments.findById(created.getId()).orElseThrow();
		assertThat(loaded.getId()).isPositive();
		assertThat(loaded.getPet().getId()).isEqualTo(pet.getId());
		assertThat(loaded.getSchedule().getId()).isEqualTo(schedule.getId());
		assertThat(loaded.getStatus()).isEqualTo(AppointmentStatus.BOOKED);
		assertThat(loaded.getActiveScheduleId()).isEqualTo(schedule.getId());
	}

	@Test
	void shouldRejectSequentialDuplicateThroughService() {
		service.createAppointment(pet.getId(), schedule.getId());
		assertThatThrownBy(() -> service.createAppointment(pet.getId(), schedule.getId()))
			.isInstanceOf(BusinessConflictException.class);
		assertThat(appointmentCount()).isEqualTo(1L);
	}

	@Test
	void shouldRejectMissingPet() {
		assertThatThrownBy(() -> service.createAppointment(-1, schedule.getId()))
			.isInstanceOf(ResourceNotFoundException.class);
		assertThat(appointmentCount()).isZero();
	}

	@Test
	void shouldRejectMissingSchedule() {
		assertThatThrownBy(() -> service.createAppointment(pet.getId(), -1))
			.isInstanceOf(ResourceNotFoundException.class);
		assertThat(appointmentCount()).isZero();
	}

	@Test
	void shouldRejectAtExactStartTime() {
		schedule.setStartTime(now);
		entityManager.flush();
		assertThatThrownBy(() -> service.createAppointment(pet.getId(), schedule.getId()))
			.isInstanceOf(BusinessConflictException.class);
		assertThat(appointmentCount()).isZero();
	}

	@Test
	void shouldRejectPastScheduleEvenIfNotEnded() {
		schedule.setStartTime(now.minusMinutes(1));
		entityManager.flush();
		assertThatThrownBy(() -> service.createAppointment(pet.getId(), schedule.getId()))
			.isInstanceOf(BusinessConflictException.class);
		assertThat(appointmentCount()).isZero();
	}

	@Test
	void shouldRejectDuplicateAtDatabaseWhenBypassingService() {
		service.createAppointment(pet.getId(), schedule.getId());
		entityManager.flush();
		Appointment duplicate = new Appointment();
		duplicate.setPet(pet);
		duplicate.setSchedule(schedule);
		duplicate.setStatus(AppointmentStatus.BOOKED);
		assertThatThrownBy(() -> appointments.saveAndFlush(duplicate))
			.isInstanceOf(DataIntegrityViolationException.class);
		// Do not reuse the persistence context after the expected SQL error.
	}

	@Test
	void shouldCancelAndRebookWhilePreservingHistory() {
		Integer petId = pet.getId();
		Integer scheduleId = schedule.getId();
		Appointment original = service.createAppointment(petId, scheduleId);
		Appointment cancelled = service.cancelAppointment(original.getId());
		assertThat(cancelled.getStatus()).isEqualTo(AppointmentStatus.CANCELLED);
		assertThat(cancelled.getActiveScheduleId()).isNull();
		Appointment replacement = service.createAppointment(petId, scheduleId);
		entityManager.flush();
		entityManager.clear();
		assertThat(replacement.getId()).isNotEqualTo(original.getId());
		assertThat(appointments.findById(original.getId()).orElseThrow().getStatus())
			.isEqualTo(AppointmentStatus.CANCELLED);
		Appointment booked = appointments.findById(replacement.getId()).orElseThrow();
		assertThat(booked.getStatus()).isEqualTo(AppointmentStatus.BOOKED);
		assertThat(booked.getActiveScheduleId()).isEqualTo(scheduleId);
		assertThat(appointmentCount()).isEqualTo(2L);
	}

	@Test
	void shouldRejectMissingAppointmentOnCancel() {
		assertThatThrownBy(() -> service.cancelAppointment(-1)).isInstanceOf(ResourceNotFoundException.class);
	}

	@Test
	void shouldRejectRepeatedCancellation() {
		Appointment original = service.createAppointment(pet.getId(), schedule.getId());
		service.cancelAppointment(original.getId());
		assertThatThrownBy(() -> service.cancelAppointment(original.getId()))
			.isInstanceOf(BusinessConflictException.class);
		assertThat(appointments.findById(original.getId()).orElseThrow().getStatus())
			.isEqualTo(AppointmentStatus.CANCELLED);
	}

	@Test
	void shouldRejectCancellationOfCompletedAppointment() {
		Appointment original = service.createAppointment(pet.getId(), schedule.getId());
		original.setStatus(AppointmentStatus.COMPLETED);
		entityManager.flush();
		entityManager.clear();
		assertThatThrownBy(() -> service.cancelAppointment(original.getId()))
			.isInstanceOf(BusinessConflictException.class);
		assertThat(appointments.findById(original.getId()).orElseThrow().getStatus())
			.isEqualTo(AppointmentStatus.COMPLETED);
	}

	@Test
	void shouldRejectCancellationAtExactStart() {
		Appointment original = service.createAppointment(pet.getId(), schedule.getId());
		schedule.setStartTime(now);
		entityManager.flush();
		entityManager.clear();
		assertThatThrownBy(() -> service.cancelAppointment(original.getId()))
			.isInstanceOf(BusinessConflictException.class);
		assertThat(appointments.findById(original.getId()).orElseThrow().getStatus())
			.isEqualTo(AppointmentStatus.BOOKED);
	}

	@Test
	void shouldRejectCancellationAfterStart() {
		Appointment original = service.createAppointment(pet.getId(), schedule.getId());
		schedule.setStartTime(now.minusMinutes(1));
		entityManager.flush();
		entityManager.clear();
		assertThatThrownBy(() -> service.cancelAppointment(original.getId()))
			.isInstanceOf(BusinessConflictException.class);
		assertThat(appointments.findById(original.getId()).orElseThrow().getStatus())
			.isEqualTo(AppointmentStatus.BOOKED);
	}

	@Test
	void shouldCompleteAtExactEndAndReloadGeneratedColumn() {
		Appointment original = createBookedEndingAt(now);
		Appointment completed = service.completeAppointment(original.getId());
		assertThat(completed.getStatus()).isEqualTo(AppointmentStatus.COMPLETED);
		assertThat(completed.getActiveScheduleId()).isNull();
		entityManager.clear();
		assertThat(appointments.findById(original.getId()).orElseThrow().getStatus())
			.isEqualTo(AppointmentStatus.COMPLETED);
		assertThat(appointmentCount()).isEqualTo(1L);
	}

	@Test
	void shouldCompleteAfterEnd() {
		Appointment original = createBookedEndingAt(now.minusSeconds(1));
		Appointment completed = service.completeAppointment(original.getId());
		assertThat(completed.getStatus()).isEqualTo(AppointmentStatus.COMPLETED);
		assertThat(completed.getActiveScheduleId()).isNull();
	}

	@Test
	void shouldRejectCompletionBeforeEndWithoutChangingStatus() {
		Appointment original = createBookedEndingAt(now.plusSeconds(1));
		assertThatThrownBy(() -> service.completeAppointment(original.getId()))
			.isInstanceOf(BusinessConflictException.class);
		assertThat(appointments.findById(original.getId()).orElseThrow().getStatus())
			.isEqualTo(AppointmentStatus.BOOKED);
	}

	@Test
	void shouldRejectMissingAppointmentOnCompletion() {
		assertThatThrownBy(() -> service.completeAppointment(-1)).isInstanceOf(ResourceNotFoundException.class);
	}

	@Test
	void shouldRejectRepeatedCompletion() {
		Appointment original = createBookedEndingAt(now);
		service.completeAppointment(original.getId());
		assertThatThrownBy(() -> service.completeAppointment(original.getId()))
			.isInstanceOf(BusinessConflictException.class);
		assertThat(appointments.findById(original.getId()).orElseThrow().getStatus())
			.isEqualTo(AppointmentStatus.COMPLETED);
	}

	@Test
	void shouldRejectCompletionOfCancelledAppointment() {
		Appointment original = service.createAppointment(pet.getId(), schedule.getId());
		service.cancelAppointment(original.getId());
		Schedule loadedSchedule = entityManager.find(Schedule.class, schedule.getId());
		loadedSchedule.setStartTime(now.minusHours(1));
		loadedSchedule.setEndTime(now);
		entityManager.flush();
		entityManager.clear();
		assertThatThrownBy(() -> service.completeAppointment(original.getId()))
			.isInstanceOf(BusinessConflictException.class);
		assertThat(appointments.findById(original.getId()).orElseThrow().getStatus())
			.isEqualTo(AppointmentStatus.CANCELLED);
	}

	private Appointment createBookedEndingAt(LocalDateTime end) {
		Appointment appointment = service.createAppointment(pet.getId(), schedule.getId());
		// Arrange elapsed time without waiting or changing production time rules.
		schedule.setStartTime(end.minusHours(1));
		schedule.setEndTime(end);
		entityManager.flush();
		entityManager.clear();
		return appointment;
	}

	@Test
	void shouldQueryExistingAppointmentThroughService() {
		Appointment created = service.createAppointment(pet.getId(), schedule.getId());
		entityManager.flush();
		entityManager.clear();
		Appointment queried = service.findAppointment(created.getId());
		assertThat(queried.getPet().getId()).isEqualTo(pet.getId());
		assertThat(queried.getSchedule().getId()).isEqualTo(schedule.getId());
		assertThat(queried.getStatus()).isEqualTo(AppointmentStatus.BOOKED);
		assertThat(queried.getActiveScheduleId()).isEqualTo(schedule.getId());
	}

	@Test
	void shouldRejectMissingAppointmentOnLookup() {
		assertThatThrownBy(() -> service.findAppointment(-1)).isInstanceOf(ResourceNotFoundException.class);
	}

	private long appointmentCount() {
		return entityManager.createQuery("select count(a) from Appointment a where a.schedule.id = :id", Long.class)
			.setParameter("id", schedule.getId())
			.getSingleResult();
	}

}
