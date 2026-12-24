package com.nextturn.lab3;

import com.nextturn.dto.ticket.TicketResponse;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.enums.TicketStatus;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.ticket.TicketErrorCode;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.ticket.impl.TenantTicketQueryServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U33 – Tra cứu và khôi phục phiếu vé đang hoạt động trong ngày theo số điện thoại (REQ-TICKET-04).
 * Mã được kiểm thử: com.nextturn.service.ticket.impl.TenantTicketQueryServiceImpl#recoverTicketsByPhoneToday (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F05 Hàng đợi - Vé, bảng U33.
 */
@DisplayName("U33 - TenantTicketQueryServiceImpl.recoverTicketsByPhoneToday(customerPhone)")
class TicketRecoverUtcTest {

    private static final String PHONE = "0901234567";
    private static final List<TicketStatus> ACTIVE = List.of(TicketStatus.WAITING, TicketStatus.CALLING, TicketStatus.SERVING);

    private TenantQueueTicketRepository ticketRepository;
    private TenantTicketQueryServiceImpl query;
    private LocalDate today;
    private TenantService svc;

    @BeforeEach
    void setUp() {
        ticketRepository = mock(TenantQueueTicketRepository.class);
        query = new TenantTicketQueryServiceImpl(ticketRepository, null);
        today = LocalDate.now();
        svc = TenantService.builder().id("svc-001").serviceCode("SVC-0001").serviceName("Khám tổng quát").standardDuration(15).build();
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    private TenantQueueTicket ticket(String id, String code, TicketStatus status) {
        return TenantQueueTicket.builder().id(id).ticketCode(code).sequenceNumber(1).workDate(today).service(svc)
                .status(status).customerPhone(PHONE).issuedAt(LocalDateTime.now()).build();
    }

    private void found(List<TenantQueueTicket> list) {
        when(ticketRepository.findActiveByCustomerPhoneAndWorkDate(PHONE, today, ACTIVE)).thenReturn(list);
    }

    @Test
    @DisplayName("UTCID01 [N] SĐT có 1 vé WAITING hôm nay → trả 1 vé kèm vị trí hàng đợi")
    void utcid01_sdtCo1VeWaiting() {
        found(List.of(ticket("t-1", "A-003", TicketStatus.WAITING)));
        when(ticketRepository.countWaitingTicketsAhead(eq("svc-001"), eq(today), any(), eq(1))).thenReturn(2L);
        List<TicketResponse> r = query.recoverTicketsByPhoneToday(PHONE);
        assertEquals(1, r.size());
        assertEquals("A-003", r.get(0).getTicketCode());
        assertEquals(3L, r.get(0).getQueuePosition());
    }

    @Test
    @DisplayName("UTCID02 [N] SĐT có 2 vé (WAITING, SERVING) ở 2 dịch vụ → trả đủ 2 vé, giữ thứ tự")
    void utcid02_sdtCo2Ve() {
        found(List.of(ticket("t-2", "B-001", TicketStatus.SERVING), ticket("t-1", "A-003", TicketStatus.WAITING)));
        List<TicketResponse> r = query.recoverTicketsByPhoneToday(PHONE);
        assertEquals(List.of("B-001", "A-003"), r.stream().map(TicketResponse::getTicketCode).toList());
    }

    @Test
    @DisplayName("UTCID03 [N] Chỉ truy vấn vé trong ngày ở trạng thái WAITING/CALLING/SERVING")
    void utcid03_chiTruyVanVeHoatDongTrongNgay() {
        found(List.of(ticket("t-1", "A-003", TicketStatus.CALLING)));
        query.recoverTicketsByPhoneToday(PHONE);
        verify(ticketRepository).findActiveByCustomerPhoneAndWorkDate(PHONE, today, ACTIVE);
    }

    @Test
    @DisplayName("UTCID04 [B] SĐT có khoảng trắng đầu/cuối → được cắt trước khi truy vấn")
    void utcid04_sdtCoKhoangTrang() {
        found(List.of(ticket("t-1", "A-003", TicketStatus.WAITING)));
        assertEquals(1, query.recoverTicketsByPhoneToday("  " + PHONE + " ").size());
    }

    @Test
    @DisplayName("UTCID05 [A] Không có vé hoạt động hôm nay → TICKET_009 với thông báo theo SRS")
    void utcid05_khongCoVeHoatDong() {
        found(List.of());
        BaseException ex = assertError(TicketErrorCode.NO_ACTIVE_TICKET_TODAY, () -> query.recoverTicketsByPhoneToday(PHONE));
        assertEquals("Không tìm thấy vé hàng đợi nào đang chờ phục vụ với số điện thoại này trong hôm nay.", ex.getMessage());
    }

    @Test
    @DisplayName("UTCID06 [A] Repository trả null → TICKET_009")
    void utcid06_repositoryTraNull() {
        found(null);
        assertError(TicketErrorCode.NO_ACTIVE_TICKET_TODAY, () -> query.recoverTicketsByPhoneToday(PHONE));
    }

    @Test
    @DisplayName("UTCID07 [A] SĐT null → TICKET_009, không truy vấn")
    void utcid07_sdtNull() {
        assertError(TicketErrorCode.NO_ACTIVE_TICKET_TODAY, () -> query.recoverTicketsByPhoneToday(null));
        verify(ticketRepository, never()).findActiveByCustomerPhoneAndWorkDate(anyString(), any(), anyList());
    }

    @Test
    @DisplayName("UTCID08 [B] SĐT rỗng \"\" → TICKET_009")
    void utcid08_sdtRong() {
        assertError(TicketErrorCode.NO_ACTIVE_TICKET_TODAY, () -> query.recoverTicketsByPhoneToday(""));
    }

    @Test
    @DisplayName("UTCID09 [B] SĐT toàn khoảng trắng → TICKET_009, không truy vấn")
    void utcid09_sdtToanKhoangTrang() {
        assertError(TicketErrorCode.NO_ACTIVE_TICKET_TODAY, () -> query.recoverTicketsByPhoneToday("   "));
        verify(ticketRepository, never()).findActiveByCustomerPhoneAndWorkDate(anyString(), any(), anyList());
    }
}
