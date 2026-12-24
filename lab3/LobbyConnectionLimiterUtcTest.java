package com.nextturn.lab3;

import com.nextturn.exception.BaseException;
import com.nextturn.exception.system.SystemErrorCode;
import com.nextturn.infrastructure.sse.TenantSseConnectionLimiter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * U44 – Cấp một suất kết nối SSE cho tổ chức, giới hạn theo tổ chức và toàn hệ thống (HTTP 429 khi vượt) (UI-03, REQ-TICKET-03).
 * Mã được kiểm thử: com.nextturn.infrastructure.sse.TenantSseConnectionLimiter#acquireTenantSlot (kèm releaseTenantSlot)
 * (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F08 Màn hình sảnh, bảng U44.
 */
@DisplayName("U44 - TenantSseConnectionLimiter.acquireTenantSlot(tenantCode)")
class LobbyConnectionLimiterUtcTest {

    private static BaseException assertRateLimited(Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(SystemErrorCode.RATE_LIMIT_EXCEEDED.code(), ex.getCode());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getHttpStatus());
        return ex;
    }

    @Test
    @DisplayName("UTCID01 [N] Kết nối đầu tiên của pk-alpha → cấp suất, đếm tổ chức = 1, tổng = 1")
    void utcid01_ketNoiDauTien() {
        TenantSseConnectionLimiter limiter = new TenantSseConnectionLimiter(2, 10, 10);
        limiter.acquireTenantSlot("pk-alpha");
        assertEquals(1, limiter.getActiveCountForTenant("pk-alpha"));
        assertEquals(1, limiter.getTotalActiveCount());
    }

    @Test
    @DisplayName("UTCID02 [B] Giới hạn 2/tổ chức: kết nối thứ 3 → SYS_010 (429), bộ đếm tổ chức và tổng không tăng")
    void utcid02_vuotGioiHanToChuc() {
        TenantSseConnectionLimiter limiter = new TenantSseConnectionLimiter(2, 10, 10);
        limiter.acquireTenantSlot("pk-alpha");
        limiter.acquireTenantSlot("pk-alpha");
        BaseException ex = assertRateLimited(() -> limiter.acquireTenantSlot("pk-alpha"));
        assertTrue(ex.getMessage().contains("(2)"), "Thông báo phải nêu giới hạn kết nối của tổ chức");
        assertEquals(2, limiter.getActiveCountForTenant("pk-alpha"));
        assertEquals(2, limiter.getTotalActiveCount(), "Suất toàn cục đã giữ tạm phải được hoàn lại khi từ chối");
    }

    @Test
    @DisplayName("UTCID03 [N] pk-alpha đã đầy → bv-tam-duc vẫn được cấp suất (cô lập giữa các tổ chức)")
    void utcid03_toChucKhacKhongBiAnhHuong() {
        TenantSseConnectionLimiter limiter = new TenantSseConnectionLimiter(1, 10, 10);
        limiter.acquireTenantSlot("pk-alpha");
        assertRateLimited(() -> limiter.acquireTenantSlot("pk-alpha"));
        assertDoesNotThrow(() -> limiter.acquireTenantSlot("bv-tam-duc"));
        assertEquals(1, limiter.getActiveCountForTenant("bv-tam-duc"));
    }

    @Test
    @DisplayName("UTCID04 [A] Đạt giới hạn toàn hệ thống (3) → tổ chức mới bị từ chối 429, thông báo giới hạn hệ thống")
    void utcid04_vuotGioiHanToanHeThong() {
        TenantSseConnectionLimiter limiter = new TenantSseConnectionLimiter(5, 10, 3);
        limiter.acquireTenantSlot("pk-alpha");
        limiter.acquireTenantSlot("bv-tam-duc");
        limiter.acquireTenantSlot("pk-beta");
        BaseException ex = assertRateLimited(() -> limiter.acquireTenantSlot("pk-gamma"));
        assertEquals("Hệ thống đã đạt giới hạn kết nối SSE tối đa. Vui lòng thử lại sau.", ex.getMessage());
        assertEquals(0, limiter.getActiveCountForTenant("pk-gamma"));
        assertEquals(3, limiter.getTotalActiveCount());
    }

    @Test
    @DisplayName("UTCID05 [N] Màn hình sảnh ngắt kết nối (release) → kết nối mới được cấp lại")
    void utcid05_giaiPhongRoiCapLai() {
        TenantSseConnectionLimiter limiter = new TenantSseConnectionLimiter(1, 10, 10);
        limiter.acquireTenantSlot("pk-alpha");
        limiter.releaseTenantSlot("pk-alpha");
        assertEquals(0, limiter.getActiveCountForTenant("pk-alpha"));
        assertDoesNotThrow(() -> limiter.acquireTenantSlot("pk-alpha"));
        assertEquals(1, limiter.getTotalActiveCount());
    }

    @Test
    @DisplayName("UTCID06 [N] Mã tổ chức khác hoa thường/khoảng trắng (\" PK-Alpha \" và \"pk-alpha\") dùng chung bộ đếm")
    void utcid06_chuanHoaMaToChuc() {
        TenantSseConnectionLimiter limiter = new TenantSseConnectionLimiter(1, 10, 10);
        limiter.acquireTenantSlot(" PK-Alpha ");
        assertEquals(1, limiter.getActiveCountForTenant("pk-alpha"));
        assertRateLimited(() -> limiter.acquireTenantSlot("pk-alpha"));
    }

    @Test
    @DisplayName("UTCID07 [B] Mã tổ chức null / rỗng → dồn vào nhóm \"default\"")
    void utcid07_maToChucRong() {
        TenantSseConnectionLimiter limiter = new TenantSseConnectionLimiter(2, 10, 10);
        limiter.acquireTenantSlot(null);
        limiter.acquireTenantSlot("  ");
        assertEquals(2, limiter.getActiveCountForTenant("default"));
        assertRateLimited(() -> limiter.acquireTenantSlot(""));
    }

    @Test
    @DisplayName("UTCID08 [B] Cấu hình giới hạn 0 → tự nâng lên tối thiểu 1 suất")
    void utcid08_gioiHanBangKhong() {
        TenantSseConnectionLimiter limiter = new TenantSseConnectionLimiter(0, 0, 0);
        assertDoesNotThrow(() -> limiter.acquireTenantSlot("pk-alpha"));
        assertRateLimited(() -> limiter.acquireTenantSlot("pk-alpha"));
    }

    @Test
    @DisplayName("UTCID09 [B] Giải phóng thừa (release khi chưa acquire) không làm âm bộ đếm hay nới giới hạn")
    void utcid09_giaiPhongThua() {
        TenantSseConnectionLimiter limiter = new TenantSseConnectionLimiter(1, 10, 10);
        limiter.releaseTenantSlot("pk-alpha");
        limiter.releaseTenantSlot("pk-alpha");
        assertEquals(0, limiter.getActiveCountForTenant("pk-alpha"));
        assertEquals(0, limiter.getTotalActiveCount());
        limiter.acquireTenantSlot("pk-alpha");
        assertRateLimited(() -> limiter.acquireTenantSlot("pk-alpha"));
    }

    @Test
    @DisplayName("UTCID10 [N] Kết nối giám sát nền tảng dùng chung suất toàn cục → kết nối sảnh bị từ chối khi tổng đã đầy")
    void utcid10_dungChungSuatToanCuc() {
        TenantSseConnectionLimiter limiter = new TenantSseConnectionLimiter(5, 5, 2);
        limiter.acquirePlatformSlot();
        limiter.acquireTenantSlot("pk-alpha");
        assertRateLimited(() -> limiter.acquireTenantSlot("pk-alpha"));
        assertEquals(1, limiter.getActiveCountForTenant("pk-alpha"));
    }

    @Test
    @DisplayName("UTCID11 [N] 50 màn hình kết nối đồng thời, giới hạn 10/tổ chức → đúng 10 được cấp, 40 bị 429")
    void utcid11_dongThoi50KetNoi() throws Exception {
        TenantSseConnectionLimiter limiter = new TenantSseConnectionLimiter(10, 10, 1000);
        CountDownLatch gate = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            for (int i = 0; i < 50; i++) {
                results.add(pool.submit(() -> {
                    gate.await();
                    try {
                        limiter.acquireTenantSlot("pk-alpha");
                        return true;
                    } catch (BaseException ex) {
                        return false;
                    }
                }));
            }
            gate.countDown();
            int granted = 0;
            for (Future<Boolean> f : results) {
                if (f.get(10, TimeUnit.SECONDS)) {
                    granted++;
                }
            }
            assertEquals(10, granted);
            assertEquals(10, limiter.getActiveCountForTenant("pk-alpha"));
            assertEquals(10, limiter.getTotalActiveCount());
        } finally {
            pool.shutdownNow();
        }
    }
}
