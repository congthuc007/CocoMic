# CocoMic Phase 0

CocoMic phát trực tiếp mic tích hợp của điện thoại Android qua đường media. Bật mic khi CocoMic đang hiển thị rồi mở YouTube bằng nút trong app. Foreground service tiếp tục phát mic khi YouTube ở màn hình trước. Android trộn giọng hát với nhạc của YouTube, và thanh mức giọng hát chỉ chỉnh phần mic. App dùng Kotlin, Compose và PCM mono 48 kHz. Android 8.0 trở lên.

## Build và cài

Cài JDK 17 và Android SDK 34. Đặt `ANDROID_HOME` trỏ tới SDK hoặc mở dự án bằng Android Studio để IDE ghi `local.properties`.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -s CocoMic:I
```

## Kiểm tra trên thiết bị thật

1. **Loa máy.** Chọn loa điện thoại trong đầu ra media Android hoặc ngắt loa Bluetooth. Trong CocoMic, chọn **Loa máy** rồi **Bật mic**. Xác nhận mục chẩn đoán hiện **Mic máy**, **Loa máy** và thanh tín hiệu chuyển động khi nói. Bắt đầu với âm lượng media thấp, tăng từ từ.
2. **YouTube.** Nhấn **Mở YouTube** và phát một video karaoke. Nói vài câu để xác nhận nhạc và giọng cùng phát trên một loa. Xem log ADB để theo dõi độ trễ và underrun khi YouTube ở màn hình trước. Quay lại CocoMic và kiểm tra **Tắt tiếng** rồi **Tắt mic**. Mở mic lại để thử **Tắt mic** từ thông báo.
3. **Loa Bluetooth.** Ghép loa trong Cài đặt Android và chọn loa trong đầu ra media. Lặp lại với **Loa Bluetooth**. Xác nhận tên loa xuất hiện trong **Đầu ra thực tế** và cả giọng lẫn YouTube phát ra loa đó. Khi đang thử, tắt loa Bluetooth để xác nhận CocoMic ngắt giọng khi đầu ra đổi. Chọn lại đúng đầu ra rồi **Bỏ tắt tiếng**.
4. **Độ trễ âm học.** Tạm dừng nhạc. Dùng điện thoại thứ hai hoặc máy ghi âm để thu cả tiếng gõ trực tiếp và tiếng gõ phát lại từ loa. Cho mic máy ghi cách vị trí gõ và loa gần bằng nhau, gõ nhẹ gần mic Android nhưng tránh chạm thân máy. Nhìn dạng sóng và lấy chênh lệch giữa thời điểm bắt đầu hai xung. Đo ít nhất năm lần riêng cho từng loa, ghi trung vị và điều kiện thử. Ghi rõ lần đo nếu có hú hoặc khó phân biệt hai xung.

| Đầu ra | YouTube + giọng | Trung vị timestamp Android | Trung vị âm học | Hú / ngắt tiếng khi đổi đầu ra |
| --- | --- | --- | --- | --- |
| Loa máy | Chờ thử | — | — | — |
| Loa Bluetooth | Chờ thử | — | — | — |

Chọn **Loa máy** hoặc **Loa Bluetooth** trong CocoMic để kiểm tra đường ra mong muốn. Android quyết định đường media chung cho YouTube và mic; CocoMic giữ im lặng nếu đường thực tế khác đường đã chọn hoặc đầu vào không phải mic tích hợp.

Số trong app là độ trễ ước tính bằng cách quy timestamp `AudioRecord` và `AudioTrack` về cùng một mẫu PCM. Android và loa Bluetooth có thể còn buffer sau điểm timestamp được báo. Phép đo âm học ở trên đo khoảng thời gian đến lúc loa phát ra tiếng. Mục tiêu gần hoặc dưới 70 ms trong PDF là mốc tham chiếu khi thử thiết bị.
