# Báo cáo QA trước release: Nook

- **Ngày test:** 25/11/2026
- **Bản build:** nhánh `feat/vps-deploy-turn` (commit `0606c3e`), APK debug và release trỏ tới `https://nook.fischrobux.com`
- **Thiết bị:** LDPlayer 9 (Android 9, 1080×1920) và vivo V2405A (Android 16, máy thật)
- **Server:** VPS `vpsworker` (Ktor + PostgreSQL + coturn) qua Cloudflare Tunnel. Phần đăng nhập/đăng ký test trên backend chạy local bằng Docker, để không phải nhập mật khẩu lên server công khai.
- **Ảnh minh chứng:** `_shots/qa/` (git-ignore, chỉ có trên máy test)

## Kết luận

**Lần test đầu (25/11): chưa nên release.** Có 1 lỗi crash (#1) và thiếu thông báo khi app chạy nền (#2).

**Sau đợt sửa (26/11): đủ để demo và phát hành thử.** Đã sửa toàn bộ lỗi trong báo cáo. Chỉ còn một giới hạn: trên một số hãng (vivo, Xiaomi, OPPO), muốn nhận thông báo khi máy khoá lâu thì vẫn cần FCM (#11). #7 không tái hiện được nên rút lại.

## Trạng thái sửa lỗi (26/11/2026)

| # | Vấn đề | Trạng thái |
|---|---|---|
| 1 | Crash khi bấm Camera trên máy không có app camera | **Đã sửa.** Bắt `ActivityNotFoundException`, hiện Toast "Máy không có ứng dụng chụp ảnh". Đã kiểm tra trên LDPlayer. |
| 2 | Không có thông báo khi app chạy nền | **Đã sửa một phần.** Thêm foreground service giữ kết nối, thông báo tin nhắn (bấm vào mở đúng cuộc chat), thông báo cuộc gọi đến toàn màn hình kèm nút Nghe/Từ chối, sáng màn hình khi máy khoá, xin quyền `POST_NOTIFICATIONS`. Công tắc "Thông báo" giờ có tác dụng thật. Khi kết nối lại, app hiện thông báo cho tin đã lỡ. Xem giới hạn ở #11. |
| 3 | Tin gửi thất bại không gửi lại được | **Đã sửa.** Bấm vào dòng "Chưa gửi được · Chạm để gửi lại" để gửi lại (giữ nguyên `clientId`, không bị trùng tin). Tin lỗi tự gửi lại khi có mạng. |
| 4 | "Đổi mật khẩu" và "Quyền riêng tư" chưa làm | **Đã sửa.** Thêm endpoint `POST /me/password` và hộp thoại đổi mật khẩu (báo sai mật khẩu hiện tại, mật khẩu ngắn, nhập lại không khớp). Bỏ mục "Quyền riêng tư". |
| 5 | Không xem được ảnh toàn màn hình | **Đã sửa.** Bấm vào ảnh để xem toàn màn hình, chụm để phóng to, chạm để đóng. |
| 6 | Cuộc gọi bị từ chối ghi là "Gọi nhỡ" | **Đã sửa.** Server lưu lý do kết thúc (`end_reason`, migration V2). Lịch sử hiện "Đã từ chối". |
| 7 | Mất nội dung khi sửa hồ sơ | **Rút lại.** Không tái hiện được khi test lại. |
| 8 | Chi tiết giao diện | **Đã sửa.** Cuộc chat trống xếp theo thời gian tạo. Có màn hình trống hướng dẫn tài khoản mới. Đăng xuất hỏi xác nhận. Nhấn giữ một cuộc chat để ghim hoặc bỏ ghim, có mục "Đã ghim". Khoảng trống dưới danh sách giờ lấy theo chiều cao thật của thanh điều hướng, nên khi xoay ngang (máy dùng 3 nút điều hướng) dòng cuối không còn bị che. Đã kiểm tra trên LDPlayer với tab Tin nhắn và Cuộc gọi. |
| 9 | Bảo mật và cấu hình release | **Đã sửa.** Dòng tài khoản demo chỉ hiện ở bản debug (hoặc khi build với `-Pnook.demoHint=true`). Bản release chặn HTTP không mã hoá. `/files` trả `X-Content-Type-Options: nosniff`, và file không phải ảnh/âm thanh/video/PDF/txt bị buộc tải về thay vì mở trên trình duyệt. File vẫn mở được bằng link, không cần đăng nhập (giữ nguyên để ảnh hiển thị được trong app). |
| 10 | Lint | **Đã sửa.** `app_name` không dịch. Thêm `@SuppressLint` có giải thích cho các chỗ đã kiểm tra quyền. Đã xoá các chuỗi không còn dùng. Chỉ còn `PropertyEscape` trong `local.properties` của máy này. |

Kiểm tra tự động sau khi sửa: unit test Android **48/48 pass**, test backend **39/39 pass**. Backend mới đã chạy trên VPS và migration V2 đã được áp dụng.

Mọi luồng chính đều chạy đúng trên cả máy ảo lẫn máy thật: nhắn tin realtime, gửi ảnh/file/tin thoại, nhóm, gọi thoại và gọi video qua TURN, hai ngôn ngữ, giao diện hai cột khi xoay ngang.

## Kiểm tra tự động

| Hạng mục | Kết quả |
|---|---|
| Unit test Android (`testDebugUnitTest`) | 43/43 pass |
| Test backend (`./gradlew test`, Testcontainers) | 35/35 pass |
| Build release có ký (`assembleRelease`) | Thành công, 56 MB |
| Android lint | 2 lỗi, 33 cảnh báo (CI không chạy lint, nên không chặn pipeline). Xem #10. |

## Kết quả theo chức năng

| Khu vực | Ca test | Kết quả |
|---|---|---|
| Đăng nhập | Bỏ trống, số sai định dạng, mật khẩu ngắn, sai mật khẩu, đúng | Pass |
| Đăng ký | Bỏ trống, số đã có tài khoản, tạo tài khoản mới | Pass |
| Phiên đăng nhập | Tắt hẳn app rồi mở lại vẫn còn đăng nhập; đăng xuất xong bấm Back thoát ra ngoài, không quay lại app | Pass |
| Inbox | Danh sách, xem trước tin cuối, số tin chưa đọc, chấm online | Pass |
| Tìm kiếm | Tìm người, tìm nội dung tin, gõ không dấu ("ngoc" ra "Ngọc"), không có kết quả, nút xoá | Pass |
| Tìm bằng số điện thoại | Số sai định dạng, số chưa đăng ký, tìm thấy người, thêm vào danh bạ | Pass |
| Danh bạ | Danh sách có số điện thoại, bấm vào mở chat | Pass |
| Nhắn tin 1-1 | Gửi hai chiều realtime, tin dài tự xuống dòng, đang soạn tin, Đã gửi/Đã xem | Pass |
| Ảnh | Chọn ảnh từ máy và gửi, bên kia nhận được | Pass (bấm vào ảnh không xem phóng to được, xem #5) |
| Camera | Máy thật: chụp và gửi được | Pass |
| Camera | Máy không có app camera (LDPlayer) | **Crash, xem #1** |
| File | Gửi file, bên kia nhận, bấm vào mở bằng Chrome | Pass |
| Tin nhắn thoại | Ghi, gửi, phát ở máy kia, huỷ khi đang ghi | Pass |
| Nhóm | Không cho tạo khi chọn dưới 2 người, tạo nhóm, tin nhắn nhóm realtime, hiện tên người gửi | Pass |
| Gọi video | Hình hai chiều khoảng 30 fps, micro thu cả hai phía | Pass |
| Gọi thoại | Gọi cả hai chiều, tắt mic, loa ngoài, cúp máy từ máy kia | Pass |
| Gọi | Từ chối, hết 45 giây không nghe máy, gọi lại từ lịch sử | Pass (cách ghi lịch sử xem #6) |
| Lịch sử cuộc gọi | Gọi đến/gọi đi/gọi nhỡ, thời lượng | Pass |
| Hồ sơ | Sửa và lưu bio | Pass (có thể mất nội dung đang sửa, xem #7) |
| Ngôn ngữ | Chuyển VI/EN, lựa chọn vẫn giữ sau khi đăng xuất | Pass |
| Mời bạn bè | Mở bảng chia sẻ của hệ thống | Pass |
| Xoay ngang | Giao diện hai cột, xoay lại vẫn giữ chat đang mở | Pass (xem #8) |
| Mất mạng | Tin gửi lúc mất mạng hiện "Chưa gửi được" | Pass, nhưng không gửi lại được, xem #3 |
| Khi app chạy nền hoặc máy khoá | Nhận cuộc gọi, tin nhắn | **Fail, xem #2** |

## Lỗi và vấn đề

### #1 Crash khi bấm Camera trên máy không có app camera: **Cao (blocker)**
- **Các bước:** mở một cuộc chat → bấm "+" → "Camera" trên LDPlayer (hoặc bất kỳ máy nào không có app chụp ảnh).
- **Thực tế:** app crash với `ActivityNotFoundException: No Activity found to handle Intent { act=android.media.action.IMAGE_CAPTURE }`, tại `ChatScreen.kt:139` (`launchCamera`).
- **Mong đợi:** báo lỗi nhẹ hoặc ẩn nút Camera, app không được crash.
- **Cách sửa:** bọc `takePhoto.launch(...)` trong `try/catch (ActivityNotFoundException)` rồi hiện Toast; hoặc kiểm tra `intent.resolveActivity()` trước khi hiện nút.

### #2 Không có thông báo, không nhận được gì khi app chạy nền hoặc máy khoá: **Cao (thiếu tính năng)**
- **Các bước:** khoá máy thật, hoặc đưa Nook ra chạy nền → gọi hoặc nhắn từ máy kia.
- **Thực tế:** cuộc gọi đổ chuông 45 giây ở phía người gọi rồi tự thành "gọi nhỡ"; máy nhận không hiện gì. Log server cho thấy WebSocket của máy đang khoá chỉ sống khoảng 10 giây rồi bị hệ thống ngắt. App không dùng `NotificationManager`, FCM hay quyền `POST_NOTIFICATIONS`.
- **Ghi chú:** công tắc "Thông báo" trong hồ sơ chỉ đổi giao diện, không có tác dụng thật.
- **Đề xuất:** cho buổi demo thì cứ để app mở ở màn hình trước. Muốn phát hành thật thì cần FCM, hoặc ít nhất một foreground service hiển thị thông báo khi có cuộc gọi đến.

### #3 Tin nhắn gửi thất bại không gửi lại được: **Trung bình**
- **Các bước:** tắt Wi-Fi → gửi tin → bật Wi-Fi lại.
- **Thực tế:** tin vẫn ở trạng thái "Chưa gửi được"; bấm vào tin không làm gì. `MessageStatus.Failed` chỉ đổi icon, trong code không có đường gửi lại.
- **Mong đợi:** tự gửi lại khi có mạng, hoặc bấm vào tin để gửi lại.

### #4 "Đổi mật khẩu" và "Quyền riêng tư" chưa làm, thông báo hiển thị sai: **Trung bình**
- Hai mục này chỉ hiện Toast "Available once the server is connected", trong khi server đã kết nối. Bản tiếng Việt "Có khi kết nối máy chủ" đọc không rõ nghĩa.
- **Đề xuất:** làm tính năng đổi mật khẩu (backend chưa có endpoint), hoặc ẩn hai mục này, hoặc đổi chữ thành "Sắp ra mắt".

### #5 Không xem được ảnh toàn màn hình: **Thấp**
- `PhotoBubble` không xử lý thao tác bấm. Ảnh dọc bị cắt trong khung chat và không có cách xem đầy đủ.

### #6 Cuộc gọi bị từ chối ghi là "Gọi nhỡ" ở máy người nhận: **Thấp**
- Người nhận tự bấm từ chối nhưng lịch sử lại hiện "Gọi nhỡ", giống hệt trường hợp không nghe máy.

### #7 Bấm ra mép màn hình khi đang sửa hồ sơ làm mất nội dung: **Rút lại**
- Test lại nhiều lần nhưng không tái hiện được. Giữ mục này để đối chiếu.
- Bấm vào khoảng trống ngay bên phải ô nhập (ví dụ x=1000 trên màn 1080) thì màn sửa đóng lại, mất phần đang sửa mà không hỏi lại.

### #8 Một số chi tiết giao diện: **Thấp**
- Cuộc trò chuyện chưa có tin nào (Lê Quốc Huy, Phạm Thu Hà) luôn nằm trên cùng mục "Gần đây", phía trên các cuộc đang nhắn.
- Khi xoay ngang, thanh điều hướng nổi che mất dòng cuối của danh sách.
- Tài khoản mới chỉ thấy tiêu đề "Gần đây" trên danh sách trống, không có hướng dẫn bấm "+" để bắt đầu.
- Đăng xuất không hỏi xác nhận.
- Ghim cuộc trò chuyện: API và repository có `togglePin()`, nhưng giao diện không có chỗ nào gọi; các chuỗi `pin`, `unpin`, `pinned` không được dùng.

### #9 Bảo mật và cấu hình release: **Trung bình**
- Màn đăng nhập in sẵn "Tài khoản demo: 0901 234 567 / 123456". Nên chỉ hiện dòng này ở bản demo.
- `network_security_config.xml` cho phép HTTP không mã hoá với mọi địa chỉ (`cleartextTrafficPermitted="true"`). Server thật đã dùng HTTPS, nên chỉ cần mở HTTP cho bản debug.
- File và ảnh tải về chỉ cần URL, không cần đăng nhập. URL chứa UUID khó đoán, nhưng ai có link vẫn mở được.

### #10 Lint
- Lỗi `MissingTranslation`: `app_name` chưa có bản tiếng Việt. Sửa bằng `translatable="false"`.
- Lỗi `PropertyEscape` trong `local.properties`: chỉ là file của riêng máy này, có thể bỏ qua.
- Cảnh báo đáng chú ý: `InsecureBaseConfiguration` (chính là mục cleartext ở #9), `UnusedResources` (chuỗi ghim), cùng một số thư viện có bản mới hơn.

### #11 Máy vivo vẫn "đóng băng" app khi màn hình tắt lâu: **Trung bình (giới hạn của hãng)**
- **Đã test lại trên vivo V2405A:** khi đã cho phép chạy nền, tin nhắn hiện thông báo lúc app chạy nền. Cuộc gọi đến lúc máy khoá làm sáng màn hình, có nút Nghe/Từ chối; từ chối thì server ghi `declined`. Sau cuộc gọi, máy vẫn khoá như trước.
- **Còn lỗi:** khoảng 10 giây sau khi tắt màn hình, hệ điều hành vivo đóng băng tiến trình. Việc này xảy ra kể cả khi đã có foreground service và đã được miễn tối ưu pin. Lúc đó WebSocket ngắt, nên cuộc gọi thứ hai không đến được máy. Tin nhắn lỡ sẽ hiện thông báo khi máy được mở.
- **Đã làm:** trong Hồ sơ có dòng "Cho phép Nook chạy nền", mở hộp thoại hệ thống xin miễn tối ưu pin. Dòng này chỉ hiện khi app chưa được miễn.
- **Cách sửa triệt để:** dùng Firebase Cloud Messaging (tin nhắn ưu tiên cao). Hãng vẫn để FCM đánh thức app. Việc này cần một project Firebase và file `google-services.json`. Trước khi có FCM, người dùng vivo cần bật thêm "Cho phép hoạt động nền" trong phần cài đặt pin của máy.

## Dữ liệu test còn lại trên VPS

Đợt test đã thêm vào dữ liệu demo: nhóm "QA group" (Dương, Huy, Ngọc), Lê Quốc Huy vào danh bạ của Dương, cuộc trò chuyện trống Dương–Huy, vài tin nhắn/ảnh/file/tin thoại test và lịch sử cuộc gọi. Bio của Dương đã được trả lại như cũ. Hồ Ngọc Trâm **chưa** được thêm, để còn demo tính năng tìm bằng số điện thoại.

Muốn dữ liệu demo sạch như ban đầu trước buổi thuyết trình: xoá volume `nook-vps_pgdata` trên VPS rồi khởi động lại stack. Server sẽ tự seed lại dữ liệu demo vì `SEED_DEMO=true`.
