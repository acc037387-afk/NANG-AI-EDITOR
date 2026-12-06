# Bảo mật & quyền riêng tư — NANG AI EDITOR

Tài liệu này liệt kê chính xác app làm gì với dữ liệu của bạn. Tất cả đều kiểm chứng được bằng cách đọc mã nguồn trong `app/src/main/java`.

## 1. App KHÔNG có gì
- **Không có analytics, không có crash reporting, không có quảng cáo, không có SDK bên thứ ba nào ngoài AndroidX.** Kiểm tra: `grep -riE "firebase|crashlytics|analytics|admob|appsflyer|sentry" app/src/main/java` → không có kết quả.
- **Không có server của tác giả.** Không có backend trung gian nào. App nói chuyện trực tiếp với nhà cung cấp AI mà bạn chọn.
- **Không hardcode API key** nào trong APK.
- **Không tự động gửi dữ liệu đi.** Không có cron, không có upload nền, không có "phone home".
- `android:allowBackup="false"` → không bị trích xuất dữ liệu qua adb backup / cloud backup.
- Chỉ `MainActivity` là exported (bắt buộc để có icon + nhận chia sẻ video). Tất cả service đều `exported="false"`.
- Không dùng HTTP thường; targetSdk 35 nên Android chặn cleartext mặc định → mọi kết nối là HTTPS.

## 2. Dữ liệu đi đâu
| Dữ liệu | Đi tới | Khi nào |
|---|---|---|
| Tin nhắn chat + kế hoạch dựng phim | API của provider bạn bật (OpenAI / Gemini / Claude / DeepSeek / Grok) | Chỉ khi bạn bấm gửi |
| Ảnh chụp màn hình (base64) | API vision của provider bạn bật | Chỉ khi bạn bấm "Phân tích màn hình" |
| File âm thanh để làm phụ đề | Whisper endpoint bạn cấu hình (mặc định api.openai.com) | Chỉ khi bạn bấm render có phụ đề |
| API key | Chỉ trong header tới đúng `baseUrl` của provider đó | Mỗi lần gọi |

Không có chỗ nào trong code gửi dữ liệu tới host khác. Danh sách host duy nhất trong toàn bộ mã nguồn:
`api.openai.com`, `api.anthropic.com`, `api.deepseek.com`, `api.x.ai`, `generativelanguage.googleapis.com`.

## 3. API key được bảo vệ thế nào
- Lưu bằng `EncryptedSharedPreferences` (AES-256-GCM), khoá chính nằm trong **Android Keystore** (phần cứng trên OPPO A58).
- Nếu thiết bị không hỗ trợ, app fallback sang prefs thường và **hiển thị cảnh báo** trong tab AI.
- Key không bao giờ bị ghi ra log, không nằm trong file xuất, không nằm trong ảnh chụp.

## 4. AccessibilityService — quyền nhạy cảm nhất
Đây là quyền có thể đọc nội dung màn hình của app khác, nên đã bị giới hạn 2 lớp:
1. `android:packageNames="com.lemon.lvoverseas,com.lemon.lv,vn.nang.aieditor"` trong `res/xml/accessibility_service_config.xml` → **hệ điều hành chỉ giao sự kiện của CapCut**, app khác không tới được.
2. Trong `CapCutAccessibilityService.onAccessibilityEvent` còn lọc lại `ALLOWED_PACKAGES` lần nữa.
3. `CapCutAgent.runPlan` từ chối chạy nếu package không nằm trong danh sách cho phép.

→ App **không thể** đọc ngân hàng, ví điện tử, Zalo, Messenger, danh bạ… kể cả khi bạn muốn.

## 5. MediaProjection (chụp màn hình)
- Chỉ hoạt động sau khi bạn bấm và **đồng ý hộp thoại hệ thống** mỗi phiên.
- Ảnh lưu ở `cacheDir` (bộ nhớ tạm nội bộ), không vào thư viện ảnh, không chia sẻ cho app khác.
- Ảnh chỉ rời máy khi bạn bấm phân tích, và chỉ tới provider AI bạn chọn.
- Có thể dừng bất cứ lúc nào từ notification.

## 6. Điều khiển CapCut — giới hạn an toàn
- Có hộp thoại xác nhận trước khi chạy (bật/tắt được trong tab CapCut).
- Dừng ngay ở bước đầu tiên không khớp UI, không "đoán mò" bấm tiếp.
- Prompt của Planner cấm đề xuất mua bản quyền, đăng nhập hộ, đăng video công khai.
- Không có khả năng thanh toán: app không có quyền billing, không đọc được mật khẩu.

## 7. Rủi ro còn lại — nói thẳng
1. **Provider AI nhận dữ liệu của bạn.** Nếu bạn gửi video/ảnh nhạy cảm, nhà cung cấp AI đó thấy nội dung. Đây là bản chất của mọi app AI; hãy đọc chính sách của provider bạn dùng.
2. **Plugin ffmpeg chạy với quyền của app.** Nếu bạn tự cài một file binary lạ, nó chạy được trong sandbox của app (không phải root, không đọc được app khác). Chỉ cài ffmpeg từ nguồn tin cậy.
3. **Endpoint do bạn nhập.** Bạn có thể trỏ baseUrl về server riêng — khi đó dữ liệu đi tới server đó. Đừng nhập endpoint lạ.
4. **APK debug** hiện tại ký bằng debug key, không phù hợp phát hành lên CH Play. Bản phát hành cần keystore riêng.
5. App **không mã hoá** video/ảnh gốc trên máy — chúng nằm trong bộ nhớ riêng của app (`filesDir`), các app khác không đọc được nhưng người có quyền root thì đọc được.

## 8. Cách tự kiểm chứng
```bash
# không có tracking
grep -riE "firebase|crashlytics|analytics|admob|sentry" app/src/main/java
# chỉ có 5 host AI
grep -rhoE "https?://[a-zA-Z0-9._/-]+" app/src/main/java | sort -u
# trợ năng bị giới hạn package
cat app/src/main/res/xml/accessibility_service_config.xml
```
