package vn.edu.uit.edulens.service;

import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;

import java.util.regex.Pattern;

final class AdminContactFields {
    private static final Pattern PHONE = Pattern.compile("^\\+?[0-9]{9,15}$");

    private AdminContactFields() {}

    static String phone(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        String normalized = input.strip();
        if (!PHONE.matcher(normalized).matches()) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Số điện thoại không hợp lệ");
        }
        return normalized;
    }

    static String fullName(String input) {
        if (input == null || input.isBlank()) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Họ tên không được để trống");
        }
        String normalized = input.strip();
        if (normalized.length() > 255 || normalized.indexOf('\0') >= 0) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Họ tên không hợp lệ");
        }
        return normalized;
    }
}
