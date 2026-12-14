package vn.edu.uit.edulens.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import vn.edu.uit.edulens.entity.ScheduleException;
import vn.edu.uit.edulens.entity.enums.ScheduleExceptionStatus;
import vn.edu.uit.edulens.entity.enums.ScheduleExceptionType;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface ScheduleExceptionRepository
        extends JpaRepository<ScheduleException, UUID> {

    List<ScheduleException>
    findByCourseClassIdInAndStatusAndOriginalDate(
            List<UUID> classIds,
            ScheduleExceptionStatus status,
            LocalDate originalDate
    );

    List<ScheduleException>
    findByCourseClassIdInAndStatusAndOccurrenceDate(
            List<UUID> classIds,
            ScheduleExceptionStatus status,
            LocalDate occurrenceDate
    );

    boolean existsByClassScheduleIdAndOriginalDateAndExceptionTypeAndStatusNot(
            UUID scheduleId,
            LocalDate originalDate,
            ScheduleExceptionType type,
            ScheduleExceptionStatus status
    );

    @EntityGraph(attributePaths = "courseClass")
    Page<ScheduleException> findByCourseClassIdAndStatus(UUID classId, ScheduleExceptionStatus status, Pageable page);

    List<ScheduleException> findByCourseClassIdOrderByOriginalDateDesc(UUID classId);

    @EntityGraph(attributePaths = {"courseClass", "classSchedule"})
    List<ScheduleException> findByCourseClassIdInAndStatusOrderByOriginalDateDesc(List<UUID> classIds, ScheduleExceptionStatus status);

    List<ScheduleException> findByClassScheduleId(UUID scheduleId);

    List<ScheduleException> findByRelatedExceptionId(UUID relatedExceptionId);

    @Modifying
    @Query("delete from ScheduleException e where e.courseClass.id = :classId")
    void deleteAllForClass(UUID classId);

    void deleteByClassScheduleId(UUID scheduleId);
}
