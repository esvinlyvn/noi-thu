# Onet Bot – tự chơi Onet / Pikachu (com.onet.plus)

App Android hiện **nút nổi** trên game, **tự chụp màn hình → nhận diện bàn cờ → tính nước → tự bấm**.

📦 File cài: [`release/OnetBot.apk`](release/OnetBot.apk) (Android 11 trở lên).

## Cài & dùng
1. Cài `OnetBot.apk` (cho phép "cài từ nguồn không xác định").
2. Mở app → **Bật dịch vụ Trợ năng** → *Onet Bot* → Bật.
   (Trên Android 13+ nếu bị chặn "cài đặt hạn chế": vào *Cài đặt → Ứng dụng → Onet Bot → ⋮ → Cho phép cài đặt hạn chế*.)
3. Mở game, vào màn chơi lúc **bàn còn đầy**.
4. Nút nổi: **▦** kiểm tra lưới (khung xanh trùng bàn cờ, chấm đỏ ở giữa mỗi ô; kéo góc / Hàng± / Cột± / Tự dò) → **Lưu**.
5. **▶** chạy, **■** dừng. **Phím giảm âm lượng** = dừng khẩn cấp. Kéo nút nổi bằng biểu tượng ⠿.

## Cách bot chơi
- **Chụp**: `AccessibilityService.takeScreenshot` (không cần quyền ghi màn hình riêng).
- **Nhận diện** (`core/Vision.kt`): tìm vùng mặt gạch xám sáng, đo khe lưới để ra số hàng/cột; mỗi ô lấy đặc trưng màu 8×8 (bỏ nền gạch nên ô đang được chọn vẫn khớp), gom nhóm *average-linkage* có giới hạn 4 ô/hình. Kiểm thử trên ảnh thật: 8×14 và 9×16, nhận đúng 28×4 và 36×4 hình.
- **Luật nối** (`core/Solver.kt`): đường gấp khúc ≤ 2 lần rẽ, được đi vòng ngoài viền; kiểm tra O(hàng+cột) bằng tổng tiền tố, đối chiếu với BFS vét cạn trong test.
- **Chọn nước an toàn**: tìm kiếm DFS (ghi nhớ trạng thái chết, mở rộng dần số nhánh) để tìm **chuỗi phá hết bàn**; nước đầu của chuỗi đó chắc chắn không dẫn vào ngõ cụt. Thứ tự thử ưu tiên nước giữ được **nhiều đường nối nhất** sau khi đi, ô bị vây nhiều, hình còn ít. Màn không trọng lực: cặp chỉ còn 2 ô được ăn ngay (luôn an toàn). Nếu bàn không thể phá hết thì đi theo chuỗi ăn được nhiều nhất trước khi game đảo bàn.
- **Màn có ô dồn** (xuống/lên/trái/phải/tách/dồn giữa): sau mỗi cặp so bàn trước–sau để tự đoán kiểu dồn và dùng nó khi tính trước.
- Bấm hụt (bàn không đổi) → tạm cấm cặp đó; có hộp thoại/màn tối → chờ; hết nước → chờ game đảo.

## Cài đặt trong app
Thời gian chờ giữa các lần chạm, thời gian suy nghĩ, số cặp/lần chụp, ngưỡng giống hình, số ô tối đa mỗi hình.

## Build
```
./gradlew testDebugUnitTest assembleRelease
```
