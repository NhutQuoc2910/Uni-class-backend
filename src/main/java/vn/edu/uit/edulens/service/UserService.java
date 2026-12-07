package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.request.ChangePasswordRequest;
import vn.edu.uit.edulens.dto.request.UpdateProfileRequest;
import vn.edu.uit.edulens.dto.response.UserResponse;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.UserRepository;

import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final FileAccessService fileAccess;

    @Transactional(readOnly = true)
    public UserResponse getProfile(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        return UserResponse.fromUser(user);
    }

    @Transactional
    public UserResponse updateProfile(UUID userId, UpdateProfileRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

        if (request.getFullName() != null && !request.getFullName().isBlank()) {
            user.setFullName(request.getFullName().trim());
        }

        if (request.getPhone() != null && !request.getPhone().isBlank()) {
            String newPhone = request.getPhone().trim();
            if (!newPhone.equals(user.getPhone()) && userRepository.existsByPhone(newPhone)) {
                throw new AppException(ErrorCode.PHONE_ALREADY_EXISTS);
            }
            user.setPhone(newPhone);
        }

        if (request.getAvatarUrl() != null) {
            user.setAvatarUrl(fileAccess.attachManagedFile(request.getAvatarUrl(), userId, Set.of("avatars"), user.getAvatarUrl()));
        }

        if (request.getFcmToken() != null) {
            user.setFcmToken(request.getFcmToken());
        }

        if (request.getStudentId() != null) {
            user.setStudentId(request.getStudentId().trim());
        }

        if (request.getLecturerId() != null) {
            user.setLecturerId(request.getLecturerId().trim());
        }

        if (request.getFaculty() != null) {
            user.setFaculty(request.getFaculty().trim());
        }

        if (request.getCohort() != null) {
            user.setCohort(request.getCohort().trim());
        }

        if (request.getEducationProgram() != null) {
            user.setEducationProgram(request.getEducationProgram().trim());
        }

        if (request.getAcademicDegree() != null) {
            user.setAcademicDegree(request.getAcademicDegree().trim());
        }

        if (request.getAcademicRank() != null) {
            user.setAcademicRank(request.getAcademicRank().trim());
        }

        if (request.getPosition() != null) {
            user.setPosition(request.getPosition().trim());
        }

        User savedUser = userRepository.save(user);
        log.info("Profile updated for user: {}", savedUser.getEmail());
        return UserResponse.fromUser(savedUser);
    }

    @Transactional
    public void changePassword(UUID userId, ChangePasswordRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

        if (!passwordEncoder.matches(request.getCurrentPassword(), user.getPasswordHash())) {
            throw new AppException(ErrorCode.WRONG_CURRENT_PASSWORD);
        }

        if (passwordEncoder.matches(request.getNewPassword(), user.getPasswordHash())) {
            throw new AppException(ErrorCode.SAME_AS_OLD_PASSWORD);
        }

        user.setPasswordHash(passwordEncoder.encode(request.getNewPassword()));
        userRepository.save(user);
        log.info("Password changed successfully for user: {}", user.getEmail());
    }
}
