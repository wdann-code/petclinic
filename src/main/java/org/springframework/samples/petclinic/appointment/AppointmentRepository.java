package org.springframework.samples.petclinic.appointment;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface AppointmentRepository extends JpaRepository<Appointment, Integer> {

	boolean existsBySchedule_IdAndStatus(Integer scheduleId, AppointmentStatus status);

	// flushAutomatically = true：执行更新前，先同步当前待保存的实体修改。
	// clearAutomatically = true：更新后清空持久化上下文，避免后续查询拿到旧状态
	@Modifying(flushAutomatically = true, clearAutomatically = true) // 告诉springdat这条query执行更新操作
	@Transactional // 让更新在事务中执行，后续service会设置业务事务边界
	@Query("""
			update Appointment a
			set a.status = :targetStatus
			where a.id = :id
			  and a.status = :expectedStatus
			""")
	int updateStatusIfCurrent(@Param("id") Integer id, @Param("expectedStatus") AppointmentStatus expectedStatus,
			@Param("targetStatus") AppointmentStatus targetStatus);

}
