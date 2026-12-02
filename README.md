# 🎨 AutoDraw Studio v26

## 🆕 v26 — Nét đều, không đậm, vẽ nhanh hơn

**Nguyên nhân "vẽ đậm & không đều" (đã sửa):** thuật toán quét quét *mọi hàng pixel* của lưới,
mỗi hàng là một nét bút. Khi khoảng cách giữa 2 hàng nhỏ hơn độ dày bút thật của Builda,
các nét chồng lên nhau → đậm và có sọc không đều. Hai đầu nét còn bị nới ra thêm nửa độ dày bút.

**Đã sửa (v26):**
1. **Gộp hàng theo độ dày bút** (`AutoDrawService.respaceForBrush`): các hàng nằm trong cùng một
   độ dày bút được gộp thành 1 nét ở tâm dải → nét đều, không chồng, số nét giảm mạnh.
2. **Co 2 đầu nét** vào nửa độ dày bút (bút vuông nới ra ngoài đường vẽ) → hình không bị phình.
3. **Nối các đoạn cách nhau ≤ 1 độ dày bút** trong cùng hàng → ít nét, không để lại kẽ.
4. **Tốc độ:** nét 18 ms (trước 26 ms), **nghỉ giữa 2 nét = 0 ms** (trước 22 ms) → không delay.
5. **Giao diện:** tên app đổi thành *AutoDraw Studio*; nút nhấn co nhẹ có nảy (`UiFx`);
   panel nổi hiện mượt (trượt + mờ dần); khung vẽ ghi nhãn v26.

**Giới hạn:** nếu lưới quá thô (khung vẽ nhiều pixel/ô hơn độ dày bút) sẽ còn sọc. Hãy tăng
**Chi tiết nét** hoặc dùng preset **⚖️ Cân bằng / 💎 Siêu nét**.

**Thông số mới (DrawRepository):** `brushPx` (mặc định 3 px, khoảng 1–12) — chỉnh cho khớp cỡ bút Builda.

---


## 🔧 v23.1 — Sửa triệt để lỗi build (9 errors)

**Triệu chứng** (Android Studio / IDE điện thoại): báo *9 errors*, gồm 6 lỗi aapt
(`Theme.MaterialComponents.DayNight.NoActionBar` không tồn tại, `attr 'colorAccent'`,
`'colorControlActivated'`, `'colorControlNormal'`, `'colorPrimary'`, `'colorPrimaryDark'`)
và 3 lỗi Gradle (*Dependency 'androidx.appcompat:appcompat:1.7.0' not found*,
*material:1.12.0 not found*, *constraintlayout:2.1.4 not found*).

**Nguyên nhân gốc:** 3 thư viện AndroidX/Material **không tải/resolve được** trên máy đang
build (mạng bị chặn tới Maven, hoặc IDE chạy `--offline`, hoặc kho cache Gradle chưa có).
Khi thư viện không resolve → tài nguyên của chúng không được nối vào → aapt không tìm thấy
theme/attribute của AppCompat & Material → sinh ra 6 lỗi aapt. **9 lỗi đều bắt nguồn từ
1 nguyên nhân duy nhất: dependency ngoài không resolve được.**

**Đã sửa (v23.1):**
1. **Bỏ toàn bộ dependency ngoài.** Rà soát toàn bộ mã nguồn: project *không hề dùng*
   widget Material hay ConstraintLayout — tất cả chỉ là `android.widget.*` của framework.
   Vì vậy `appcompat`, `material`, `constraintlayout` là **thừa** → đã xoá khỏi `app/build.gradle`.
2. **Theme chuyển về framework:** `Theme.MaterialComponents.DayNight.NoActionBar` →
   `@android:style/Theme.Material.NoActionBar`, các attr `colorPrimary/colorPrimaryDark/
   colorAccent/colorControlActivated/colorControlNormal` → dạng `android:*` tương ứng.
3. **Bỏ AndroidX trong code:** `AppCompatActivity` → `android.app.Activity`;
   `ActivityResultContracts.GetContent()` → `startActivityForResult()` +
   `onActivityResult()` (API chuẩn, hành vi giống hệt).

**Kết quả:** project **không còn dependency nào cần tải từ Maven** → build được trên máy
offline, trên mọi IDE, kể cả IDE điện thoại. Không còn lỗi *Dependency not found* và
*No resource found*. Muốn thêm thư viện về sau thì bật lại `android.useAndroidX=true`
(đã giữ nguyên trong `gradle.properties`) và thêm `mavenCentral()/google()`.

## 🆕 v23.3 — ⚡ Chế độ **Nhanh siêu tốc** (vẽ đẹp mà cực nhanh)

Bấm **⚡ Nhanh siêu tốc** là chế độ vẽ nhanh nhất. Đã tối ưu 5 chỗ:

| Thay đổi | Trước | Sau | Tác dụng |
|---|---|---|---|
| Nghỉ giữa các nét | 22 ms | **0 ms** | bỏ luôn độ trễ lập lịch → nét sau gọi ngay |
| Thời gian 1 nét | 18 ms | **14 ms** | ngón tay "đi" nhanh hơn |
| Vòng AI sửa lại | tối đa **3 vòng** | **0 vòng** | bỏ hẳn 3 lần vẽ lại toàn bộ → tiết kiệm lớn nhất |
| Đổi màu H-S-V (mỗi màu) | ~2,5 s | **~1,1 s** | mở bảng màu + 3 thanh trượt nhanh hơn |
| Lưới vẽ (chi tiết ảnh) | 404 px | **348 px** | ~26% ít nét hơn; nét đậm hơn nên vẫn đẹp |

Ngoài ra: **gộp các đoạn cùng hàng cách nhau ≤ 1 px** thành 1 nét (bút đậm nên nhìn như nhau).

**Ước tính nhanh hơn khoảng 6–8×** (mô phỏng trên ảnh 16 màu).
Muốn vẽ đẹp hơn thì kéo thanh **Độ sắc nét / Chi tiết ảnh** lên cao (đổi lại nhiều thời gian hơn).

---

## 🆕 v23.2 — Nút **TẮT** tức thì (mọi menu + khung vẽ)

Bấm **⏹ TẮT** là **mọi thứ đang hiện trên màn hình biến mất ngay lập tức**:

* **Menu nổi** (thanh điều khiển) → tắt
* **KHUNG VẼ** (khung đặt trong Builda) → tắt
* Crosshair + HUD định vị màu → tắt
* Bảng Setup màu & bảng hậu kiểm → tắt
* Nếu đang vẽ → dừng luôn

Nút **TẮT** có ở 3 chỗ:

1. **Thanh menu nổi** (ngay cạnh nút ■) — bấm được ngay lúc đang vẽ trong Builda.
2. **Bảng hậu kiểm** (sau khi vẽ xong) → "⏹ TẮT hết menu & khung vẽ".
3. **Màn hình chính của app** → "🔴 TẮT hết menu + khung" (kèm "🟢 Bật lại menu").

Muốn vẽ lại: mở app → bấm **🟢 Bật lại menu** là menu + khung vẽ hiện lại ngay.

---

## 🆕 Cập nhật v23
* **Vẽ nét thật sự (Nét đậm):** chế độ *Nét đậm* không còn tô quét ngang từng dòng nữa. App lấy **viền của mảng đậm**, nối thành nét liền rồi vẽ theo đường nét → ít nét hơn, vẽ nhanh hơn, và ảnh so sánh của AI cũng đối chiếu theo đúng nét đã vẽ.
* **Màn hình nhập key:** mở app sẽ hiện màn hình nhập key trước. Nhập đúng key là được vào công cụ, và chỉ cần nhập một lần trên máy. Trợ năng cũng sẽ tự tắt nếu chưa nhập key.
* **Giao diện mới:** thiết kế lại theo dạng thẻ (card) tối màu, gọn hơn, chia rõ từng bước: Thiết lập → Xem trước → Kiểu vẽ → AI → Preset → Thông số → Màu. Thanh nổi và bảng hậu kiểm cũng được làm lại cùng bảng màu.

> Key kích hoạt: `khanhhuy`

---


> **Ứng dụng Android vẽ tranh tự động thế hệ v22 AI Ultra tích hợp định vị chọn màu tự động Crosshair H-S-V (theo chuẩn Vip V8 & tối ưu tốc độ gấp 3 lần), AI khử mờ đa tầng, tách tới 128 màu & lưới 800px, Floyd-Steinberg Dithering, phong cách Màu nước & Sơn dầu, quét sửa đa vòng và hậu kiểm 6 lựa chọn.**
>
> Phát triển bởi **@ellenjoe023** • Mã nguồn mở • Ký chuẩn Release `v1 + v2 + v3` (Android 7–15)

---

## ✨ Nâng cấp nổi bật trên bản v22 AI Ultra

* **🎯 Định vị & Chọn màu tự động Crosshair H-S-V (Nâng cấp theo Vip V8):**
  * Tâm ngắm **Crosshair rời hoàn toàn** (`FLAG_LAYOUT_NO_LIMITS`), kéo tự do tới mọi góc cạnh màn hình (không bị bảng nút che hay kẹt khi ngắm Nút Bút/Nút Màu). Bảng điều khiển HUD tách riêng tự né tâm ngắm, có **4 nút vi chỉnh ±3px**, nút **🪄 Mở thử bảng màu** và chế độ **Định vị nhanh 1 → 4 liên tục**.
  * Tối ưu chọn màu click tĩnh **1ms chuẩn Vip V8** (có **tự động retry 5 lần** & fallback, đảm bảo luôn mở bảng màu và chuyển sang vẽ mượt mà), hỗ trợ chế độ **Vip V8 (1ms)** hoặc **Chắc ăn (Vuốt nhẹ)** và **bỏ qua thanh trùng / thanh H khi S=0**.
* **🎨 Siêu bảng 128 màu & Lưới siêu nét 800px (Đa luồng):** Hỗ trợ tách từ **2 đến 128 màu** bằng K-means đa luồng kết hợp 5-bit LUT và lưới lên tới **800px**.
* **🔍 AI Khử mờ đa tầng & Bảo toàn biên:** Khử mờ 2 tầng (3×3 & 5×5) kết hợp bảo toàn biên chống tạo viền đen giả.
* **🖌️ 2 Phong cách AI mới:** **Màu nước (Watercolor)** & **Sơn dầu (Oil Paint - Kuwahara)**.
* **🌊 Floyd-Steinberg Dithering, Color Harmony & Vẽ lũy tiến:** Chuyển sắc mượt mà, tự phối tông màu và tô nền trước – chi tiết sau.
* **🤖 AI Tự quét & vẽ sửa đa vòng (Android 11+):** Tự chụp đối chiếu và sửa tối đa **3 vòng** đến khi độ khớp > 97%.
* **⚡ Tối ưu vẽ & Tiện ích mới:** Thời gian nét thích ứng góc cua, **Exponential Backoff**, nút **⏸ Tạm dừng / ▶ Tiếp tục**, hiển thị **% & ETA**, Preset nhanh (**⚡ Nhanh / ⚖️ Cân bằng / 💎 Siêu nét**), **💾 Hồ sơ cá nhân**, **So sánh Ảnh gốc/Bản vẽ**, **Phóng to 1x–3x** và hậu kiểm **6 lựa chọn**.

---

## 📖 Hướng dẫn sử dụng nhanh trong Builda

1. Mở **MyAutoDraw Pro v22 AI Ultra** → bấm **1. Chọn ảnh từ thư viện** → bấm **✨ AI Tự tối ưu** hoặc chọn 1 Preset nhanh.
2. Bấm **2. Cấp quyền hiển thị nổi (Overlay)** và **3. Bật dịch vụ AutoDraw AI (Trợ năng)**.
3. Mở **Builda** → ở thanh nổi bấm **Màu:Tự động** → **⚙ Định vị** → bấm **🎯 Định vị nhanh từng bước (1 → 4)**: ngắm **Nút Mở Bảng Màu**, bấm **🪄 Mở bảng màu** ngay trên thanh nổi rồi ngắm liên tục 2 đầu **Trái/Phải của H, S, V** → bấm **🧪 Test trọn bộ màu** để kiểm chứng rồi bấm **✓ XONG (LƯU)**.
4. Đóng bảng màu Builda về **Bút nét cứng (2–4px)** → đặt **KHUNG VẼ • AI v22 Ultra** gọn trong giấy vẽ → bấm **Vẽ**.

---

## ⚙️ Tự xuất APK trên GitHub

1. Đẩy toàn bộ mã nguồn dự án lên nhánh `main` của kho GitHub.
2. Mở tab **Actions** → chờ workflow **Build Android APK** hoàn tất dấu tích xanh **✓**.
3. Tải tệp **`MyAutoDraw-Pro-v22-AI-Ultra.apk`** tại mục **Releases** hoặc **Artifacts**.
