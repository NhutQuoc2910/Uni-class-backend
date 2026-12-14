package vn.edu.uit.edulens.dto.response;

public record ChangePasswordOtpResponse(long expiresInSeconds, long resendAfterSeconds, String maskedEmail) {}
