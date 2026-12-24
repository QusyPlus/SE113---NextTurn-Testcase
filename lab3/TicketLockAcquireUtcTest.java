package com.nextturn.lab3;

import com.nextturn.constant.ValkeyKeyConstant;
import com.nextturn.exception.ticket.TicketErrorCode;
import com.nextturn.exception.ticket.TicketException;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.ticket.impl.TenantTicketSequenceGeneratorImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U59 – Lấy khóa phân tán cấp vé: chờ có hạn, lùi dần theo cấp số nhân có nhiễu (REQ-TICKET-01).
 * Mã được kiểm thử: com.nextturn.service.ticket.impl.TenantTicketSequenceGeneratorImpl#acquireTicketLock (repo NextTurn, branch main, commit c62c6f7).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F05 Hàng đợi - Vé, bảng U59.
 */
@DisplayName("U59 - TenantTicketSequenceGeneratorImpl.acquireTicketLock(tenantCode, serviceId, workDate)")
class TicketLockAcquireUtcTest {

    private static final String TENANT = "pk-alpha";
    private static final LocalDate D = LocalDate.of(2099, 3, 2);
    private static final String LOCK = ValkeyKeyConstant.ticketLockKey(TENANT, "svc-001", D);

    private StringRedisTemplate redis;
    private ValueOperations<String, String> ops;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
    }

    private TenantTicketSequenceGeneratorImpl generator(long maxWait, long initial, long max) {
        return new TenantTicketSequenceGeneratorImpl(mock(TenantQueueTicketRepository.class), redis, maxWait, initial, max);
    }

    private static String acquire(TenantTicketSequenceGeneratorImpl g) {
        return g.acquireTicketLock(TENANT, "svc-001", D);
    }

    private org.mockito.stubbing.OngoingStubbing<Boolean> setNx() {
        return when(ops.setIfAbsent(eq(LOCK), anyString(), any(Duration.class)));
    }

    private void verifyAttempts(int n) {
        verify(ops, times(n)).setIfAbsent(eq(LOCK), anyString(), any(Duration.class));
    }

    private static void assertConflict(TenantTicketSequenceGeneratorImpl g) {
        TicketException ex = assertThrows(TicketException.class, () -> acquire(g));
        assertEquals(TicketErrorCode.TICKET_LOCK_CONFLICT.code(), ex.getCode());
        assertEquals(409, ex.getHttpStatus().value());
    }

    @Test
    @DisplayName("UTCID01 [N] Khóa rảnh → lấy ngay lần 1, giữ 5 giây, mã chủ sở hữu là UUID")
    void utcid01_khoaRanhLayNgay() {
        setNx().thenReturn(true);
        String token = acquire(generator(3000, 15, 100));
        assertDoesNotThrow(() -> UUID.fromString(token));
        verify(ops).setIfAbsent(LOCK, token, Duration.ofSeconds(5));
    }

    @Test
    @DisplayName("UTCID02 [N] Hai lần lấy khóa có mã chủ sở hữu khác nhau")
    void utcid02_maChuSoHuuKhacNhau() {
        setNx().thenReturn(true);
        TenantTicketSequenceGeneratorImpl g = generator(3000, 15, 100);
        assertNotEquals(acquire(g), acquire(g));
    }

    @Test
    @DisplayName("UTCID03 [N] Khóa bận 2 lần rồi rảnh → lấy được ở lần 3")
    void utcid03_banHaiLanRoiLayDuoc() {
        setNx().thenReturn(false, false, true);
        assertNotNull(acquire(generator(3000, 4, 8)));
        verifyAttempts(3);
    }

    @Test
    @DisplayName("UTCID04 [A] Không cấu hình Valkey → trả null (dựa vào ràng buộc CSDL)")
    void utcid04_khongCauHinhValkey() {
        assertNull(acquire(new TenantTicketSequenceGeneratorImpl(mock(TenantQueueTicketRepository.class), null)));
    }

    @Test
    @DisplayName("UTCID05 [A] Valkey lỗi ngay lần đầu → trả null, không ném lỗi")
    void utcid05_valkeyLoiLanDau() {
        setNx().thenThrow(new RuntimeException("Valkey down"));
        assertNull(acquire(generator(3000, 15, 100)));
        verifyAttempts(1);
    }

    @Test
    @DisplayName("UTCID06 [A] Khóa bận rồi Valkey lỗi ở lần thử lại → trả null")
    void utcid06_valkeyLoiKhiThuLai() {
        setNx().thenReturn(false).thenThrow(new RuntimeException("Valkey down"));
        assertNull(acquire(generator(3000, 4, 8)));
        verifyAttempts(2);
    }

    @Test
    @DisplayName("UTCID07 [A] Khóa bận suốt thời gian chờ 80 ms → TICKET_016 (409), có thử lại nhiều lần")
    void utcid07_hetThoiGianCho() {
        setNx().thenReturn(false);
        long t0 = System.nanoTime();
        assertConflict(generator(80, 5, 10));
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        assertTrue(ms >= 79, "Bỏ cuộc sau " + ms + " ms, sớm hơn thời gian chờ 80 ms");
        verify(ops, atLeast(3)).setIfAbsent(eq(LOCK), anyString(), any(Duration.class));
    }

    @Test
    @DisplayName("UTCID08 [B] Thời gian chờ = 0 → thử đúng 1 lần rồi báo TICKET_016")
    void utcid08_thoiGianChoBangKhong() {
        setNx().thenReturn(false);
        assertConflict(generator(0, 15, 100));
        verifyAttempts(1);
    }

    @Test
    @DisplayName("UTCID09 [B] Cấu hình âm (−1, 0, −5) được đưa về giá trị hợp lệ, không treo")
    void utcid09_cauHinhAm() {
        setNx().thenReturn(false);
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertConflict(generator(-1, 0, -5)));
        verifyAttempts(1);
    }

    @Test
    @DisplayName("UTCID10 [B] Bước lùi 1 ms (cận dưới bằng chính nó, không có nhiễu) → vẫn lấy được khóa")
    void utcid10_buocLui1Ms() {
        setNx().thenReturn(false, true);
        assertNotNull(acquire(generator(3000, 1, 1)));
        verifyAttempts(2);
    }

    @Test
    @DisplayName("UTCID11 [A] SET NX trả null → coi như chưa lấy được khóa, thử lại")
    void utcid11_setNxTraNull() {
        setNx().thenReturn(null, true);
        assertNotNull(acquire(generator(3000, 4, 8)));
        verifyAttempts(2);
    }

    @Test
    @DisplayName("UTCID12 [A] Luồng bị ngắt khi đang chờ → TICKET_016 và giữ nguyên cờ ngắt")
    void utcid12_biNgatKhiCho() {
        setNx().thenReturn(false);
        Thread.currentThread().interrupt();
        try {
            assertConflict(generator(3000, 15, 100));
            assertTrue(Thread.currentThread().isInterrupted(), "Cờ ngắt của luồng đã bị mất");
        } finally {
            Thread.interrupted();
        }
        verifyAttempts(1);
    }

    @Test
    @DisplayName("UTCID13 [B] Cấu hình mặc định: khóa bận 700 ms (quá mức 500 ms cũ) vẫn lấy được")
    void utcid13_matDinhChoQua500Ms() {
        long t0 = System.nanoTime();
        setNx().thenAnswer(i -> System.nanoTime() - t0 > 700_000_000L);
        assertNotNull(acquire(new TenantTicketSequenceGeneratorImpl(mock(TenantQueueTicketRepository.class), redis)));
    }
}
