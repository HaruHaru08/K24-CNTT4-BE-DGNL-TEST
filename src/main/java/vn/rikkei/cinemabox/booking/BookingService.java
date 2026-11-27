package vn.rikkei.cinemabox.booking;

import java.time.LocalDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.cinemabox.common.InvalidStateException;
import vn.rikkei.cinemabox.common.NotEnoughSeatsException;
import vn.rikkei.cinemabox.common.ResourceNotFoundException;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.payment.PaymentGateway;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

@Service
public class BookingService {

    private final BookingRepository bookingRepository;
    private final CustomerRepository customerRepository;
    private final ShowtimeRepository showtimeRepository;
    private final PaymentGateway paymentGateway;

    public BookingService(BookingRepository bookingRepository,
                          CustomerRepository customerRepository,
                          ShowtimeRepository showtimeRepository,
                          PaymentGateway paymentGateway) {
        this.bookingRepository = bookingRepository;
        this.customerRepository = customerRepository;
        this.showtimeRepository = showtimeRepository;
        this.paymentGateway = paymentGateway;
    }

    /**
     * Đặt vé an toàn với khóa bi quan (Pessimistic Lock) trên suất chiếu.
     * Khi có lỗi thanh toán (PaymentFailedException), transaction sẽ rollback tự động,
     * hoàn tác lại số ghế và không lưu vé CONFIRMED nào.
     */
    @Transactional(rollbackFor = Exception.class)
    public BookingResponse book(CreateBookingRequest req) {
        Customer customer = customerRepository.findById(req.customerId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khách hàng id=" + req.customerId()));

        Showtime showtime = showtimeRepository.findByIdWithLock(req.showtimeId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy suất chiếu id=" + req.showtimeId()));

        if (showtime.getAvailableSeats() < req.quantity()) {
            throw new NotEnoughSeatsException("Suất chiếu không đủ ghế. Ghế còn lại: " + showtime.getAvailableSeats());
        }

        // Trừ số ghế của suất chiếu
        showtime.setAvailableSeats(showtime.getAvailableSeats() - req.quantity());
        showtimeRepository.save(showtime);

        // Tính tổng tiền: khách GOLD được giảm 10% (làm tròn xuống tới đồng)
        long rawAmount = showtime.getPrice() * req.quantity();
        long totalAmount = "GOLD".equalsIgnoreCase(customer.getMemberLevel())
                ? (rawAmount * 90 / 100)
                : rawAmount;

        // Gọi cổng thanh toán (ném PaymentFailedException nếu > 1.000.000đ)
        String paymentRef = paymentGateway.charge(customer.getId(), totalAmount);

        // Lưu vé CONFIRMED
        Booking booking = new Booking();
        booking.setCustomer(customer);
        booking.setShowtime(showtime);
        booking.setQuantity(req.quantity());
        booking.setTotalAmount(totalAmount);
        booking.setStatus("CONFIRMED");
        booking.setPaymentRef(paymentRef);
        booking.setCreatedAt(LocalDateTime.now());

        Booking saved = bookingRepository.save(booking);
        return BookingResponse.from(saved);
    }

    /**
     * Huỷ vé CONFIRMED: chuyển sang CANCELLED, trả lại ghế cho suất chiếu.
     */
    @Transactional(rollbackFor = Exception.class)
    public BookingResponse cancel(Long id) {
        Booking booking = bookingRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy vé đặt id=" + id));

        if (!"CONFIRMED".equalsIgnoreCase(booking.getStatus())) {
            throw new InvalidStateException("Vé không ở trạng thái CONFIRMED (trạng thái hiện tại: " + booking.getStatus() + ")");
        }

        Showtime showtime = showtimeRepository.findByIdWithLock(booking.getShowtime().getId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy suất chiếu"));

        showtime.setAvailableSeats(showtime.getAvailableSeats() + booking.getQuantity());
        showtimeRepository.save(showtime);

        booking.setStatus("CANCELLED");
        Booking updated = bookingRepository.save(booking);
        return BookingResponse.from(updated);
    }
}
