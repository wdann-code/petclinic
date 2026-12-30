package org.springframework.samples.petclinic.appointment;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

@EnabledIfSystemProperty(named = "petclinic.mysql.transactions", matches = "true")
class AppointmentConcurrencyMySqlTests extends ConcurrentMySqlTestSupport {

	@MockitoSpyBean
	AppointmentRepository repository;

	@ParameterizedTest(name = "{0} distinct owners compete for one schedule")
	@ValueSource(ints = { 2, 10 })
	void distinctOwnersCompeteForOneSchedule(int threads) throws Exception {
		List<Callable<Integer>> tasks = new ArrayList<>();
		for (int i = 0; i < threads; i++) {
			int pet = petIds.get(i);
			tasks.add(() -> appointments.createAppointment(pet, bookingScheduleId).getId());
		}
		Outcomes<Integer> outcome = race("booking distinct owners " + threads, tasks, () -> {
		}, () -> {
		});
		assertThat(outcome.values()).hasSize(1);
		assertThat(outcome.failures()).hasSize(threads - 1).allSatisfy(this::assertBookingConflict);
		assertThat(
				count("select count(*) from appointments where schedule_id=? and status='BOOKED'", bookingScheduleId))
			.isEqualTo(1);
		assertThat(count("select count(*) from appointments where schedule_id=?", bookingScheduleId)).isEqualTo(1);
		assertThat(count("select count(*) from appointments where id=? and active_schedule_id=?",
				outcome.values().get(0), bookingScheduleId))
			.isEqualTo(1);
		System.out.printf("Day6 booking final: owners=%d, total=1, BOOKED=1%n", threads);
	}

	@Test
	void cancelledHistorySurvivesConcurrentRebooking() throws Exception {
		int original = appointments.createAppointment(petIds.get(0), bookingScheduleId).getId();
		assertThat(appointments.cancelAppointment(original).getStatus()).isEqualTo(AppointmentStatus.CANCELLED);
		Outcomes<Integer> outcome = race("cancel then rebook",
				List.of(() -> appointments.createAppointment(petIds.get(1), bookingScheduleId).getId(),
						() -> appointments.createAppointment(petIds.get(2), bookingScheduleId).getId()),
				() -> {
				}, () -> {
				});
		assertThat(outcome.values()).hasSize(1);
		assertThat(outcome.failures()).hasSize(1).allSatisfy(this::assertBookingConflict);
		assertThat(count("select count(*) from appointments where schedule_id=?", bookingScheduleId)).isEqualTo(2);
		assertThat(
				count("select count(*) from appointments where schedule_id=? and status='BOOKED'", bookingScheduleId))
			.isEqualTo(1);
		assertThat(count(
				"select count(*) from appointments where id=? and status='CANCELLED' and active_schedule_id is null",
				original))
			.isEqualTo(1);
		System.out.println("Day6 rebooking final: total=2, original CANCELLED=1, new BOOKED=1");
	}

	@Test
	void differentSchedulesBothInsertBeforeEitherCommits() throws Exception {
		int secondSchedule = schedules.createSchedule(vetIds.get(0), start, start.plusHours(1)).getId();
		CountDownLatch bothInserted = new CountDownLatch(2);
		CountDownLatch release = new CountDownLatch(1);
		doAnswer(invocation -> {
			Object result = mockingDetails(invocation.getMock()).getMockCreationSettings()
				.getDefaultAnswer()
				.answer(invocation);
			// IDENTITY has executed the actual INSERT, but the Service transaction is
			// still open.
			bothInserted.countDown();
			await(release, "Keep both real inserts uncommitted");
			return result;
		}).when(repository).save(any(Appointment.class));
		Outcomes<Integer> outcome = race("different schedules",
				List.of(() -> appointments.createAppointment(petIds.get(0), bookingScheduleId).getId(),
						() -> appointments.createAppointment(petIds.get(1), secondSchedule).getId()),
				() -> waitFor(bothInserted), release::countDown);
		assertThat(outcome.failures()).isEmpty();
		assertThat(outcome.values()).hasSize(2);
		for (int schedule : List.of(bookingScheduleId, secondSchedule)) {
			assertThat(count("select count(*) from appointments where schedule_id=? and status='BOOKED'", schedule))
				.isEqualTo(1);
		}
		System.out.println(
				"Day6 different schedules final: both actual INSERTs reached gate before either commit; BOOKED=1 each");
	}

	@Test
	void legalCancellationRequestsCompeteAfterBothReadBooked() throws Exception {
		int appointment = appointments.createAppointment(petIds.get(0), bookingScheduleId).getId();
		CountDownLatch bothRead = new CountDownLatch(2);
		CountDownLatch release = new CountDownLatch(1);
		doAnswer(invocation -> {
			@SuppressWarnings("unchecked")
			Optional<Appointment> found = (Optional<Appointment>) mockingDetails(invocation.getMock())
				.getMockCreationSettings()
				.getDefaultAnswer()
				.answer(invocation);
			if (found.isPresent() && found.get().getStatus() == AppointmentStatus.BOOKED) {
				bothRead.countDown();
				await(release, "Both legal cancel requests read BOOKED");
			}
			return found;
		}).when(repository).findById(appointment);
		Outcomes<AppointmentStatus> outcome = race("legal cancel requests",
				List.of(() -> appointments.cancelAppointment(appointment).getStatus(),
						() -> appointments.cancelAppointment(appointment).getStatus()),
				() -> waitFor(bothRead), release::countDown);
		assertThat(outcome.values()).containsExactly(AppointmentStatus.CANCELLED);
		assertThat(outcome.failures()).hasSize(1)
			.allSatisfy(failure -> assertThat(classify(failure)).isEqualTo(FailureKind.BUSINESS_CONFLICT));
		assertThat(count(
				"select count(*) from appointments where id=? and status='CANCELLED' and active_schedule_id is null",
				appointment))
			.isEqualTo(1);
		assertThat(count("select count(*) from appointments where schedule_id=?", bookingScheduleId)).isEqualTo(1);
		System.out.println("Day6 legal cancel final: one success, one conditional-update conflict, CANCELLED=1");
	}

	private record StatusAttempt(AppointmentStatus target, int affected, AppointmentStatus staleObjectStatus,
			boolean oldEntityDetached, boolean newEntityInstance, AppointmentStatus rereadStatus,
			Integer activeSchedule, long connectionId) {
	}

	@Test
	void repositoryConditionalUpdateSelectsOnlyOneTerminalStateAndClearsEntities() throws Exception {
		int appointment = appointments.createAppointment(petIds.get(0), bookingScheduleId).getId();
		CountDownLatch bothRead = new CountDownLatch(2);
		CountDownLatch release = new CountDownLatch(1);
		Outcomes<StatusAttempt> outcome = race("repository terminal states",
				List.of(() -> transition(appointment, AppointmentStatus.CANCELLED, bothRead, release),
						() -> transition(appointment, AppointmentStatus.COMPLETED, bothRead, release)),
				() -> waitFor(bothRead), release::countDown);
		assertThat(outcome.failures()).isEmpty();
		assertThat(outcome.values()).hasSize(2);
		assertThat(outcome.values().stream().mapToInt(StatusAttempt::affected).sum()).isEqualTo(1);
		assertThat(outcome.values()).extracting(StatusAttempt::affected).containsExactlyInAnyOrder(0, 1);
		assertThat(outcome.values().stream().map(StatusAttempt::connectionId).distinct().count()).isEqualTo(2);
		assertThat(outcome.values()).allSatisfy(attempt -> {
			assertThat(attempt.staleObjectStatus()).isEqualTo(AppointmentStatus.BOOKED);
			assertThat(attempt.oldEntityDetached()).isTrue();
			assertThat(attempt.newEntityInstance()).isTrue();
			if (attempt.affected() == 1) {
				assertThat(attempt.rereadStatus()).isEqualTo(attempt.target());
				assertThat(attempt.activeSchedule()).isNull();
			}
			else {
				// clear() clears the JPA context, not the existing RR Read View.
				assertThat(attempt.rereadStatus()).isEqualTo(AppointmentStatus.BOOKED);
			}
		});
		StatusAttempt winner = outcome.values()
			.stream()
			.filter(attempt -> attempt.affected() == 1)
			.findFirst()
			.orElseThrow();
		assertThat(count("select count(*) from appointments where id=? and status=? and active_schedule_id is null",
				appointment, winner.target().name()))
			.isEqualTo(1);
		System.out.printf("Day6 repository final: attempts=%s, finalStatus=%s, rowCount=1, affectedSum=1%n",
				outcome.values(), winner.target());
	}

	private StatusAttempt transition(int appointment, AppointmentStatus target, CountDownLatch bothRead,
			CountDownLatch release) {
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);
		transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
		return transaction.execute(status -> {
			Appointment old = repository.findById(appointment).orElseThrow();
			assertThat(old.getStatus()).isEqualTo(AppointmentStatus.BOOKED);
			assertThat(entities.contains(old)).isTrue();
			long connection = jdbc.queryForObject("select connection_id()", Long.class);
			bothRead.countDown();
			waitFor(release);
			int affected = repository.updateStatusIfCurrent(appointment, AppointmentStatus.BOOKED, target);
			boolean detached = !entities.contains(old);
			Appointment reread = repository.findById(appointment).orElseThrow();
			return new StatusAttempt(target, affected, old.getStatus(), detached, old != reread, reread.getStatus(),
					reread.getActiveScheduleId(), connection);
		});
	}

	private void waitFor(CountDownLatch latch) {
		try {
			await(latch, "Both workers reached the requested real database stage");
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

}
