package vn.edu.uit.edulens.service;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;

import java.util.Locale;

final class AdminQuery {

    private AdminQuery() {
    }

    static Pageable page(int page, int size, String sortField) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Thông tin phân trang không hợp lệ");
        }
        return PageRequest.of(page, size, Sort.by(sortField, "id"));
    }

    static String likePattern(String q) {
        return "%" + q.strip().toLowerCase(Locale.ROOT)
                .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }
}
