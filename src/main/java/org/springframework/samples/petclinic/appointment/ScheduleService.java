package org.springframework.samples.petclinic.appointment;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.samples.petclinic.vet.Vet;
import org.springframework.samples.petclinic.vet.VetRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ScheduleService {

	private final ScheduleRepository schedules;

	private final VetRepository vets;

	private final Clock clock;

	public ScheduleService(ScheduleRepository schedules, VetRepository vets, Clock clock) {
		this.schedules = schedules;
		this.vets = vets;
		this.clock = clock;
	}

	@Transactional(isolation = Isolation.READ_COMMITTED)
	public Schedule createSchedule(Integer vetId, LocalDateTime startTime, LocalDateTime endTime) {

		LocalDateTime now = LocalDateTime.now(clock);
		if (!endTime.isAfter(startTime)) {
			throw new InvalidRequestException("结束时间必须晚于开始时间");
		}
		if (!startTime.isAfter(now)) {
			throw new InvalidRequestException("开始时间必须晚于当前时间");
		}
		// 第一次：查询并锁住vets中的医生记录，医生写锁，让对同医生的创建请求排队，决定医生创建事务串行
		Vet vet = vets.findByIdForUpdate(vetId).orElseThrow(() -> new ResourceNotFoundException("该医生不存在"));
		// 第二次：对schedules表做加锁的重叠检查，使用当前读 for update ，避免由于外层RR快照漏掉其他事务已经提交的排班。
		if (!schedules.findOverlappingIdsForUpdate(vetId, endTime, startTime).isEmpty()) {
			throw new BusinessConflictException("该医生存在重叠排班");
		}

		Schedule schedule = new Schedule();
		schedule.setVet(vet);
		schedule.setStartTime(startTime);
		schedule.setEndTime(endTime);
		return schedules.save(schedule);
	}

	@Transactional(readOnly = true)
	public List<Schedule> findSchedules(Integer vetId, boolean availableOnly) {
		// 1. 查询医生是否存在
		vets.findById(vetId).orElseThrow(() -> new ResourceNotFoundException("医生不存在"));
		// 2. 按 availableOnly 选择可预约排班或全部排班，不做空结果回退。
		if (availableOnly) {
			return schedules.findAvailableSchedules(vetId, LocalDateTime.now(clock), AppointmentStatus.BOOKED);
		}
		return schedules.findByVet_Id(vetId);
	}

}
