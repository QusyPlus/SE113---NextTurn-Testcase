package com.nextturn.lab3;

import com.nextturn.dto.ticket.TicketResponse;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.enums.TicketStatus;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.ticket.impl.TenantTicketQueryServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * U32 – Tính vị trí hàng đợi, số người chờ phía trước, số đang phục vụ và thời gian chờ ước tính (REQ-TICKET-02).
 * Mã được kiểm thử: com.nextturn.service.ticket.impl.TenantTicketQueryServiceImpl#enrichWithQueueMetrics (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F05 Hàng đợi - Vé, bảng U32.
 */
@DisplayName("U32 - TenantTicketQueryServiceImpl.enrichWithQueueMetrics(ticket)")
class TicketQueueMetricsUtcTest {

    private static final LocalDate D = LocalDate.of(2099, 3, 2);
    private static final LocalDateTime ISSUED = LocalDateTime.of(2099, 3, 2, 8, 30, 0);

    private TenantQueueTicketRepository ticketRepository;
    private TenantTicketQueryServiceImpl query;

    @BeforeEach
    void setUp() {
        ticketRepository = mock(TenantQueueTicketRepository.class);
        query = new TenantTicketQueryServiceImpl(ticketRepository, null);
    }

    private static TenantService service(Integer standardDuration) {
        return TenantService.builder().id("svc-001").serviceCode("SVC-0001").serviceName("Khám tổng quát")
                .standardDuration(standardDuration).build();
    }

    private static TenantQueueTicket ticket(TenantService s, TicketStatus status, Integer seq, LocalDateTime issuedAt) {
        return TenantQueueTicket.builder().id("t-005").ticketCode("A-005").sequenceNumber(seq).workDate(D)
                .service(s).status(status).issuedAt(issuedAt).customerPhone("0901234567").build();
    }

    private void serving(String... codes) {
        List<TenantQueueTicket> list = java.util.Arrays.stream(codes)
                .map(c -> TenantQueueTicket.builder().id("x-" + c).ticketCode(c).status(TicketStatus.SERVING).build())
                .toList();
        when(ticketRepository.findActiveServingOrCallingByServiceAndWorkDate("svc-001", D)).thenReturn(list);
    }

    private void ahead(int seq, long count) {
        when(ticketRepository.countWaitingTicketsAhead("svc-001", D, ISSUED, seq)).thenReturn(count);
    }

    @Test
    @DisplayName("UTCID01 [N] Vé WAITING, 2 người phía trước, đang phục vụ A-002, chuẩn 15' → vị trí 3, chờ 30', cảnh báo sắp đến lượt")
    void utcid01_veWaiting2NguoiPhiaTruoc() {
        serving("A-002");
        ahead(5, 2L);
        TicketResponse r = query.enrichWithQueueMetrics(ticket(service(15), TicketStatus.WAITING, 5, ISSUED));
        assertEquals("A-002", r.getCurrentServingNumber());
        assertEquals(2L, r.getPeopleAheadCount());
        assertEquals(3L, r.getQueuePosition());
        assertEquals(30L, r.getEstimatedWaitMinutes());
        assertTrue(r.getApproachingTurnAlert());
        assertEquals("Khám tổng quát", r.getServiceName());
    }

    @Test
    @DisplayName("UTCID02 [B] 3 người phía trước → vị trí 4, chờ 45', chưa cảnh báo")
    void utcid02_3NguoiPhiaTruoc() {
        serving("A-001");
        ahead(5, 3L);
        TicketResponse r = query.enrichWithQueueMetrics(ticket(service(15), TicketStatus.WAITING, 5, ISSUED));
        assertEquals(4L, r.getQueuePosition());
        assertEquals(45L, r.getEstimatedWaitMinutes());
        assertFalse(r.getApproachingTurnAlert());
    }

    @Test
    @DisplayName("UTCID03 [B] Không ai phía trước → vị trí 1, chờ 0'")
    void utcid03_khongAiPhiaTruoc() {
        serving();
        ahead(5, 0L);
        TicketResponse r = query.enrichWithQueueMetrics(ticket(service(15), TicketStatus.WAITING, 5, ISSUED));
        assertEquals(0L, r.getPeopleAheadCount());
        assertEquals(1L, r.getQueuePosition());
        assertEquals(0L, r.getEstimatedWaitMinutes());
        assertNull(r.getCurrentServingNumber());
    }

    @Test
    @DisplayName("UTCID04 [N] Nhiều vé CALLING/SERVING → lấy vé đầu danh sách (mới nhất) làm số đang phục vụ")
    void utcid04_nhieuVeDangPhucVuLayVeDau() {
        serving("A-004", "A-003");
        ahead(5, 0L);
        assertEquals("A-004", query.enrichWithQueueMetrics(ticket(service(15), TicketStatus.WAITING, 5, ISSUED))
                .getCurrentServingNumber());
    }

    @Test
    @DisplayName("UTCID05 [N] Vé CALLING → không đếm người chờ, vị trí 0, chờ 0'")
    void utcid05_veCalling() {
        serving("A-005");
        TicketResponse r = query.enrichWithQueueMetrics(ticket(service(15), TicketStatus.CALLING, 5, ISSUED));
        assertEquals(0L, r.getPeopleAheadCount());
        assertEquals(0L, r.getQueuePosition());
        assertFalse(r.getApproachingTurnAlert());
        verify(ticketRepository, never()).countWaitingTicketsAhead(anyString(), any(), any(), anyInt());
    }

    @Test
    @DisplayName("UTCID06 [A] Vé WAITING nhưng issuedAt = null → không đếm, vị trí 0")
    void utcid06_issuedAtNull() {
        serving();
        TicketResponse r = query.enrichWithQueueMetrics(ticket(service(15), TicketStatus.WAITING, 5, null));
        assertEquals(0L, r.getQueuePosition());
        verify(ticketRepository, never()).countWaitingTicketsAhead(anyString(), any(), any(), anyInt());
    }

    @Test
    @DisplayName("UTCID07 [A] sequenceNumber = null → truyền 0 khi đếm người phía trước")
    void utcid07_sequenceNumberNull() {
        serving();
        ahead(0, 1L);
        TicketResponse r = query.enrichWithQueueMetrics(ticket(service(15), TicketStatus.WAITING, null, ISSUED));
        assertEquals(1L, r.getPeopleAheadCount());
        verify(ticketRepository).countWaitingTicketsAhead("svc-001", D, ISSUED, 0);
    }

    @Test
    @DisplayName("UTCID08 [A] Thời lượng chuẩn null → mặc định 15' (2 người → 30')")
    void utcid08_thoiLuongChuanNull() {
        serving();
        ahead(5, 2L);
        assertEquals(30L, query.enrichWithQueueMetrics(ticket(service(null), TicketStatus.WAITING, 5, ISSUED))
                .getEstimatedWaitMinutes());
    }

    @Test
    @DisplayName("UTCID09 [B] Thời lượng chuẩn = 0 → mặc định 15'")
    void utcid09_thoiLuongChuan0() {
        serving();
        ahead(5, 2L);
        assertEquals(30L, query.enrichWithQueueMetrics(ticket(service(0), TicketStatus.WAITING, 5, ISSUED))
                .getEstimatedWaitMinutes());
    }

    @Test
    @DisplayName("UTCID10 [B] Thời lượng chuẩn = 1 → dùng 1' (2 người → 2')")
    void utcid10_thoiLuongChuan1() {
        serving();
        ahead(5, 2L);
        assertEquals(2L, query.enrichWithQueueMetrics(ticket(service(1), TicketStatus.WAITING, 5, ISSUED))
                .getEstimatedWaitMinutes());
    }

    @Test
    @DisplayName("UTCID11 [A] Vé không gắn dịch vụ → không truy vấn hàng đợi, các chỉ số = 0")
    void utcid11_veKhongGanDichVu() {
        TicketResponse r = query.enrichWithQueueMetrics(ticket(null, TicketStatus.WAITING, 5, ISSUED));
        assertEquals(0L, r.getQueuePosition());
        assertEquals(0L, r.getEstimatedWaitMinutes());
        assertNull(r.getCurrentServingNumber());
        verifyNoInteractions(ticketRepository);
    }

    @Test
    @DisplayName("UTCID12 [A] Vé không có workDate → không truy vấn hàng đợi")
    void utcid12_veKhongCoWorkDate() {
        TenantQueueTicket t = ticket(service(15), TicketStatus.WAITING, 5, ISSUED);
        t.setWorkDate(null);
        assertEquals(0L, query.enrichWithQueueMetrics(t).getQueuePosition());
        verifyNoInteractions(ticketRepository);
    }

    @Test
    @DisplayName("UTCID13 [A] ticket = null → trả null")
    void utcid13_ticketNull() {
        assertNull(query.enrichWithQueueMetrics(null));
        verifyNoInteractions(ticketRepository);
    }
}
