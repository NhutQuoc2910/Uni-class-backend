package vn.edu.uit.edulens.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum ErrorCode {
    USER_NOT_FOUND(40401, "Không tìm thấy người dùng", HttpStatus.NOT_FOUND),
    USER_ALREADY_EXISTS(40001, "Email đã được đăng ký trên hệ thống", HttpStatus.BAD_REQUEST),
    PHONE_ALREADY_EXISTS(40002, "Số điện thoại đã được đăng ký trên hệ thống", HttpStatus.BAD_REQUEST),
    INVALID_CREDENTIALS(40101, "Email/Số điện thoại hoặc mật khẩu không chính xác", HttpStatus.UNAUTHORIZED),
    ACCOUNT_LOCKED(40301, "Tài khoản của bạn đã bị khóa bởi quản trị viên", HttpStatus.FORBIDDEN),
    INVALID_OTP(40003, "Mã OTP không chính xác", HttpStatus.BAD_REQUEST),
    OTP_EXPIRED(40004, "Mã OTP đã hết hạn, vui lòng yêu cầu mã mới", HttpStatus.BAD_REQUEST),
    OTP_NOT_FOUND(40005, "Chưa có yêu cầu OTP cho email này", HttpStatus.BAD_REQUEST),
    WRONG_CURRENT_PASSWORD(40006, "Mật khẩu hiện tại không chính xác", HttpStatus.BAD_REQUEST),
    SAME_AS_OLD_PASSWORD(40007, "Mật khẩu mới không được trùng với mật khẩu hiện tại", HttpStatus.BAD_REQUEST),
    CLASS_NOT_FOUND(40402, "Không tìm thấy lớp học với mã này", HttpStatus.NOT_FOUND),
    ALREADY_ENROLLED(40008, "Bạn đã tham gia lớp học này rồi", HttpStatus.BAD_REQUEST),
    ASSIGNMENT_NOT_FOUND(40403, "Không tìm thấy bài tập", HttpStatus.NOT_FOUND),
    SESSION_NOT_FOUND(40404, "Không tìm thấy phiên điểm danh", HttpStatus.NOT_FOUND),
    SUBMISSION_NOT_FOUND(40405, "Không tìm thấy bài nộp", HttpStatus.NOT_FOUND),
    MEMBER_NOT_FOUND(40406, "Sinh viên không thuộc lớp học này", HttpStatus.NOT_FOUND),
    SESSION_CLOSED(40010, "Phiên điểm danh đã đóng", HttpStatus.CONFLICT),
    LOCATION_UNAVAILABLE(40028, "Chưa lấy được vị trí mới", HttpStatus.BAD_REQUEST),
    LOCATION_INACCURATE(40029, "Vị trí có sai số quá lớn", HttpStatus.BAD_REQUEST),
    LOCATION_MOCK(40030, "Phát hiện vị trí giả lập", HttpStatus.BAD_REQUEST),
    OCCURRENCE_NOT_ACTIVE(40031, "Buổi học này không diễn ra vào thời điểm hiện tại", HttpStatus.CONFLICT),
    ATTENDANCE_MARKED_ABSENT(40032, "Giảng viên đã đánh dấu vắng trong buổi này", HttpStatus.CONFLICT),
    GPS_OUT_OF_RANGE(40012, "Vị trí GPS của bạn nằm ngoài phạm vi phòng học", HttpStatus.BAD_REQUEST),
    DEVICE_ALREADY_USED(40013, "Thiết bị này đã được sử dụng để điểm danh cho tài khoản khác trong phiên này", HttpStatus.BAD_REQUEST),
    ALREADY_CHECKED_IN(40014, "Bạn đã điểm danh trong phiên học này rồi", HttpStatus.BAD_REQUEST),
    CLASS_ARCHIVED(40015, "Lớp học đã được lưu trữ, chỉ có thể xem", HttpStatus.BAD_REQUEST),
    FILE_NOT_FOUND(40409, "Không tìm thấy tệp", HttpStatus.NOT_FOUND),
    FILE_UPLOAD_FAILED(40016, "Tải tệp lên thất bại", HttpStatus.BAD_REQUEST),
    INVALID_FILE_TYPE(40017, "Định dạng tệp không được hỗ trợ", HttpStatus.BAD_REQUEST),
    FILE_TOO_LARGE(40018, "Kích thước tệp vượt quá giới hạn", HttpStatus.BAD_REQUEST),
    UNAUTHORIZED(40100, "Bạn chưa đăng nhập hoặc phiên đăng nhập đã hết hạn", HttpStatus.UNAUTHORIZED),
    ADMIN_USER_EMAIL_CONFLICT(40912, "Email đã được đăng ký trên hệ thống", HttpStatus.CONFLICT),
    ADMIN_USER_PHONE_CONFLICT(40913, "Số điện thoại đã được đăng ký trên hệ thống", HttpStatus.CONFLICT),
    ADMIN_USER_REGISTRATION_PENDING(40914, "Email đang có yêu cầu đăng ký còn hiệu lực", HttpStatus.CONFLICT),
    ADMIN_USER_CODE_CONFLICT(40915, "Không thể cấp mã học vụ do mã đã tồn tại", HttpStatus.CONFLICT),
    ADMIN_USER_ARCHIVED(40916, "Cần khôi phục tài khoản đã lưu trữ trước", HttpStatus.CONFLICT),
    ADMIN_USER_ACTIVE_CLASSES(40917, "Cần chuyển giao các lớp đang hoạt động trước khi lưu trữ giảng viên", HttpStatus.CONFLICT),
    ARCHIVED_LECTURER_REQUIRES_REPLACEMENT(40918, "Cần chọn giảng viên đang hoạt động để khôi phục lớp", HttpStatus.CONFLICT),
    ADMIN_USER_DELETE_CONFLICT(40919, "Phân công hoặc ghi danh vừa thay đổi. Vui lòng thử xóa lại", HttpStatus.CONFLICT),
    ACADEMIC_UNIT_NOT_FOUND(40411, "Không tìm thấy mục danh mục học vụ", HttpStatus.NOT_FOUND),
    ACADEMIC_UNIT_CODE_EXHAUSTED(40910, "Danh mục đã cấp đủ 99 mã cho vai trò này", HttpStatus.CONFLICT),
    ACADEMIC_UNIT_CODE_CONFLICT(40911, "Mã danh mục đã tồn tại. Vui lòng tải lại và thử lại", HttpStatus.CONFLICT),
    ACADEMIC_CODE_EXHAUSTED(40902, "Đã cấp đủ 1.000 mã cho đơn vị trong năm này", HttpStatus.CONFLICT),
    ATTENDANCE_SESSION_OPEN(40901, "Vui lòng chốt phiên điểm danh đang mở trước khi lưu trữ lớp", HttpStatus.CONFLICT),
    SEMESTER_NOT_FOUND(40410, "Không tìm thấy học kỳ", HttpStatus.NOT_FOUND),
    SEMESTER_ALREADY_EXISTS(40905, "Tên học kỳ đã tồn tại", HttpStatus.CONFLICT),
    SEMESTER_ARCHIVED(40033, "Học kỳ đã được lưu trữ", HttpStatus.BAD_REQUEST),
    INVITE_CODE_JOIN_GONE(41000, "Mã mời đã ngừng sử dụng. Vui lòng đăng ký trong danh sách lớp đang mở", HttpStatus.GONE),
    ENROLLMENT_CLOSED(40034, "Ngoài thời gian mở đăng ký lớp học. Vui lòng liên hệ Quản trị viên", HttpStatus.BAD_REQUEST),
    CLASS_FULL(40904, "Lớp học đã đủ sĩ số tối đa", HttpStatus.CONFLICT),
    CLASS_INVITE_CODE_CONFLICT(40906, "Không thể cấp mã nội bộ cho lớp. Vui lòng thử lại", HttpStatus.CONFLICT),
    CLASS_WRITE_REQUEST_SETTLED(40908, "Yêu cầu thay đổi lớp học đã được thực hiện hoặc đã hủy", HttpStatus.CONFLICT),
    SEMESTER_IN_USE(40903, "Học kỳ vẫn còn lớp học", HttpStatus.CONFLICT),
    GRADING_VERSION_CONFLICT(40909, "Bài nộp hoặc bản nháp đã thay đổi. Vui lòng tải lại danh sách.", HttpStatus.CONFLICT),
    FORBIDDEN(40300, "Bạn không có quyền thực hiện thao tác này", HttpStatus.FORBIDDEN),
    INVALID_INPUT(40000, "Dữ liệu gửi lên không hợp lệ", HttpStatus.BAD_REQUEST),
    INTERNAL_SERVER_ERROR(50000, "Hệ thống gặp sự cố, vui lòng thử lại sau", HttpStatus.INTERNAL_SERVER_ERROR),
    OTP_MAX_ATTEMPTS_EXCEEDED(40019, "Bạn đã nhập sai OTP quá số lần cho phép. Vui lòng yêu cầu mã mới", HttpStatus.BAD_REQUEST),
    PASSWORD_CHANGE_OTP_DELIVERY_FAILED(50301, "Không thể gửi mã OTP đổi mật khẩu. Vui lòng thử lại.", HttpStatus.SERVICE_UNAVAILABLE),
    OTP_RESEND_TOO_SOON(40020, "Bạn cần chờ trước khi yêu cầu gửi OTP mới", HttpStatus.TOO_MANY_REQUESTS),
    REGISTRATION_DATA_NOT_FOUND(40021, "Không tìm thấy thông tin đăng ký. Vui lòng đăng ký lại", HttpStatus.BAD_REQUEST),
    INVALID_OTP_PURPOSE(40022, "Mục đích xác thực OTP không hợp lệ", HttpStatus.BAD_REQUEST),
    SCHEDULE_NOT_FOUND(
            40407,
            "Không tìm thấy lịch học",
            HttpStatus.NOT_FOUND
    ),
    SCHEDULE_EXCEPTION_NOT_FOUND(
            40408,
            "Không tìm thấy thay đổi lịch học",
            HttpStatus.NOT_FOUND
    ),
    SCHEDULE_CONFLICT(
            40023,
            "Lịch học bị trùng với một lịch học khác",
            HttpStatus.BAD_REQUEST
    ),
    INVALID_SCHEDULE_DATE(
            40024,
            "Ngày áp dụng không hợp lệ với lịch học định kỳ",
            HttpStatus.BAD_REQUEST
    ),
    SCHEDULE_EXCEPTION_EXISTS(
            40025,
            "Ngày học này đã có thay đổi lịch học",
            HttpStatus.BAD_REQUEST
    ),
    INVALID_SCHEDULE_EXCEPTION(
            40026,
            "Thông tin thay đổi lịch học không hợp lệ",
            HttpStatus.BAD_REQUEST
    ),
    SCHEDULE_EXCEPTION_ALREADY_PROCESSED(
            40027,
            "Thay đổi lịch học đã được xử lý hoặc không thể thay đổi",
            HttpStatus.BAD_REQUEST
    );
        private final int code;
    private final String message;
    private final HttpStatus httpStatus;

    ErrorCode(int code, String message, HttpStatus httpStatus) {
        this.code = code;
        this.message = message;
        this.httpStatus = httpStatus;
    }
}
