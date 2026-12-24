package com.nextturn.lab3;

import com.nextturn.dto.BaseResponse;
import com.nextturn.exception.GlobalExceptionHandler;
import com.nextturn.exception.system.SystemErrorCode;
import com.nextturn.exception.tenant.TenantErrorCode;
import com.nextturn.exception.tenant.TenantException;
import com.nextturn.exception.ticket.TicketErrorCode;
import com.nextturn.exception.ticket.TicketException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.CannotCreateTransactionException;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

/**
 * U66 – Đổi lỗi mở giao dịch thành mã lỗi nghiệp vụ nằm trong chuỗi nguyên nhân (REQ-AUTH-01: mã cơ sở không tồn tại → 404).
 * Mã được kiểm thử: com.nextturn.exception.GlobalExceptionHandler#handleTransactionException (repo NextTurn, branch main, commit c62c6f7).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F12 Xác thực, bảng U66.
 */
@DisplayName("U66 - GlobalExceptionHandler.handleTransactionException(ex, request, response)")
class TransactionErrorMappingUtcTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        response = new MockHttpServletResponse();
    }

    private ResponseEntity<BaseResponse<Object>> handle(Throwable cause) {
        return handler.handleTransactionException(
                new CannotCreateTransactionException("Could not open JPA EntityManager for transaction", cause),
                new MockHttpServletRequest(), response);
    }

    private static void assertError(int status, String code, ResponseEntity<BaseResponse<Object>> r) {
        assertNotNull(r);
        assertEquals(status, r.getStatusCode().value());
        assertNotNull(r.getBody());
        assertEquals(code, r.getBody().getErrorCode());
        assertFalse(r.getBody().isSuccess());
    }

    private static TenantException tenantNotFound() {
        return new TenantException(TenantErrorCode.TENANT_NOT_FOUND, "Tenant not found with code: khong-ton-tai");
    }

    @Test
    @DisplayName("UTCID01 [N] Nguyên nhân trực tiếp là TENANT_NOT_FOUND → 404 TENANT_001")
    void utcid01_nguyenNhanTrucTiep() {
        ResponseEntity<BaseResponse<Object>> r = handle(tenantNotFound());
        assertError(404, TenantErrorCode.TENANT_NOT_FOUND.code(), r);
        assertTrue(r.getBody().getMessage().contains("khong-ton-tai"));
    }

    @Test
    @DisplayName("UTCID02 [N] Lỗi nghiệp vụ nằm sâu 3 tầng → vẫn tìm thấy")
    void utcid02_nguyenNhanSau3Tang() {
        assertError(404, TenantErrorCode.TENANT_NOT_FOUND.code(),
                handle(new RuntimeException("a", new IllegalStateException("b", tenantNotFound()))));
    }

    @Test
    @DisplayName("UTCID03 [N] Giữ đúng mã HTTP của lỗi nghiệp vụ khác (TICKET_016 → 409)")
    void utcid03_giuMaHttpCuaLoiKhac() {
        assertError(409, TicketErrorCode.TICKET_LOCK_CONFLICT.code(), handle(new TicketException(TicketErrorCode.TICKET_LOCK_CONFLICT)));
    }

    @Test
    @DisplayName("UTCID04 [A] Nguyên nhân là lỗi hạ tầng (hết kết nối) → 500 SYS_001")
    void utcid04_loiHaTang() {
        assertError(500, SystemErrorCode.INTERNAL_ERROR.code(), handle(new IllegalStateException("Connection pool exhausted")));
    }

    @Test
    @DisplayName("UTCID05 [B] Không có nguyên nhân (null) → 500 SYS_001")
    void utcid05_khongCoNguyenNhan() {
        assertError(500, SystemErrorCode.INTERNAL_ERROR.code(), handle(null));
    }

    @Test
    @DisplayName("UTCID06 [B] Chuỗi nguyên nhân tạo vòng lặp → không treo, trả 500")
    void utcid06_chuoiNguyenNhanVongLap() {
        RuntimeException a = new RuntimeException("a");
        RuntimeException b = new RuntimeException("b", a);
        a.initCause(b);
        assertTimeoutPreemptively(Duration.ofSeconds(2),
                () -> assertError(500, SystemErrorCode.INTERNAL_ERROR.code(), handle(a)));
    }

    @Test
    @DisplayName("UTCID07 [A] Phản hồi đã gửi đi (committed) → trả null, không ghi đè")
    void utcid07_phanHoiDaGui() {
        response.setCommitted(true);
        assertNull(handle(tenantNotFound()));
    }
}
