# Triển khai Uni-Class với PostgreSQL và lưu tệp trên VPS

## Cấu hình riêng

Tạo tệp môi trường riêng cho bản demo, quyền đọc `0600`. Trên VPS dùng `$HOME/.config/uniclass/backend-self-hosted.env` để workflow chọn Compose tự quản. Giữ tệp cũ để quay lui. Dùng `--env-file` để Compose nhận biến. Overlay chỉ đưa các biến ứng dụng cần vào Spring Boot, còn thông tin quản trị DB và Flyway chỉ vào các container tương ứng.

| Tên biến | Mục đích |
| --- | --- |
| `POSTGRES_DB` | Tên database mới. Mặc định là `uniclass`. |
| `POSTGRES_ADMIN_PASSWORD` | Mật khẩu tài khoản quản trị PostgreSQL dùng khi tạo cụm dữ liệu. |
| `DB_PASSWORD` | Mật khẩu role ứng dụng `uniclass_app`. |
| `DB_MIGRATION_PASSWORD` | Mật khẩu role Flyway `uniclass_migrator`. |
| `JWT_SECRET`, `OTP_HMAC_SECRET` | Bí mật JWT và OTP cho backend. |
| `SEED_DEMO_DATA` | Đặt `true` cho lần tạo dữ liệu mẫu. |
| `DEMO_ADMIN_PASSWORD`, `DEMO_ACCOUNT_PASSWORD` | Mật khẩu ban đầu cho admin và tài khoản học vụ demo. |
| `STORAGE_TRUSTED_ORIGINS` | Danh sách origin API được tin cậy, cách nhau bằng dấu phẩy. Đặt hostname HTTPS demo để chuẩn hóa URL nội bộ tuyệt đối. |

Giữ các biến SMTP đang dùng nếu kiểm thử OTP. Giữ cấu hình thông báo của bản đang chạy. PostgreSQL có volume riêng và chỉ mở cổng nội bộ giữa PostgreSQL, Spring Boot và Flyway. Volume upload của bản demo cũng tách với volume cũ.

## Dựng và cập nhật schema

Chạy từ thư mục backend. Giữ tên project `uni-class-backend` trên VPS để mạng và volume được nhận lại qua các lần phát hành. Dùng tên project và `UNICLASS_EDGE_NETWORK` riêng khi diễn tập cục bộ.

```bash
export UNICLASS_ENV_FILE=/path/to/private/uniclass-demo.env
compose_demo() {
  docker compose --env-file "$UNICLASS_ENV_FILE" -p uni-class-backend \
    -f docker-compose.yml -f compose.self-hosted.yml "$@"
}

compose_demo config --quiet
compose_demo up -d --wait postgres
compose_demo run --rm -T migrate </dev/null
compose_demo run --rm -T migrate </dev/null
```

Lần thứ hai Flyway phải báo schema đã cập nhật. Role ứng dụng có quyền đọc/ghi bảng nghiệp vụ và Hibernate kiểm tra schema khi khởi động. Role migration sở hữu các bảng. Các mật khẩu bootstrap được dùng khi volume PostgreSQL còn trống. Xoay mật khẩu trên một volume đã tồn tại bằng quy trình đổi role PostgreSQL cùng lúc cập nhật cấu hình client.

## Kiểm thử PostgreSQL cục bộ

Dùng env riêng có `POSTGRES_DB=uniclass_admin_test`, thêm overlay `compose.postgres-test.yml` cuối cùng và tên project thử. Overlay này chỉ bind PostgreSQL tại loopback để Maven chạy test. Điền `ADMIN_TEST_DB_PASSWORD` bằng mật khẩu role ứng dụng trong env thử.

```bash
export ADMIN_TEST_DB_URL=jdbc:postgresql://127.0.0.1:15433/uniclass_admin_test
export ADMIN_TEST_DB_USERNAME=uniclass_app
./mvnw -B '-Dtest=*PostgresIT' test
./mvnw -B test
```

## Phát hành và xác nhận

1. Ghi commit, image, tên volume và tệp Compose của backend/Web Admin hiện tại. Chuẩn bị trước cấu hình HTTPS đã có chứng chỉ và giữ bí mật hiện hành. Điều phối các lượt deploy tự động trên `main` trong cửa sổ phát hành.
2. Kiểm tra RAM và đĩa. Build tuần tự các image. Dựng và migrate PostgreSQL trước khi thay backend. Khi sẵn sàng, chạy `compose_demo up -d --no-build edulens-backend`, triển khai Web Admin mới rồi xác minh HTTPS.
3. Dùng seed tạo một bộ tài khoản và lớp mẫu. Từ Android Studio cài bản demo mới. Đăng nhập bằng tài khoản giảng viên và sinh viên, tạo tài liệu, đề bài, bài nộp và avatar qua API của backend mới. Thử tải tệp đúng quyền, người khác lớp, một phiên hết hạn, tệp sát giới hạn 25 MB và tệp giả ảnh.
4. Mở lớp bằng tài khoản sinh viên, giữ một URL tệp rồi xóa tư cách thành viên. Sau khi đồng bộ, danh sách lớp và màn đang mở không còn dữ liệu lớp đó. Gọi lại URL cũ phải bị từ chối. Kiểm tra giảng viên vẫn xem được bài nộp, lớp lưu trữ vẫn đọc được theo vai trò và điểm danh trực tiếp kết nối qua `/ws`.
5. Tạo lại container, kiểm tra dữ liệu và tệp còn mở được. Ghi mức dùng RAM/đĩa và kết quả trên emulator hoặc thiết bị thật đã kết nối.

## Sao lưu và quay lui

Tạm dừng thao tác ghi trước khi lấy cặp backup. Xuất DB bằng `pg_dump -Fc` từ container PostgreSQL và sao lưu volume demo ra cùng một mốc. Ghi số bản ghi chính và hash của tệp nghiệm thu. Thử `pg_restore` vào database thử với role đã dựng, khôi phục tệp vào volume thử, khớp UID/GID của `edulens` rồi kiểm tra lại quyền tải.

Nếu cần quay lui, chọn lại image, Compose và env đã ghi ở bước 1, gắn volume cũ rồi xác minh đăng nhập và dữ liệu. Khi DB demo đã có ghi, giữ cặp backup của DB demo cùng volume mới trước khi chuyển lại. Dùng `docker compose down` khi cần dừng môi trường thử mà vẫn giữ volume.

Xuất báo cáo tệp mồ côi từ thư mục backend. Báo cáo chỉ đọc và phân biệt tệp chưa từng được gắn (`never_attached`) với tệp đã mất liên kết (`detached`).

```bash
umask 077
compose_demo exec -T postgres psql -X -v ON_ERROR_STOP=1 -U uniclass_app -d uniclass --csv \
  < docker/postgres/report-orphan-files.sql > orphan-files.csv
```

Đối chiếu thêm danh sách tệp trong volume với `stored_files` để nhận diện tệp thiếu metadata. Trước khi dọn thủ công, kiểm tra lại cả hoạt động upload, tham chiếu và backup.
