package vn.edu.uit.edulens.dto.response.admin;

import org.springframework.data.domain.Page;

import java.util.List;

public record AdminPageResponse<T>(List<T> items, int page, int size, long totalElements) {

    public static <T> AdminPageResponse<T> from(Page<T> result) {
        return new AdminPageResponse<>(
                result.getContent(), result.getNumber(), result.getSize(), result.getTotalElements());
    }
}
