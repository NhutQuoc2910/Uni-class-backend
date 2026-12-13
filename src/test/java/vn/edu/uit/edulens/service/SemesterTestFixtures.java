package vn.edu.uit.edulens.service;

import vn.edu.uit.edulens.entity.Semester;
import vn.edu.uit.edulens.entity.enums.SemesterStatus;
import vn.edu.uit.edulens.repository.SemesterRepository;

final class SemesterTestFixtures {
    private SemesterTestFixtures() {}

    static Semester ensure(SemesterRepository semesters, String name) {
        return semesters.findByNormalizedName(name).orElseGet(() ->
                semesters.saveAndFlush(Semester.builder().name(name).status(SemesterStatus.ACTIVE).build()));
    }
}
