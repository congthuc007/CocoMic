# CocoMic

<img src="app/src/main/res/drawable-nodpi/cocomic_icon.png" alt="Logo CocoMic" width="96">

CocoMic biến điện thoại Android thành máy karaoke. Máy chính dùng mic tích hợp hoặc nhận mic từ tối đa bốn điện thoại mở Safari hoặc Chrome. Người hát vào phòng bằng QR, còn máy chính chỉnh từng mic và phát giọng qua cùng đầu ra media với YouTube. Có thể thử bằng loa điện thoại hoặc loa Bluetooth.

**Bản thử hiện tại `0.4.1`.** Tải APK từ [GitHub Releases](https://github.com/congthuc007/CocoMic/releases/latest). Xem [trang mic GitHub Pages](https://congthuc007.github.io/CocoMic/), [kiến trúc](docs/architecture.md) và [kịch bản kiểm thử](docs/testing.md).

## Dùng trên laptop Windows

`CocoMic.exe` mở giao diện nhận mic bằng Microsoft Edge trên Windows 10 hoặc 11. Laptop nhận một mic điện thoại và phát giọng qua đầu ra âm thanh mặc định của Windows cùng với nhạc YouTube.

**Ghép bằng QR và mã 4 số.** Nếu bản Windows có sẵn nút **Ghép QR và mã 4 số**, bấm nút đó để hiện QR. Dùng điện thoại quét QR, nhập 4 số đang hiện trên điện thoại vào laptop rồi nhấn **Ghép mic**. Trên điện thoại, nhấn **Bật mic**. Mã dùng một lần trong vòng 3 phút kể từ khi tạo QR.

Để dùng mã 4 số trên cùng mạng Wi-Fi, chạy [máy chủ CocoMic trong mạng LAN](docs/wireless-mic.md#ghép-laptop-và-điện-thoại-trên-cùng-wi-fi). **Mức giọng** trên laptop mặc định 100% và có thể tăng tới 250%. Tăng dần mức giọng khi dùng loa tích hợp để tránh hú.

**Ghép bằng QR.** Dùng được với trang mic GitHub Pages sẵn có.

1. Chọn loa tích hợp của laptop trong cài đặt âm thanh Windows. Kết nối điện thoại và laptop vào cùng Wi-Fi. Điện thoại cần Internet để mở trang mic.
2. Mở `CocoMic.exe`, nhấn **Ghép bằng QR và mã chữ** và quét QR bằng điện thoại. Mở bằng Safari hoặc Chrome, nhấn **Bật mic** và cấp quyền micro.
3. Trên điện thoại, chọn **Hiện mã để sao chép**, gửi mã sang laptop rồi dán mã vào CocoMic.
4. Nhấn **Mở YouTube** và mở bài karaoke. Giữ trang mic trên điện thoại mở khi hát. Chỉnh **Mức giọng** trên laptop, hoặc nhấn **Ngắt mic** khi hát xong.

Để tự build trên Windows có Node.js 22 trở lên, chạy từ thư mục gốc.

```powershell
npm.cmd --prefix desktop ci
node desktop/build.mjs
```

Tệp chạy nằm tại `desktop/build/CocoMic.exe`. Máy chạy cần Edge. Node.js chỉ dùng khi build.

Để bật nút ghép bằng mã 4 số, triển khai [máy chủ CocoMic chạy HTTPS](docs/wireless-mic.md#chạy-https-với-tên-miền-công-khai) và đặt `COCOMIC_DOMAIN` thành tên miền máy chủ trước khi build. Nếu đã có `.env` của máy chủ, chạy `node --env-file .env desktop/build.mjs` để dùng tên miền đó. Bản build đã gắn sẵn địa chỉ cho người hát.

Bản `.exe` tự build chưa có chữ ký số. Nếu Windows chặn mở, có thể mở `desktop/build/receiver.html` bằng Edge và ghép mic theo các bước trên.

## Giao diện

<p>
  <img src="docs/images/cocomic-home.png" alt="Màn hình chính CocoMic với chọn loa và chế độ Cùng Wi-Fi" width="235">
  <img src="docs/images/cocomic-lan-room.png" alt="Phòng mic CocoMic có mã QR và nút gửi chứng chỉ cho Android hoặc iPhone" width="235">
</p>

Ảnh chụp bản v0.3.0 trên máy ảo Android. Quét mã QR do máy chính tạo trong phiên của bạn.

## Dùng trên Android

Yêu cầu Android 8.0 trở lên. Cài ứng dụng YouTube chính thức để dùng nút **Mở YouTube**. Để thử Bluetooth, ghép loa và chọn loa làm đầu ra media trong Android.

Chọn APK `arm64-install.apk` cho máy Android ARM 64-bit. Nếu chưa rõ kiến trúc của máy, chọn `universal-install.apk`. Mở tệp `.apk` đã tải xong từ thư mục **Tải xuống** để cài.

1. Đặt âm lượng media thấp. Trong CocoMic, chọn **Loa máy** hoặc **Loa Bluetooth** theo đầu ra muốn thử.
2. Nhấn **Bật mic** khi CocoMic đang hiển thị và cấp quyền mic. Để dùng nút **Tắt mic** từ thông báo, cho phép CocoMic gửi thông báo nếu Android hỏi.
3. Trong **Chẩn đoán âm thanh**, kiểm tra **Mic máy** và **Đầu ra thực tế**. Nói thử và tăng dần **Mức giọng hát** nếu cần.
4. Nhấn **Mở YouTube**, phát video karaoke rồi hát thử. Dịch vụ tiền cảnh giữ phiên mic khi YouTube ở màn hình trước.
5. Dùng **Tắt tiếng** hoặc **Bỏ tắt tiếng** trong CocoMic hay trong thông báo. Khi hát xong, nhấn **Tắt mic** để kết thúc phiên.

Trong lúc phiên đang chạy, chọn **Hiện nút nổi khi hát** và cấp quyền hiển thị trên ứng dụng khác để mở bảng chỉnh nhanh khi dùng YouTube. Kéo nút đến vị trí thuận tay. Chạm nút để chỉnh mức giọng, tắt tiếng hoặc dừng phiên. Có thể quay lại CocoMic hoặc ẩn nút ngay từ bảng nổi.

Mục **Hiệu ứng giọng hát** áp dụng lên phần giọng do CocoMic phát. Có thể chọn preset cho toàn phiên hoặc cho từng mic web. **Tùy chỉnh EQ và vang** có Echo, Reverb, Bass, Mid và Treble. Chế độ **Gốc** hữu ích khi đo độ trễ. Từ v0.4.2, **Giảm hú** bật mặc định và bộ giới hạn đỉnh bảo vệ tín hiệu giọng sau khi trộn. Khi có hú, tắt tiếng và giảm âm lượng trước khi thử lại.

**Loa máy** và **Loa Bluetooth** là lựa chọn đầu ra để kiểm tra trong CocoMic. Android định tuyến media cho cả YouTube và mic. Nếu đầu ra thực tế sai hoặc đầu vào không phải mic tích hợp, CocoMic giữ im lặng. Khi đang chạy mà đường âm thanh bị mất, khôi phục đúng đường ra rồi nhấn **Bỏ tắt tiếng**.

Chọn **Mic không dây → QR hai chiều → Tạo phòng** để iPhone dùng Safari làm mic mà không cần cài hồ sơ. iPhone quét QR của Android, bật mic rồi hiện QR trả lời để Android quét lại. Trang tĩnh cần Internet lúc mở, còn giọng truyền trực tiếp qua Wi-Fi. Chế độ **Cùng Wi-Fi** vẫn phục vụ trang HTTPS trên chính Android. [Hướng dẫn mic không dây](docs/wireless-mic.md).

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

Ở chế độ **Cùng Wi-Fi**, điện thoại chính phục vụ trang mic qua HTTPS, ghép phòng qua WebSocket và nhận giọng trực tiếp từ trình duyệt qua WebRTC. Bộ trộn trên Android xử lý mic tích hợp và mic web, rồi phát giọng qua đầu ra media đang dùng cho YouTube. [Sơ đồ luồng, vòng đời phòng và các thành phần](docs/architecture.md)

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
| Mic web nhỏ hơn nhạc | Tăng **Mức giọng hát** để nâng toàn bộ giọng. Nếu chỉ một mic nhỏ, tăng **Mức giọng** ở dòng mic đó, tối đa 200%. |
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

**Nguyễn Công Thức** · **Kaius** · [@congthuc007 trên GitHub](https://github.com/congthuc007)
