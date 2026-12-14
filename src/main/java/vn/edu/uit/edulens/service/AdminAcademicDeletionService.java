package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.MaterialRepository;
import vn.edu.uit.edulens.repository.NotificationEventStore;
import vn.edu.uit.edulens.repository.SubmissionRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminAcademicDeletionService {
    private final CourseClassRepository classes;
    private final AssignmentRepository assignments;
    private final MaterialRepository materials;
    private final SubmissionRepository submissions;
    private final NotificationEventStore notifications;
    private final AdminAuditService audit;

    @Transactional
    public void deleteAssignment(UUID actorId, UUID id) {
        UUID classId = assignments.findClassIdByAssignmentId(id)
                .orElseThrow(() -> new AppException(ErrorCode.ASSIGNMENT_NOT_FOUND));
        lockClass(classId, ErrorCode.ASSIGNMENT_NOT_FOUND);
        var assignment = assignments.findById(id)
                .orElseThrow(() -> new AppException(ErrorCode.ASSIGNMENT_NOT_FOUND));
        var sources = new ArrayList<>(List.of("assign-" + id, NotificationService.DEADLINE_PREFIX + id,
                NotificationService.SUBMISSION_REFERENCE + id));
        for (var submission : submissions.findByAssignmentId(id)) {
            sources.add("grade-" + submission.getId());
        }
        notifications.deleteForSources(classId, sources);
        assignments.delete(assignment);
        audit.record(actorId, "ASSIGNMENT", id.toString(), "DELETE", List.of());
    }

    @Transactional
    public void deleteMaterial(UUID actorId, UUID id) {
        UUID classId = materials.findClassId(id).orElseThrow(() -> new AppException(ErrorCode.FILE_NOT_FOUND));
        lockClass(classId, ErrorCode.FILE_NOT_FOUND);
        var material = materials.findById(id).orElseThrow(() -> new AppException(ErrorCode.FILE_NOT_FOUND));
        notifications.deleteForSources(classId, List.of("mat-" + id));
        materials.delete(material);
        String type = ClassService.normalizedMaterialType(material.getFileType());
        audit.record(actorId, ClassService.isAnnouncementType(type) ? "ANNOUNCEMENT" : "MATERIAL",
                id.toString(), "DELETE", List.of());
    }

    private void lockClass(UUID classId, ErrorCode notFound) {
        classes.findForUpdateById(classId).orElseThrow(() -> new AppException(notFound));
    }
}
