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
// 只想确认entity是否能通过jpa正确读写mysql，不需要启动controller 和service等完整业务组件
// 同时默认让每个测试在事务中运行，结束后回滚，并指定配置，不初始化sql也不让hibernate自动改表
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
// 决定是否替换数据库，我们这里希望保留自己配置的数据源不自动替换，和下面profile组合使用
@ActiveProfiles("mysql") // 选择连接配置，启用MYSQL配置
@EnabledIfSystemProperty(named = "petclinic.mysql.mapping", matches = "true") // 给测试增加显式开关
class AppointmentMySqlMappingTests {

	@Autowired
	private EntityManager entityManager;

	// EntityManager可以查询数据库也可以新增、修改和删除数据，是jpa提供的一个接口，当前由hibernate实现

	@Autowired
	private ScheduleRepository schedules;

	@Autowired
	private AppointmentRepository appointments;

	@Test
	void shouldPersistReloadCancelAndRebookWithHistory() {
		String version = (String) entityManager.createNativeQuery("select version()").getSingleResult();
		assertThat(version).startsWith("8.4.");

		// 新增测试专用的 vet pettype和pet避免依赖已有业务记录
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

		// 新增排班和booked预约
		LocalDateTime start = LocalDateTime.of(2030, 1, 2, 10, 0);
		Schedule schedule = new Schedule();
		schedule.setVet(vet);
		schedule.setStartTime(start);
		schedule.setEndTime(start.plusHours(1));
		entityManager.persist(schedule);
		assertThat(schedules.findAvailableSchedules(vet.getId(), start.minusHours(1), AppointmentStatus.BOOKED))
			.extracting(Schedule::getId)
			.containsExactly(schedule.getId());
		Appointment appointment = new Appointment();
		appointment.setPet(pet);
		appointment.setSchedule(schedule);
		appointment.setStatus(AppointmentStatus.BOOKED);
		entityManager.persist(appointment);
		// flush（）把待处理的修改同步到数据库，此时还没有提交事务
		entityManager.flush();
		Integer scheduleId = schedule.getId();
		Integer appointmentId = appointment.getId();
		Integer petId = pet.getId();
		Integer vetId = vet.getId();
		assertThat(scheduleId).isPositive();
		assertThat(appointmentId).isPositive();
		// clear（）清空jpa管理的内存对象，随后重新查询确认实际数据库读写结果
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
		assertThat(schedules.findByVet_Id(vetId)).extracting(Schedule::getId).containsExactly(scheduleId);
		assertThat(schedules.findByVet_Id(-1)).isEmpty();
		assertThat(appointments.existsBySchedule_IdAndStatus(scheduleId, AppointmentStatus.BOOKED)).isTrue();
		assertThat(appointments.existsBySchedule_IdAndStatus(scheduleId, AppointmentStatus.CANCELLED)).isFalse();
		assertThat(appointments.existsBySchedule_IdAndStatus(-1, AppointmentStatus.BOOKED)).isFalse();
		assertThat(schedules.findAvailableSchedules(vetId, start.minusHours(1), AppointmentStatus.BOOKED)).isEmpty();

		// 把预约改为cancelled再执行flush
		loaded.setStatus(AppointmentStatus.CANCELLED);
		entityManager.flush();
		// 从数据库重新加载该对象确认生成列变成null
		entityManager.refresh(loaded);
		assertThat(loaded.getStatus()).isEqualTo(AppointmentStatus.CANCELLED);
		assertThat(loaded.getActiveScheduleId()).isNull();
		assertThat(appointments.existsBySchedule_IdAndStatus(scheduleId, AppointmentStatus.BOOKED)).isFalse();
		assertThat(appointments.existsBySchedule_IdAndStatus(scheduleId, AppointmentStatus.CANCELLED)).isTrue();
		assertThat(schedules.findAvailableSchedules(vetId, start.minusHours(1), AppointmentStatus.BOOKED))
			.extracting(Schedule::getId)
			.containsExactly(scheduleId);

		Appointment replacement = new Appointment();
		replacement.setPet(loaded.getPet());
		replacement.setSchedule(loadedSchedule);
		replacement.setStatus(AppointmentStatus.BOOKED);
		entityManager.persist(replacement);
		entityManager.flush();
		entityManager.refresh(replacement);
		assertThat(replacement.getId()).isNotEqualTo(appointmentId);
		assertThat(replacement.getActiveScheduleId()).isEqualTo(scheduleId);
		assertThat(schedules.findAvailableSchedules(vetId, start.minusHours(1), AppointmentStatus.BOOKED)).isEmpty();
		entityManager.clear();
		assertThat(entityManager.find(Appointment.class, appointmentId).getStatus())
			.isEqualTo(AppointmentStatus.CANCELLED);
		assertThat(entityManager.createQuery("select count(a) from Appointment a where a.schedule.id = :id", Long.class)
			.setParameter("id", scheduleId)
			.getSingleResult()).isEqualTo(2L);
	}

	@Test
	void shouldFilterByDoctorAndStrictFutureTimeAndSort() {
		LocalDateTime now = LocalDateTime.of(2030, 1, 2, 10, 0);
		Vet vet = new Vet();
		vet.setFirstName("Query");
		vet.setLastName("Fixture");
		entityManager.persist(vet);
		Vet otherVet = new Vet();
		otherVet.setFirstName("Other");
		otherVet.setLastName("Fixture");
		entityManager.persist(otherVet);

		Schedule later = persistSchedule(vet, now.plusHours(3));
		Schedule earlier = persistSchedule(vet, now.plusHours(1));
		persistSchedule(vet, now);
		persistSchedule(vet, now.minusHours(1));
		persistSchedule(otherVet, now.plusHours(2));
		entityManager.flush();
		entityManager.clear();

		assertThat(schedules.findAvailableSchedules(vet.getId(), now, AppointmentStatus.BOOKED))
			.extracting(Schedule::getId)
			.containsExactly(earlier.getId(), later.getId());
		assertThat(schedules.findAvailableSchedules(-1, now, AppointmentStatus.BOOKED)).isEmpty();
	}

	@Test
	void shouldDetectOverlapButAllowAdjacentSchedulesAndOtherDoctors() {
		Vet vet = new Vet();
		vet.setFirstName("Overlap");
		vet.setLastName("Fixture");
		entityManager.persist(vet);
		Vet otherVet = new Vet();
		otherVet.setFirstName("Other");
		otherVet.setLastName("Fixture");
		entityManager.persist(otherVet);
		LocalDateTime start = LocalDateTime.of(2030, 1, 2, 10, 0);
		persistSchedule(vet, start);
		entityManager.flush();
		entityManager.clear();

		assertThat(schedules.existsByVet_IdAndStartTimeLessThanAndEndTimeGreaterThan(vet.getId(), start.plusHours(1),
				start))
			.isTrue();
		assertThat(schedules.existsByVet_IdAndStartTimeLessThanAndEndTimeGreaterThan(vet.getId(), start.plusMinutes(90),
				start.plusMinutes(30)))
			.isTrue();
		assertThat(schedules.existsByVet_IdAndStartTimeLessThanAndEndTimeGreaterThan(vet.getId(), start.plusMinutes(30),
				start.minusMinutes(30)))
			.isTrue();
		assertThat(schedules.existsByVet_IdAndStartTimeLessThanAndEndTimeGreaterThan(vet.getId(), start.plusHours(2),
				start.minusHours(1)))
			.isTrue();
		assertThat(schedules.existsByVet_IdAndStartTimeLessThanAndEndTimeGreaterThan(vet.getId(), start.plusMinutes(45),
				start.plusMinutes(15)))
			.isTrue();
		assertThat(schedules.existsByVet_IdAndStartTimeLessThanAndEndTimeGreaterThan(vet.getId(), start,
				start.minusHours(1)))
			.isFalse();
		assertThat(schedules.existsByVet_IdAndStartTimeLessThanAndEndTimeGreaterThan(vet.getId(), start.plusHours(2),
				start.plusHours(1)))
			.isFalse();
		assertThat(schedules.existsByVet_IdAndStartTimeLessThanAndEndTimeGreaterThan(vet.getId(), start.plusHours(4),
				start.plusHours(3)))
			.isFalse();
		assertThat(schedules.existsByVet_IdAndStartTimeLessThanAndEndTimeGreaterThan(otherVet.getId(),
				start.plusHours(1), start))
			.isFalse();
	}

	@Test
	void shouldUpdateOnlyMatchingStatusAndReloadGeneratedColumn() {
		Vet vet = new Vet();
		vet.setFirstName("Status");
		vet.setLastName("Fixture");
		entityManager.persist(vet);
		PetType type = new PetType();
		type.setName("status-fixture");
		entityManager.persist(type);
		Pet pet = new Pet();
		pet.setName("StatusFixture");
		pet.setBirthDate(LocalDate.of(2020, 1, 1));
		pet.setType(type);
		entityManager.persist(pet);
		Schedule schedule = persistSchedule(vet, LocalDateTime.of(2030, 1, 2, 10, 0));
		Integer scheduleId = schedule.getId();
		Integer petId = pet.getId();
		Appointment appointment = new Appointment();
		appointment.setPet(pet);
		appointment.setSchedule(schedule);
		appointment.setStatus(AppointmentStatus.BOOKED);
		entityManager.persist(appointment);
		entityManager.flush();
		entityManager.refresh(appointment);
		Integer id = appointment.getId();

		assertThat(appointments.updateStatusIfCurrent(id, AppointmentStatus.BOOKED, AppointmentStatus.CANCELLED))
			.isEqualTo(1);
		assertThat(entityManager.contains(appointment)).isFalse();
		assertThat(appointment.getStatus()).isEqualTo(AppointmentStatus.BOOKED);
		Appointment cancelled = appointments.findById(id).orElseThrow();
		assertThat(cancelled.getStatus()).isEqualTo(AppointmentStatus.CANCELLED);
		assertThat(cancelled.getActiveScheduleId()).isNull();
		assertThat(appointments.updateStatusIfCurrent(id, AppointmentStatus.BOOKED, AppointmentStatus.CANCELLED))
			.isZero();
		assertThat(appointments.updateStatusIfCurrent(id, AppointmentStatus.BOOKED, AppointmentStatus.COMPLETED))
			.isZero();
		assertThat(appointments.updateStatusIfCurrent(-1, AppointmentStatus.BOOKED, AppointmentStatus.CANCELLED))
			.isZero();
		assertThat(appointments.findById(id).orElseThrow().getStatus()).isEqualTo(AppointmentStatus.CANCELLED);

		Appointment replacement = new Appointment();
		replacement.setPet(entityManager.find(Pet.class, petId));
		replacement.setSchedule(entityManager.find(Schedule.class, scheduleId));
		replacement.setStatus(AppointmentStatus.BOOKED);
		entityManager.persist(replacement);
		Integer replacementId = replacement.getId();
		assertThat(replacementId).isNotEqualTo(id);
		assertThat(appointments.updateStatusIfCurrent(replacementId, AppointmentStatus.BOOKED,
				AppointmentStatus.COMPLETED))
			.isEqualTo(1);
		Appointment completed = appointments.findById(replacementId).orElseThrow();
		assertThat(completed.getStatus()).isEqualTo(AppointmentStatus.COMPLETED);
		assertThat(completed.getActiveScheduleId()).isNull();
		assertThat(appointments.updateStatusIfCurrent(replacementId, AppointmentStatus.BOOKED,
				AppointmentStatus.CANCELLED))
			.isZero();
		assertThat(appointments.updateStatusIfCurrent(replacementId, AppointmentStatus.BOOKED,
				AppointmentStatus.COMPLETED))
			.isZero();
		assertThat(appointments.findById(replacementId).orElseThrow().getStatus())
			.isEqualTo(AppointmentStatus.COMPLETED);
		assertThat(appointments.findById(id).orElseThrow().getStatus()).isEqualTo(AppointmentStatus.CANCELLED);
	}

	private Schedule persistSchedule(Vet vet, LocalDateTime start) {
		Schedule schedule = new Schedule();
		schedule.setVet(vet);
		schedule.setStartTime(start);
		schedule.setEndTime(start.plusHours(1));
		entityManager.persist(schedule);
		return schedule;
	}

}
