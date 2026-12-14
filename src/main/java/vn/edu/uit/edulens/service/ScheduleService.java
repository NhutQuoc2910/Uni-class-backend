package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.request.CreateClassScheduleRequest;
import vn.edu.uit.edulens.dto.request.CreateScheduleExceptionRequest;
import vn.edu.uit.edulens.dto.response.ClassScheduleResponse;
import vn.edu.uit.edulens.dto.response.ScheduleExceptionResponse;
import vn.edu.uit.edulens.dto.response.SemesterScheduleResponse;
import vn.edu.uit.edulens.dto.response.TodayScheduleItem;
import vn.edu.uit.edulens.entity.AttendanceRecord;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.ClassSchedule;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.ScheduleException;
import vn.edu.uit.edulens.entity.enums.AttendanceStatus;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.ScheduleExceptionStatus;
import vn.edu.uit.edulens.entity.enums.ScheduleExceptionType;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AttendanceRecordRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.ClassScheduleRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.ScheduleExceptionRepository;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ScheduleService {

    @org.springframework.beans.factory.annotation.Autowired
    private NotificationService notificationService;

    private void notifySchedule(UUID classId, ScheduleException e, boolean revoked) {
        if (notificationService == null) return;
        String title = revoked ? "Thu hồi thay đổi lịch học" : e.getExceptionType() == ScheduleExceptionType.CANCELLED ? "Thông báo nghỉ học" : e.getExceptionType() == ScheduleExceptionType.MAKEUP ? "Thông báo học bù" : "Thông báo đổi lịch học";
        LocalDate affectedDate = e.getExceptionType() == ScheduleExceptionType.MAKEUP
                ? e.getOccurrenceDate() : e.getOriginalDate();
        String body = "Ngày: " + affectedDate
                + (e.getStartTime() == null ? "" : " – " + e.getStartTime())
                + (e.getEndTime() == null ? "" : " đến " + e.getEndTime())
                + (e.getRoom() == null ? "" : " – Phòng " + e.getRoom());
        notificationService.notifyClassStudents(classId, title, body, java.util.Map.of("type", "SCHEDULE", "exceptionId", e.getId().toString()));
    }

    static final ZoneId SCHOOL_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final CourseClassRepository courseClassRepository;
    private final ClassScheduleRepository classScheduleRepository;
    private final ScheduleExceptionRepository scheduleExceptionRepository;
    private final ClassMemberRepository classMemberRepository;
    private final AttendanceSessionRepository attendanceSessions;
    private final AttendanceRecordRepository attendanceRecords;

    @Transactional
    public ClassScheduleResponse createSchedule(
            UUID classId,
            UUID lecturerId,
            CreateClassScheduleRequest request
    ) {
        CourseClass cc = lockOwnedClass(classId, lecturerId);

        validateScheduleRequest(request);

        ClassSchedule schedule = ClassSchedule.builder()
                .id(UUID.randomUUID())
                .courseClass(cc)
                .dayOfWeek(request.getDayOfWeek())
                .startTime(request.getStartTime())
                .endTime(request.getEndTime())
                .room(normalizeRoom(request.getRoom(), cc.getRoom()))
                .startDate(request.getStartDate())
                .endDate(request.getEndDate())
                .build();

        validateNoRecurringOverlap(schedule, null);

        return toScheduleResponse(classScheduleRepository.save(schedule));
    }


    @Transactional(readOnly = true)
    public List<ClassScheduleResponse> getClassSchedules(
            UUID classId,
            UUID userId
    ) {
        CourseClass cc = courseClassRepository.findById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));

        boolean isLecturer = cc.getLecturer() != null && cc.getLecturer().getId().equals(userId);
        boolean isEnrolled = classMemberRepository.existsByCourseClassIdAndStudentId(classId, userId);

        if (!isLecturer && !isEnrolled) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        List<ClassSchedule> schedules =
                classScheduleRepository.findByCourseClassId(classId);

        List<ClassScheduleResponse> result = new ArrayList<>();

        for (ClassSchedule schedule : schedules) {
            result.add(toScheduleResponse(schedule));
        }

        return result;
    }

    @Transactional(readOnly = true)
    public List<ScheduleExceptionResponse> getClassExceptions(
            UUID classId,
            UUID userId,
            Role role
    ) {
        List<ScheduleException> exceptions;

        if (role == Role.ROLE_LECTURER) {
            getOwnedClass(classId, userId);
            exceptions = scheduleExceptionRepository
                    .findByCourseClassIdOrderByOriginalDateDesc(classId);
        } else if (role == Role.ROLE_STUDENT) {
            if (!courseClassRepository.existsById(classId)) {
                throw new AppException(ErrorCode.CLASS_NOT_FOUND);
            }
            if (!classMemberRepository.existsByCourseClassIdAndStudentId(classId, userId)) {
                throw new AppException(ErrorCode.FORBIDDEN);
            }
            exceptions = scheduleExceptionRepository
                    .findByCourseClassIdInAndStatusOrderByOriginalDateDesc(
                            List.of(classId),
                            ScheduleExceptionStatus.PUBLISHED
                    );
        } else {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        List<ScheduleExceptionResponse> result = new ArrayList<>();
        for (ScheduleException ex : exceptions) {
            result.add(toExceptionResponse(ex));
        }
        return result;
    }


    @Transactional
    public ClassScheduleResponse updateSchedule(
            UUID classId,
            UUID scheduleId,
            UUID lecturerId,
            CreateClassScheduleRequest request
    ) {
        CourseClass cc = lockOwnedClass(classId, lecturerId);

        validateScheduleRequest(request);

        ClassSchedule schedule = classScheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new AppException(ErrorCode.SCHEDULE_NOT_FOUND));

        if (schedule.getCourseClass() == null
                || !schedule.getCourseClass().getId().equals(classId)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        LocalDate today = LocalDate.now(SCHOOL_ZONE);
        List<ScheduleException> exceptions = scheduleExceptionRepository.findByClassScheduleId(scheduleId);
        String room = normalizeRoom(request.getRoom(), cc.getRoom());
        if (!request.getDayOfWeek().equals(schedule.getDayOfWeek())
                || !request.getStartTime().equals(schedule.getStartTime())
                || !request.getEndTime().equals(schedule.getEndTime())
                || !Objects.equals(room, schedule.getRoom())
                || today.isBefore(request.getStartDate()) || today.isAfter(request.getEndDate())) {
            requireNoIssuedSession(classId, regularKeysOn(scheduleId, today, exceptions));
        }

        for (ScheduleException change : exceptions) {
            if (change.getStatus() == ScheduleExceptionStatus.PUBLISHED
                    && change.getExceptionType() == ScheduleExceptionType.MODIFIED
                    && appliesOn(request, change.getOriginalDate())) {
                validateEffectiveTimes(request.getStartTime(), request.getEndTime(), change);
            }
        }

        schedule.setDayOfWeek(request.getDayOfWeek());
        schedule.setStartTime(request.getStartTime());
        schedule.setEndTime(request.getEndTime());
        schedule.setRoom(room);
        schedule.setStartDate(request.getStartDate());
        schedule.setEndDate(request.getEndDate());

        validateNoRecurringOverlap(schedule, scheduleId);

        return toScheduleResponse(classScheduleRepository.save(schedule));
    }

    @Transactional
    public void deleteSchedule(UUID classId, UUID scheduleId, UUID lecturerId) {
        lockOwnedClass(classId, lecturerId);

        ClassSchedule schedule = classScheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new AppException(ErrorCode.SCHEDULE_NOT_FOUND));

        if (schedule.getCourseClass() == null || !schedule.getCourseClass().getId().equals(classId)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        List<ScheduleException> exceptions = scheduleExceptionRepository.findByClassScheduleId(scheduleId);
        LocalDate today = LocalDate.now(SCHOOL_ZONE);
        List<String> keys = regularKeysOn(scheduleId, today, exceptions);
        for (ScheduleException ex : exceptions) {
            if (ex.getExceptionType() == ScheduleExceptionType.MAKEUP && today.equals(ex.getOccurrenceDate())) {
                keys.add(makeupKey(ex.getId()));
            }
        }
        requireNoIssuedSession(classId, keys);
        if (!exceptions.isEmpty()) {
            for (ScheduleException ex : exceptions) {
                List<ScheduleException> dependents = scheduleExceptionRepository.findByRelatedExceptionId(ex.getId());
                if (dependents != null && !dependents.isEmpty()) {
                    for (ScheduleException dep : dependents) {
                        dep.setRelatedException(null);
                    }
                    scheduleExceptionRepository.saveAll(dependents);
                }
                ex.setRelatedException(null);
            }
            scheduleExceptionRepository.saveAll(exceptions);
            scheduleExceptionRepository.deleteAll(exceptions);
        }

        classScheduleRepository.delete(schedule);
    }

    private void validateScheduleRequest(CreateClassScheduleRequest request) {
        if (request == null
                || request.getDayOfWeek() == null
                || request.getStartTime() == null
                || request.getEndTime() == null
                || request.getStartDate() == null
                || request.getEndDate() == null) {
            throw new AppException(
                    ErrorCode.INVALID_INPUT,
                    "Vui lòng nhập đầy đủ thứ, giờ học và thời gian áp dụng"
            );
        }

        if (request.getDayOfWeek() < 1 || request.getDayOfWeek() > 7) {
            throw new AppException(
                    ErrorCode.INVALID_INPUT,
                    "Thứ trong tuần phải nằm trong khoảng từ 1 đến 7"
            );
        }

        if (!request.getEndTime().isAfter(request.getStartTime())) {
            throw new AppException(
                    ErrorCode.INVALID_INPUT,
                    "Giờ kết thúc phải sau giờ bắt đầu"
            );
        }

        if (request.getEndDate().isBefore(request.getStartDate())) {
            throw new AppException(
                    ErrorCode.INVALID_INPUT,
                    "Ngày kết thúc không được trước ngày bắt đầu"
            );
        }
    }

    private void validateNoRecurringOverlap(
            ClassSchedule target,
            UUID excludedScheduleId
    ) {
        List<ClassSchedule> existingSchedules =
                classScheduleRepository.findByCourseClassId(
                        target.getCourseClass().getId()
                );

        for (ClassSchedule existing : existingSchedules) {

            if (excludedScheduleId != null
                    && existing.getId().equals(excludedScheduleId)) {
                continue;
            }


            if (!existing.getDayOfWeek().equals(target.getDayOfWeek())) {
                continue;
            }

  
            boolean dateOverlap =
                    !target.getEndDate().isBefore(existing.getStartDate())
                    && !target.getStartDate().isAfter(existing.getEndDate());

            if (!dateOverlap) {
                continue;
            }

            boolean timeOverlap =
                    target.getStartTime().isBefore(existing.getEndTime())
                    && target.getEndTime().isAfter(existing.getStartTime());

            if (timeOverlap) {
                throw new AppException(
                        ErrorCode.SCHEDULE_CONFLICT,
                        "Lịch học bị trùng với lịch khác trong cùng lớp"
                );
            }
        }
    }

  

    private CourseClass getOwnedClass(UUID classId, UUID lecturerId) {
        return requireOwnedClass(courseClassRepository.findById(classId), lecturerId);
    }

    private CourseClass lockOwnedClass(UUID classId, UUID lecturerId) {
        return requireOwnedClass(courseClassRepository.findForUpdateById(classId), lecturerId);
    }

    private CourseClass requireOwnedClass(Optional<CourseClass> result, UUID lecturerId) {
        CourseClass cc = result.orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));

        if (cc.getLecturer() == null
                || !cc.getLecturer().getId().equals(lecturerId)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        if (cc.getStatus() == ClassStatus.ARCHIVED) {
            throw new AppException(ErrorCode.CLASS_ARCHIVED);
        }

        return cc;
    }



    private String normalizeRoom(String room, String defaultRoom) {
        if (room != null && !room.isBlank()) {
            return room.trim();
        }
        return defaultRoom;
    }

    private ClassScheduleResponse toScheduleResponse(ClassSchedule schedule) {
        CourseClass cc = schedule.getCourseClass();
        return ClassScheduleResponse.builder()
                .id(schedule.getId())
                .classId(cc != null ? cc.getId() : null)
                .classCode(cc != null ? cc.getCode() : null)
                .className(cc != null ? cc.getName() : null)
                .dayOfWeek(schedule.getDayOfWeek())
                .startTime(schedule.getStartTime())
                .endTime(schedule.getEndTime())
                .room(schedule.getRoom())
                .startDate(schedule.getStartDate())
                .endDate(schedule.getEndDate())
                .build();
    }

    @Transactional
    public ScheduleExceptionResponse createException(
            UUID classId,
            UUID lecturerId,
            CreateScheduleExceptionRequest request
    ) {
        CourseClass cc = lockOwnedClass(classId, lecturerId);

        if (request == null || request.getExceptionType() == null) {
            throw new AppException(ErrorCode.INVALID_SCHEDULE_EXCEPTION);
        }

        ScheduleException exception = ScheduleException.builder()
                .id(UUID.randomUUID())
                .courseClass(cc)
                .exceptionType(request.getExceptionType())
                .status(ScheduleExceptionStatus.DRAFT)
                .originalDate(request.getOriginalDate())
                .occurrenceDate(request.getOccurrenceDate())
                .startTime(request.getStartTime())
                .endTime(request.getEndTime())
                .room(request.getRoom())
                .reason(request.getReason())
                .build();

        ScheduleExceptionType type = request.getExceptionType();

        if (type == ScheduleExceptionType.CANCELLED
                || type == ScheduleExceptionType.MODIFIED) {

            if (request.getClassScheduleId() == null
                    || request.getOriginalDate() == null) {
                throw new AppException(ErrorCode.INVALID_SCHEDULE_EXCEPTION);
            }

            ClassSchedule schedule = getScheduleInClass(
                    classId,
                    request.getClassScheduleId()
            );

            validateOriginalDate(schedule, request.getOriginalDate());

            boolean exists = scheduleExceptionRepository
                    .existsByClassScheduleIdAndOriginalDateAndExceptionTypeAndStatusNot(
                            schedule.getId(),
                            request.getOriginalDate(),
                            ScheduleExceptionType.CANCELLED,
                            ScheduleExceptionStatus.REVOKED
                    ) || scheduleExceptionRepository
                    .existsByClassScheduleIdAndOriginalDateAndExceptionTypeAndStatusNot(
                            schedule.getId(),
                            request.getOriginalDate(),
                            ScheduleExceptionType.MODIFIED,
                            ScheduleExceptionStatus.REVOKED
                    );

            if (exists) {
                throw new AppException(ErrorCode.SCHEDULE_EXCEPTION_EXISTS);
            }

            exception.setClassSchedule(schedule);

            if (type == ScheduleExceptionType.CANCELLED) {
                exception.setStartTime(null);
                exception.setEndTime(null);
                exception.setRoom(null);
                exception.setOccurrenceDate(null);
            } else {
                validateEffectiveTimes(schedule.getStartTime(), schedule.getEndTime(), exception);
                boolean dateChanged = request.getOccurrenceDate() != null
                        && !request.getOccurrenceDate().equals(request.getOriginalDate());
                if (!dateChanged && request.getStartTime() == null && request.getEndTime() == null
                        && (request.getRoom() == null || request.getRoom().isBlank())) {
                    throw new AppException(ErrorCode.INVALID_SCHEDULE_EXCEPTION,
                            "Cần cung cấp ngày, giờ hoặc phòng học mới");
                }
            }

        } else if (type == ScheduleExceptionType.MAKEUP) {

            if (request.getOccurrenceDate() == null
                    || request.getStartTime() == null
                    || request.getEndTime() == null
                    || !request.getEndTime().isAfter(request.getStartTime())) {
                throw new AppException(
                        ErrorCode.INVALID_SCHEDULE_EXCEPTION,
                        "Lịch học bù cần có ngày học, giờ bắt đầu và giờ kết thúc hợp lệ"
                );
            }

            if (request.getClassScheduleId() != null) {
                ClassSchedule schedule = getScheduleInClass(
                        classId,
                        request.getClassScheduleId()
                );
                exception.setClassSchedule(schedule);
            }

            if (request.getRelatedExceptionId() != null) {
                ScheduleException related = scheduleExceptionRepository
                        .findById(request.getRelatedExceptionId())
                        .orElseThrow(() ->
                                new AppException(ErrorCode.SCHEDULE_EXCEPTION_NOT_FOUND));

                if (!related.getCourseClass().getId().equals(classId)
                        || related.getExceptionType() != ScheduleExceptionType.CANCELLED
                        || related.getStatus() != ScheduleExceptionStatus.PUBLISHED) {
                    throw new AppException(
                            ErrorCode.INVALID_SCHEDULE_EXCEPTION,
                            "Chỉ có thể liên kết lịch học bù với một buổi đã hủy và được công bố"
                    );
                }

                exception.setRelatedException(related);

                if (request.getOriginalDate() == null) {
                    exception.setOriginalDate(related.getOriginalDate());
                }
            }

        } else {
            throw new AppException(ErrorCode.INVALID_SCHEDULE_EXCEPTION);
        }

        return toExceptionResponse(scheduleExceptionRepository.save(exception));
    }
    @Transactional
    public ScheduleExceptionResponse publishException(
            UUID classId,
            UUID exceptionId,
            UUID lecturerId
    ) {
        lockOwnedClass(classId, lecturerId);

        ScheduleException exception = getExceptionInClass(classId, exceptionId);

        if (exception.getStatus() != ScheduleExceptionStatus.DRAFT) {
            throw new AppException(ErrorCode.SCHEDULE_EXCEPTION_ALREADY_PROCESSED);
        }

        if (exception.getExceptionType() == ScheduleExceptionType.MAKEUP
                && exception.getRelatedException() != null
                && exception.getRelatedException().getStatus()
                        != ScheduleExceptionStatus.PUBLISHED) {
            throw new AppException(
                    ErrorCode.INVALID_SCHEDULE_EXCEPTION,
                    "Buổi học bị hủy liên kết chưa được công bố"
            );
        }

        requireNoIssuedSession(classId, List.of(exceptionOccurrenceKey(exception)));
        if (exception.getExceptionType() == ScheduleExceptionType.MODIFIED) {
            ClassSchedule schedule = exception.getClassSchedule();
            validateEffectiveTimes(schedule.getStartTime(), schedule.getEndTime(), exception);
        }
        exception.setStatus(ScheduleExceptionStatus.PUBLISHED);
        ScheduleException saved = scheduleExceptionRepository.save(exception);
        notifySchedule(classId, saved != null ? saved : exception, false);
        return toExceptionResponse(saved);
    }
    @Transactional
    public ScheduleExceptionResponse revokeException(
            UUID classId,
            UUID exceptionId,
            UUID lecturerId
    ) {
        lockOwnedClass(classId, lecturerId);

        ScheduleException exception = getExceptionInClass(classId, exceptionId);

        if (exception.getStatus() == ScheduleExceptionStatus.REVOKED) {
            throw new AppException(ErrorCode.SCHEDULE_EXCEPTION_ALREADY_PROCESSED);
        }

        boolean wasPublished = exception.getStatus() == ScheduleExceptionStatus.PUBLISHED;
        if (wasPublished) {
            requireNoIssuedSession(classId, List.of(exceptionOccurrenceKey(exception)));
        }
        exception.setStatus(ScheduleExceptionStatus.REVOKED);
        ScheduleException saved = scheduleExceptionRepository.save(exception);
        if (wasPublished) notifySchedule(classId, saved != null ? saved : exception, true);
        return toExceptionResponse(saved);
    }

    // Schedule changes and attendance opening serialize on the same class row.
    private void requireNoIssuedSession(UUID classId, List<String> occurrenceKeys) {
        if (!attendanceSessions.findByCourseClassIdInAndOccurrenceKeyIn(List.of(classId), occurrenceKeys).isEmpty()) {
            throw new AppException(ErrorCode.SCHEDULE_CONFLICT,
                    "Buổi học đã mở điểm danh. Vui lòng giữ lịch của buổi này.");
        }
    }

    private static List<String> regularKeysOn(UUID scheduleId, LocalDate day, List<ScheduleException> exceptions) {
        List<String> keys = new ArrayList<>(List.of(regularKey(scheduleId, day)));
        for (var exception : exceptions) {
            if (exception.getStatus() == ScheduleExceptionStatus.PUBLISHED
                    && exception.getExceptionType() == ScheduleExceptionType.MODIFIED
                    && day.equals(exception.getOccurrenceDate()) && !day.equals(exception.getOriginalDate())) {
                keys.add(exceptionOccurrenceKey(exception));
            }
        }
        return keys;
    }

    private static String exceptionOccurrenceKey(ScheduleException exception) {
        return exception.getExceptionType() == ScheduleExceptionType.MAKEUP
                ? makeupKey(exception.getId())
                : regularKey(exception.getClassSchedule().getId(), exception.getOriginalDate());
    }

    static String regularKey(UUID scheduleId, LocalDate date) {
        return "schedule/" + scheduleId + "/" + date;
    }

    static String makeupKey(UUID exceptionId) {
        return "makeup/" + exceptionId;
    }

    private ClassSchedule getScheduleInClass(
        UUID classId,
        UUID scheduleId
    ) {
        ClassSchedule schedule = classScheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new AppException(ErrorCode.SCHEDULE_NOT_FOUND));

        if (schedule.getCourseClass() == null
                || !schedule.getCourseClass().getId().equals(classId)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        return schedule;
    }

    private ScheduleException getExceptionInClass(
            UUID classId,
            UUID exceptionId
    ) {
        ScheduleException exception = scheduleExceptionRepository.findById(exceptionId)
                .orElseThrow(() ->
                        new AppException(ErrorCode.SCHEDULE_EXCEPTION_NOT_FOUND));

        if (exception.getCourseClass() == null
                || !exception.getCourseClass().getId().equals(classId)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        return exception;
    }

    private void validateOriginalDate(
            ClassSchedule schedule,
            LocalDate originalDate
    ) {
        if (originalDate.isBefore(schedule.getStartDate())
                || originalDate.isAfter(schedule.getEndDate())
                || originalDate.getDayOfWeek().getValue()
                        != schedule.getDayOfWeek()) {
            throw new AppException(ErrorCode.INVALID_SCHEDULE_DATE);
        }
    }

    private static boolean appliesOn(CreateClassScheduleRequest schedule, LocalDate date) {
        return date.getDayOfWeek().getValue() == schedule.getDayOfWeek()
                && !date.isBefore(schedule.getStartDate()) && !date.isAfter(schedule.getEndDate());
    }

    private static void validateEffectiveTimes(LocalTime baseStart, LocalTime baseEnd, ScheduleException change) {
        LocalTime start = change.getStartTime() == null ? baseStart : change.getStartTime();
        LocalTime end = change.getEndTime() == null ? baseEnd : change.getEndTime();
        if (!end.isAfter(start)) {
            throw new AppException(ErrorCode.INVALID_SCHEDULE_EXCEPTION,
                    "Giờ kết thúc của buổi " + change.getOriginalDate() + " phải sau giờ bắt đầu");
        }
    }

    static ScheduleExceptionResponse toExceptionResponse(
            ScheduleException exception
    ) {
        CourseClass cc = exception.getCourseClass();
        return ScheduleExceptionResponse.builder()
                .id(exception.getId())
                .classId(cc != null ? cc.getId() : null)
                .classCode(cc != null ? cc.getCode() : null)
                .className(cc != null ? cc.getName() : null)
                .classScheduleId(
                        exception.getClassSchedule() != null
                                ? exception.getClassSchedule().getId()
                                : null
                )
                .originalDate(exception.getOriginalDate())
                .occurrenceDate(exception.getOccurrenceDate())
                .exceptionType(exception.getExceptionType())
                .status(exception.getStatus())
                .startTime(exception.getStartTime())
                .endTime(exception.getEndTime())
                .room(exception.getRoom())
                .reason(exception.getReason())
                .relatedExceptionId(
                        exception.getRelatedException() != null
                                ? exception.getRelatedException().getId()
                                : null
                )
                .build();
    }

    private List<UUID> getClassIdsForUser(UUID userId, Role role) {
        if (role == Role.ROLE_LECTURER) {
            List<CourseClass> classes = courseClassRepository.findByLecturerIdAndStatus(userId, ClassStatus.ACTIVE);
            if (classes == null || classes.isEmpty()) {
                return Collections.emptyList();
            }
            return classes.stream()
                    .map(CourseClass::getId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .collect(Collectors.toList());
        } else if (role == Role.ROLE_STUDENT) {
            List<ClassMember> memberships = classMemberRepository.findByStudentIdAndCourseClassStatus(userId, ClassStatus.ACTIVE);
            if (memberships == null || memberships.isEmpty()) {
                return Collections.emptyList();
            }
            return memberships.stream()
                    .map(ClassMember::getCourseClass)
                    .filter(Objects::nonNull)
                    .map(CourseClass::getId)
                    .distinct()
                    .collect(Collectors.toList());
        }
        return Collections.emptyList();
    }

    @Transactional(readOnly = true)
    public List<TodayScheduleItem> getTodaySchedule(UUID studentId) {
        return getTodaySchedule(studentId, Role.ROLE_STUDENT);
    }

    @Transactional(readOnly = true)
    public List<TodayScheduleItem> getTodaySchedule(UUID userId, Role role) {

        Instant now = Instant.now();
        LocalDate today = now.atZone(SCHOOL_ZONE).toLocalDate();
        List<UUID> classIds = getClassIdsForUser(userId, role);
        List<TodayScheduleItem> result = occurrencesOn(classIds, today);
        List<String> keys = result.stream().map(TodayScheduleItem::getOccurrenceKey)
                .filter(Objects::nonNull).toList();
        if (!keys.isEmpty()) {
            Map<String, AttendanceSession> byOccurrence = attendanceSessions.findByCourseClassIdInAndOccurrenceKeyIn(classIds, keys).stream()
                    .collect(Collectors.toMap(AttendanceSession::getOccurrenceKey, session -> session));
            Map<UUID, AttendanceStatus> studentMarks = Collections.emptyMap();
            if (role == Role.ROLE_STUDENT && !byOccurrence.isEmpty()) {
                List<UUID> sessionIds = byOccurrence.values().stream().map(AttendanceSession::getId).toList();
                studentMarks = attendanceRecords.findByStudentIdAndSessionIdIn(userId, sessionIds).stream()
                        .collect(Collectors.toMap(record -> record.getSession().getId(), AttendanceRecord::getStatus));
            }
            for (TodayScheduleItem item : result) {
                AttendanceSession session = byOccurrence.get(item.getOccurrenceKey());
                if (session != null && item.getClassId().equals(session.getCourseClass().getId())) {
                    item.setAttendanceSessionId(session.getId());
                    item.setAttendanceSessionStatus(session.isOpenAt(now) ? "OPEN" : "CLOSED");
                    item.setStudentAttendanceStatus(studentMarks.get(session.getId()));
                }
            }
        }
        return result;
    }

    List<TodayScheduleItem> occurrencesOn(List<UUID> classIds, LocalDate today) {
        if (classIds.isEmpty()) {
            return new ArrayList<>();
        }
        var regular = classScheduleRepository
                .findByCourseClassIdInAndDayOfWeekAndStartDateLessThanEqualAndEndDateGreaterThanEqual(
                        classIds, today.getDayOfWeek().getValue(), today, today);
        var original = scheduleExceptionRepository.findByCourseClassIdInAndStatusAndOriginalDate(
                classIds, ScheduleExceptionStatus.PUBLISHED, today);
        var incoming = scheduleExceptionRepository.findByCourseClassIdInAndStatusAndOccurrenceDate(
                classIds, ScheduleExceptionStatus.PUBLISHED, today);

        Map<UUID, ScheduleException> changes = new HashMap<>();
        for (ScheduleException exception : original) {
            if (exception.getClassSchedule() != null && exception.getExceptionType() != ScheduleExceptionType.MAKEUP) {
                changes.put(exception.getClassSchedule().getId(), exception);
            }
        }

        List<TodayScheduleItem> result = new ArrayList<>();
        for (ClassSchedule schedule : regular) {
            if (schedule.getCourseClass() == null) continue;
            var item = regularOccurrence(schedule, today, changes.get(schedule.getId()));
            if (today.equals(item.getDate())) result.add(item);
        }

        for (ScheduleException exception : incoming) {
            if (exception.getCourseClass() == null) continue;
            if (exception.getExceptionType() == ScheduleExceptionType.MAKEUP) {
                result.add(makeupOccurrence(exception));
            } else if (exception.getExceptionType() == ScheduleExceptionType.MODIFIED
                    && exception.getClassSchedule() != null && !today.equals(exception.getOriginalDate())
                    && isScheduledOn(exception.getClassSchedule(), exception.getOriginalDate())) {
                result.add(regularOccurrence(exception.getClassSchedule(), exception.getOriginalDate(), exception));
            }
        }
        result.sort(Comparator.comparing(TodayScheduleItem::getStartTime));
        return result;
    }

    static boolean isScheduledOn(ClassSchedule schedule, LocalDate date) {
        return date != null && schedule.getStartDate() != null && schedule.getEndDate() != null
                && !date.isBefore(schedule.getStartDate()) && !date.isAfter(schedule.getEndDate())
                && Objects.equals(date.getDayOfWeek().getValue(), schedule.getDayOfWeek());
    }

    static TodayScheduleItem regularOccurrence(ClassSchedule schedule, LocalDate originalDate,
                                                ScheduleException exception) {
        CourseClass course = schedule.getCourseClass();
        var type = exception == null ? null : exception.getExceptionType();
        boolean modified = type == ScheduleExceptionType.MODIFIED;
        boolean cancelled = type == ScheduleExceptionType.CANCELLED;
        return TodayScheduleItem.builder()
                .classId(course.getId())
                .scheduleId(schedule.getId())
                .classCode(course.getCode())
                .className(course.getName())
                .date(modified && exception.getOccurrenceDate() != null ? exception.getOccurrenceDate() : originalDate)
                .startTime(modified && exception.getStartTime() != null ? exception.getStartTime() : schedule.getStartTime())
                .endTime(modified && exception.getEndTime() != null ? exception.getEndTime() : schedule.getEndTime())
                .room(modified && exception.getRoom() != null ? exception.getRoom() : schedule.getRoom())
                .occurrenceKey(cancelled ? null : regularKey(schedule.getId(), originalDate))
                .scheduleType(type == null ? "REGULAR" : type.name())
                .build();
    }

    static TodayScheduleItem makeupOccurrence(ScheduleException makeup) {
        CourseClass course = makeup.getCourseClass();
        return TodayScheduleItem.builder()
                .classId(course.getId())
                .scheduleId(makeup.getClassSchedule() == null ? null : makeup.getClassSchedule().getId())
                .classCode(course.getCode())
                .className(course.getName())
                .date(makeup.getOccurrenceDate())
                .startTime(makeup.getStartTime())
                .endTime(makeup.getEndTime())
                .room(makeup.getRoom() != null ? makeup.getRoom() : course.getRoom())
                .occurrenceKey(makeupKey(makeup.getId()))
                .scheduleType("MAKEUP")
                .build();
    }

    @Transactional(readOnly = true)
    public SemesterScheduleResponse getSemesterSchedule(UUID userId, Role role) {
        List<UUID> classIds = getClassIdsForUser(userId, role);
        if (classIds.isEmpty()) {
            return SemesterScheduleResponse.builder()
                    .regularSchedules(new ArrayList<>())
                    .scheduleExceptions(new ArrayList<>())
                    .build();
        }

        List<ClassSchedule> schedules = classScheduleRepository.findByCourseClassIdIn(classIds);
        List<ClassScheduleResponse> regularSchedules = schedules.stream()
                .sorted(Comparator
                        .comparing(ClassSchedule::getDayOfWeek, Comparator.nullsLast(Integer::compareTo))
                        .thenComparing(ClassSchedule::getStartTime, Comparator.nullsLast(LocalTime::compareTo)))
                .map(this::toScheduleResponse)
                .collect(Collectors.toList());

        List<ScheduleException> exceptions = scheduleExceptionRepository
                .findByCourseClassIdInAndStatusOrderByOriginalDateDesc(classIds, ScheduleExceptionStatus.PUBLISHED);
        List<ScheduleExceptionResponse> scheduleExceptions = exceptions.stream()
                .map(ScheduleService::toExceptionResponse)
                .collect(Collectors.toList());

        return SemesterScheduleResponse.builder()
                .regularSchedules(regularSchedules)
                .scheduleExceptions(scheduleExceptions)
                .build();
    }
}
