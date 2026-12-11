# Mic không dây CocoMic

Máy Android chạy CocoMic và phát YouTube. Điện thoại thứ hai mở liên kết phòng trong Safari hoặc Chrome, xin vào phòng và bật mic sau khi được máy chính chấp nhận. Giọng hát đi trực tiếp qua WebRTC trên mạng chung. HTTPS và WebSocket phục vụ trang web và trao đổi thông tin kết nối.

## Dùng điện thoại Android làm máy chủ

Từ CocoMic v0.3.0, nối hai máy vào cùng Wi-Fi hoặc kết nối máy phụ vào hotspot của máy chính. Trong CocoMic, chọn **Mic không dây → Cùng Wi-Fi → Tạo phòng**. Khi phòng mở, điện thoại chính phục vụ trang mic qua HTTPS trong mạng chung. Chức năng này chạy được khi Wi-Fi nội bộ không có Internet.

Trước lần kết nối đầu tiên, gửi tệp chứng chỉ từ app qua một kênh tin cậy. Tên chứng chỉ hiển thị trong phòng, dạng `CocoMic LAN …`.

- **Máy phụ Android.** Nhấn **Gửi chứng chỉ Android** trên máy chính. Lưu tệp `CocoMic-LAN.cer` lên máy phụ rồi tìm **Cài đặt chứng chỉ CA** trong Cài đặt Android để cài. Tên mục có thể khác tùy máy.
- **Máy phụ iPhone.** Nhấn **Gửi hồ sơ iPhone** trên máy chính. Mở và cài hồ sơ `CocoMic-LAN.mobileconfig` trên iPhone, rồi vào **Cài đặt → Cài đặt chung → Giới thiệu → Cài đặt tin cậy chứng nhận** để bật tin cậy cho đúng chứng chỉ CocoMic. [Cách bật tin cậy chứng chỉ trên iPhone](https://support.apple.com/en-us/102390).

Quét QR, nhấn **Tham gia phòng**, rồi nhấn **Chấp nhận** trên máy chính. Trở lại điện thoại phụ, nhấn **Bật mic**, cấp quyền và giữ trang mở. Những lần sau máy phụ có thể quét QR phòng mới với cùng chứng chỉ. Nếu đổi Wi-Fi trong lúc hát, tạo lại phòng để lấy địa chỉ mới. Nếu cài lại hoặc xóa dữ liệu CocoMic trên máy chính, gửi lại chứng chỉ mới. Có thể gỡ chứng chỉ trên máy phụ khi không còn dùng.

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
