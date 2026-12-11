# CocoMic

CocoMic biến điện thoại Android thành máy karaoke. Máy chính dùng mic tích hợp hoặc nhận mic từ tối đa bốn điện thoại mở Safari hoặc Chrome. Người hát vào phòng bằng QR, còn máy chính chỉnh từng mic và phát giọng qua cùng đầu ra media với YouTube. Có thể thử bằng loa điện thoại hoặc loa Bluetooth.

**Bản thử hiện tại `0.2.1`.** Tải APK từ [GitHub Releases](https://github.com/congthuc007/CocoMic/releases/latest) hoặc xem [kịch bản kiểm thử](docs/testing.md).

## Dùng trên Android

Yêu cầu Android 8.0 trở lên. Cài ứng dụng YouTube chính thức để dùng nút **Mở YouTube**. Để thử Bluetooth, ghép loa và chọn loa làm đầu ra media trong Android.

Chọn APK `arm64-debug.apk` cho máy Android ARM 64-bit. Nếu chưa rõ kiến trúc của máy, chọn `universal-debug.apk`. Mở tệp `.apk` đã tải xong từ thư mục **Downloads** để cài.

1. Đặt âm lượng media thấp. Trong CocoMic, chọn **Loa máy** hoặc **Loa Bluetooth** theo đầu ra muốn thử.
2. Nhấn **Bật mic** khi CocoMic đang hiển thị và cấp quyền mic. Để dùng nút **Tắt mic** từ thông báo, cho phép CocoMic gửi thông báo nếu Android hỏi.
3. Trong **Chẩn đoán âm thanh**, kiểm tra **Mic máy** và **Đầu ra thực tế**. Nói thử và tăng dần **Mức giọng hát** nếu cần.
4. Nhấn **Mở YouTube**, phát video karaoke rồi hát thử. Dịch vụ tiền cảnh giữ phiên mic khi YouTube ở màn hình trước.
5. Dùng **Tắt tiếng** hoặc **Bỏ tắt tiếng** trong CocoMic hay trong thông báo. Khi hát xong, nhấn **Tắt mic** để kết thúc phiên.

Trong lúc phiên đang chạy, chọn **Hiện nút nổi khi hát** và cấp quyền hiển thị trên ứng dụng khác để mở bảng chỉnh nhanh khi dùng YouTube. Kéo nút đến vị trí thuận tay. Chạm nút để chỉnh mức giọng, tắt tiếng hoặc dừng phiên. Có thể quay lại CocoMic hoặc ẩn nút ngay từ bảng nổi.

Mục **Hiệu ứng giọng hát** áp dụng lên phần giọng do CocoMic phát. Có thể chọn preset cho toàn phiên hoặc cho từng mic web. **Tùy chỉnh EQ và vang** có Echo, Reverb, Bass, Mid và Treble. Chế độ **Gốc** hữu ích khi đo độ trễ. **Giảm hú** thử phát hiện và giảm một âm cao kéo dài. Khi có hú, tắt tiếng và giảm âm lượng trước khi thử lại.

**Loa máy** và **Loa Bluetooth** là lựa chọn đầu ra để kiểm tra trong CocoMic. Android định tuyến media cho cả YouTube và mic. Nếu đầu ra thực tế sai hoặc đầu vào không phải mic tích hợp, CocoMic giữ im lặng. Khi đang chạy mà đường âm thanh bị mất, khôi phục đúng đường ra rồi nhấn **Bỏ tắt tiếng**.

Từ v0.3.0, chọn **Mic không dây → Cùng Wi-Fi → Tạo phòng** để máy Android tự phục vụ trang mic trong mạng chung. Máy phụ cài chứng chỉ CocoMic của máy chính một lần rồi quét QR, tham gia phòng và bật mic trong Safari hoặc Chrome. [Hướng dẫn mic không dây](docs/wireless-mic.md).

## Build và cài APK

Cài JDK 17, Android SDK Platform 34, Build Tools 34.0.0 và Android Platform Tools (`adb`). Dự án có sẵn Gradle Wrapper. Trỏ `ANDROID_HOME` tới SDK hoặc mở thư mục gốc trong Android Studio để IDE cấu hình `local.properties`.

Nếu chưa tải mã nguồn, clone repo từ GitHub.

```sh
git clone https://github.com/congthuc007/CocoMic.git
cd CocoMic
```

Chạy tại thư mục gốc trên Windows.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

Trên macOS hoặc Linux.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

APK debug nằm tại `app/build/outputs/apk/debug/app-debug.apk`. Bật USB debugging trên điện thoại, cắm USB và chấp nhận yêu cầu kết nối nếu máy hỏi. Khi `adb devices -l` hiện trạng thái `device`, cài APK và mở CocoMic trên điện thoại.

Để build riêng cho ARM 64-bit, thêm `-PcocomicAbi=arm64-v8a` vào lệnh Gradle. Hai kiểu build dùng cùng đường dẫn đầu ra. Sao chép APK ra chỗ khác trước khi build kiểu còn lại nếu cần giữ cả hai bản.

```sh
adb devices -l
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -s CocoMic:I
```

## Kiến trúc Android

```mermaid
flowchart LR
    Mic[Mic tích hợp] --> Record[AudioRecord]
    Record --> Track[AudioTrack · PCM mono 48 kHz]
    Track --> Media[Đường media Android]
    YouTube[Ứng dụng YouTube] --> Media
    Media --> Phone[Loa điện thoại]
    Media --> Bluetooth[Loa Bluetooth]
```

- `MainActivity` dùng Jetpack Compose cho giao diện, xin quyền mic và mở ứng dụng YouTube.
- `MicService` quản lý vòng đời phiên, thông báo, mức giọng, tắt tiếng và trạng thái chẩn đoán.
- `MicEngine` thu và phát PCM 16-bit mono ở 48 kHz theo khối 10 ms. Engine ưu tiên mic tích hợp, đọc đầu ra thực tế và phát qua luồng media chung của Android.
- `MicOutputGate` giữ giọng hát tắt tiếng khi thiết bị âm thanh đổi hoặc mất kết nối. Sau khi khôi phục đường âm thanh phù hợp, người hát chủ động bật tiếng lại.
- `VoiceProcessor` xử lý lọc tần thấp, EQ, noise gate, compressor, echo, reverb và giới hạn biên độ. Chế độ giảm hú tùy chọn dùng bộ lọc notch cho tần số ổn định được phát hiện.
- `Latency.kt` quy timestamp thu và phát về cùng vị trí mẫu PCM, lọc timestamp không hợp lệ và tính trung vị của tối đa 25 mẫu gần nhất trên đường âm thanh hiện tại.

CocoMic giữ mẫu mic trong bộ nhớ để phát trực tiếp, không lưu bản ghi. YouTube tự phát nhạc trong ứng dụng chính thức. Điều khiển **Mức giọng hát** chỉ chỉnh mic, còn nút âm lượng của điện thoại chỉnh âm lượng media chung.

## Kiểm tra trên thiết bị thật

Build debug, lint và unit test cho phép tính độ trễ và xử lý đổi đầu ra đã chạy thành công. Đường âm thanh, phát đồng thời với YouTube và độ trễ âm học vẫn chờ xác nhận trên thiết bị thật.

| Kịch bản | Cách thử | Kết quả cần xác nhận |
| --- | --- | --- |
| Loa máy | Chọn loa điện thoại trong đầu ra media Android hoặc ngắt loa Bluetooth. Bật mic và phát YouTube. | **Đầu ra thực tế** hiện **Loa máy**. Nghe được cả nhạc và giọng, thanh tín hiệu thay đổi khi nói. |
| Loa Bluetooth | Ghép và chọn loa trong Android, rồi bật mic ở chế độ **Loa Bluetooth**. Phát YouTube. | App hiện tên loa thực tế. Cả hai luồng phát trên loa Bluetooth. |
| Mức giọng và điều khiển phiên | Kéo **Mức giọng hát** khi đang nói. Thử **Tắt tiếng**, **Bỏ tắt tiếng** và **Tắt mic** trong app và từ thông báo khi YouTube đang phát. | Mức giọng thay đổi trong lúc kéo. Tắt tiếng chỉ ngắt giọng hát. Dừng phiên giải phóng mic và gỡ thông báo. |
| Mất loa Bluetooth | Tắt loa khi đang hát, sau đó kết nối và chọn lại loa. | CocoMic ngắt giọng khi đổi đường âm thanh. Có thể phát lại sau khi đúng đầu ra và nhấn **Bỏ tắt tiếng**. |
| Điều khiển nổi | Cấp quyền, kéo nút tới mép, mở và thu gọn bảng khi YouTube đang phát, sau đó xoay máy nếu ứng dụng cho phép. | Bảng điều khiển nằm trong vùng màn hình, chỉnh được mức giọng và biến mất khi dừng phiên. |
| Hiệu ứng | So sánh **Gốc** và **Karaoke** trên một mic, rồi đổi preset ở một kênh khi phòng có nhiều mic. | Nghe tiếng vang trên đúng kênh. Tắt tiếng hoặc dừng phiên sẽ ngắt giọng và phần vang. |

Trong lúc YouTube ở màn hình trước, theo dõi ADB để xem đường âm thanh, ước tính độ trễ và số lần AudioTrack thiếu mẫu (`underruns`). Ghi model điện thoại, phiên bản Android và model loa vào kết quả thử.

### Đo độ trễ

**Ước tính trong app.** Xem giá trị mới nhất, trung vị và số mẫu trong **Chẩn đoán âm thanh**. Kết quả dựa trên timestamp Android và có thể thiếu phần xử lý sau điểm timestamp, chẳng hạn bộ đệm bên trong loa Bluetooth. Đường âm thanh chưa có timestamp hợp lệ sẽ hiện trạng thái chờ thay vì hiện `0 ms`.

**Đo âm học.** Tạm dừng nhạc. Dùng điện thoại thứ hai hoặc máy ghi âm để thu cả tiếng gõ trực tiếp và tiếng gõ phát lại từ loa. Đặt mic của máy ghi cách vị trí gõ và loa gần bằng nhau. Gõ nhẹ gần mic Android và tránh chạm thân máy. Trên dạng sóng, lấy chênh lệch giữa thời điểm bắt đầu hai xung. Đo ít nhất năm lần cho mỗi đầu ra rồi lấy trung vị. Ghi riêng lần đo bị hú hoặc khó tách hai xung.

Để tính nhanh, mở **Đo độ trễ từ bản ghi** trên trang web CocoMic hoặc thêm `/latency` vào địa chỉ máy chủ. Tệp âm thanh được giải mã và phân tích trong trình duyệt. Chỉ bật mic cần thử, chọn **Gốc**, rồi gõ cách nhau khoảng hai giây. Kiểm tra từng cặp xung trên biểu đồ và bỏ chọn các cặp nghi là tiếng dội phòng. Có thể ghi đối chứng khi tắt tiếng CocoMic để nhận ra tiếng dội có sẵn trong phòng.

Sau khi chọn ít nhất năm cặp hợp lệ, chọn **Loa máy** hoặc **Loa Bluetooth** rồi lưu. Trang giữ kết quả mới nhất của từng đầu ra trong trình duyệt và tính chênh lệch giữa hai trung vị. Dùng **Tải CSV** để lưu số đo từng lần gõ trước khi thay một kết quả.

Nếu công cụ bỏ qua một lần gõ, mở **Đánh dấu hai xung bằng tay**, trượt đến đoạn cần đo rồi chạm vào đầu mỗi xung theo thứ tự gõ và phát lại. Có thể nhập hai mốc bằng số. Để chỉnh một cặp đã có, mở **Xem lần** tương ứng rồi chọn **Sửa cặp đang xem**. CSV ghi cách chọn mốc cho từng lần.

| Đầu ra | YouTube và giọng | Trung vị Android | Trung vị âm học | Hú hoặc gián đoạn |
| --- | --- | --- | --- | --- |
| Loa máy | Chờ thử | — | — | — |
| Loa Bluetooth | Chờ thử | — | — | — |

Mục tiêu gần hoặc dưới **70 ms** trong PDF là mốc đối chiếu khi thử thiết bị.

## Xử lý sự cố

| Hiện tượng | Cách kiểm tra |
| --- | --- |
| Bật mic nhưng không nghe giọng | Kiểm tra quyền mic, thanh tín hiệu, mức giọng và **Đầu ra thực tế**. Chọn đúng đầu ra media trong Android, rồi bỏ tắt tiếng nếu app đang tắt tiếng. |
| Mở YouTube không được | Cài hoặc bật ứng dụng YouTube chính thức trên máy chính. |
| Tiếng hú hoặc lặp to dần | Nhấn **Tắt tiếng** hoặc **Tắt mic**, giảm âm lượng media và mức giọng trước khi thử lại. Với loa rời, đặt loa xa mic hơn. |
| Độ trễ chưa có số | Kiểm tra mic và đầu ra đã đúng, đợi luồng chạy ổn định rồi xem lại. Nếu Android vẫn chưa báo timestamp hợp lệ, dùng phép đo âm học. |
| ADB hiện `unauthorized` | Mở khóa điện thoại và chấp nhận yêu cầu USB debugging, rồi chạy lại `adb devices -l`. |

## Lộ trình

1. **Phase 0 và 1.** Mic tích hợp, điều khiển phiên qua thông báo và kiểm tra đầu ra media.
2. **Phase 2.** Mic trình duyệt qua WebRTC và HTTPS.
3. **Phase 3.** Tối đa bốn mic, mã QR, điều khiển từng kênh và khôi phục phiên.
4. **Phase 4.** Bảng điều khiển nổi để dùng khi YouTube ở màn hình trước.
5. **Phase 5.** Hiệu ứng giọng hát và giới hạn đỉnh.
6. **Phase 6.** Kiểm tra debug và release, kiểm tra đầu-cuối bằng Chromium với máy ảo Android, ghi quy trình xác nhận trên thiết bị thật.

Xem [hồ sơ thiết kế kỹ thuật](Pocket_Karaoke.pdf) để đọc kiến trúc đầy đủ và tiêu chí nghiệm thu. Tài liệu dùng tên **Pocket Karaoke** trong giai đoạn thiết kế.

## Tác giả

**Nguyễn Công Thức**
