# Bài làm CinemaBox – Database + Backend

Họ tên:
Mã sinh viên:
Lớp:

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [x] I1  - [x] I2  - [x] I3  - [x] Endpoint GET /api/showtimes/{id}
- [x] F1  - [x] F2  - [x] F3  - [x] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có):

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

Tôi sử dụng giải pháp Khóa bi quan (Pessimistic Locking với `@Lock(LockModeType.PESSIMISTIC_WRITE)`) trực tiếp trên hàng suất chiếu (`Showtime`) trong cơ sở dữ liệu (`SELECT ... FOR UPDATE`).
Giải pháp này được chọn vì khi có hàng trăm người bấm đặt vé cùng lúc vào cùng một suất chiếu, khóa bi quan buộc các transaction phải tuần tự hóa việc kiểm tra và cập nhật `available_seats`, loại bỏ hoàn toàn hiện tượng race condition/lost update. Đồng thời, tôi đã bổ sung ràng buộc `CHECK (available_seats >= 0)` trong `schema.sql` để CSDL tự chặn nếu số ghế bị âm.
Đã kiểm chứng bằng: Viết test đa luồng `datVeDongThoi_nhieuLuongCungDat_khongBanVuotGhe` trong `BookingTest` sử dụng `ExecutorService` và `CountDownLatch` với 10 luồng đồng thời tranh chấp một suất chiếu có 8 ghế. Kết quả chỉ có đúng 4 yêu cầu (mỗi yêu cầu 2 vé) thành công, các yêu cầu còn lại bị từ chối với lỗi 409 NOT_ENOUGH_SEATS, và số ghế còn lại của suất chiếu là 0, không bao giờ âm.

### Cách bạn hoàn tác khi thanh toán lỗi

Phương thức đặt vé `book` trong `BookingService` được đánh dấu với `@Transactional(rollbackFor = Exception.class)`. Khi gọi `PaymentGateway.charge(customerId, totalAmount)`, nếu giao dịch bị từ chối (số tiền vượt hạn mức 1.000.000 đồng), `FakePaymentGateway` sẽ ném ngoại lệ `PaymentFailedException` (kế thừa `RuntimeException`).
Spring Transaction Manager sẽ tự động kích hoạt rollback toàn bộ transaction: thao tác trừ ghế trên đối tượng `Showtime` được hoàn nguyên về giá trị trước đó, và không có bản ghi `Booking` CONFIRMED nào được lưu vào CSDL. Đồng thời, `GlobalExceptionHandler` bắt ngoại lệ `PaymentFailedException` và trả về HTTP 402 PAYMENT_FAILED chuẩn theo cấu trúc `ApiError`. Điều này đã được kiểm chứng bằng test `datVe_thanhToanBiTuChoi_hoanTacDuLieuVaTra402`.

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

1. **Lớp `Phase1Test` (Kiểm tra tầng Intern và Fresher):**
   - `xemSuatChieu_thanhCong`: Kiểm tra API `GET /api/showtimes/{id}` trả về 200 và đủ 6 trường dữ liệu.
   - `xemSuatChieu_khongTimThay`: Kiểm tra suất chiếu không tồn tại trả về 404 NOT_FOUND.
   - `taoKhachHang_thanhCong`: Kiểm tra tạo khách hàng hợp lệ trả về 201 và đúng DTO `CustomerResponse`.
   - `taoKhachHang_trungEmail_tra409`: Kiểm tra tạo khách hàng với email đã có sẵn trả về 409 CONFLICT.
   - `taoKhachHang_duLieuSai_tra400ValidationFailed`: Kiểm tra body sai Bean Validation trả về 400 VALIDATION_FAILED với danh sách details.
   - `danhSachKhachHang_phanTrangHopLe`: Kiểm tra phân trang danh sách khách hàng `GET /api/customers` trả về đúng định dạng `PageResponse`.
   - `danhSachKhachHang_pageAm_tra400BadRequest`: Kiểm tra phân trang với tham số không hợp lệ (page âm) trả về 400 BAD_REQUEST.

2. **Lớp `BookingTest` (Kiểm tra tầng Junior và nâng cao):**
   - `datVe_hopLe_thanhCongVaGiamGiaChoKhachGold`: Kiểm tra đặt vé thành công trả về 201 CONFIRMED, tính đúng tiền và giảm giá 10% cho khách hạng GOLD.
   - `datVe_khongDuGhe_tra409NotEnoughSeats`: Kiểm tra khi suất chiếu không đủ số ghế yêu cầu trả về 409 NOT_ENOUGH_SEATS.
   - `datVe_khachHoacSuatChieuKhongTonTai_tra404`: Kiểm tra khách hàng hoặc suất chiếu không tồn tại trả về 404 NOT_FOUND.
   - `datVe_thanhToanBiTuChoi_hoanTacDuLieuVaTra402`: Kiểm tra khi thanh toán thất bại (>1.000.000đ), API trả về 402 PAYMENT_FAILED và số ghế suất chiếu được rollback nguyên vẹn.
   - `huyVe_thanhCongVaHoanLaiGhe`: Kiểm tra huỷ vé CONFIRMED chuyển sang CANCELLED và cộng hoàn lại đúng số ghế cho suất chiếu.
   - `huyVe_veKhongPhaiConfirmed_tra409InvalidState`: Kiểm tra huỷ vé không ở trạng thái CONFIRMED (ví dụ vé đã CANCELLED) trả về 409 INVALID_STATE.
   - `datVeDongThoi_nhieuLuongCungDat_khongBanVuotGhe`: Kiểm tra nhiều luồng đồng thời đặt vé vào một suất chiếu, kiểm chứng hệ thống chống bán vượt số ghế và ghế không bao giờ âm.

### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
|---|---|---|---|
| 1 | Sửa lỗi biên dịch trong ShowtimeService và ShowtimeResponse | Sửa chính tả `ResourceNotFoundException`, thêm import và sửa `starTime` thành `startTime` | Giữ toàn bộ vì sửa đúng lỗi compile và chuẩn hóa tên trường JSON theo đề bài |
| 2 | Cách giải quyết tranh chấp đồng thời khi nhiều người đặt vé cùng lúc | Dùng khóa bi quan `@Lock(LockModeType.PESSIMISTIC_WRITE)` trên phương thức tìm suất chiếu và bổ sung ràng buộc CHECK trong `schema.sql` | Giữ giải pháp khóa bi quan vì phù hợp nhất với cơ chế transaction của Spring Data JPA, kiểm chứng bằng test đa luồng chạy xanh |
| 3 | Cách đảm bảo hoàn tác dữ liệu khi cổng thanh toán trả về lỗi | Dùng `@Transactional(rollbackFor = Exception.class)`, để `PaymentFailedException` lan truyền và bắt tại `GlobalExceptionHandler` trả về 402 | Giữ và bổ sung kiểm tra số ghế trước/sau khi gọi API lỗi trong test `datVe_thanhToanBiTuChoi_hoanTacDuLieuVaTra402` để xác nhận rollback thành công |
