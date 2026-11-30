package vn.edu.uit.edulens.dto.response.admin;

import org.springframework.data.domain.Page;

import java.util.List;

public record AdminSemesterPageResponse<T>(
        List<T> items, int page, int size, long totalElements, List<String> availableSemesters
) {
    public static <T> AdminSemesterPageResponse<T> from(Page<T> result, List<String> semesters) {
        return new AdminSemesterPageResponse<>(
                result.getContent(), result.getNumber(), result.getSize(), result.getTotalElements(), semesters);
    }
}
