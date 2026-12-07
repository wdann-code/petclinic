package org.springframework.samples.petclinic.appointment;

import java.time.LocalDate;
import java.time.LocalDateTime;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.samples.petclinic.owner.Pet;
import org.springframework.samples.petclinic.owner.PetType;
import org.springframework.samples.petclinic.vet.Vet;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Opt-in local MySQL mapping test. Creates only transaction-local fixtures; the test
 * transaction rolls back. Never initializes schema or seed data.
 */
@DataJpaTest(properties = { "spring.sql.init.mode=never", "spring.jpa.hibernate.ddl-auto=none" })
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("mysql")
@EnabledIfSystemProperty(named = "petclinic.mysql.mapping", matches = "true")
class AppointmentMySqlMappingTests {

	@Autowired
	private EntityManager entityManager;

	@Test
	void shouldPersistReloadCancelAndRebookWithHistory() {
		assertThat(entityManager.createNativeQuery("select version()", String.class).getSingleResult())
			.startsWith("8.4.");

		Vet vet = new Vet();
		vet.setFirstName("Mapping");
		vet.setLastName("Fixture");
		entityManager.persist(vet);
		PetType type = new PetType();
		type.setName("mapping-fixture");
		entityManager.persist(type);
		Pet pet = new Pet();
		pet.setName("MappingFixture");
		pet.setBirthDate(LocalDate.of(2020, 1, 1));
		pet.setType(type);
		entityManager.persist(pet);

		LocalDateTime start = LocalDateTime.of(2030, 1, 2, 10, 0);
		Schedule schedule = new Schedule();
		schedule.setVet(vet);
		schedule.setStartTime(start);
		schedule.setEndTime(start.plusHours(1));
		entityManager.persist(schedule);
		Appointment appointment = new Appointment();
		appointment.setPet(pet);
		appointment.setSchedule(schedule);
		appointment.setStatus(AppointmentStatus.BOOKED);
		entityManager.persist(appointment);
		entityManager.flush();
		Integer scheduleId = schedule.getId();
		Integer appointmentId = appointment.getId();
		Integer petId = pet.getId();
		Integer vetId = vet.getId();
		assertThat(scheduleId).isPositive();
		assertThat(appointmentId).isPositive();
		entityManager.clear();

		Schedule loadedSchedule = entityManager.find(Schedule.class, scheduleId);
		assertThat(loadedSchedule.getStartTime()).isEqualTo(start);
		assertThat(loadedSchedule.getEndTime()).isEqualTo(start.plusHours(1));
		assertThat(loadedSchedule.getVet().getId()).isEqualTo(vetId);
		Appointment loaded = entityManager.find(Appointment.class, appointmentId);
		assertThat(loaded.getPet().getId()).isEqualTo(petId);
		assertThat(loaded.getSchedule().getId()).isEqualTo(scheduleId);
		assertThat(loaded.getStatus()).isEqualTo(AppointmentStatus.BOOKED);
		assertThat(loaded.getActiveScheduleId()).isEqualTo(scheduleId);

		loaded.setStatus(AppointmentStatus.CANCELLED);
		entityManager.flush();
		entityManager.refresh(loaded);
		assertThat(loaded.getStatus()).isEqualTo(AppointmentStatus.CANCELLED);
		assertThat(loaded.getActiveScheduleId()).isNull();

		Appointment replacement = new Appointment();
		replacement.setPet(loaded.getPet());
		replacement.setSchedule(loadedSchedule);
		replacement.setStatus(AppointmentStatus.BOOKED);
		entityManager.persist(replacement);
		entityManager.flush();
		entityManager.refresh(replacement);
		assertThat(replacement.getId()).isNotEqualTo(appointmentId);
		assertThat(replacement.getActiveScheduleId()).isEqualTo(scheduleId);
		entityManager.clear();
		assertThat(entityManager.find(Appointment.class, appointmentId).getStatus())
			.isEqualTo(AppointmentStatus.CANCELLED);
		assertThat(entityManager.createQuery("select count(a) from Appointment a where a.schedule.id = :id", Long.class)
			.setParameter("id", scheduleId)
			.getSingleResult()).isEqualTo(2L);
	}

}
