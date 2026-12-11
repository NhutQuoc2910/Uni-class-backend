package vn.edu.uit.edulens.controller;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.exception.ErrorCode;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = {
        AdminUserController.class,
        AdminClassController.class,
        AdminAttendanceController.class,
        AdminAttendanceSessionController.class,
        AdminAcademicsController.class,
        AdminExportController.class
})
class AdminRequestExceptionHandler {

    @ExceptionHandler({MethodArgumentTypeMismatchException.class, HttpMessageNotReadableException.class})
    ResponseEntity<ApiResponse<Void>> invalidInput() {
        ErrorCode code = ErrorCode.INVALID_INPUT;
        return ResponseEntity.badRequest().body(ApiResponse.error(code.getCode(), code.getMessage()));
    }
}
