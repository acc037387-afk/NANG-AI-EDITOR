# BUGFIX 1.3.1 — "Không cài đè lên được, xung đột rồi"

Phiên bản: **1.3.1** (versionCode 13)
Nhánh: `feat/complete-app`

---

## Người dùng báo

> "Không cài đè lên được xung đột rồi"

## Nguyên nhân gốc

`app/build.gradle.kts` **không có `signingConfig` nào**. Khi thiếu, Gradle dùng
*debug keystore* do chính máy build tự sinh tại `~/.android/debug.keystore`.

Điều đó có nghĩa: **mỗi máy build sinh một chữ ký khác nhau**. Bản 1.2.7 bạn đang
cài được ký bằng debug keystore của máy build lần trước; bản 1.3.0 ký bằng debug
keystore mới sinh trên máy build lần này:

| | Chữ ký |
|---|---|
| Bản 1.2.7 đang cài | `CN=Android Debug` — keystore cũ (đã mất) |
| Bản 1.3.0 vừa build | `CN=Android Debug` — keystore sinh lúc 09:36 hôm nay |

Android bắt buộc mọi bản cập nhật của cùng một `applicationId` phải có **cùng chữ
ký**. Khác chữ ký ⇒ hệ thống từ chối:

```
INSTALL_FAILED_UPDATE_INCOMPATIBLE
"App not installed as package conflicts with an existing package"
```

Đây **không phải** lỗi code trong app. Đây là lỗi cấu hình build.

---

## Cách sửa

### 1. Keystore cố định, nằm trong repo

Tạo `nang-release.jks` (RSA 2048, hiệu lực 10.000 ngày) và commit vào repo:

```
Alias      : nang
DN         : CN=NANG AI EDITOR, OU=Mobile, O=NANG, L=Hanoi, ST=Hanoi, C=VN
SHA-256    : CC:DE:37:97:29:46:A6:98:47:11:49:18:6B:E6:E2:0F:AF:A6:3A:23:FB:10:33:91:89:D1:19:21:32:44:56:A4
Mật khẩu   : nang2024  (cả store và key)
```

### 2. Gradle ký MỌI bản build bằng keystore đó

```kotlin
signingConfigs {
    create("nang") {
        storeFile = rootProject.file("nang-release.jks")
        storePassword = System.getenv("NANG_STORE_PASSWORD") ?: "nang2024"
        keyAlias = System.getenv("NANG_KEY_ALIAS") ?: "nang"
        keyPassword = System.getenv("NANG_KEY_PASSWORD") ?: "nang2024"
    }
}

buildTypes {
    debug {
        signingConfig = signingConfigs.getByName("nang")
    }
    release {
        isMinifyEnabled = false
        signingConfig = signingConfigs.getByName("nang")
        proguardFiles(...)
    }
}
```

Áp cho **cả debug và release** nên từ nay bản debug cũng cài đè được lên bản trước.
Có thể ghi đè mật khẩu bằng biến môi trường khi build trên CI.

---

## Việc bạn cần làm — MỘT LẦN DUY NHẤT

Vì chữ ký cũ đã mất vĩnh viễn (không thể trích xuất khoá riêng từ APK đã cài),
lần này **bắt buộc phải gỡ bản cũ**. Từ bản 1.3.1 trở đi thì không bao giờ nữa.

### Bước 1 — Giữ lại API key trước khi gỡ

1. Mở app cũ → tab **CapCut** → kéo xuống thẻ **TUỲ CHỌN**.
2. Bấm **Xuất** → cấu hình được copy vào clipboard.
3. Dán vào ứng dụng ghi chú / gửi cho chính mình qua Zalo, Telegram…

> Nếu bản cũ (1.2.7) chưa có nút Xuất: bạn phải ghi lại tay API key ở tab
> **AI Manager**. Bản 1.2.7 không có chức năng sao lưu.

### Bước 2 — Gỡ bản cũ

Cài đặt → Ứng dụng → **NANG AI EDITOR** → **Gỡ cài đặt**.

Hoặc chạm-giữ icon app → *App info* → *Uninstall*.

### Bước 3 — Cài bản mới

Mở file `NANG-AI-EDITOR-1.3.1.apk` → Cài đặt.

### Bước 4 — Nhập lại cấu hình

Mở app → tab **CapCut** → thẻ **TUỲ CHỌN** → bấm **Nhập** (cấu hình đang ở
clipboard) → xong.

### Bước 5 — Bật lại trợ năng

Gỡ app làm mất quyền trợ năng. Vào Cài đặt → Trợ năng → NANG AI EDITOR → bật lại.

---

## Thêm vào 1.3.1 — Sao lưu / phục hồi cấu hình

Để lần gỡ này không mất dữ liệu, thêm vào `SettingsStore`:

```kotlin
fun exportJson(): String          // JSON phẳng: providers + whisper + tuỳ chọn
fun importJson(json: String): Int // trả về số provider đã áp dụng
```

Nội dung xuất gồm: toàn bộ provider (id, API key, model, endpoint, bật/tắt),
Whisper (endpoint, key, model), tỉ lệ khung mặc định, độ phân giải mặc định,
package CapCut, cờ "hỏi trước khi chạy".

`importJson()` kiểm tra trường `"app": "NANG AI EDITOR"` trước khi áp dụng, nên
dán nhầm JSON khác sẽ báo lỗi rõ ràng thay vì ghi rác vào cấu hình.

UI: hai nút **Xuất** / **Nhập** trong thẻ **TUỲ CHỌN** (tab CapCut).

> Lưu ý bảo mật: JSON xuất ra **không mã hoá** — nó chứa API key dạng chữ thường.
> Chỉ dán vào nơi bạn kiểm soát, và xoá ghi chú sau khi nhập lại xong.

---

## Kiểm chứng

| Mục | Kết quả |
|---|---|
| `BUILD SUCCESSFUL` | ✓ |
| versionCode / versionName | 13 / 1.3.1 |
| Chữ ký APK | `CN=NANG AI EDITOR, OU=Mobile, O=NANG, L=Hanoi, ST=Hanoi, C=VN` |
| SHA-256 chứng thư APK | `ccde37972946a698471149186be6e20fafa63a23fb10339189d11921324456a4` |
| SHA-256 trong `nang-release.jks` | `CC:DE:37:97:…:32:44:56:A4` — **khớp** |
| Kích thước APK | 17.035.164 bytes |
| SHA-256 file APK | `3a73f8c0a1f4c462d4e514911891b6c4813f596533e0b03974c2622624c0e2ae` |

Chữ ký APK trùng khớp chữ ký trong keystore ⇒ mọi bản build sau này (debug hay
release) đều cài đè được lên nhau.

---

## Bài học / phòng ngừa

* **Không bao giờ** để Android project phát hành APK mà không khai báo
  `signingConfig`. Debug keystore tự sinh là nguồn gốc của gần như mọi lỗi
  "App not installed" khi chia sẻ APK cho người khác.
* Keystore phải **commit vào repo** (hoặc lưu trong secret CI) — mất keystore là
  mất khả năng cập nhật app, buộc người dùng phải gỡ rồi cài lại.
* Nếu sau này phát hành lên Google Play, dùng **Play App Signing**: Google giữ
  khoá upload, và khoá ký cuối cùng do Google quản lý nên không bao giờ mất.
