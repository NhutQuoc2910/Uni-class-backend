# Kế hoạch triển khai hồ sơ cá nhân và điều hướng thông báo

> **Quy trình.** Thực thi tuần tự bằng Superpowers Executing Plans và TDD. Đọc [đặc tả đã duyệt](../specs/2026-12-14-profile-and-notification-navigation-design.md) trước khi bắt đầu.

**Mục tiêu.** Đơn giản hóa form hồ sơ, giữ Khoa/Bộ môn của giảng viên theo dữ liệu đăng ký và mở đúng nội dung khi bấm thông báo.

**Kiến trúc.** Spring bổ sung đích điều hướng vào phản hồi danh sách thông báo. Android dùng cùng bộ định tuyến cho danh sách trong app và thông báo hệ thống. Các màn hình đích dùng API và ViewModel hiện có để tải dữ liệu theo quyền của phiên hiện tại.

**Môi trường.** Java 21, Maven Wrapper, PostgreSQL 16 cho bài kiểm thử tích hợp. Android dùng Java 11 ở mức tương thích nguồn, XML, ViewBinding, ViewModel, Navigation, Retrofit và Gradle chạy trên JDK 21.

> [!DECISION]
> Làm việc trên nhánh `feat/profile-notification-navigation` trong từng repo. Đặc tả và kế hoạch nằm ở worktree Backend theo tiền lệ tài liệu của PR #13. Tạo worktree Android khi bắt đầu thực thi và gắn nó vào cuộc trò chuyện.

```review-flow
Hồ sơ | Khóa cập nhật Khoa/Bộ môn ở Spring và tinh gọn hai màn hồ sơ.
Hợp đồng | Trả loại đích và ID đối tượng cho thông báo đã lưu và thông báo tổng hợp.
Android | Định tuyến theo vai trò và đưa nội dung được chọn vào vùng hiển thị.
Thanh hệ thống | Tra lại thông báo theo phiên hiện tại và xử lý thao tác một lần.
Xác minh | Chạy kiểm thử cả hai repo và kiểm tra điều hướng trên thiết bị hoặc emulator khi có.
```

## Nhiệm vụ 1 · Khoa/Bộ môn chỉ đọc trên API

**Tệp Backend.** `src/main/java/vn/edu/uit/edulens/service/UserService.java`, `src/test/java/vn/edu/uit/edulens/service/UserServiceTest.java`.

- [x] Thêm kiểm thử dùng fixture `sampleUser` và cấu hình Mockito hiện có. Kiểm thử gửi payload mà bản Android cũ có thể tạo.

```java
@Test
void lecturerKeepsRegisteredFacultyWhenUpdatingProfile() throws Exception {
    sampleUser.setRole(Role.ROLE_LECTURER);
    sampleUser.setFaculty("Hệ thống thông tin");
    UpdateProfileRequest request = new ObjectMapper().readValue("""
            {
              "faculty": "Mạng máy tính và Truyền thông",
              "fullName": "Nguyễn Văn A",
              "academicDegree": "Tiến sĩ"
            }
            """, UpdateProfileRequest.class);
    when(userRepository.findById(userId)).thenReturn(Optional.of(sampleUser));
    when(userRepository.save(any(User.class))).thenAnswer(call -> call.getArgument(0));

    UserResponse response = userService.updateProfile(userId, request);

    assertEquals("Hệ thống thông tin", response.getFaculty());
    assertEquals("Nguyễn Văn A", response.getFullName());
    assertEquals("Tiến sĩ", response.getAcademicDegree());
}
```

- [x] Chạy `./mvnw -B -Dtest=UserServiceTest test`. Ca mới phải đỏ do server hiện ghi đè Khoa/Bộ môn.
- [x] Xóa khối `request.getFaculty() != null && user.getRole() == Role.ROLE_LECTURER` cùng import `Role` nếu đã hết nơi dùng. Giữ thuộc tính `faculty` trong DTO nhận để client cũ gửi cùng các trường hợp lệ.
- [x] Chạy lại `UserServiceTest` để xác nhận hồ sơ sinh viên, học vị, họ tên và dữ liệu đơn vị đã gán đều đúng. Commit nhóm hồ sơ Backend.

## Nhiệm vụ 2 · Form hồ sơ và thẻ giảng viên trên Android

**Tệp Android.** `app/src/main/res/layout/dialog_edit_profile_bottom_sheet.xml`, `app/src/main/res/layout/fragment_lecturer_profile.xml`, `app/src/main/res/values/strings.xml`, `app/src/main/java/com/ppquang06/uniclassapp/ui/common/profile/EditProfileBottomSheetDialogFragment.java`, `app/src/main/java/com/ppquang06/uniclassapp/data/model/request/UpdateProfileRequest.java`, `app/src/main/java/com/ppquang06/uniclassapp/ui/lecturer/profile/LecturerProfileFragment.java`. Kiểm thử ở `app/src/androidTest/java/com/ppquang06/uniclassapp/ui/common/profile/AcademicProfileCardTest.java`.

- [x] Mở rộng ca form sinh viên với `onView(withText("THÔNG TIN ĐỊNH DANH & HỌC VỤ")).check(doesNotExist());`. Với fixture giảng viên, mở `LecturerMainActivity`, chuyển sang `R.id.nav_lecturer_profile` và kiểm tra `onView(withId(R.id.cardDigitalLecturerId)).check(matches(not(isClickable())));`. Kiểm tra dòng “Xem thẻ chi tiết” và trường `tilFaculty` qua chữ hiển thị hoặc `withResourceName("tilFaculty")`. Thay ca mở hộp thoại trực tiếp bằng ca xác nhận Khoa/Bộ môn và sao chép MSGV trên thẻ chính. Dùng thiết bị thử nghiệm khi chạy bước đỏ.
- [x] Di chuyển header phụ vào trong `layoutLecturerFields` và dùng `@string/edit_profile_academic_section` cho nhãn. Xóa toàn bộ `tilFaculty` và `actvFaculty`, adapter chọn khoa, lệnh tải giá trị, lệnh bật tắt và `request.setFaculty(...)`. Bỏ trường và hai phương thức truy cập `faculty` khỏi DTO chỉnh sửa Android, giữ thuộc tính này ở phản hồi hồ sơ.
- [x] Bỏ hàng `btnOpenCard`, hai listener mở chi tiết và phương thức `openDigitalIdCard`. Sau khi chuyển kiểm thử sang thẻ chính, kiểm tra nơi tham chiếu rồi xóa lớp `app/src/main/java/com/ppquang06/uniclassapp/ui/common/profile/DigitalIdCardBottomSheetDialogFragment.java`, layout `app/src/main/res/layout/dialog_digital_id_card_bottom_sheet.xml` và nhãn riêng của hộp thoại nếu đã hết chỗ dùng. Giữ hành động sao chép MSGV trên thẻ và đổi ảnh ở `layoutAvatarContainer`.
- [x] Chạy `./gradlew :app:testDebugUnitTest :app:compileDebugAndroidTestJavaWithJavac :app:assembleDebug`. Với emulator hoặc thiết bị riêng, chạy `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.ppquang06.uniclassapp.ui.common.profile.AcademicProfileCardTest`. Commit nhóm hồ sơ Android.

## Nhiệm vụ 3 · Đích điều hướng trong hợp đồng thông báo Spring

**Tệp Backend.** `src/main/java/vn/edu/uit/edulens/dto/response/NotificationTarget.java`, `src/main/java/vn/edu/uit/edulens/dto/response/NotificationItemResponse.java`, `src/main/java/vn/edu/uit/edulens/controller/NotificationController.java`, `src/main/java/vn/edu/uit/edulens/service/ClassService.java`, `src/main/java/vn/edu/uit/edulens/service/NotificationService.java`, `src/main/java/vn/edu/uit/edulens/repository/NotificationEventStore.java`. Kiểm thử trong `src/test/java/vn/edu/uit/edulens/service/NotificationDeliveryPostgresIT.java` và `src/test/java/vn/edu/uit/edulens/service/ClassAndAttendanceNotificationTest.java`.

- [x] Mở rộng ca `onlyCurrentMemberCanReadAndMarkClassNotifications` để kiểm tra `jsonPath("$.data[0].target.type").value("CLASS")` và `jsonPath("$.data[0].target.classId").value(course.getId().toString())`. Mở rộng ca `currentAttendanceFeedRemainsAvailableToMembersWhenSavedEventReadFails` để kiểm tra loại `ATTENDANCE`, ID phiên và quyền của người đã rời lớp. Thêm ca cho thông báo điểm hợp nhất giữ ID `evt-` nhưng có ID bài tập. Dùng fixture tài liệu, bài tập và hàng đợi hiện có để kiểm tra hai loại `MATERIAL` và `ANNOUNCEMENT` và các sự kiện lịch, bài nộp mới. Ca thiếu tham chiếu trả `CLASS`. Ca điểm chưa công bố vẫn tuân theo bộ lọc hiện tại. Chạy `./mvnw -B -Dtest=ClassAndAttendanceNotificationTest test` và phần PostgreSQL liên quan để thấy các assert mới thất bại.
- [x] Tạo value object trong package DTO phản hồi và thêm thuộc tính `target` cùng getter/setter vào `NotificationItemResponse`. Giữ constructor cũ cho fixture và thêm overload nhận `target`.

```java
public record NotificationTarget(Type type, UUID classId, UUID itemId) {
    public enum Type {
        CLASS, ASSIGNMENT, SUBMISSION, ATTENDANCE, ANNOUNCEMENT, MATERIAL, SCHEDULE
    }
}
```

- [x] Trong `ClassService.getNotifications`, gán `ATTENDANCE` từ `s.getId()`, `ASSIGNMENT` cho bài tập/nhắc hạn/điểm từ `a.getId()`, và `ANNOUNCEMENT` hoặc `MATERIAL` từ `m.getId()` theo `isAnn`. Mọi đích trên đều dùng `cc.getId()`. Trong `NotificationEventStore.listFor`, chọn thêm `n.class_id` và gắn `new NotificationTarget(Type.CLASS, rs.getObject("class_id", UUID.class), null)` làm đích dự phòng của mục lưu trữ. Giữ các mệnh đề lọc quyền và điều kiện nguồn hiện hành.
- [x] Trong switch của `NotificationService.enqueue`, thêm hai nhánh lưu tham chiếu của sự kiện mới vào `legacy_id`.

```java
case "SCHEDULE" -> reference("schedule-", payload.get("exceptionId"));
case "SUBMISSION" -> reference("submission-", payload.get("assignmentId"));
```

- [x] Trong `NotificationController`, bản ghi hợp nhất điểm/điểm danh/nhắc hạn tạo DTO với `live.getTarget()` và ID/trạng thái đọc theo quy tắc hiện tại. Các mục lưu trữ còn lại dùng ánh xạ dưới đây sau khi điều kiện nạp bản ghi đã áp dụng.

  | `legacy_id` | Cách dựng đích |
  |---|---|
  | `mat-<id>` | Tra trong `byId`, lấy đích cùng lớp của mục tổng hợp để phân biệt tài liệu với thông báo. |
  | `assign-<id>`, `submission-<id>` | Tìm đúng bài qua `assign-<id>` hoặc `urgent-<id>` trong `byId`. Dùng ID bài tìm được; với `submission-` đặt loại `SUBMISSION`. |
  | `schedule-<id>` | Tách UUID hợp lệ và đặt loại `SCHEDULE` với lớp của bản ghi. |
  | `join-<id>`, null hoặc không tìm được đối tượng | Dùng `CLASS` của chính bản ghi. |

  Giữ thứ tự, logic khử trùng lặp và trạng thái đọc hiện có. Chỉ nhận đích từ mục tổng hợp khi `classId` trùng lớp của mục đã lưu. JSON chỉ chứa loại và định danh điều hướng.
- [x] Chạy `./mvnw -B test` và `./mvnw -B '-Dtest=NotificationDeliveryPostgresIT' -Djunit.jupiter.execution.parallel.enabled=false test` với PostgreSQL thử nghiệm riêng theo CI. Xác nhận lịch và bài nộp cũ thiếu ID vẫn mở được lớp. Commit nhóm hợp đồng Backend.

## Nhiệm vụ 4 · Điều hướng từ danh sách và hiển thị đúng mục trên Android

**Tệp Android.** Thêm `app/src/main/java/com/ppquang06/uniclassapp/ui/common/notifications/NotificationNavigation.java`. Sửa `app/src/main/java/com/ppquang06/uniclassapp/data/model/response/NotificationItemResponse.java`, `app/src/main/java/com/ppquang06/uniclassapp/ui/common/notifications/NotificationFilterHelper.java` và hai fragment thông báo trong `ui/student/notifications/StudentNotificationsFragment.java`, `ui/lecturer/notifications/LecturerNotificationsFragment.java` cùng cây nguồn. Thêm kiểm thử tại `app/src/test/java/com/ppquang06/uniclassapp/ui/common/notifications/NotificationNavigationTest.java` và cập nhật `app/src/test/java/com/ppquang06/uniclassapp/ui/student/profile/ProfileAndNotificationFlowTest.java`.

- [x] Thêm kiểm thử bảng cho từng loại và vai trò, kiểm thử giải mã JSON Retrofit với `target` có mặt hoặc vắng mặt, kiểu chưa biết, chuỗi UUID sai và mục dự phòng được dựng từ bài sắp đến hạn. Kiểm thử `resolve(item, false)` cho `ATTENDANCE` phải trả `R.id.nav_student_attendance`, ID phiên, và cờ hiện nút quay lại. Mục `SUBMISSION` chỉ mở danh sách bài nộp khi người dùng là giảng viên. Chạy `./gradlew :app:testDebugUnitTest --tests '*NotificationNavigationTest' --tests '*ProfileAndNotificationFlowTest'` và ghi nhận điểm đỏ.
- [x] Thêm DTO con `Target` với ba trường chuỗi dưới đây vào `NotificationItemResponse`, constructor dùng cho dữ liệu tổng hợp Android và getter cần thiết. Dữ liệu đích được đọc với Gson hiện có.

```java
@SerializedName("type") private String type;
@SerializedName("classId") private String classId;
@SerializedName("itemId") private String itemId;
```

- [x] Cài `NotificationNavigation.resolve(item, lecturer)` thành phần quyết định đích thuần Java. Mỗi phương án trả ID đích và bộ tham số tối thiểu. Quản lý `Bundle` trong phần gọi Android Navigation để test JVM chạy được. Kiểm tra UUID theo dạng chuẩn. Khi client nhận phản hồi cũ, chỉ giải mã những tiền tố có ý nghĩa đủ rõ là `att-`, `assign-` và `urgent-`; gắn `Target("ASSIGNMENT", item.getClassId(), item.getId())` khi `synthesizeFromAssignments` tạo mục cục bộ.

  | Loại | Tham số và đích sinh viên | Tham số và đích giảng viên |
  |---|---|---|
  | `ASSIGNMENT` | `assignmentId` vào `nav_student_assignment_detail` | `assignmentId` vào `nav_lecturer_assignment_submissions` |
  | `SUBMISSION` | Dự phòng theo lớp nếu còn quyền | `assignmentId` vào `nav_lecturer_assignment_submissions` |
  | `ATTENDANCE` | `sessionId`, `classId`, `showBack=true` vào `nav_student_attendance` | `sessionId`, `classId` vào `nav_lecturer_attendance_live` |
  | `ANNOUNCEMENT`, `MATERIAL` | `classId`, `notificationTargetType`, `notificationItemId` vào `nav_student_class_detail` | Cùng tham số vào `nav_lecturer_class_detail` |
  | `SCHEDULE` | `scheduleExceptionId` vào `nav_student_semester_schedule` | `scheduleExceptionId` vào `nav_lecturer_semester_schedule` |
  | `CLASS` hoặc đích thiếu ID đối tượng | `classId` vào `nav_student_class_detail` nếu hợp lệ | `classId` vào `nav_lecturer_class_detail` nếu hợp lệ |

- [x] Trong hai fragment thông báo, dùng chung `NotificationNavigation` sau bước đánh dấu đã đọc theo cơ chế hiện có. Kiểm tra điểm xuất phát vẫn là fragment thông báo trước khi điều hướng. Dùng nhãn `notification_target_unavailable` trong `strings.xml` với nội dung “Không thể mở nội dung thông báo này” nếu không xác định được đích.
- [x] Khai báo tham số tùy chọn trong `app/src/main/res/navigation/nav_graph_student.xml` và `app/src/main/res/navigation/nav_graph_lecturer.xml`. Trong `ui/student/classes/StudentClassDetailFragment.java`, chọn `ClassDetailPagerAdapter.TAB_ANNOUNCEMENTS` hoặc `TAB_MATERIALS` sau khi gắn `TabLayoutMediator`. Trong `ui/student/classes/ClassAnnouncementsTabFragment.java` và `ClassMaterialsTabFragment.java`, lấy ID từ arguments của fragment lớp, tìm theo `getId()` sau `submitList` rồi `scrollToPosition` một lần. Vào tài liệu với bộ lọc mặc định để mục đích hiện được.
- [x] Trong `ui/lecturer/classes/LecturerClassDetailFragment.java` và `ui/common/SemesterScheduleFragment.java`, cuộn đến dòng có ID tương ứng sau khi adapter nhận dữ liệu. Dùng `requestRectangleOnScreen` trên dòng đã được layout nếu danh sách nằm trong `NestedScrollView`; với lịch, chuyển sang chế độ danh sách trước khi cuộn vào `rvScheduleExceptions`. Dừng yêu cầu cuộn sau khi xử lý dữ liệu thành công một lần. Nếu mục đã mất, hiển thị ngữ cảnh lớp/lịch đang có và trạng thái nội dung không khả dụng, không mở tự động đối tượng khác. Kiểm tra các màn hình bài tập, bài nộp và điểm danh hiển thị lỗi tải hoặc lỗi truy cập theo ViewModel hiện có.
- [x] Chạy lại các ca định tuyến và build debug. Với dữ liệu thử nghiệm nhiều mục cùng tên, kiểm tra dòng được chọn theo ID, thao tác Quay lại và trường hợp mất quyền. Commit nhóm điều hướng trong app.

## Nhiệm vụ 5 · Mở thông báo hệ thống theo phiên hiện tại

**Tệp Android.** `app/src/main/java/com/ppquang06/uniclassapp/utils/NotificationAlerts.java`, `app/src/main/java/com/ppquang06/uniclassapp/MainActivity.java`, `app/src/main/java/com/ppquang06/uniclassapp/utils/RoleRouter.java`, `app/src/main/java/com/ppquang06/uniclassapp/ui/student/StudentMainActivity.java`, `app/src/main/java/com/ppquang06/uniclassapp/ui/lecturer/LecturerMainActivity.java`, hai fragment thông báo và `NotificationNavigation.java` trong nhiệm vụ 4. Sửa các kiểm thử tại `app/src/test/java/com/ppquang06/uniclassapp/ui/common/notifications/NotificationNavigationTest.java` và thêm ca UI ở `app/src/androidTest/java/com/ppquang06/uniclassapp/ui/common/notifications/NotificationNavigationDeviceTest.java`.

- [x] Viết ca xác nhận ID thông báo được tra trong danh sách của phiên hiện tại, đổi tài khoản bị từ chối và ID vắng mặt giữ tab Thông báo. Ca UI thử intent hợp lệ đưa app vào trang thông báo, chọn đúng đích sau khi tải danh sách và không lặp khi xoay màn hình hoặc nhấn Quay lại. Dùng fixture Retrofit như `AcademicProfileCardTest` cho hai vai trò và mock phản hồi danh sách. Thử cả `evt-` và thông báo điểm danh `att-` cũ.
- [x] Trong `NotificationAlerts`, tạo `PendingIntent` mang `notificationId` cho mọi mục. Thêm ID chủ tài khoản từ phạm vi người nhận hiện có khi phạm vi là UUID. Dùng dữ liệu URI chứa định danh để các thông báo có ID khác nhau giữ `PendingIntent` riêng. Duy trì cờ immutable và thực hiện các kiểm tra phân kênh theo `target.type == ATTENDANCE` cùng hỗ trợ ID `att-` cũ.
- [x] Trong `MainActivity` và `RoleRouter`, chuyển tiếp hai định danh đã kiểm tra qua luồng đăng nhập và tới activity của cả hai vai trò. Trong `StudentMainActivity` và `LecturerMainActivity`, xử lý sau khi thiết lập NavHost ở cả `onCreate` và `onNewIntent`. Xóa extras đã bàn giao và điều hướng vào điểm đến thông báo của vai trò với hai định danh làm arguments. Giữ `AttendanceNavigation.openSchedule`, `openClass` và luồng thông báo điểm danh cục bộ ở màn hình chi tiết lớp. Bỏ đường xử lý intent cũ sau khi kiểm tra hết nơi gọi.
- [x] Lưu yêu cầu chờ ở `SavedStateHandle` của entry tab Thông báo. Chỉ xử lý ở trạng thái thành công của `HomeViewModel.getNotificationsState()` sau lượt tải mới. Kiểm tra `SessionManager.captureAuth()` lúc tải, `isCurrent` ngay trước khi mở, ID chủ tài khoản nếu có, và khớp `notificationId` với mục trả về từ API. Dọn yêu cầu chờ trước khi điều hướng. Với lỗi, sai tài khoản hoặc thiếu mục, dọn yêu cầu, giữ tab Thông báo và hiện nhãn đã dùng trong nhiệm vụ 4.
- [x] Chạy `./gradlew :app:testDebugUnitTest :app:compileDebugAndroidTestJavaWithJavac :app:assembleDebug`. Nếu có thiết bị thử nghiệm, chạy ca `NotificationNavigationDeviceTest` bằng `connectedDebugAndroidTest`. Commit nhóm mở từ thanh hệ thống.

## Nhiệm vụ 6 · Xác minh trước khi bàn giao

> [!RISK]
> Bản ghi lịch và bài nộp đã lưu trước thay đổi có thể chỉ mở được đúng lớp. Kiểm tra cả dữ liệu cũ lẫn mới để phân biệt mục thiếu tham chiếu với lỗi điều hướng.

- [x] Chạy `./mvnw -B test` trong worktree Backend. Dựng PostgreSQL 16 riêng bằng `docker-compose.yml` và `compose.postgres-test.yml` theo job CI của Backend. Chạy `./mvnw -B '-Dtest=*PostgresIT' -Djunit.jupiter.execution.parallel.enabled=false test` với `ADMIN_TEST_DB_URL`, `ADMIN_TEST_DB_USERNAME` và `ADMIN_TEST_DB_PASSWORD` của DB thử. Xác nhận báo cáo tích hợp bằng `./docker/deploy/check-backend.sh verify-surefire-it`.
- [x] Chạy `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestJavaWithJavac` trong worktree Android. Kiểm tra báo cáo test và APK debug; cài APK lên emulator hoặc thiết bị thử nghiệm nếu có. Đối chiếu hai vai trò với bảng hành vi trong đặc tả và ghi rõ các ca thiết bị còn cần thử.
- [x] Review chính trên mỗi diff và đối chiếu trường JSON Spring với Retrofit. Rà ID sai, mục thiếu tài nguyên/quyền, dữ liệu cũ, mở từ cả hai nguồn, quay lại và đổi vai trò. Chạy `git diff --check` và xác minh các checkout `main` vẫn sạch. Ghi lại kết quả kiểm thử và commit triển khai.

## Kết quả kiểm thử

- **Backend.** 199 ca Maven và 139 ca tích hợp PostgreSQL 16 đạt, không có lỗi. Các ca xác nhận Khoa/Bộ môn giữ nguyên khi client cũ gửi trường này, và đích điều hướng đúng cho thông báo tổng hợp, lưu trữ và hợp nhất. Commit mã nguồn `5b72c40` và `ecf87c8`.
- **Android.** Build debug và APK kiểm thử thành công. 276 ca JVM đạt, một ca hiện có được bỏ qua vì cần URL backend demo qua `UNICLASS_ATTENDANCE_TEST_URL`. 11 ca trên emulator API 31 đạt, gồm mở thông báo hệ thống qua entry point của app, đổi tài khoản, xoay màn hình, quay lại, tài liệu trùng tên và thay đổi lịch. Commit `3d073f4` và `1458195`.
- **Hồ sơ giảng viên.** Android ưu tiên đơn vị đã gán khi đăng ký. Tài khoản cũ thiếu dữ liệu danh mục dùng Khoa/Bộ môn đang lưu trên hồ sơ.
