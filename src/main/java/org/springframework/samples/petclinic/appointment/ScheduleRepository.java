package org.springframework.samples.petclinic.appointment;

import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ScheduleRepository extends JpaRepository<Schedule, Integer> {

	// 这里使用的是派生查询
	List<Schedule> findByVet_Id(Integer vetId);

	boolean existsByVet_IdAndStartTimeLessThanAndEndTimeGreaterThan(Integer vetId, LocalDateTime newEndTime,
			LocalDateTime newStartTime);

	// Called only after locking the vet, in the same transaction. A current read
	// must see committed schedules even if an outer RR transaction has an old snapshot.
	// LIMIT 1：找到一条重叠排班就够了。FOR UPDATE：要求 InnoDB 执行加锁读取。
	@Query(value = """
			select id from schedules
			where vet_id = :vetId and start_time < :newEndTime and end_time > :newStartTime
			limit 1 for update
			""", nativeQuery = true)
	List<Integer> findOverlappingIdsForUpdate(@Param("vetId") Integer vetId,
			@Param("newEndTime") LocalDateTime newEndTime, @Param("newStartTime") LocalDateTime newStartTime);

	// 有@Query时，查询由注解中的JPQL定义，无需考方法名推导
	@Query("""
			select s
			from Schedule s
			where s.vet.id = :vetId
			    and s.startTime > :now
			    and not exists(
			        select a.id
			        from Appointment a
			        where a.schedule.id = s.id
			            and a.status =:status
			    )
			order by s.startTime asc
			""")
	List<Schedule> findAvailableSchedules(@Param("vetId") Integer vetId, @Param("now") LocalDateTime now,
			@Param("status") AppointmentStatus status);

}
