package vn.edu.uit.edulens.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.enums.ClassStatus;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface CourseClassRepository extends JpaRepository<CourseClass, UUID>, JpaSpecificationExecutor<CourseClass> {
    List<CourseClass> findByLecturerId(UUID lecturerId);
    List<CourseClass> findByLecturerIdAndStatus(UUID lecturerId, ClassStatus status);

    @Query("""
            select c from CourseClass c
            join fetch c.lecturer lecturer
            join fetch c.academicSemester semester
            where c.status = vn.edu.uit.edulens.entity.enums.ClassStatus.ACTIVE
              and (cast(:semesterId as uuid) is null or semester.id = :semesterId)
              and (:pattern = '' or lower(c.code) like :pattern escape '!'
                   or lower(c.name) like :pattern escape '!'
                   or lower(lecturer.fullName) like :pattern escape '!')
            order by c.code, c.id
            """)
    List<CourseClass> findEnrollmentCandidates(UUID semesterId, String pattern);

    long countByLecturerId(UUID lecturerId);
    boolean existsByLecturerIdAndStatus(UUID lecturerId, ClassStatus status);
    boolean existsByInviteCode(String inviteCode);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CourseClass c where c.id = :id")
    Optional<CourseClass> findForUpdateById(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CourseClass c where c.academicSemester.id = :semesterId order by c.id")
    List<CourseClass> findForUpdateBySemesterId(UUID semesterId);

    @Query("select c.academicSemester.id from CourseClass c where c.id = :classId")
    Optional<UUID> findSemesterIdByClassId(UUID classId);

    boolean existsByAcademicSemesterId(UUID semesterId);

    interface SemesterClassCount {
        UUID getSemesterId();
        long getClassCount();
        long getActiveClassCount();
    }

    @Query("""
            select c.academicSemester.id as semesterId, count(c) as classCount,
                   sum(case when c.status = vn.edu.uit.edulens.entity.enums.ClassStatus.ACTIVE
                       then 1 else 0 end) as activeClassCount
            from CourseClass c where c.academicSemester.id in :semesterIds
            group by c.academicSemester.id
            """)
    List<SemesterClassCount> countClassesBySemester(List<UUID> semesterIds);

    @Override
    @EntityGraph(attributePaths = {"lecturer", "academicSemester"})
    Page<CourseClass> findAll(Specification<CourseClass> specification, Pageable pageable);

    @Query("select distinct c.semester from CourseClass c order by c.semester desc")
    List<String> findAvailableSemesters();

    @EntityGraph(attributePaths = "lecturer")
    @Query("select c from CourseClass c")
    List<CourseClass> findAllWithLecturer();

    @EntityGraph(attributePaths = "lecturer")
    @Query("select c from CourseClass c where c.semester = :semester")
    List<CourseClass> findWithLecturerBySemester(@Param("semester") String semester);

    @EntityGraph(attributePaths = "lecturer")
    @Query("select c from CourseClass c where c.academicSemester.id = :semesterId")
    List<CourseClass> findWithLecturerBySemesterId(UUID semesterId);
}
