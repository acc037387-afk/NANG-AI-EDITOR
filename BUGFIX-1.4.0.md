# NANG AI EDITOR — Bản 1.4.0: CHẾ ĐỘ TỰ HÀNH

## Người dùng nói gì

> "Vẫn chưa được nó phải tự làm tự ứng biến trong app capcut chứ không phải theo trình tự luật lệ phải có sự thích ứng và tự làm"

Đây là lời phê quan trọng nhất trong cả quá trình. Các bản 1.2.x và 1.3.x đã sửa được
nhiều lỗi kỹ thuật (nhập đủ video, đọc được nhiều cửa sổ, bấm được nút, cài đè được),
nhưng **bản chất vẫn là một kịch bản cứng**: một danh sách bước do lập trình viên viết
sẵn, chạy lần lượt từ trên xuống. Nếu CapCut đổi giao diện, đổi ngôn ngữ, hiện một
quảng cáo, một bảng cập nhật, hay đơn giản là màn hình đang ở chỗ khác với dự kiến,
kịch bản sẽ bấm sai và dừng — hoặc tệ hơn, bấm lung tung.

Người dùng nói đúng: cái cần không phải là "luật lệ" mà là **sự thích ứng**.

## Bản 1.4.0 thay đổi tận gốc

Bản 1.4.0 gỡ bỏ vai trò trung tâm của kịch bản cứng và thay bằng **vòng lặp tác nhân
tự hành** (autonomous agent loop). Đây là kiến trúc khác về chất, không phải bản vá
thêm vài nút bấm.

### Vòng lặp: NHÌN → NGHĨ → LÀM → KIỂM TRA → ỨNG BIẾN

Mỗi một bước, agent thực hiện đúng năm việc:

1. **NHÌN** — chụp lại toàn bộ giao diện đang hiển thị. Không chỉ cửa sổ đang focus
   (`rootInActiveWindow`) mà **tất cả các cửa sổ** mà AccessibilityService thấy được:
   Activity chính, PopupWindow, Dialog, BottomSheet, bàn phím. Mỗi phần tử được ghi
   lại kèm nhãn, vai trò (nút / ô nhập / vùng cuộn / công tắc), toạ độ, kích thước và
   trạng thái. Kèm theo đó, nếu bật "nhìn màn hình", agent chụp thêm một ảnh JPEG của
   màn hình và gửi cho mô hình thị giác — vì có những thứ **không tồn tại trong cây
   giao diện**: vùng canvas xem trước video, dòng thời gian (timeline), các vạch chia
   giây, hình thu nhỏ của clip. Không có ảnh thì agent mù hoàn toàn ở những vùng đó.

2. **NGHĨ** — gửi cho mô hình ngôn ngữ: mục tiêu người dùng viết, danh sách phần tử
   vừa đọc được, lịch sử các bước đã làm (kèm ghi chú màn hình có đổi hay không), và
   các bài học đã rút ra ở những lần chạy trước. Mô hình trả về **đúng một** hành động
   dưới dạng JSON, kèm một dòng suy nghĩ giải thích vì sao chọn hành động đó.

3. **LÀM** — thực thi hành động đó. Có 13 loại: bấm theo phần tử, bấm theo toạ độ,
   nhấn giữ, vuốt, gõ chữ, cuộn, quay lại, về màn hình chính, chờ, mở ứng dụng, ghi
   chú, báo xong, báo bó tay. Bấm theo phần tử thì ưu tiên `ACTION_CLICK` của
   Accessibility; nếu không ăn thì tự động chuyển sang chạm thật bằng `dispatchGesture`
   tại tâm phần tử. Cuộn thì ưu tiên `ACTION_SCROLL_FORWARD`; nếu không ăn thì tự
   chuyển sang vuốt thật, và tự nhận ra thanh công cụ nằm ngang để vuốt ngang chứ
   không vuốt dọc.

4. **KIỂM TRA** — đây là phần các bản trước hoàn toàn thiếu. Sau mỗi hành động, agent
   đợi màn hình ổn định rồi **so sánh dấu vết màn hình** (signature) trước và sau.
   Dấu vết được tính từ tập nhãn + vai trò + trạng thái của các phần tử, **cố tình bỏ
   qua toạ độ**, vì CapCut vẽ lại liên tục và toạ độ đổi xoành xoạch dù nội dung không
   đổi. Nếu màn hình **không đổi**, agent biết ngay là cú bấm vừa rồi vô nghĩa.

5. **ỨNG BIẾN** — dựa trên kết quả kiểm tra, agent tự điều chỉnh:
   - Bấm cùng một chỗ 3 lần mà không có gì xảy ra → hành động đó bị **chặn**, và cặp
     (màn hình, hành động) được ghi vào sổ "ngõ cụt" để lần sau không thử lại.
   - Hai bước liên tiếp không có hiệu lực → chèn vào lời nhắc một cảnh báo đỏ buộc mô
     hình **phải đổi chiến thuật** (ví dụ: đang bấm theo nhãn không được thì chuyển
     sang bấm theo toạ độ, hoặc cuộn để tìm nút bị khuất).
   - Bài học và ngõ cụt được lưu xuống đĩa (`agent_memory.json`), nên **lần chạy sau
     agent thông minh hơn lần trước**. Đây là "kinh nghiệm", không phải "luật".

### Không còn kịch bản

Không còn `ensureImported()` → `ensureEditor()` → `applyPlan()` chạy tuyệt đối theo
thứ tự. Agent được giao một **mục tiêu bằng lời** do người dùng viết trong ô "Mục tiêu
của bạn", ví dụ: *"tạo dự án mới, chèn video, cắt bớt đoạn đầu, thêm chữ tiêu đề"*.
Cách đạt được mục tiêu là do agent tự tìm ra trong từng phiên, tuỳ vào việc CapCut
đang hiển thị gì.

Hệ quả thực tế: nếu CapCut ra bản mới đổi giao diện, agent không chết. Nếu CapCut
hiện bảng "Đánh giá 5 sao", agent tự bấm "Để sau" rồi đi tiếp. Nếu CapCut đang ở màn
hình khác dự kiến, agent tự quay lại hoặc tự tìm đường khác. Đó chính là "tự ứng biến".

## Bốn tệp mới

| Tệp | Vai trò |
|---|---|
| `agent/UiSnapshot.kt` | **Mắt**. Đọc toàn bộ cây giao diện của mọi cửa sổ, gán vai trò tiếng Việt, tính dấu vết màn hình, xuất thành văn bản gọn cho mô hình đọc. |
| `agent/AgentDecision.kt` | **Khuôn hành động**. Định nghĩa 13 loại hành động và bộ phân tích JSON khoan dung — chấp nhận markdown fence, chấp nhận tên khoá thay thế (`click`/`press` cho `tap`, `index`/`element` cho `id`…), quét ngoặc cân bằng để lấy JSON kể cả khi mô hình kèm lời giải thích. |
| `agent/AgentMemory.kt` | **Trí nhớ**. Lưu bài học và ngõ cụt xuống `agent_memory.json`; tự khử trùng lặp; giới hạn 40 bài học / 80 ngõ cụt; có nút "Xoá trí nhớ" trong giao diện. |
| `agent/AutonomousAgent.kt` | **Bộ não + tay chân**. Vòng lặp nhìn–nghĩ–làm–kiểm tra–ứng biến, chống lặp, chống kẹt, chế độ từng bước, chế độ nhìn màn hình. |

## Giao diện mới

Thẻ **"TỰ HÀNH TRONG CAPCUT"** nằm trên cùng màn hình CapCut:

- Ô **Mục tiêu của bạn** — viết bằng lời, không phải chọn từ danh sách.
- Nút **"Để AI tự làm"** và **"Dừng"**.
- Công tắc **Nhìn màn hình** — bật thì AI chụp ảnh CapCut để hiểu cả canvas và
  dòng thời gian; tắt thì chỉ đọc cây giao diện (nhanh và rẻ hơn).
- Công tắc **Dừng sau mỗi bước** — bật thì sau mỗi hành động agent dừng lại, hiện ra
  nó định làm gì, chờ bạn bấm "Cho chạy bước tiếp". Tắt thì chạy liền.
- Dòng trạng thái + **nhật ký suy nghĩ của AI**: từng bước hiện rõ *nghĩ gì → làm gì →
  màn hình có đổi không*. Đây là cửa sổ để bạn nhìn thấy agent đang thực sự suy nghĩ,
  chứ không phải chạy một danh sách bí mật.
- Nút **Xoá trí nhớ của agent** — xoá bài học và ngõ cụt đã tích luỹ.

## Những gì giữ nguyên từ 1.3.x

Toàn bộ phần đã sửa đúng ở các bản trước vẫn còn nguyên và vẫn cần thiết:

- Xuất video qua MediaStore với giao thức `IS_PENDING`, MIME thật, kiểm tra cả dung
  lượng lẫn thời lượng → **hết lỗi "chỉ nhập được 3 giây"**.
- Đọc **mọi cửa sổ** thay vì chỉ cửa sổ đang focus → thấy được nút trong popup/dialog.
- Chuẩn hoá dấu tiếng Việt khi so khớp nhãn.
- Vuốt được thanh công cụ nằm ngang.
- Khoá ký cố định `nang-release.jks` → cài đè được, không còn xung đột chữ ký.
- Xuất/nhập cấu hình API để không mất khoá khi phải gỡ cài đặt một lần.
- Bảng nổi điều khiển khi CapCut chiếm toàn màn hình.

## Cách dùng

1. Cài APK 1.4.0 (nếu đang ở bản cũ khác chữ ký thì gỡ một lần; từ 1.3.1 trở đi cài
   đè được).
2. Bật Trợ năng cho NANG AI EDITOR.
3. Chọn video trong tab Media.
4. Sang tab CapCut, viết mục tiêu vào ô "Mục tiêu của bạn".
5. Bấm **"Để AI tự làm"**. Nếu muốn xem kỹ, bật "Dừng sau mỗi bước" trước.
6. Theo dõi nhật ký suy nghĩ. Nếu agent bí, nó sẽ tự nói ra là bí (`fail`) kèm lý do,
   thay vì bấm bừa.

## Giới hạn cần nói thật

- Agent phụ thuộc vào mô hình ngôn ngữ bạn cấu hình. Chưa có API key, hoặc key hết hạn,
  thì agent không nghĩ được — ứng dụng sẽ báo lỗi rõ ràng chứ không giả vờ chạy.
- Bật "Nhìn màn hình" cần API 30+ và tốn thêm token mỗi bước.
- Agent có thể vẫn bí ở một màn hình quá lạ. Khác biệt so với trước: nó **nói ra** là
  bí, **ghi lại** ngõ cụt, và **không lặp lại** đường đã thất bại.
- Mọi thao tác vẫn là thao tác thật trên máy bạn. Hãy xem lại bản nháp trước khi xuất.
