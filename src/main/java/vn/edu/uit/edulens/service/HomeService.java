package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.AssignmentItem;
import vn.edu.uit.edulens.dto.response.CourseClassItem;
import vn.edu.uit.edulens.dto.response.HomeSummaryResponse;
import vn.edu.uit.edulens.entity.Assignment;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.repository.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class HomeService {

    private final ClassMemberRepository classMemberRepository;
    private final CourseClassRepository courseClassRepository;
    private final AssignmentRepository assignmentRepository;
    private final SubmissionRepository submissionRepository;
    private final AttendanceSessionRepository attendanceSessionRepository;
    private final AttendanceRecordRepository attendanceRecordRepository;
    private final AttendanceSummaryService attendanceSummary;

    @Transactional(readOnly = true)
    public HomeSummaryResponse getSummary(UUID userId, Role role) {
        Instant now = Instant.now();
        List<CourseClassItem> courses = new ArrayList<>();
        List<AssignmentItem> allActiveAssignments = new ArrayList<>();

        long totalPossibleAttendance = 0;
        long totalPresentAttendance = 0;

        if (role == Role.ROLE_STUDENT) {
            List<ClassMember> memberships = classMemberRepository.findByStudentIdAndCourseClassStatus(userId, ClassStatus.ACTIVE);
            for (ClassMember member : memberships) {
                CourseClass cc = member.getCourseClass();
                if (cc == null) continue;

                int enrolled = (int) classMemberRepository.countByCourseClassId(cc.getId());
                long closedSessions = attendanceSessionRepository.countEligibleClosedSessions(cc.getId(), userId);
                long presentSessions = closedSessions > 0
                        ? attendanceRecordRepository.countPresentInClosedSessionsByStudent(cc.getId(), userId)
                        : 0;

                int progress = closedSessions > 0 ? (int) Math.round((presentSessions * 100.0) / closedSessions) : 0;
                totalPossibleAttendance += closedSessions;
                totalPresentAttendance += presentSessions;

                String lecturerName = cc.getLecturer() != null ? cc.getLecturer().getFullName() : "";
                String statusStr = cc.getStatus() != null ? cc.getStatus().name() : "ACTIVE";
                courses.add(new CourseClassItem(
                        cc.getId(),
                        cc.getCode(),
                        cc.getName(),
                        cc.getSemester(),
                        cc.getRoom(),
                        lecturerName,
                        cc.getInviteCode(),
                        statusStr,
                        progress,
                        enrolled
                ));

                List<Assignment> activeAssignments = assignmentRepository.findByCourseClassIdAndDeadlineAfterOrderByDeadlineAsc(cc.getId(), now);
                for (Assignment a : activeAssignments) {
                    boolean submitted = submissionRepository.existsByAssignmentIdAndStudentId(a.getId(), userId);
                    allActiveAssignments.add(new AssignmentItem(
                            a.getId(),
                            cc.getId(),
                            a.getTitle(),
                            cc.getName(),
                            a.getDeadline() != null ? a.getDeadline().toString() : "",
                            submitted
                    ));
                }
            }
        } else {
            List<CourseClass> classes = courseClassRepository.findByLecturerIdAndStatus(userId, ClassStatus.ACTIVE);
            for (CourseClass cc : classes) {
                int enrolled = (int) classMemberRepository.countByCourseClassId(cc.getId());
                var totals = attendanceSessionRepository.summarizeClosedAttendance(List.of(cc.getId())).stream()
                        .findFirst();
                int progress = totals.map(AttendanceSessionRepository.ClosedAttendanceTotals::getRate).orElse(0);
                if (totals.isPresent()) {
                    totalPossibleAttendance += totals.get().getExpectedCount();
                    totalPresentAttendance += totals.get().getPresentCount();
                }

                String lecturerName = cc.getLecturer() != null ? cc.getLecturer().getFullName() : "";
                String statusStr = cc.getStatus() != null ? cc.getStatus().name() : "ACTIVE";
                courses.add(new CourseClassItem(
                        cc.getId(),
                        cc.getCode(),
                        cc.getName(),
                        cc.getSemester(),
                        cc.getRoom(),
                        lecturerName,
                        cc.getInviteCode(),
                        statusStr,
                        progress,
                        enrolled
                ));

                List<Assignment> classAssignments = assignmentRepository.findByCourseClassIdOrderByDeadlineAsc(cc.getId());
                if (classAssignments == null || classAssignments.isEmpty()) {
                    classAssignments = assignmentRepository.findByCourseClassIdAndDeadlineAfterOrderByDeadlineAsc(cc.getId(), now);
                }
                for (Assignment a : classAssignments) {
                    boolean needsGrading = submissionRepository.existsByAssignmentIdAndScoreIsNull(a.getId())
                            || !submissionRepository.existsByAssignmentId(a.getId());
                    if (needsGrading) {
                        allActiveAssignments.add(new AssignmentItem(
                                a.getId(),
                                cc.getId(),
                                a.getTitle(),
                                cc.getName(),
                                a.getDeadline() != null ? a.getDeadline().toString() : "",
                                false
                        ));
                    }
                }
            }
        }

        int overallAttendanceRate = totalPossibleAttendance > 0
                ? (int) Math.round((totalPresentAttendance * 100.0) / totalPossibleAttendance)
                : 0;

        int pendingCount = 0;
        for (AssignmentItem item : allActiveAssignments) {
            if (!item.isSubmitted()) {
                pendingCount++;
            }
        }

        allActiveAssignments.sort(Comparator.comparing(AssignmentItem::getDueDate, Comparator.nullsLast(String::compareTo)));
        List<AssignmentItem> top5DueSoon = allActiveAssignments.stream()
                .limit(5)
                .collect(Collectors.toList());

        var summary = attendanceSummary.load(courses.stream().map(CourseClassItem::getId).toList(), now);
        UUID studentId = role == Role.ROLE_STUDENT ? userId : null;
        courses.forEach(course -> course.setAttendanceSummary(summary.forStudent(course.getId(), studentId)));
        var response = new HomeSummaryResponse(
                courses.size(),
                pendingCount,
                overallAttendanceRate,
                courses,
                top5DueSoon
        );
        response.setAttendanceSummary(summary.total(studentId));
        return response;
    }

    @Transactional(readOnly = true)
    public List<AssignmentItem> getAllGradingAssignments(UUID lecturerId) {
        List<AssignmentItem> allActiveAssignments = new ArrayList<>();
        if (lecturerId == null) {
            return allActiveAssignments;
        }

        List<CourseClass> classes = courseClassRepository.findByLecturerIdAndStatus(lecturerId, ClassStatus.ACTIVE);
        if (classes == null) {
            return allActiveAssignments;
        }

        for (CourseClass cc : classes) {
            List<Assignment> classAssignments = assignmentRepository.findByCourseClassIdOrderByDeadlineAsc(cc.getId());
            if (classAssignments == null) {
                continue;
            }
            for (Assignment a : classAssignments) {
                boolean needsGrading = submissionRepository.existsByAssignmentIdAndScoreIsNull(a.getId())
                        || !submissionRepository.existsByAssignmentId(a.getId());
                if (needsGrading) {
                    allActiveAssignments.add(new AssignmentItem(
                            a.getId(),
                            cc.getId(),
                            a.getTitle(),
                            cc.getName(),
                            a.getDeadline() != null ? a.getDeadline().toString() : "",
                            false
                    ));
                }
            }
        }

        allActiveAssignments.sort(Comparator.comparing(AssignmentItem::getDueDate, Comparator.nullsLast(String::compareTo)));
        return allActiveAssignments;
    }

    @Transactional(readOnly = true)
    public List<AssignmentItem> getAllUpcomingAssignments(UUID studentId) {
        List<AssignmentItem> allUpcomingAssignments = new ArrayList<>();
        if (studentId == null) {
            return allUpcomingAssignments;
        }

        Instant now = Instant.now();
        List<ClassMember> memberships = classMemberRepository.findByStudentIdAndCourseClassStatus(studentId, ClassStatus.ACTIVE);
        if (memberships == null) {
            return allUpcomingAssignments;
        }

        for (ClassMember member : memberships) {
            CourseClass cc = member.getCourseClass();
            if (cc == null) {
                continue;
            }
            List<Assignment> activeAssignments = assignmentRepository.findByCourseClassIdAndDeadlineAfterOrderByDeadlineAsc(cc.getId(), now);
            if (activeAssignments == null) {
                continue;
            }
            for (Assignment a : activeAssignments) {
                boolean submitted = submissionRepository.existsByAssignmentIdAndStudentId(a.getId(), studentId);
                allUpcomingAssignments.add(new AssignmentItem(
                        a.getId(),
                        cc.getId(),
                        a.getTitle(),
                        cc.getName(),
                        a.getDeadline() != null ? a.getDeadline().toString() : "",
                        submitted
                ));
            }
        }

        allUpcomingAssignments.sort(Comparator.comparing(AssignmentItem::getDueDate, Comparator.nullsLast(String::compareTo)));
        return allUpcomingAssignments;
    }
}
