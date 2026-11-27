package vn.rikkei.cinemabox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

@SpringBootTest
@AutoConfigureMockMvc
class BookingTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ShowtimeRepository showtimeRepository;

    @Test
    void datVe_hopLe_thanhCongVaGiamGiaChoKhachGold() throws Exception {
        // Customer 1 là GOLD, Showtime 4 (price: 120000, available: 48)
        // 2 vé = 240000 -> giảm 10% còn 216000
        String body = """
                {
                    "customerId": 1,
                    "showtimeId": 4,
                    "quantity": 2
                }
                """;

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerId").value(1))
                .andExpect(jsonPath("$.showtimeId").value(4))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.totalAmount").value(216000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentRef").isNotEmpty());
    }

    @Test
    void datVe_khongDuGhe_tra409NotEnoughSeats() throws Exception {
        // Showtime 10 có available_seats = 0
        String body = """
                {
                    "customerId": 2,
                    "showtimeId": 10,
                    "quantity": 1
                }
                """;

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("NOT_ENOUGH_SEATS"));
    }

    @Test
    void datVe_khachHoacSuatChieuKhongTonTai_tra404() throws Exception {
        String body = """
                {
                    "customerId": 9999,
                    "showtimeId": 1,
                    "quantity": 2
                }
                """;

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void datVe_thanhToanBiTuChoi_hoanTacDuLieuVaTra402() throws Exception {
        // Showtime 5: price = 75000, available_seats = 55 (ban đầu)
        Showtime before = showtimeRepository.findById(5L).orElseThrow();
        int initialSeats = before.getAvailableSeats();

        // Customer 2 (STANDARD), quantity = 15 > 10 sẽ bị 400, nên dùng quantity = 10, nhưng cần amount > 1.000.000
        // Showtime 11: price = 130000. quantity = 9 -> 130000 * 9 = 1.170.000 > 1.000.000 (hạn mức)
        Showtime st11 = showtimeRepository.findById(11L).orElseThrow();
        int st11InitialSeats = st11.getAvailableSeats();

        String body = """
                {
                    "customerId": 2,
                    "showtimeId": 11,
                    "quantity": 9
                }
                """;

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.status").value(402))
                .andExpect(jsonPath("$.error").value("PAYMENT_FAILED"));

        // Kiểm tra dữ liệu được hoàn tác: số ghế của suất chiếu 11 giữ nguyên
        Showtime after = showtimeRepository.findById(11L).orElseThrow();
        assertEquals(st11InitialSeats, after.getAvailableSeats(), "Số ghế phải được hoàn tác nguyên vẹn khi thanh toán lỗi");
    }

    @Test
    void huyVe_thanhCongVaHoanLaiGhe() throws Exception {
        // Booking 2 trong data.sql: (customer_id: 1, showtime_id: 3, quantity: 1, status: CONFIRMED)
        Showtime st3 = showtimeRepository.findById(3L).orElseThrow();
        int seatsBefore = st3.getAvailableSeats();

        mvc.perform(post("/api/bookings/2/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(2))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        Showtime st3After = showtimeRepository.findById(3L).orElseThrow();
        assertEquals(seatsBefore + 1, st3After.getAvailableSeats(), "Huỷ vé phải trả lại đúng số ghế cho suất chiếu");
    }

    @Test
    void huyVe_veKhongPhaiConfirmed_tra409InvalidState() throws Exception {
        // Booking 3 trong data.sql là CANCELLED
        mvc.perform(post("/api/bookings/3/cancel"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("INVALID_STATE"));
    }

    @Test
    void datVeDongThoi_nhieuLuongCungDat_khongBanVuotGhe() throws Exception {
        // Showtime 7: ban đầu có available_seats = 8
        Long showtimeId = 7L;
        Showtime st = showtimeRepository.findById(showtimeId).orElseThrow();
        int availableSeats = st.getAvailableSeats();

        int threadCount = 10;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch endLatch = new CountDownLatch(threadCount);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger rejectedCount = new AtomicInteger(0);

        // Mỗi thread đặt 2 vé
        String body = """
                {
                    "customerId": 2,
                    "showtimeId": 7,
                    "quantity": 2
                }
                """;

        for (int i = 0; i < threadCount; i++) {
            executor.submit(() -> {
                try {
                    startLatch.await(); // Chờ xuất phát cùng lúc
                    MvcResult result = mvc.perform(post("/api/bookings")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
                            .andReturn();
                    int httpStatus = result.getResponse().getStatus();
                    if (httpStatus == 201) {
                        successCount.incrementAndGet();
                    } else if (httpStatus == 409) {
                        rejectedCount.incrementAndGet();
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                } finally {
                    endLatch.countDown();
                }
            });
        }

        startLatch.countDown(); // Phát lệnh chạy đồng thời
        endLatch.await();
        executor.shutdown();

        Showtime stAfter = showtimeRepository.findById(showtimeId).orElseThrow();
        // Với availableSeats ban đầu, số vé đặt thành công tối đa là availableSeats / 2
        int expectedSuccess = availableSeats / 2;
        assertEquals(expectedSuccess, successCount.get(), "Chỉ được bán đúng số vé tương ứng ghế còn lại");
        assertTrue(stAfter.getAvailableSeats() >= 0, "Ghế còn lại không bao giờ được âm");
        assertEquals(availableSeats - (successCount.get() * 2), stAfter.getAvailableSeats(), "Số ghế ban đầu = số ghế còn lại + vé đã bán");
    }
}
