package vn.edu.uit.edulens.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminOverviewResponse;
import vn.edu.uit.edulens.service.AdminOverviewService;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/overview")
@RequiredArgsConstructor
public class AdminOverviewController {

    private final AdminOverviewService overviewService;

    @GetMapping
    public ApiResponse<AdminOverviewResponse> overview(
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) UUID semesterId
    ) {
        return ApiResponse.success(overviewService.getOverview(semester, semesterId));
    }
}
