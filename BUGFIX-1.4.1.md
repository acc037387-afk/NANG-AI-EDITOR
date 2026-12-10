# NANG AI EDITOR — Bản 1.4.1: SỬA LỖI "KHÔNG TƯƠNG TÁC ĐƯỢC GÌ"

## Người dùng nói

> "API tao đưa rồi nó làm được đéo đâu, tương tác được với app CapCut đâu"

Đúng. API key không phải vấn đề. Có hai lỗi thật, cả hai đều khiến agent **không chạm
được vào CapCut một lần nào**, dù vẫn chạy và vẫn tốn tiền gọi model.

---

## LỖI 1 — Model trả sai JSON thì agent ĐỨNG IM hoàn toàn

### Đường đi của lỗi

```
decide()  →  model trả về rác / markdown / rỗng
          →  AgentDecision.parse() trả null
          →  decide() trả null
          →  vòng lặp:  if (decision == null) { emit("thử lại"); continue }
          →  continue 30 lần
          →  "Hết 30 bước mà chưa xong"
```

Kết quả: **không một cú chạm nào được thực hiện.** Người dùng thấy agent "chạy xong"
mà CapCut không hề đổi gì. Đây chính xác là hiện tượng "đéo tương tác được".

Tệ hơn: lỗi này im lặng. Không có thông báo nào nói model trả cái gì, nên không thể
biết vì sao.

### Cách sửa

**Thêm `agent/LocalBrain.kt` — bộ não cục bộ, không cần API key, không cần mạng.**

`decide()` giờ **không bao giờ trả null**. Thứ tự thử:

1. Vision (nếu provider nhìn được ảnh) — chụp màn hình gửi model
2. Model chữ, 2 lần thử
3. **`LocalBrain` — luôn trả về một hành động hợp lệ**

`LocalBrain` đọc nhãn màn hình thật rồi chọn hành động theo mục tiêu:

| Tình huống | Hành động |
|---|---|
| Chưa ở CapCut | mở CapCut |
| Có bảng "Để sau" / "Bỏ qua" / "Đóng" | bấm đóng bảng chặn |
| Mục tiêu nhắc "chữ"/"tiêu đề" và có nút Văn bản | bấm Văn bản |
| Mục tiêu nhắc "xuất" và có nút Xuất | bấm Xuất |
| Có nút Tiếp / Xong / OK | bấm |
| Lưới ảnh/video | chọn ô lớn nhất |
| Còn nút chưa thử | thử nút đó |
| Hết nút | cuộn để lộ thêm |
| Bí thật | lùi lại một bước |

Nó cũng nhận một tập `tried` — những gì đã thử mà màn hình không đổi — để **không
chọn lại đúng chỗ vô ích**. Tập này tự xoá khi màn hình đổi.

Nhờ vậy: model hỏng, hết hạn mức, sai key, trả rác → agent **vẫn hành động**.

Ngoài ra, khi model trả rác, nhật ký giờ hiện nguyên văn:
`⚠ model trả về không đúng JSON — dùng bộ não cục bộ để vẫn hành động`
và dòng suy nghĩ có tiền tố `[cục bộ]` để phân biệt.

---

## LỖI 2 — Agent bị hệ thống giết ngay khi CapCut mở

### Đường đi của lỗi

Vòng lặp chạy trong `viewModelScope` — scope gắn với Activity của NANG AI.
Khi agent mở CapCut, app NANG xuống nền. Trên **Xiaomi / OPPO / vivo**, hệ thống
giết app nền gần như tức thì để tiết kiệm pin. Coroutine chết → agent im.

Người dùng thấy: bấm "Để AI tự làm", CapCut mở lên, rồi **không có gì xảy ra nữa**.

### Cách sửa

1. **`AppGraph.agentScope`** — scope cấp ứng dụng (`SupervisorJob + Dispatchers.Default`),
   không gắn với Activity. Activity bị huỷ thì vòng lặp vẫn chạy.
2. **`agent/AgentService.kt`** — foreground service `specialUse` kèm thông báo
   "NANG AI đang tự chỉnh sửa trong CapCut". Giữ tiến trình ở mức ưu tiên cao để
   hệ thống không dọn. Đã khai báo trong `AndroidManifest.xml`.
3. `runAutonomous()` bật service trước khi chạy, tắt khi xong.

---

## LỖI 3 — Agent không tự mở CapCut

`run()` trước đây không mở CapCut. Nó chờ model nghĩ ra việc đó. Nếu model im lặng,
agent quan sát chính màn hình NANG AI và chạm vào app mình.

Nay `run()` **chủ động mở CapCut ngay từ bước đầu** nếu chưa ở trong CapCut, thử lần
lượt các package đã biết (`com.lemon.lvoverseas`, `com.lemon.lv`, `com.capcut`, …),
chờ 2.5s rồi bắt đầu quan sát.

---

## Những gì đã kiểm chứng bằng máy

- Build release thành công, `versionCode 15`, `versionName 1.4.1`
- APK 11.685.263 bytes
- Chữ ký `ccde3797…456a4` — **cùng chữ ký 1.4.0/1.3.1, cài đè được**
- Dex chứa đủ: `LocalBrain`, `AgentService`, `AutonomousAgent`, `ScreenReader`,
  `AgentDecision`, `AgentMemory`, `UiSnapshot`, `UiElement`
- `AndroidManifest.xml` trong APK có `vn.nang.aieditor.agent.AgentService`

## Cách thử

1. Cài đè 1.4.1 (không cần gỡ).
2. Bật Trợ năng.
3. Tab CapCut → bật **"Dừng sau mỗi bước"**.
4. Viết mục tiêu, bấm **"Để AI tự làm"**.
5. Đọc **nhật ký suy nghĩ**. Nếu thấy dòng `[cục bộ]` thì nghĩa là model đang trả rác
   và bộ não cục bộ đang gánh — gửi tôi nhật ký đó, tôi sẽ chỉnh đúng chỗ.
