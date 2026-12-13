package vn.edu.uit.edulens.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.SemesterItem;
import vn.edu.uit.edulens.service.SemesterService;

import java.util.List;

@RestController
@RequestMapping("/api/v1/semesters")
@RequiredArgsConstructor
public class SemesterController {
    private final SemesterService semesters;

    @GetMapping
    public ApiResponse<List<SemesterItem>> list() {
        return ApiResponse.success(semesters.listForUser());
    }
}
