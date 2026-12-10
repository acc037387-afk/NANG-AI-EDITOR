# NANG AI EDITOR — bản 1.4.2

## Vì sao có bản này

Bạn báo: **"Đéo gửi được hệ thống mày đéo cho tao gửi"** — tức là bạn không
gửi được tệp log qua hệ thống chat. Đó là chặn ở phía kênh liên lạc, không
phải lỗi app. Nhưng nếu tôi cứ đòi log mà bạn không gửi được thì vòng lặp
sửa lỗi sẽ đứng im.

Nên bản 1.4.2 **xoá bỏ hoàn toàn yêu cầu gửi tệp**. Mọi thứ tôi cần để biết
vì sao agent không chạm được vào CapCut giờ đây được app tự thu thập và biến
thành **văn bản thuần**. Bạn chỉ cần bấm một nút rồi **dán chữ vào chat**.

Không có tệp. Không upload. Không cần quyền lưu trữ.

---

## Cái mới

### 1. Nút "Tự kiểm tra"

App tự khám 5 nhóm và in ra báo cáo dạng chữ:

| Nhóm | Nội dung |
|---|---|
| 1. Quyền trợ năng | Đã bật trong Cài đặt chưa · dịch vụ có đang chạy không · có quyền đọc nội dung cửa sổ không · có quyền điều khiển cử chỉ không · lỗi cử chỉ gần nhất · package đang hiện · sự kiện gần nhất cách đây bao lâu |
| 2. Chạm thật | Chạm thử một điểm an toàn ở mép trên màn hình và đọc mã trả về của hệ thống (`onCompleted` / `onCancelled`) |
| 3. Chụp màn hình | Android có đủ mới không · chụp thử và báo kích thước ảnh thật |
| 4. Cây giao diện | Package · có phải CapCut không · số cửa sổ · số phần tử · số phần tử bấm được · số phần tử cuộn được · ô nhập đang focus · kích thước màn hình · 25 phần tử đầu tiên kèm toạ độ |
| 5. Model AI | Có bao nhiêu provider sẵn sàng · tên · model · có vision không · lỗi gần nhất |

Điểm quan trọng: mỗi nhóm đều có dòng **`>> CHẶN:`** khi phát hiện lỗi, nói
thẳng nguyên nhân. Ví dụ:

```
--- 1. QUYỀN TRỢ NĂNG ---
Bật trong Cài đặt: KHÔNG
Dịch vụ đang chạy: KHÔNG
>> CHẶN: dịch vụ chưa chạy. Agent KHÔNG THỂ làm gì cả.
```

### 2. Nút "Sao chép"

Gom **báo cáo chẩn đoán + toàn bộ nhật ký suy nghĩ của agent** thành một khối
chữ và đưa vào clipboard. Bạn dán thẳng vào ô chat của chúng ta. Không tệp.

### 3. Nút "Chia sẻ nhật ký qua Zalo / Telegram / Ghi chú"

Nếu dán vào chat vẫn không được, nút này mở bảng chia sẻ của Android với nội
dung là **chữ** (`text/plain`), nên bạn gửi được qua Zalo, Telegram, Messenger
hoặc lưu vào Ghi chú — rồi từ đó copy sang đây.

### 4. Báo cáo hiện ngay trên màn hình

Khối chữ chẩn đoán được in trong thẻ "TỰ HÀNH TRONG CAPCUT", font monospace,
**chọn và bôi đen được** (`SelectionContainer`). Nếu cả ba nút đều không dùng
được, bạn vẫn có thể giữ ngón tay để bôi đen rồi copy thủ công.

---

## File đã thêm / sửa

**Mới**
- `app/src/main/java/vn/nang/aieditor/agent/Diagnostics.kt`
  - `suspend fun report(context, router, deep): String` — báo cáo đầy đủ
  - `fun quickLine(context, router): String` — một dòng ngắn cho thanh trạng thái
  - Dùng lại những gì service đã có sẵn: `enabledInSettings()`,
    `canRetrieveWindowContent()`, `canPerformGestures()`, `gestureStatus()`,
    `tapSelfTest()`, `screenshot()`, `ScreenReader.capture()`, `router.available()`,
    `router.status()`

**Sửa**
- `app/src/main/java/vn/nang/aieditor/ui/AppViewModel.kt`
  - thêm `agentDiag`, `agentDiagBusy`
  - `runDiagnostics()`, `buildReportText()`, `copyAgentLog()`, `shareAgentLog()`
- `app/src/main/java/vn/nang/aieditor/ui/screens/CapCutScreen.kt`
  - thêm khối "CHẨN ĐOÁN" với 3 nút và vùng chữ chọn được
- `app/build.gradle.kts`
  - `versionCode = 16`, `versionName = "1.4.2"`

---

## Cách dùng để tôi sửa đúng chỗ

1. Mở app → tab **CapCut**.
2. Bấm **Tự kiểm tra**. Đợi ~3 giây (nó chạm thử và chụp thử một lần).
3. Bấm **Sao chép**.
4. Dán vào ô chat này. Xong.

Nếu bước 4 không dán được, bấm **Chia sẻ nhật ký** → chọn Zalo/Telegram → gửi
cho chính bạn → rồi copy từ đó.

Nếu cả hai đều không được, chụp ảnh màn hình phần chữ chẩn đoán — ảnh thường
gửi được dù tệp không gửi được.

---

## Ba dòng tôi cần thấy nhất

Trong báo cáo, ba dòng này quyết định toàn bộ chẩn đoán:

```
Điều khiển cử chỉ (chạm/vuốt): CÓ / KHÔNG
Kết quả: THÀNH CÔNG / THẤT BẠI
Là CapCut: CÓ / KHÔNG
```

- **"Điều khiển cử chỉ: KHÔNG"** → hệ thống không cấp quyền chạm. Agent chỉ
  đọc được màn hình mà không bấm được gì. Cách sửa: tắt trợ năng rồi bật lại,
  hoặc gỡ app và cài lại bản này (Android đôi khi giữ cấu hình trợ năng cũ).
- **"Kết quả: THẤT BẠI"** kèm mã lỗi → cử chỉ bị hệ thống từ chối. Mã lỗi cho
  biết chính xác lý do (bị app khác chặn, bị chính sách OEM chặn, toạ độ ngoài
  màn hình...).
- **"Là CapCut: KHÔNG"** khi bạn đang mở CapCut → app không nhận ra package
  CapCut trên máy bạn (bản mod đổi tên). Cần thêm tên package đó vào danh sách.

---

## Giới hạn — nói thẳng

Tôi không có điện thoại thật chạy CapCut trong môi trường này. Tôi không thể
tự bấm thử trên máy bạn. Vì vậy báo cáo chẩn đoán là cách duy nhất để tôi biết
chuyện gì xảy ra thật, thay vì đoán. Bản 1.4.2 tồn tại chỉ để bạn lấy được
báo cáo đó mà không phải gửi tệp.
