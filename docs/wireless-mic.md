# Mic không dây CocoMic

Máy Android chạy CocoMic, nhận giọng và phát cùng YouTube. Điện thoại phụ dùng Safari hoặc Chrome. Giọng hát đi trực tiếp qua WebRTC trên mạng chung.

## Ghép mic bằng QR hai chiều

Dùng CocoMic v0.4.0, Safari trên iOS 16.4 trở lên hoặc Chrome hiện hành. Hai máy ở cùng Wi-Fi hoặc hotspot. Máy phụ cần Internet để mở trang mic tĩnh trên GitHub Pages.

1. Trên Android, chọn **Mic không dây → QR hai chiều → Tạo phòng**. Chọn **Dùng thêm mic máy chính** trước khi tạo phòng nếu muốn dùng cả mic tích hợp.
2. Trên iPhone, quét QR của Android và mở bằng Safari. Nhấn **Bật mic**, cho phép dùng micro và đợi trang hiện **QR trả lời**.
3. Trên Android, nhấn **Quét QR trả lời** và đưa mã trên iPhone vào khung. Khi kết nối thành công, trang báo **Mic đang phát**. Giữ trang mở trong lúc hát. Nếu camera khó đọc, chọn **Hiện mã để sao chép** ở trang mic và **Nhập mã trả lời** trên Android.
4. Dùng **Tạo QR ghép mic** cho từng điện thoại tiếp theo, tối đa bốn mic. QR chờ ghép có hiệu lực 3 phút. Chọn **Đổi mã QR** để hủy một mã đang chờ và tạo mã khác.

GitHub Pages chỉ phục vụ HTML, CSS và JavaScript qua HTTPS. Hai mã QR trao đổi thông tin WebRTC và giọng đi thẳng từ máy phụ sang Android. iPhone cấp quyền mic trong Safari khi được hỏi. [Trang mic CocoMic](https://congthuc007.github.io/CocoMic/)

## Dùng điện thoại Android làm máy chủ

Từ CocoMic v0.3.0, nối hai máy vào cùng Wi-Fi hoặc kết nối máy phụ vào hotspot của máy chính. Trong CocoMic, chọn **Mic không dây → Cùng Wi-Fi → Tạo phòng**. Khi phòng mở, điện thoại chính phục vụ trang mic qua HTTPS trong mạng chung. Chức năng này chạy được khi Wi-Fi nội bộ không có Internet.

### Cài trên iPhone bằng QR

1. Trong phòng CocoMic trên Android, nhấn **QR cài iPhone**. Dùng Camera của iPhone quét mã này, mở bằng Safari rồi nhấn **Tải hồ sơ HTTPS**.
2. Trên iPhone, vào **Cài đặt → Đã tải về hồ sơ → Cài đặt**. Kiểm tra tên hồ sơ trùng với tên `CocoMic LAN …` trên máy Android. [Hướng dẫn cài hồ sơ của Apple](https://support.apple.com/en-gb/102400)
3. Vào **Cài đặt → Cài đặt chung → Giới thiệu → Cài đặt tin cậy chứng nhận** và bật tin cậy cho đúng chứng chỉ. [Hướng dẫn bật tin cậy của Apple](https://support.apple.com/en-ie/102390)
4. Quay lại tab Safari và nhấn **Mở phòng mic → Tham gia phòng**. Trên Android, nhấn **Chấp nhận**. Trở lại iPhone, nhấn **Bật mic**, cấp quyền và giữ trang mở.

QR tải hồ sơ chỉ hoạt động trong 10 phút hoặc đến khi máy chính nhấn **Đóng QR** hay đóng phòng. Dùng QR này trên Wi-Fi tin cậy hoặc hotspot của máy chính. Trang tải hồ sơ chạy qua HTTP nội bộ để iPhone lấy chứng chỉ trước khi vào HTTPS. Android hiển thị tên và vân tay SHA‑256 để đối chiếu với chứng chỉ của máy chính. Nút **Chia sẻ tệp hồ sơ iPhone** vẫn có thể gửi tệp qua một kênh tin cậy khi cần. Những lần tiếp theo, quét **QR vào phòng** như bình thường.

### Cài trên máy phụ Android

Nhấn **Gửi chứng chỉ Android** trên máy chính. Lưu `CocoMic-LAN.cer` lên máy phụ rồi tìm **Cài đặt chứng chỉ CA** trong Cài đặt Android để cài. Sau đó quét QR vào phòng, nhấn **Tham gia phòng** và chờ máy chính chấp nhận để bật mic.

Nếu đổi Wi-Fi trong lúc hát, tạo lại phòng để lấy địa chỉ mới. Nếu cài lại hoặc xóa dữ liệu CocoMic trên máy chính, cài chứng chỉ mới trên máy phụ. Có thể gỡ chứng chỉ khi không còn dùng.

Để đo độ trễ khi phòng đang mở, dùng **Chia sẻ trang đo âm học** rồi mở link trên điện thoại đã tin cậy chứng chỉ.

## Chạy máy chủ cục bộ để phát triển

```sh
cd signaling-server
npm ci
npm test
npx playwright install chromium
npm run test:browser
npm start
```

Máy chủ mặc định lắng nghe ở `http://127.0.0.1:8080`. Bài test trình duyệt tự tạo phòng, cấp quyền cho mic giả lập, kiểm tra luồng RTP ở đầu nhận và dừng mic. Địa chỉ localhost dùng cho bài test chạy trên cùng máy. Điện thoại thật cần địa chỉ HTTPS có chứng chỉ tin cậy.

Để thử **APK debug** bằng máy ảo Android, chạy `adb reverse tcp:8080 tcp:8080`, nhập `http://127.0.0.1:8080` trong app. Mở liên kết phòng trên trình duyệt của máy chạy Node. Bản release yêu cầu HTTPS.

## Thử APK debug qua Wi-Fi LAN

Cần Node.js 22 trở lên và OpenSSL. Trên Windows, lệnh tự tìm OpenSSL của Git for Windows nếu có. Chạy ở thư mục gốc và thay `192.168.1.54` bằng IPv4 của máy tính trên Wi-Fi mà các điện thoại cùng dùng.

```powershell
npm --prefix signaling-server ci
npm --prefix signaling-server run start:lan -- --address 192.168.1.54
```

Lệnh in địa chỉ HTTPS và đường dẫn tới file công khai `CocoMic-Local-CA.cer`. Giữ cửa sổ máy chủ mở trong lúc thử. Máy chủ chỉ lắng nghe ở địa chỉ LAN đã chọn. Nếu điện thoại truy cập không được, kiểm tra Windows Firewall và tính năng cách ly thiết bị của Wi-Fi.

1. Dùng file `CocoMic-Local-CA.cer` do máy tính thử tạo để cài CA trên các điện thoại thử. Khóa `.key` ở lại máy tính. Trên Android, tìm **Cài đặt chứng chỉ CA** trong Cài đặt. APK debug dùng kho chứng chỉ người dùng của Android.
2. Trên iPhone, cài file chứng chỉ rồi vào **Cài đặt → Cài đặt chung → Giới thiệu → Cài đặt tin cậy chứng nhận** và bật tin cậy cho **CocoMic Local Development CA**. Sau buổi thử, có thể gỡ CA khỏi các thiết bị đã cài. [Hướng dẫn chứng chỉ của Apple](https://support.apple.com/en-us/102390)
3. Chọn **Máy chủ riêng**, nhập địa chỉ in ra vào CocoMic trên Android, tạo phòng rồi quét QR bằng điện thoại còn lại. Khi cần thử với người dùng khác, dùng máy chủ tên miền có chứng chỉ công khai theo mục bên dưới.

## Ghép laptop và điện thoại trên cùng Wi-Fi

Nối hai máy vào cùng Wi-Fi. Dùng Node.js và OpenSSL như ở mục trên. Thay địa chỉ ví dụ bằng IPv4 Wi-Fi của laptop.

```powershell
npm.cmd --prefix signaling-server ci
npm.cmd --prefix signaling-server run start:lan -- --address 192.168.1.54 --laptop-port 8765
```

Trên điện thoại, cài và bật tin cậy cho chứng chỉ công khai `CocoMic-Local-CA.cer` do lệnh in ra, theo các bước ở mục trên. Giữ tệp khóa trên laptop. Mở `http://127.0.0.1:8765/laptop?pair=1` trên laptop để hiện QR. Điện thoại quét QR và hiện mã 4 số. Nhập mã trên laptop rồi bật mic trên điện thoại.

Trang laptop chỉ mở được trên chính laptop. Điện thoại vào trang mic qua HTTPS trên mạng Wi-Fi. Nếu điện thoại không vào được, kiểm tra Windows Firewall có cho thiết bị trong mạng nội bộ truy cập TCP 8443 và Wi-Fi có cách ly thiết bị hay không.

## Chạy HTTPS với tên miền công khai

Trên máy chủ có Docker Compose, trỏ DNS của tên miền vào máy chủ và mở cổng TCP 80, 443. Sao chép `.env.example` thành `.env`, sửa `COCOMIC_DOMAIN` thành tên miền của máy chủ rồi chạy ở thư mục gốc.

```sh
docker compose config --quiet
docker compose up --build -d
```

Caddy lấy chứng chỉ HTTPS và chuyển tiếp trang mic, `/health` và WebSocket `/ws` tới Node. Mở `https://<tên-miền>/health` và kiểm tra phản hồi `ok`.

## Tạo phòng và hát với máy chủ riêng

1. Nối hai điện thoại vào cùng Wi-Fi hoặc hotspot. Nếu dùng loa Bluetooth, chọn loa làm đầu ra media trên Android.
2. Trong CocoMic, chọn **Loa máy** hoặc **Loa Bluetooth**. Vào **Máy chủ riêng** và nhập địa chỉ HTTPS của máy chủ. Nhấn **Kiểm tra máy chủ** để kiểm tra kết nối và chứng chỉ, rồi nhấn **Tạo phòng**. Bật **Dùng thêm mic máy chính** trước khi tạo phòng nếu muốn hát bằng cả mic tích hợp.
3. Quét mã QR hoặc gửi **Chia sẻ liên kết** sang điện thoại làm mic. Mở liên kết trong Safari hoặc Chrome và nhấn **Tham gia phòng**. Trên Android, xác nhận tên mic rồi nhấn **Chấp nhận**.
4. Trên điện thoại phụ, nhấn **Bật mic**, cấp quyền và giữ trang mở. Trên Android, nhấn **Mở YouTube** để thử nhạc và giọng phát qua cùng loa.
5. Thử tối đa bốn mic web. Chỉnh **Mức giọng** hoặc **Tắt tiếng** ở từng dòng mic, rồi xác nhận các kênh còn lại vẫn phát. Nút **Ngắt mic** loại riêng một điện thoại khỏi phòng.
6. Ngắt mạng tạm thời và quan sát kết nối lại. Máy chủ giữ phiên khoảng 25 giây để điện thoại xác thực lại. Đường truyền WebRTC đang hoạt động có thể tiếp tục trong lúc WebSocket kết nối lại. Sau khi hết phiên, người hát cần tham gia lại bằng liên kết phòng còn hiệu lực.

Khi kết nối, CocoMic hiển thị RTT và tỷ lệ mất gói nếu WebRTC báo số liệu. Các số này mô tả đường truyền mạng. Để đo từ lúc thu giọng đến khi loa phát ra, nhấn **Mở trang đo âm học** trong **Chẩn đoán âm thanh** và làm theo [cách đo âm học](../README.md#đo-độ-trễ).

Nếu mic vào phòng nhưng kết nối audio thất bại, kiểm tra cách ly thiết bị trên Wi-Fi, mạng khách, cấu hình hotspot và quyền mạng của trình duyệt. Phòng dùng ICE trực tiếp trên mạng chung. Giữ tên miền của máy chủ ghi đúng trong cấu hình, trong địa chỉ nhập ở Android và trong URL mở bằng trình duyệt.

Phiên WebRTC không lưu bản ghi. Liên kết phòng dùng mã ngẫu nhiên và máy chính duyệt từng điện thoại. Mã hết hạn theo phiên hoặc khi phòng đóng.
