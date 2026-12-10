# Kiểm thử CocoMic 0.2.0

## Kiểm tra tự động

Chạy các lệnh sau ở thư mục dự án trên Windows. Trên macOS hoặc Linux, dùng `./gradlew` thay cho `./gradlew.bat`.

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease :app:testDebugUnitTest :app:lintDebug :app:lintRelease
npm --prefix signaling-server ci
npm --prefix signaling-server test
npm --prefix signaling-server run test:lan
npm --prefix signaling-server run test:latency
npx --prefix signaling-server playwright install chromium webkit
npm --prefix signaling-server run test:browser
npm --prefix signaling-server run test:webkit
```

Unit test Android kiểm tra ước tính độ trễ, bộ trộn PCM, an toàn khi đổi đường ra, vị trí nút nổi, DSP và phản hồi kiểm tra máy chủ. Các bài test Node kiểm tra duyệt mic, giới hạn phòng, ngắt riêng một mic, kết nối lại, chứng chỉ LAN và đường truyền RTP của Chromium. `test:lan` dùng OpenSSL để tạo CA tạm, kiểm tra HTTPS và WSS xác thực được với CA đó, rồi dọn chứng chỉ thử.

`test:webkit` kiểm tra trang mic, chữ ký và thông báo tương thích trên WebKit desktop. Phần thu mic Safari cần kiểm tra trực tiếp trên iPhone.

`test:latency` kiểm tra bản ghi WAV với độ trễ đã biết, bỏ qua cặp xung mơ hồ, cập nhật trung vị khi bỏ chọn và chặn gửi bản ghi. Test trình duyệt còn kiểm tra chạm biểu đồ trên khổ màn hình điện thoại, sửa cặp đã có, lưu hai đầu ra, đồng bộ giữa các tab, tải lại kết quả và xuất CSV kèm cách chọn mốc.

### Kiểm tra đầu-cuối trên máy ảo Android

Khởi động máy ảo Android 14. Thay `emulator-5568` bằng serial của máy ảo kiểm thử từ `adb devices -l`. Hai bài test sau thay đổi cài đặt và phiên đang chạy trong bản debug của máy ảo.

```powershell
adb -s emulator-5568 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5568 install -t -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5568 shell am instrument -w -r -e class 'com.kaius.cocomic.CocoMicSmokeTest#localSpeakerSession' com.kaius.cocomic.test/androidx.test.runner.AndroidJUnitRunner
$env:COCOMIC_ADB_SERIAL = 'emulator-5568'
npm --prefix signaling-server run test:android
```

Bài test mic máy kiểm tra chữ ký, route loa máy, tắt tiếng, bật lại và dừng mic. Bài test mic web kiểm tra phản hồi máy chủ và nút mở trang đo, sau đó chạy hai trình duyệt Chromium với nguồn mic giả lập để xác nhận cả hai mic kết nối và mixer Android nhận PCM. Android instrument, Node và Chromium chạy trên cùng máy tính. Nhật ký **WebRTC PCM reached AudioTrack** xuất hiện khi một phòng chỉ dùng mic web bắt đầu chuyển PCM có tín hiệu vào đầu ra đã chọn.

Để lặp lại bài test với mic tích hợp và hai mic web cùng hoạt động trong 60 giây, dùng các biến sau rồi chạy lại `test:android`.

```powershell
$env:COCOMIC_INCLUDE_HOST = '1'
$env:COCOMIC_HOLD_SECONDS = '60'
npm --prefix signaling-server run test:android
```

## Kiểm tra trên điện thoại thật

1. Cài APK debug `0.2.0` lên Android. Thử mic tích hợp với loa máy, sau đó thử lại với loa Bluetooth. Xác nhận YouTube thực sự phát nhạc cùng giọng hát trong lúc CocoMic chạy nền.
2. Với từng đầu ra, ghi model điện thoại, phiên bản Android, model loa, ước tính trong app, trung vị đo âm học và hiện tượng hú hoặc đứt tiếng. Làm theo [cách đo độ trễ](../README.md#đo-độ-trễ).
3. Thử một iPhone dùng Safari và một Android dùng Chrome trên cùng Wi-Fi, rồi thử mạng hotspot. Quét QR, nhận từng mic, chỉnh mức giọng, ngắt riêng một mic, thử khóa màn hình rồi mở lại. [Hướng dẫn máy chủ HTTPS](wireless-mic.md)
4. Kiểm tra nút nổi trên YouTube, thoát app, xoay màn hình và kết nối lại loa. Thử các preset ở âm lượng thấp để đánh giá độ rõ, echo và khả năng giảm hú.
5. Chạy một buổi hát hai giờ để ghi nhận crash, mất tiếng, hao pin và nhiệt. Lưu số liệu theo thiết bị thay vì suy từ máy ảo.

APK debug đã ký để cài thử. Build release tự động tạo APK unsigned để dùng với khóa phát hành của dự án.
