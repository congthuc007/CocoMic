# Kiến trúc CocoMic

## QR hai chiều qua GitHub Pages

Trong v0.4.0, `RtcRoom` có thể mở một kết nối WebRTC nhận âm thanh cho mỗi mic và chuyển thông tin ghép nối sang QR. Không cần WebSocket hay dịch vụ ghép phòng trong chế độ này.

```mermaid
sequenceDiagram
    participant A as CocoMic trên Android
    participant I as Trình duyệt máy phụ
    participant P as GitHub Pages
    A->>I: QR mở trang HTTPS, kèm offer và ICE
    I->>P: Tải trang và mã JavaScript
    I->>I: Xin quyền mic, tạo answer và ICE
    I->>A: QR trả lời cho đúng mã ghép
    I->>A: Giọng trực tiếp qua WebRTC trên Wi-Fi
```

Offer nằm trong fragment của URL sau dấu `#`, phần này được trình duyệt giữ cục bộ khi tải trang. Offer và answer nén gzip để vừa QR. Android chỉ nhận answer có mã ghép khớp với QR đang mở. `RtcRoom` đưa PCM vào cùng bộ trộn với các chế độ khác. Các tệp tĩnh nằm trong `web-mic/qr/` và được đóng gói cho Pages bằng `signaling-server/build-pages.mjs`. [Hướng dẫn QR hai chiều](wireless-mic.md#ghép-mic-bằng-qr-hai-chiều)

## Máy chủ HTTPS trong Android

Trong chế độ **Cùng Wi-Fi**, điện thoại Android chính tạo phòng, phục vụ trang mic, nhận và trộn giọng, rồi đưa giọng ra đầu ra media Android. Máy phụ chỉ cần trình duyệt. Phòng dùng được khi mạng nội bộ không có Internet. YouTube cần kết nối riêng để phát nội dung trực tuyến. [Cách tạo phòng và cài chứng chỉ](wireless-mic.md#dùng-điện-thoại-android-làm-máy-chủ)

### Hai luồng kết nối trong mạng nội bộ

```mermaid
flowchart LR
    Browser["Safari hoặc Chrome trên máy phụ"]
    subgraph Host["CocoMic trên Android chính"]
        LAN["Máy chủ HTTPS và WebSocket"]
        RTC["Đầu nhận WebRTC"]
        Audio["Bộ trộn PCM và hiệu ứng"]
        Local["Mic tích hợp, tùy chọn"]
        LAN <-->|"Duyệt mic, SDP và ICE"| RTC
        RTC -->|"PCM từng mic"| Audio
        Local --> Audio
    end
    Browser <-->|"HTTPS tải trang, WSS ghép phòng"| LAN
    Browser -->|"Giọng qua WebRTC"| RTC
    Audio --> Media["Đường media Android"]
    YouTube["Ứng dụng YouTube"] --> Media
    Media --> Output["Loa máy hoặc Bluetooth"]
```

- **Trang và báo hiệu.** Máy chính lấy IPv4 nội bộ, mở cổng HTTPS và tạo URL phòng để đưa vào QR. Trình duyệt tải trang từ app và dùng WebSocket để gửi yêu cầu vào phòng, trao đổi SDP và ICE. Máy chính xác nhận từng mic trước khi truyền giọng.
- **Âm thanh.** WebRTC gửi giọng trực tiếp từ trình duyệt về Android qua mạng chung. CocoMic dùng ICE trực tiếp và hiện hoạt động trong phạm vi các thiết bị có thể kết nối với nhau. Mạng khách hoặc Wi-Fi bật cách ly thiết bị có thể chặn cả việc mở trang lẫn đường âm thanh.

## HTTPS và vòng đời phòng

1. Android tạo một CA riêng cho lần cài CocoMic. Khóa CA nằm trong Android Keystore. App chỉ chia sẻ chứng chỉ công khai hoặc hồ sơ iPhone chứa chứng chỉ để máy phụ tin cậy.
2. Khi mở phòng, app cấp chứng chỉ máy chủ cho đúng IP nội bộ hiện tại. Máy phụ cài CA một lần cho máy chính đó. Phòng mới dùng cùng CA, kể cả khi IP thay đổi. Đổi mạng khi đang hát thì đóng và tạo lại phòng. Xóa dữ liệu hoặc cài lại app có thể đổi CA.
3. QR mang link HTTPS và mã phòng ngẫu nhiên. Mỗi mic nhận thông tin khôi phục riêng. Một phòng có tối đa bốn mic và giữ phiên báo hiệu trong khoảng 25 giây khi một đầu mất kết nối. Phòng hết hạn sau bốn giờ.
4. `MicService` chạy tiền cảnh để giữ phiên khi Android mở YouTube. Đóng phòng sẽ dừng bộ trộn và đóng máy chủ nội bộ. Mẫu âm thanh chỉ nằm trong bộ nhớ phục vụ phát trực tiếp.

Từ v0.3.1, **QR cài iPhone** cấp URL tạm trên một cổng HTTP nội bộ riêng. `IphoneProfileSetup` phục vụ trang hướng dẫn và tệp `.mobileconfig` theo mã ngẫu nhiên, trong tối đa 10 phút. Đóng QR hoặc đóng phòng thu hồi link. Trang hướng dẫn liên kết đến phòng HTTPS hiện tại và người dùng tự cài, bật tin cậy trong iOS. Trang tải chỉ phục vụ bước cài chứng chỉ trên Wi-Fi tin cậy. Mic, phiên phòng và báo hiệu giữ đường truyền HTTPS, WSS và WebRTC như sơ đồ.

## Thành phần mã nguồn

| Thành phần | Trách nhiệm |
| --- | --- |
| `MainActivity`, `RoomPanel` | Chọn đầu ra và chế độ phòng, mở QR, chia sẻ chứng chỉ, duyệt và điều chỉnh từng mic. |
| `MicService` | Quản lý phiên tiền cảnh, thông báo, điều khiển nổi, máy chủ LAN và vòng đời âm thanh. |
| `LanRoomServer`, `LanCertificates`, `LanSignaling` | Phục vụ tài nguyên web đóng gói trong APK, tạo chứng chỉ HTTPS, xác thực và chuyển tiếp báo hiệu của phòng. |
| `web-mic/`, `RtcRoom` | Trình duyệt thu mic, kết nối WebRTC và gửi giọng. Android xử lý từng kết nối, nhận PCM và thu thập RTT hoặc mất gói khi WebRTC có số liệu. |
| `RemoteMixer`, `MicEngine`, `VoiceProcessor`, `MicOutputGate` | Trộn và xử lý PCM 16-bit mono ở 48 kHz theo khối 10 ms. Khi mất hoặc đổi đường âm thanh, giọng giữ trạng thái tắt tiếng đến khi người dùng khôi phục đầu ra và bật lại. |
| `Latency.kt`, `web-mic/latency*` | Ước tính độ trễ đường mic tích hợp từ timestamp Android và đo âm học bằng bản ghi trên thiết bị khác. RTT WebRTC đo đường mạng. |

Android trộn giọng CocoMic và nhạc YouTube ở đầu ra media. Nút **Mức giọng hát** chỉ chỉnh giọng. Âm lượng media của điện thoại chỉnh đầu ra chung.

## Chế độ máy chủ riêng

Chế độ **Máy chủ riêng** dùng dịch vụ Node.js trong `signaling-server/` để phục vụ trang web và báo hiệu WebSocket. Cả máy chính và trình duyệt truy cập URL HTTPS của dịch vụ. Đường giọng vẫn đi trực tiếp giữa hai đầu WebRTC. Repo có Docker Compose và Caddy để triển khai chế độ này với tên miền HTTPS. [Cấu hình máy chủ riêng](wireless-mic.md#chạy-https-với-tên-miền-công-khai)

## Xác minh

Bộ test Android và Chromium kiểm tra việc tạo phòng LAN, HTTPS từ chối CA lạ và chấp nhận đúng CA, duyệt mic và PCM tới bộ trộn Android. Các bài test riêng kiểm tra ghép phòng qua Node, ngắt và khôi phục báo hiệu, cùng công cụ đo độ trễ. Cài hồ sơ trên iPhone thật, đầu ra Bluetooth và độ trễ âm học vẫn cần kiểm tra trên thiết bị thật. [Kịch bản kiểm thử](testing.md)
