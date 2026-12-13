package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.edu.uit.edulens.dto.request.AttendanceCheckInRequest;
import vn.edu.uit.edulens.dto.request.AttendanceLocationRequest;
import vn.edu.uit.edulens.dto.request.OpenAttendanceSessionRequest;
import vn.edu.uit.edulens.dto.response.AttendanceCheckInResponse;
import vn.edu.uit.edulens.dto.response.LiveAttendanceSessionResponse;
import vn.edu.uit.edulens.dto.response.TodayScheduleItem;
import vn.edu.uit.edulens.entity.AttendanceRecord;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.AttendanceStatus;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.SemesterStatus;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AttendanceRecordRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AttendanceService {

    private static final double EARTH_RADIUS_METERS = 6_371_000.0;
    private static final double RADIUS_METERS = 50.0;
    private static final double MAX_ACCURACY_METERS = 50.0;
    private static final long MAX_SAMPLE_AGE_MS = 30_000L;

    private final AttendanceSessionRepository attendanceSessionRepository;
    private final AttendanceRecordRepository attendanceRecordRepository;
    private final ClassMemberRepository classMemberRepository;
    private final CourseClassRepository courseClassRepository;
    private final ScheduleService scheduleService;

    private Clock clock = Clock.systemUTC();

    @Autowired(required = false)
    void setClock(Clock clock) {
        this.clock = clock;
    }

    @Autowired(required = false)
    private SimpMessagingTemplate messagingTemplate;

    @Autowired(required = false)
    private NotificationService notificationService;

    @Transactional
    public LiveAttendanceSessionResponse openSession(UUID classId, OpenAttendanceSessionRequest request, UUID lecturerId) {
        CourseClass course = courseClassRepository.findForUpdateById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
        verifyClassOwner(course, lecturerId);
        if (course.getStatus() == ClassStatus.ARCHIVED) {
            throw new AppException(ErrorCode.CLASS_ARCHIVED);
        }
        requireBeforeSemesterCutoff(course, clock.instant());
        if (request == null || request.occurrenceKey() == null || request.occurrenceKey().isBlank()) {
            throw new AppException(ErrorCode.OCCURRENCE_NOT_ACTIVE);
        }

        AttendanceSession existing = attendanceSessionRepository
                .findForUpdateByOccurrence(classId, request.occurrenceKey()).orElse(null);
        if (existing != null) {
            return snapshotOrCloseExpired(existing);
        }

        Instant now = clock.instant();
        TodayScheduleItem occurrence = activeOccurrence(classId, request.occurrenceKey(), now);
        AttendanceLocationRequest location = requireLocation(request.location());
        Instant deadline = atSchool(occurrence.getDate(), occurrence.getEndTime());
        Instant openedAt = clock.instant();
        requireBeforeSemesterCutoff(course, openedAt);
        if (!openedAt.isBefore(deadline)) {
            throw new AppException(ErrorCode.OCCURRENCE_NOT_ACTIVE);
        }
        AttendanceSession session = attendanceSessionRepository.saveAndFlush(AttendanceSession.builder()
                .courseClass(course)
                .occurrenceKey(request.occurrenceKey())
                .scheduledEndAt(deadline)
                .latitude(location.latitude())
                .longitude(location.longitude())
                .radiusMeters(RADIUS_METERS)
                .createdAt(openedAt)
                .build());

        if (notificationService != null) notificationService.notifyClassStudents(classId,
                "Điểm danh đang mở: " + course.getName(),
                "Phiên điểm danh lớp " + course.getCode() + " đang mở đến " + deadline.atZone(ScheduleService.SCHOOL_ZONE).toLocalTime() + ".",
                Map.of("type", "ATTENDANCE_SESSION_OPEN", "sessionId", session.getId().toString()));
        refreshStudentNotificationsAfterCommit(classId);
        return toLiveSessionResponse(session);
    }

    private void requireBeforeSemesterCutoff(CourseClass course, Instant now) {
        var semester = course.getAcademicSemester();
        if (semester != null && semester.getStatus() != SemesterStatus.ARCHIVED
                && ClassEnrollmentPolicy.isConfigured(semester) && !now.isBefore(semester.getAutoArchiveAt())) {
            throw new AppException(ErrorCode.CLASS_ARCHIVED, "Học kỳ đã đến hạn lưu trữ");
        }
    }

    private TodayScheduleItem activeOccurrence(UUID classId, String key, Instant now) {
        LocalDate date = now.atZone(ScheduleService.SCHOOL_ZONE).toLocalDate();
        return scheduleService.occurrencesOn(List.of(classId), date).stream()
                .filter(item -> key.equals(item.getOccurrenceKey()))
                .filter(item -> !now.isBefore(atSchool(date, item.getStartTime()))
                        && now.isBefore(atSchool(date, item.getEndTime())))
                .findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.OCCURRENCE_NOT_ACTIVE));
    }

    private static Instant atSchool(LocalDate date, LocalTime time) {
        return date.atTime(time).atZone(ScheduleService.SCHOOL_ZONE).toInstant();
    }

    @Transactional
    public LiveAttendanceSessionResponse getLiveSession(UUID sessionId, UUID lecturerId) {
        AttendanceSession session = lockedLecturerSession(sessionId, lecturerId);
        return snapshotOrCloseExpired(session);
    }

    @Transactional
    public LiveAttendanceSessionResponse closeSession(UUID sessionId, UUID lecturerId) {
        AttendanceSession session = lockedLecturerSession(sessionId, lecturerId);
        return closeLockedSession(session, clock.instant());
    }

    @Transactional
    public void closeExpiredSession(UUID sessionId) {
        attendanceSessionRepository.findForExpiryById(sessionId).ifPresent(session -> {
            Instant now = clock.instant();
            if (session.getStatus() == SessionStatus.OPEN && !session.isOpenAt(now)) {
                closeLockedSession(session, now);
            }
        });
    }

    // The caller holds the class lock, so no session can open between this check and the membership write.
    RosterChange lockSessionsForRosterChange(UUID classId) {
        List<AttendanceSession> sessions = attendanceSessionRepository.findOpenForRosterChange(classId);
        Instant effectiveAt = clock.instant();
        List<AttendanceSession> openSessions = new ArrayList<>();
        for (AttendanceSession session : sessions) {
            if (session.isOpenAt(effectiveAt)) {
                openSessions.add(session);
            } else {
                closeLockedSession(session, effectiveAt);
            }
        }
        return new RosterChange(effectiveAt, openSessions);
    }

    void publishRosterChange(RosterChange change) {
        for (AttendanceSession session : change.openSessions()) {
            session.setRevision(session.getRevision() + 1);
            publishSnapshot(session);
        }
    }

    void preserveWithdrawalAttendance(RosterChange change, ClassMember membership) {
        User student = membership.getStudent();
        for (AttendanceSession session : change.openSessions()) {
            if (session.getOccurrenceKey() != null && !membership.getJoinedAt().isAfter(change.effectiveAt())
                    && !attendanceRecordRepository.existsBySessionIdAndStudentId(session.getId(), student.getId())) {
                attendanceRecordRepository.save(AttendanceRecord.builder().session(session).student(student)
                        .scannedAt(change.effectiveAt()).status(AttendanceStatus.ABSENT).build());
            }
        }
    }

    void clearWithdrawalAbsencesForReenrollment(RosterChange change, UUID studentId) {
        for (AttendanceSession session : change.openSessions()) {
            if (session.getOccurrenceKey() != null) {
                // Unmarked absences in an open occurrence only reserve eligibility for a withdrawn student.
                attendanceRecordRepository.findBySessionIdAndStudentId(session.getId(), studentId)
                        .filter(record -> record.getStatus() == AttendanceStatus.ABSENT
                                && record.getManuallyUpdatedBy() == null && record.getDeviceId() == null)
                        .ifPresent(attendanceRecordRepository::delete);
            }
        }
    }

    record RosterChange(Instant effectiveAt, List<AttendanceSession> openSessions) {}

    private LiveAttendanceSessionResponse snapshotOrCloseExpired(AttendanceSession session) {
        Instant now = clock.instant();
        return session.getStatus() == SessionStatus.OPEN && !session.isOpenAt(now)
                ? closeLockedSession(session, now) : toLiveSessionResponse(session);
    }

    LiveAttendanceSessionResponse closeLockedSession(AttendanceSession session, Instant now) {
        if (session.getStatus() == SessionStatus.CLOSED) {
            return toLiveSessionResponse(session);
        }
        markClosed(session, now);
        freezeRoster(session);
        attendanceSessionRepository.saveAndFlush(session);
        return publishSnapshot(session);
    }

    static void markClosed(AttendanceSession session, Instant now) {
        Instant end = session.getScheduledEndAt();
        session.setClosedAt(end != null && end.isBefore(now) ? end : now);
        session.setStatus(SessionStatus.CLOSED);
        session.setRevision(session.getRevision() + 1);
    }

    void freezeRoster(AttendanceSession session) {
        if (session.getOccurrenceKey() == null) {
            return;
        }
        var recorded = attendanceRecordRepository.findWithStudentBySessionId(session.getId()).stream()
                .map(record -> record.getStudent().getId()).collect(Collectors.toSet());
        List<AttendanceRecord> missing = classMemberRepository
                .findWithStudentByCourseClassId(session.getCourseClass().getId()).stream()
                .filter(member -> !member.getJoinedAt().isAfter(session.getClosedAt()))
                .map(ClassMember::getStudent)
                .filter(student -> !recorded.contains(student.getId()))
                .map(student -> AttendanceRecord.builder().session(session).student(student)
                        .scannedAt(session.getClosedAt()).status(AttendanceStatus.ABSENT).build())
                .toList();
        if (!missing.isEmpty()) {
            attendanceRecordRepository.saveAll(missing);
        }
    }

    @Transactional
    public AttendanceCheckInResponse checkIn(UUID studentId, AttendanceCheckInRequest request) {
        if (request == null || request.sessionId() == null || request.deviceId() == null
                || request.deviceId().isBlank() || request.deviceId().length() > 255) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        AttendanceSession session = lockedSession(request.sessionId());
        User student = requireMember(session, studentId);
        if (session.getOccurrenceKey() == null) {
            throw new AppException(ErrorCode.SESSION_CLOSED);
        }

        UUID id = session.getId();
        String deviceId = request.deviceId().trim();
        AttendanceRecord record = attendanceRecordRepository.findBySessionIdAndStudentId(id, studentId).orElse(null);
        if (record != null && deviceId.equals(record.getDeviceId())) {
            return checkInResponse(session, record);
        }
        requireOpen(session, clock.instant());
        if (attendanceRecordRepository.findBySessionIdAndDeviceId(id, deviceId).isPresent()) {
            throw new AppException(ErrorCode.DEVICE_ALREADY_USED);
        }
        if (record != null && record.getDeviceId() != null) {
            throw new AppException(ErrorCode.ALREADY_CHECKED_IN);
        }
        if (record != null && record.getStatus() == AttendanceStatus.ABSENT) {
            throw new AppException(ErrorCode.ATTENDANCE_MARKED_ABSENT);
        }

        AttendanceLocationRequest location = requireLocation(request.location());
        double distance = calculateHaversineMeters(session.getLatitude(), session.getLongitude(),
                location.latitude(), location.longitude());
        if (distance > session.getRadiusMeters()) {
            throw new AppException(ErrorCode.GPS_OUT_OF_RANGE);
        }

        Instant now = clock.instant();
        requireOpen(session, now);
        if (record == null) {
            record = newRecord(session, student, now);
        }
        record.setScannedAt(now.truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        record.setDeviceId(deviceId);
        record.setLatitude(location.latitude());
        record.setLongitude(location.longitude());
        record.setStatus(AttendanceStatus.PRESENT);
        record = attendanceRecordRepository.saveAndFlush(record);
        session.setRevision(session.getRevision() + 1);
        publishSnapshot(session);
        return checkInResponse(session, record);
    }

    @Transactional
    public LiveAttendanceSessionResponse updateStudent(UUID sessionId, UUID studentId,
                                                         AttendanceStatus status, UUID lecturerId) {
        AttendanceSession session = lockedLecturerSession(sessionId, lecturerId);

        Instant now = clock.instant();
        requireOpen(session, now);
        User student = requireMember(session, studentId);
        AttendanceRecord record = attendanceRecordRepository.findBySessionIdAndStudentId(sessionId, studentId)
                .orElseGet(() -> newRecord(session, student, now));
        if (record.getId() != null && status == record.getStatus()
                && lecturerId.equals(record.getManuallyUpdatedBy())) {
            return toLiveSessionResponse(session);
        }

        requireOpen(session, clock.instant());
        record.setStatus(status);
        record.setManuallyUpdatedBy(lecturerId);
        record.setManuallyUpdatedAt(now);
        attendanceRecordRepository.saveAndFlush(record);
        session.setRevision(session.getRevision() + 1);
        return publishSnapshot(session);
    }

    private static AttendanceRecord newRecord(AttendanceSession session, User student, Instant time) {
        return AttendanceRecord.builder().session(session).student(student).scannedAt(time).build();
    }

    private AttendanceSession lockedSession(UUID id) {
        return attendanceSessionRepository.findForUpdateById(id)
                .orElseThrow(() -> new AppException(ErrorCode.SESSION_NOT_FOUND));
    }

    private AttendanceSession lockedLecturerSession(UUID sessionId, UUID lecturerId) {
        // Match the class-first order used by reassignment, attendance opening, and roster changes.
        UUID classId = attendanceSessionRepository.findClassIdBySessionId(sessionId)
                .orElseThrow(() -> new AppException(ErrorCode.SESSION_NOT_FOUND));
        CourseClass course = courseClassRepository.findForUpdateById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.SESSION_NOT_FOUND));
        verifyClassOwner(course, lecturerId);
        return lockedSession(sessionId);
    }

    private User requireMember(AttendanceSession session, UUID studentId) {
        return classMemberRepository.findByCourseClassIdAndStudentId(session.getCourseClass().getId(), studentId)
                .map(ClassMember::getStudent)
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }

    private static void requireOpen(AttendanceSession session, Instant now) {
        if (session.getOccurrenceKey() == null || !session.isOpenAt(now)) {
            throw new AppException(ErrorCode.SESSION_CLOSED);
        }
    }

    private static void verifyClassOwner(CourseClass course, UUID lecturerId) {
        if (lecturerId == null || course == null || course.getLecturer() == null
                || !lecturerId.equals(course.getLecturer().getId())) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
    }

    static AttendanceLocationRequest requireLocation(AttendanceLocationRequest location) {
        if (location == null || !validCoordinate(location.latitude(), 90)
                || !validCoordinate(location.longitude(), 180) || location.isMock() == null
                || location.ageMillis() == null || location.ageMillis() < 0
                || location.ageMillis() > MAX_SAMPLE_AGE_MS) {
            throw new AppException(ErrorCode.LOCATION_UNAVAILABLE);
        }
        if (location.isMock()) {
            throw new AppException(ErrorCode.LOCATION_MOCK);
        }
        Double accuracy = location.accuracyMeters();
        if (accuracy == null || !Double.isFinite(accuracy) || accuracy <= 0 || accuracy > MAX_ACCURACY_METERS) {
            throw new AppException(ErrorCode.LOCATION_INACCURATE);
        }
        return location;
    }

    private static boolean validCoordinate(Double position, double limit) {
        return position != null && Double.isFinite(position) && Math.abs(position) <= limit;
    }

    private AttendanceCheckInResponse checkInResponse(AttendanceSession session, AttendanceRecord record) {
        CourseClass course = session.getCourseClass();
        Double distance = record.getLatitude() == null || record.getLongitude() == null ? null
                : Math.round(calculateHaversineMeters(session.getLatitude(), session.getLongitude(),
                        record.getLatitude(), record.getLongitude()) * 10) / 10.0;
        return AttendanceCheckInResponse.builder()
                .recordId(record.getId()).sessionId(session.getId())
                .classCode(course.getCode()).className(course.getName()).room(course.getRoom())
                .lecturerName(course.getLecturer().getFullName())
                .scannedAt(record.getScannedAt().toString()).deviceId(record.getDeviceId())
                .status(record.getStatus().name()).source(record.getSource()).distanceMeters(distance)
                .build();
    }

    public LiveAttendanceSessionResponse toLiveSessionResponse(AttendanceSession session) {
        CourseClass course = session.getCourseClass();
        boolean open = session.getStatus() == SessionStatus.OPEN;
        Map<UUID, AttendanceRecord> byStudent = attendanceRecordRepository.findWithStudentBySessionId(session.getId())
                .stream().collect(Collectors.toMap(record -> record.getStudent().getId(), Function.identity()));
        var roster = session.getOccurrenceKey() != null && session.getStatus() == SessionStatus.CLOSED
                ? byStudent.values().stream().map(AttendanceRecord::getStudent)
                : classMemberRepository.findWithStudentByCourseClassId(course.getId()).stream()
                        .map(ClassMember::getStudent);
        List<LiveAttendanceSessionResponse.AttendeeItem> attendees = roster
                .map(student -> attendee(student, byStudent.get(student.getId()), open))
                .sorted(Comparator.comparing(LiveAttendanceSessionResponse.AttendeeItem::getStudentCode,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(LiveAttendanceSessionResponse.AttendeeItem::getStudentId))
                .toList();
        int present = (int) attendees.stream().filter(item -> "PRESENT".equals(item.getStatus())).count();
        int absent = (int) attendees.stream().filter(item -> "ABSENT".equals(item.getStatus())).count();
        return LiveAttendanceSessionResponse.builder()
                .sessionId(session.getId()).classId(course.getId()).classCode(course.getCode())
                .className(course.getName()).room(course.getRoom()).status(open ? "OPEN" : "CLOSED")
                .createdAt(session.getCreatedAt().toString())
                .scheduledEndAt(session.getScheduledEndAt() == null ? null : session.getScheduledEndAt().toString())
                .revision(session.getRevision()).totalStudents(attendees.size()).presentCount(present)
                .absentCount(absent).pendingCount(attendees.size() - present - absent).attendees(attendees)
                .build();
    }

    private LiveAttendanceSessionResponse.AttendeeItem attendee(User student, AttendanceRecord record, boolean open) {
        String status = record == null ? (open ? "PENDING" : "ABSENT") : record.getStatus().name();
        return LiveAttendanceSessionResponse.AttendeeItem.builder()
                .studentId(student.getId()).studentName(student.getFullName())
                .studentCode(student.getStudentId())
                .avatarInitial(ClassService.extractLecturerInitial(student.getFullName()))
                .source(record == null ? null : record.getSource())
                .status(status).scannedAt("PRESENT".equals(status) ? record.getScannedAt().toString() : null)
                .build();
    }

    private LiveAttendanceSessionResponse publishSnapshot(AttendanceSession session) {
        LiveAttendanceSessionResponse response = toLiveSessionResponse(session);
        broadcastLiveSessionAfterCommit(session.getId(), response);
        return response;
    }

    public void broadcastLiveSessionAfterCommit(UUID sessionId, LiveAttendanceSessionResponse response) {
        if (messagingTemplate != null) {
            afterCommit(() -> {
                try {
                    messagingTemplate.convertAndSend("/topic/attendance-sessions/" + sessionId + "/live", response);
                } catch (Exception error) {
                    log.warn("Failed to broadcast attendance session {}", sessionId, error);
                }
            });
        }
    }

    private void refreshStudentNotificationsAfterCommit(UUID classId) {
        if (messagingTemplate != null) {
            afterCommit(() -> {
                try {
                    for (String recipient : classMemberRepository.findStudentEmailsByCourseClassId(classId)) {
                        messagingTemplate.convertAndSendToUser(recipient, NotificationService.USER_DESTINATION,
                                NotificationService.REFRESH_SIGNAL);
                    }
                } catch (RuntimeException error) {
                    log.warn("Failed to signal student notification refresh for class {}: {}", classId,
                            error.getClass().getSimpleName());
                }
            });
        }
    }

    private void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    static double calculateHaversineMeters(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.pow(Math.sin(dLat / 2.0), 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.pow(Math.sin(dLon / 2.0), 2);
        return EARTH_RADIUS_METERS * 2 * Math.asin(Math.sqrt(Math.min(1.0, a)));
    }
}
