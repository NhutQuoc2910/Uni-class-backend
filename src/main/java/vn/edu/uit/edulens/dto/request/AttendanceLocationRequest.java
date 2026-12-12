package vn.edu.uit.edulens.dto.request;

public record AttendanceLocationRequest(
        Double latitude,
        Double longitude,
        Double accuracyMeters,
        Boolean isMock,
        Long ageMillis
) {}
