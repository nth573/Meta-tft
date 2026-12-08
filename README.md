# MetaTFT Coach (Android Project)

Ứng dụng Android giao diện tương tự CoachingTFT (dark-gold UI, bàn cờ lục giác 4x7, copy mã đội hình Team Planner, và bong bóng nổi đè lên game TFT Mobile), sử dụng dữ liệu trực tiếp từ **MetaTFT** và **CommunityDragon**.

## Tính năng chính
- **Meta Comps (`MetaCompsActivity`)**: Tải danh sách đội hình từ MetaTFT (`api-hc.metatft.com/tft-comps-api/comps_data`), lọc theo Tier (S/A/B/C/Đã ghim), tìm kiếm theo tên tướng/tộc hệ, sắp xếp theo Avg Place / Top 4% / Win% / Pick%.
- **Chi tiết đội hình (`CompDetailActivity` & `HexBoardView`)**: Bàn cờ lục giác 4x7 hiển thị vị trí xếp tướng, viền màu theo giá tiền, sao 3★, trang bị chuẩn trên từng tướng, và hướng dẫn lên cấp theo Stage.
- **Copy Mã Đội Hình (`TeamCode`)**: Tự động tạo mã Team Planner (`02...TFTSetXX`) từ dữ liệu CommunityDragon để dán thẳng vào game.
- **Bong bóng Overlay (`BubbleService`)**: Ghim đội hình yêu thích và mở bong bóng nổi đè lên game TFT Mobile để xem nhanh bàn cờ & đồ chuẩn khi đang chơi.
- **Tier List & Cài đặt (`TierListActivity`, `SettingsActivity`)**: Hỗ trợ chuyển đổi ngôn ngữ (`vi_vn` / `en_us`), chế độ chơi (`Ranked 1100` / `Double Up 1160`), hoặc nhập Custom API Proxy URL nếu cần.

## Cách build ra file `.apk`
1. Giải nén file `MetaTFTCoach-Android-Project.zip`.
2. Mở thư mục `MetaTFTCoach` bằng **Android Studio** (JDK 17, Android SDK 35).
3. Chờ Gradle sync xong, chọn **Build > Build Bundle(s) / APK(s) > Build APK(s)** (hoặc chạy `./gradlew assembleDebug` trong terminal).
4. File `.apk` sẽ nằm tại `app/build/outputs/apk/debug/app-debug.apk`.
5. Khi bật nút **Bong bóng** lần đầu, cấp quyền **Hiển thị trên ứng dụng khác (Display over other apps)** cho app.
