package com.nextturn.lab3;

import com.nextturn.constant.ValkeyKeyConstant;
import com.nextturn.entity.TenantService;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.ticket.TenantTicketSequenceGenerator.GeneratedTicketNumber;
import com.nextturn.service.ticket.impl.TenantTicketSequenceGeneratorImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U31 – Sinh số thứ tự nguyên tử theo dịch vụ/ngày bằng Lua INCR trên Valkey, dự phòng MySQL (REQ-TICKET-01).
 * Mã được kiểm thử: com.nextturn.service.ticket.impl.TenantTicketSequenceGeneratorImpl#nextTicketNumber (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F05 Hàng đợi - Vé, bảng U31.
 */
@DisplayName("U31 - TenantTicketSequenceGeneratorImpl.nextTicketNumber(tenantCode, service, workDate)")
class TicketSequenceNextUtcTest {

    private static final String TENANT = "pk-alpha";
    private static final LocalDate D = LocalDate.of(2099, 3, 2);
    private static final String SEQ_KEY = ValkeyKeyConstant.ticketSequenceKey(TENANT, "svc-001", D);
    private static final String TTL_26H = String.valueOf(26L * 3600L);

    private TenantQueueTicketRepository ticketRepository;
    private StringRedisTemplate redis;
    private TenantTicketSequenceGeneratorImpl generator;
    private TenantService svc;

    @BeforeEach
    void setUp() {
        ticketRepository = mock(TenantQueueTicketRepository.class);
        redis = mock(StringRedisTemplate.class);
        generator = new TenantTicketSequenceGeneratorImpl(ticketRepository, redis);
        svc = service("SVC-0001");
    }

    private static TenantService service(String code) {
        return TenantService.builder().id("svc-001").serviceCode(code).serviceName("Khám tổng quát").build();
    }

    private void dbMax(Integer max) {
        when(ticketRepository.findMaxSequenceNumberByServiceAndWorkDate("svc-001", D)).thenReturn(max);
    }

    private void lua(String dbMaxArg, Long result) {
        when(redis.execute(any(RedisScript.class), eq(List.of(SEQ_KEY)), eq(dbMaxArg), eq(TTL_26H))).thenReturn(result);
    }

    @Test
    @DisplayName("UTCID01 [N] DB đã có tối đa 4, Lua INCR trả 5 → A-005")
    void utcid01_dbMax4LuaTra5() {
        dbMax(4);
        lua("4", 5L);
        GeneratedTicketNumber g = generator.nextTicketNumber(TENANT, svc, D);
        assertEquals(5, g.sequenceNumber());
        assertEquals("A-005", g.ticketCode());
        verify(redis).execute(any(RedisScript.class), eq(List.of(SEQ_KEY)), eq("4"), eq(TTL_26H));
    }

    @Test
    @DisplayName("UTCID02 [N] Vé đầu tiên trong ngày (DB chưa có vé → COALESCE 0, Lua trả 1) → A-001")
    void utcid02_veDauTienTrongNgay() {
        dbMax(0);
        lua("0", 1L);
        GeneratedTicketNumber g = generator.nextTicketNumber(TENANT, svc, D);
        assertEquals(1, g.sequenceNumber());
        assertEquals("A-001", g.ticketCode());
    }

    @Test
    @DisplayName("UTCID03 [N] Khóa Valkey theo ngày: ngày mới dùng khóa riêng có hậu tố ngày → reset về 001")
    void utcid03_ngayMoiDungKhoaRieng() {
        LocalDate next = D.plusDays(1);
        when(ticketRepository.findMaxSequenceNumberByServiceAndWorkDate("svc-001", next)).thenReturn(0);
        String nextKey = ValkeyKeyConstant.ticketSequenceKey(TENANT, "svc-001", next);
        assertNotEquals(SEQ_KEY, nextKey, "Khóa dãy số của hai ngày khác nhau phải khác nhau để reset 00:00");
        when(redis.execute(any(RedisScript.class), eq(List.of(nextKey)), eq("0"), eq(TTL_26H))).thenReturn(1L);
        assertEquals("A-001", generator.nextTicketNumber(TENANT, svc, next).ticketCode());
    }

    @Test
    @DisplayName("UTCID04 [N] Không cấu hình Valkey → dbMax + 1 (sequence MySQL)")
    void utcid04_khongCoValkeyDungMysql() {
        generator = new TenantTicketSequenceGeneratorImpl(ticketRepository, null);
        dbMax(7);
        GeneratedTicketNumber g = generator.nextTicketNumber(TENANT, svc, D);
        assertEquals(8, g.sequenceNumber());
        assertEquals("A-008", g.ticketCode());
    }

    @Test
    @DisplayName("UTCID05 [A] Script Lua ném ngoại lệ (Valkey mất kết nối) → dự phòng dbMax + 1")
    void utcid05_luaLoiDuPhongMysql() {
        dbMax(12);
        when(redis.execute(any(RedisScript.class), anyList(), anyString(), anyString()))
                .thenThrow(new RuntimeException("connection refused"));
        GeneratedTicketNumber g = generator.nextTicketNumber(TENANT, svc, D);
        assertEquals(13, g.sequenceNumber());
        assertEquals("A-013", g.ticketCode());
    }

    @Test
    @DisplayName("UTCID06 [A] Lua trả null → dbMax + 1")
    void utcid06_luaTraNull() {
        dbMax(2);
        lua("2", null);
        assertEquals("A-003", generator.nextTicketNumber(TENANT, svc, D).ticketCode());
    }

    @Test
    @DisplayName("UTCID07 [B] Lua trả 0 (không dương) → dbMax + 1")
    void utcid07_luaTra0() {
        dbMax(2);
        lua("2", 0L);
        assertEquals(3, generator.nextTicketNumber(TENANT, svc, D).sequenceNumber());
    }

    @Test
    @DisplayName("UTCID08 [B] Lua trả 1 (giá trị dương nhỏ nhất) → dùng kết quả Lua")
    void utcid08_luaTra1() {
        dbMax(0);
        lua("0", 1L);
        assertEquals(1, generator.nextTicketNumber(TENANT, svc, D).sequenceNumber());
    }

    @Test
    @DisplayName("UTCID09 [B] Số thứ tự 999 → A-999 (3 chữ số)")
    void utcid09_soThuTu999() {
        dbMax(998);
        lua("998", 999L);
        assertEquals("A-999", generator.nextTicketNumber(TENANT, svc, D).ticketCode());
    }

    @Test
    @DisplayName("UTCID10 [B] Số thứ tự 1000 → A-1000 (mở rộng 4 chữ số)")
    void utcid10_soThuTu1000() {
        dbMax(999);
        lua("999", 1000L);
        assertEquals("A-1000", generator.nextTicketNumber(TENANT, svc, D).ticketCode());
    }

    @Test
    @DisplayName("UTCID11 [N] Mã dịch vụ SVC-0002 → tiền tố B (B-001)")
    void utcid11_maDichVuSvc0002TienToB() {
        svc = service("SVC-0002");
        dbMax(0);
        lua("0", 1L);
        assertEquals("B-001", generator.nextTicketNumber(TENANT, svc, D).ticketCode());
    }

    @Test
    @DisplayName("UTCID12 [B] Mã dịch vụ SVC-0026 → Z; SVC-0027 → AA")
    void utcid12_maDichVu26Va27() {
        dbMax(0);
        lua("0", 1L);
        assertEquals("Z-001", generator.nextTicketNumber(TENANT, service("SVC-0026"), D).ticketCode());
        assertEquals("AA-001", generator.nextTicketNumber(TENANT, service("SVC-0027"), D).ticketCode());
    }

    @Test
    @DisplayName("UTCID13 [A] Mã dịch vụ không có hậu tố số (khamnoi) → chữ cái đầu viết hoa K")
    void utcid13_maDichVuKhongCoHauToSo() {
        dbMax(0);
        lua("0", 1L);
        assertEquals("K-001", generator.nextTicketNumber(TENANT, service("khamnoi"), D).ticketCode());
    }

    @Test
    @DisplayName("UTCID14 [A] Mã dịch vụ null → tiền tố mặc định A")
    void utcid14_maDichVuNull() {
        dbMax(0);
        lua("0", 1L);
        assertEquals("A-001", generator.nextTicketNumber(TENANT, service(null), D).ticketCode());
    }

    @Test
    @DisplayName("UTCID15 [A] Repository trả null cho giá trị lớn nhất (nhánh phòng thủ dbMaxObj = null) → coi như 0, cấp A-001")
    void utcid15_repositoryTraNullCoiNhu0() {
        dbMax(null);
        lua("0", 1L);
        GeneratedTicketNumber g = assertDoesNotThrow(() -> generator.nextTicketNumber(TENANT, svc, D),
                "Nhánh dbMaxObj = null phải dùng 0 nhưng biểu thức ba ngôi Integer/int tự mở hộp giá trị null gây NullPointerException");
        assertEquals("A-001", g.ticketCode());
    }
}
