
package vn.edu.uit.edulens.service;

import jakarta.mail.MessagingException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import vn.edu.uit.edulens.entity.enums.OtpPurpose;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;

import java.io.UnsupportedEncodingException;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmailService {

    private final JavaMailSender mailSender;

    @Value("${spring.mail.username:}")
    private String fromEmail;

    
    @Value("${OTP_LOG_CODE:false}")
    private boolean logOtpCode;

    public void sendNotificationEmail(String to) {
        sendNotificationEmail(to, "Bạn có thông báo mới", "Đăng nhập UniClass để xem thông báo mới.");
    }

    public void sendNotificationEmail(String to, String subject, String body) {
        if (fromEmail == null || fromEmail.isBlank()) { throw new IllegalStateException("Notification SMTP not configured"); }
        try {
            MimeMessageHelper helper = new MimeMessageHelper(mailSender.createMimeMessage(), false, "UTF-8");
            helper.setFrom(fromEmail, "UniClass");
            helper.setTo(to);
            helper.setSubject("[UniClass] " + subject.replaceAll("[\\r\\n]", " "));
            helper.setText(body, false);
            mailSender.send(helper.getMimeMessage());
        } catch (Exception ex) { throw new IllegalStateException("Notification email failed", ex); }
    }

    @Async
    public void sendOtpEmail(
            String toEmail,
            String otpCode,
            OtpPurpose purpose
    ) {
        if (purpose == OtpPurpose.CHANGE_PASSWORD) {
            throw new IllegalArgumentException("Dùng đường gửi đồng bộ cho OTP đổi mật khẩu");
        }
        if (fromEmail == null || fromEmail.isBlank()) {
            log.warn("Chưa cấu hình spring.mail.username. [DEVELOPMENT ONLY] OTP ({}) của {}: {}",
                    purpose, toEmail, otpCode);
            return;
        }

        try {
            deliverOtp(toEmail, otpCode, purpose);
            log.info("Đã gửi email OTP thành công tới: {}", toEmail);

            if (logOtpCode) {
                log.warn("[DEVELOPMENT ONLY] OTP của {}: {}",
                        toEmail, otpCode);
            }

        } catch (Exception e) {
            log.error("Không thể gửi email OTP tới {}: {}",
                    toEmail, e.getMessage());
            if (logOtpCode) {
                log.warn("[DEVELOPMENT ONLY - SMTP FALLBACK] OTP ({}) của {}: {}",
                        purpose, toEmail, otpCode);
            }
        }
    }

    public void sendChangePasswordOtp(String toEmail, String otpCode) {
        if (fromEmail == null || fromEmail.isBlank()) {
            log.warn("SMTP chưa được cấu hình để gửi OTP đổi mật khẩu");
            throw new AppException(ErrorCode.PASSWORD_CHANGE_OTP_DELIVERY_FAILED);
        }
        try {
            deliverOtp(toEmail, otpCode, OtpPurpose.CHANGE_PASSWORD);
        } catch (Exception failure) {
            log.warn("Gửi email OTP đổi mật khẩu thất bại ({})", failure.getClass().getSimpleName());
            throw new AppException(ErrorCode.PASSWORD_CHANGE_OTP_DELIVERY_FAILED);
        }
    }

    private void deliverOtp(String toEmail, String otpCode, OtpPurpose purpose)
            throws MessagingException, UnsupportedEncodingException {
        String subject;
        String description;
        String preheaderText;

        switch (purpose) {
            case REGISTER -> {
                subject = String.format("%s là mã xác minh của bạn", otpCode);
                description = """
                        Bạn đã yêu cầu đăng ký tài khoản UniClass.
                        Hãy sử dụng mã OTP bên dưới để xác minh địa chỉ email.
                        """;
                preheaderText = String.format("%s là mã xác minh của bạn. Mã có hiệu lực trong 5 phút. Để bảo mật tài khoản, tuyệt đối không chia sẻ mã này.", otpCode);
            }

            case FORGOT_PASSWORD -> {
                subject = String.format("%s là mã xác minh của bạn", otpCode);
                description = """
                        Bạn đã yêu cầu đặt lại mật khẩu tài khoản UniClass.
                        Hãy sử dụng mã OTP bên dưới để tiếp tục.
                        """;
                preheaderText = String.format("%s là mã xác minh của bạn. Mã có hiệu lực trong 5 phút. Để bảo mật tài khoản, tuyệt đối không chia sẻ mã này.", otpCode);
            }

            case CHANGE_PASSWORD -> {
                subject = "Mã xác minh đổi mật khẩu UniClass";
                description = "Bạn đã yêu cầu đổi mật khẩu tài khoản UniClass.";
                preheaderText = "Mã xác minh đổi mật khẩu UniClass có hiệu lực trong 5 phút.";
            }

            default -> throw new IllegalArgumentException("Mục đích OTP không hợp lệ");
        }

        String htmlContent = """
                <div style="display: none; max-height: 0px; overflow: hidden; mso-hide: all; font-size: 1px; line-height: 1px; max-width: 0px; opacity: 0;">
                    %s&#847; &zwnj;&nbsp;&#8199;&shy;&#847; &zwnj;&nbsp;&#8199;&shy;&#847; &zwnj;&nbsp;&#8199;&shy;&#847; &zwnj;&nbsp;&#8199;&shy;&#847; &zwnj;&nbsp;&#8199;&shy;
                </div>
                <div style="font-family: Arial, sans-serif;
                            max-width: 600px; margin: 0 auto;
                            padding: 20px; border: 1px solid #e0e0e0;
                            border-radius: 8px;">

                    <h2 style="color: #1976D2; text-align: center;">
                        UniClass
                    </h2>

                    <p>Xin chào,</p>

                    <p>%s</p>

                    <div style="background-color: #f1f6fd;
                                border: 1px dashed #1976D2;
                                border-radius: 6px; padding: 15px;
                                text-align: center; margin: 20px 0;">

                        <span style="font-size: 32px;
                                     font-weight: bold;
                                     letter-spacing: 6px;
                                     color: #1976D2;">
                            %s
                        </span>
                    </div>

                    <p style="color: #666; font-size: 13px;">
                        Mã OTP có hiệu lực trong vòng
                        <strong>5 phút</strong>.
                        Vui lòng không chia sẻ mã này cho bất kỳ ai.
                    </p>

                    <hr style="border: none;
                               border-top: 1px solid #eee;
                               margin: 20px 0;" />

                    <p style="font-size: 12px; color: #999;
                              text-align: center;">
                        Đây là email tự động từ UniClass.
                        Vui lòng không phản hồi.
                    </p>
                </div>
                """.formatted(preheaderText, description, otpCode);

        MimeMessageHelper helper = new MimeMessageHelper(mailSender.createMimeMessage(), true, "UTF-8");
        helper.setFrom(fromEmail, "UniClass");
        helper.setTo(toEmail);
        helper.setSubject(subject);
        helper.setText(htmlContent, true);
        mailSender.send(helper.getMimeMessage());
    }
}
