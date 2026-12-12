# Kiểm thử CocoMic 0.4.1

GitHub Actions chạy build Android, lint, unit test và bộ test trình duyệt trên `main` và pull request. Kiểm thử có máy ảo dùng các lệnh ADB bên dưới. [Cấu hình kiểm thử tự động](../.github/workflows/verify.yml)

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

Khởi động máy ảo Android 14. Thay `emulator-5568` bằng serial của máy ảo kiểm thử từ `adb devices -l`. Các bài test sau thay đổi cài đặt và phiên đang chạy trong bản debug của máy ảo.

```powershell
adb -s emulator-5568 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5568 install -t -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5568 shell am instrument -w -r -e class 'com.kaius.cocomic.CocoMicSmokeTest#localSpeakerSession' com.kaius.cocomic.test/androidx.test.runner.AndroidJUnitRunner
$env:COCOMIC_ADB_SERIAL = 'emulator-5568'
npm --prefix signaling-server run test:android
```

Bài test mic máy kiểm tra chữ ký, route loa máy, tắt tiếng, bật lại, khôi phục màn hình khi phiên chạy và dừng mic. Với máy chủ riêng, bài test kiểm tra địa chỉ, trang đo, mixer Android và tín hiệu PCM sau khi ngắt kết nối WebSocket của Android và một mic web.

Với chế độ **Cùng Wi-Fi**, bài test mở phòng từ giao diện Android, xác nhận mã QR và kiểm tra chứng chỉ. Kết nối HTTPS phải thất bại khi thiếu CA và thành công với CA đúng. Chromium mở trang do app Android phục vụ, tham gia phòng, bật mic giả lập và Android phải nhận được PCM. Máy chủ Node dùng cho bài test máy chủ riêng không tham gia vào phòng này.

Bài test kiểm tra QR cài iPhone, MIME và nội dung hồ sơ, link mở phòng HTTPS, mã tải không hợp lệ và việc thu hồi link khi đóng QR. Chromium mở trang hướng dẫn và theo link vào phòng. Hộp thoại cài hồ sơ và thao tác tin cậy trong iOS cần thử trên iPhone thật.

Bài test QR hai chiều giải mã ảnh QR từ giao diện Android, mở URL GitHub Pages bằng Chromium, dùng mic giả lập và giải mã canvas QR trả lời bằng ZXing trên Android. Android nhập mã, nhận PCM và giữ mic sau khi giao diện được tạo lại. Test cũng kiểm tra trình duyệt không mở WebSocket. Dùng `COCOMIC_QR_PAGE` để trỏ sang bản tĩnh tương đương khi phát triển.

Máy ảo chạy qua mạng NAT. Bài test Chromium dùng ICE theo địa chỉ IP trực tiếp để hoạt động trong môi trường này. Cần thử mDNS, Safari và kết nối lại khi đổi Wi‑Fi trên điện thoại thật.

Để lặp lại bài test với mic tích hợp và bốn mic web cùng hoạt động trong 60 giây, dùng các biến sau rồi chạy lại `test:android`. Mặc định bài test dùng hai mic web.

```powershell
$env:COCOMIC_INCLUDE_HOST = '1'
$env:COCOMIC_WEB_MICS = '4'
$env:COCOMIC_HOLD_SECONDS = '60'
npm --prefix signaling-server run test:android
```

Để kiểm tra tạo phòng bằng HTTPS/WSS với CA đã cài trên máy ảo, có thể chạy test `createsRoomOverTrustedHttps` trực tiếp. Ví dụ sau dùng máy chủ LAN chạy tại `https://127.0.0.1:18443` trên máy tính, chuyển tiếp cổng bằng ADB và APK debug trên máy ảo đã tin cậy CA của máy chủ.

```powershell
adb -s emulator-5568 reverse tcp:18443 tcp:18443
adb -s emulator-5568 shell am instrument -w -r -e class 'com.kaius.cocomic.CocoMicSmokeTest#createsRoomOverTrustedHttps' -e cocomicTrusted 'https://127.0.0.1:18443' com.kaius.cocomic.test/androidx.test.runner.AndroidJUnitRunner
adb -s emulator-5568 reverse --remove tcp:18443
```

## Kiểm tra trên điện thoại thật

Để kiểm tra v0.4.2, phát cùng một đoạn nhạc trên YouTube, thử giọng thường và câu hát lớn ở cùng mức giọng, rồi lặp lại trên loa máy và loa Bluetooth. Ghi model máy và loa, mức media, mức giọng, preset và vị trí mic. So sánh từng lượt **Giảm hú** bật và tắt ở mức an toàn. Nếu nghe rít, dừng lượt đó và ghi lại cài đặt.

1. Cài APK `0.4.1` lên Android. Thử mic tích hợp với loa máy, sau đó thử lại với loa Bluetooth. Mở YouTube và thử cân bằng giọng bằng **Mức giọng hát**. Với mic web nhỏ, tăng riêng **Mức giọng** của mic đó và nghe thử khi hát lớn.
2. Với từng đầu ra, ghi model điện thoại, phiên bản Android, model loa, ước tính trong app, trung vị đo âm học và hiện tượng hú hoặc đứt tiếng. Làm theo [cách đo độ trễ](../README.md#đo-độ-trễ).
3. Thử **QR hai chiều** trên iPhone dùng Safari. Dùng Camera iPhone quét QR đầu và camera trong Android quét QR trả lời. Lặp lại với hotspot. Sau đó kiểm tra lại chế độ **Cùng Wi-Fi**, mức giọng, ngắt từng mic và mở khóa màn hình. [Hướng dẫn mic không dây](wireless-mic.md)
4. Kiểm tra nút nổi trên YouTube, thoát app, xoay màn hình và kết nối lại loa. Thử các preset ở âm lượng thấp để đánh giá độ rõ, echo và khả năng giảm hú.
5. Chạy một buổi hát hai giờ để ghi nhận crash, mất tiếng, hao pin và nhiệt. Lưu số liệu theo thiết bị thay vì suy từ máy ảo.

APK debug đã ký để cài thử. Build release tự động tạo APK unsigned để dùng với khóa phát hành của dự án.
