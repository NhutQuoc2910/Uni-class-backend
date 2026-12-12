package vn.edu.uit.edulens.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminSearchResponse;
import vn.edu.uit.edulens.repository.AdminSearchRepository;

@RestController
@RequiredArgsConstructor
public class AdminSearchController {
    private final AdminSearchRepository searches;

    @GetMapping("/api/v1/admin/search")
    public ApiResponse<AdminSearchResponse> search(@RequestParam(defaultValue = "") String q) {
        return ApiResponse.success(new AdminSearchResponse(searches.search(q)));
    }
}
