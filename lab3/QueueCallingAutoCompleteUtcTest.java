package com.nextturn.lab3;

import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.enums.ServiceStatus;
import com.nextturn.enums.TicketCustomerType;
import com.nextturn.enums.TicketStatus;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.tenant.TenantErrorCode;
import com.nextturn.entity.TenantTicketAuditLog;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.repository.appointment.TenantAppointmentRepository;
import com.nextturn.repository.service.TenantServiceRepository;
import com.nextturn.repository.staff.TenantStaffRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.repository.ticket.TenantTicketAuditLogRepository;
import com.nextturn.service.feedback.TenantFeedbackService;
import com.nextturn.service.queue.TenantLobbySseBroadcaster;
import com.nextturn.service.queue.TenantSpecialistDispatchService;
import com.nextturn.service.queue.impl.TenantQueueCallingServiceImpl;
import com.nextturn.service.queue.impl.TenantTicketStateMachineImpl;
import com.nextturn.service.ticket.TenantTicketQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U40 – Tự động hoàn tất vé SERVING quá 1,5 × Tstandard (Auto-complete Safety Net) (REQ-QC-03).
 * Mã được kiểm thử: com.nextturn.service.queue.impl.TenantQueueCallingServiceImpl#autoCompleteOverdueTickets
 * (kèm hàm riêng isOverdueForAutoComplete) (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F07 Gọi số, bảng U40.
 */
@DisplayName("U40 - TenantQueueCallingServiceImpl.autoCompleteOverdueTickets()")
class QueueCallingAutoCompleteUtcTest {

    private static final String TENANT = "pk-alpha";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-11T03:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));
    /** Giờ hệ thống cố định: 11/12/2026 10:00. */
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 11, 10, 0);
    private static final LocalDate D = NOW.toLocalDate();

    private TenantQueueTicketRepository ticketRepository;
    private TenantTicketAuditLogRepository auditLogRepository;
    private TenantLobbySseBroadcaster lobbySse;
    private TenantFeedbackService feedbackService;
    private TenantQueueCallingServiceImpl calling;
    private final List<TenantQueueTicket> serving = new ArrayList<>();
    private int seq = 0;

    @BeforeEach
    void setUp() {
        ticketRepository = mock(TenantQueueTicketRepository.class);
        auditLogRepository = mock(TenantTicketAuditLogRepository.class);
        lobbySse = mock(TenantLobbySseBroadcaster.class);
        feedbackService = mock(TenantFeedbackService.class);
        calling = new TenantQueueCallingServiceImpl(ticketRepository, mock(TenantServiceRepository.class), mock(TenantStaffRepository.class),
                mock(TenantAppointmentRepository.class), new TenantTicketStateMachineImpl(auditLogRepository),
                mock(TenantSpecialistDispatchService.class), mock(TenantTicketQueryService.class), null, lobbySse, null, CLOCK);
        TenantContextHolder.setTenantCode(TENANT);
        when(ticketRepository.findAllServingWithDetails()).thenReturn(serving);
        when(ticketRepository.saveAll(anyList())).thenAnswer(inv -> new ArrayList<>((List<TenantQueueTicket>) inv.getArgument(0)));
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    /** Thêm một vé SERVING thuộc dịch vụ có thời lượng chuẩn {@code standard} phút, bắt đầu phục vụ lúc {@code servedAt}. */
    private TenantQueueTicket servingTicket(Integer standard, LocalDateTime servedAt) {
        seq++;
        TenantService svc = Integer.valueOf(Integer.MIN_VALUE).equals(standard) ? null : TenantService.builder().id("svc-001").serviceCode("KTQ")
                .serviceName("Khám tổng quát").standardDuration(standard).status(ServiceStatus.ACTIVE).build();
        TenantQueueTicket t = TenantQueueTicket.builder().id("tk-00" + seq).ticketCode("A-00" + seq).sequenceNumber(seq)
                .workDate(D).service(svc).customerType(TicketCustomerType.WALK_IN).status(TicketStatus.SERVING)
                .issuedAt(NOW.minusHours(1)).servedAt(servedAt).version(2).build();
        serving.add(t);
        return t;
    }

    @SuppressWarnings("unchecked")
    private List<TenantQueueTicket> savedBatch() {
        ArgumentCaptor<List<TenantQueueTicket>> captor = ArgumentCaptor.forClass(List.class);
        verify(ticketRepository).saveAll(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("UTCID01 [N] Không có vé SERVING → trả về 0, không lưu")
    void utcid01_khongCoVeServing() {
        assertEquals(0, calling.autoCompleteOverdueTickets());
        verify(ticketRepository, never()).saveAll(anyList());
    }

    @Test
    @DisplayName("UTCID02 [B] Repository trả về null → trả về 0")
    void utcid02_repositoryTraVeNull() {
        when(ticketRepository.findAllServingWithDetails()).thenReturn(null);
        assertEquals(0, calling.autoCompleteOverdueTickets());
        verify(ticketRepository, never()).saveAll(anyList());
    }

    @Test
    @DisplayName("UTCID03 [N] Tstandard 20 phút, đã phục vụ 31 phút (> 30) → COMPLETED, auto_completed, completed_at, actual_duration")
    void utcid03_quaNguongHoanTatTuDong() {
        TenantQueueTicket t = servingTicket(20, NOW.minusMinutes(31));
        assertEquals(1, calling.autoCompleteOverdueTickets());
        assertEquals(TicketStatus.COMPLETED, t.getStatus());
        assertTrue(t.getAutoCompleted(), "Cờ auto_completed phải = TRUE");
        assertEquals(NOW, t.getCompletedAt());
        assertEquals(31 * 60, t.getActualDuration(), "actual_duration = completed_at − served_at (giây)");
        ArgumentCaptor<TenantTicketAuditLog> log = ArgumentCaptor.forClass(TenantTicketAuditLog.class);
        verify(auditLogRepository).save(log.capture());
        assertEquals("SYSTEM_AUTO_COMPLETE", log.getValue().getActorId());
        assertEquals(TicketStatus.SERVING, log.getValue().getPreviousState());
        assertEquals(TicketStatus.COMPLETED, log.getValue().getNewState());
        verify(lobbySse).broadcastLobbyEvent(TENANT, "TICKET_AUTO_COMPLETED", t);
    }

    @Test
    @DisplayName("UTCID04 [B] Tstandard 20 phút, đúng 30:00 (= 1,5 × T) → hoàn tất")
    void utcid04_dungNguong() {
        TenantQueueTicket t = servingTicket(20, NOW.minusMinutes(30));
        assertEquals(1, calling.autoCompleteOverdueTickets());
        assertEquals(TicketStatus.COMPLETED, t.getStatus());
    }

    @Test
    @DisplayName("UTCID05 [B] Tstandard 20 phút, mới 29:59 → chưa hoàn tất")
    void utcid05_duoiNguongMotGiay() {
        TenantQueueTicket t = servingTicket(20, NOW.minusMinutes(30).plusSeconds(1));
        assertEquals(0, calling.autoCompleteOverdueTickets());
        assertEquals(TicketStatus.SERVING, t.getStatus());
        verify(ticketRepository, never()).saveAll(anyList());
    }

    @Test
    @DisplayName("UTCID06 [B] Tstandard null → mặc định 15 phút; 22:30 (= 22,5 phút) → hoàn tất")
    void utcid06_tstandardNullMacDinh15() {
        TenantQueueTicket t = servingTicket(null, NOW.minusMinutes(22).minusSeconds(30));
        assertEquals(1, calling.autoCompleteOverdueTickets());
        assertEquals(TicketStatus.COMPLETED, t.getStatus());
    }

    @Test
    @DisplayName("UTCID07 [B] Tstandard 15 phút, 22:29 → chưa hoàn tất")
    void utcid07_tstandard15DuoiNguong() {
        TenantQueueTicket t = servingTicket(15, NOW.minusMinutes(22).minusSeconds(29));
        assertEquals(0, calling.autoCompleteOverdueTickets());
        assertEquals(TicketStatus.SERVING, t.getStatus());
    }

    @Test
    @DisplayName("UTCID08 [B] Tstandard = 0 (không hợp lệ) → dùng mặc định 15 phút; 10 phút chưa quá hạn")
    void utcid08_tstandardBangKhong() {
        TenantQueueTicket t = servingTicket(0, NOW.minusMinutes(10));
        assertEquals(0, calling.autoCompleteOverdueTickets());
        assertEquals(TicketStatus.SERVING, t.getStatus(), "Tstandard = 0 không được khiến vé bị hoàn tất ngay lập tức");
    }

    @Test
    @DisplayName("UTCID09 [N] Vé SERVING thiếu served_at → bỏ qua")
    void utcid09_thieuServedAt() {
        TenantQueueTicket t = servingTicket(15, null);
        assertEquals(0, calling.autoCompleteOverdueTickets());
        assertEquals(TicketStatus.SERVING, t.getStatus());
    }

    @Test
    @DisplayName("UTCID10 [B] served_at nằm ở tương lai (lệch đồng hồ) → bỏ qua")
    void utcid10_servedAtTuongLai() {
        TenantQueueTicket t = servingTicket(15, NOW.plusMinutes(1));
        assertEquals(0, calling.autoCompleteOverdueTickets());
        assertEquals(TicketStatus.SERVING, t.getStatus());
    }

    @Test
    @DisplayName("UTCID11 [N] 3 vé: 2 quá hạn, 1 chưa → chỉ hoàn tất và lưu 2 vé, trả về 2")
    void utcid11_honHopVeQuaHanVaChuaQuaHan() {
        TenantQueueTicket a = servingTicket(15, NOW.minusMinutes(40));
        TenantQueueTicket b = servingTicket(15, NOW.minusMinutes(5));
        TenantQueueTicket c = servingTicket(30, NOW.minusMinutes(46));
        assertEquals(2, calling.autoCompleteOverdueTickets());
        assertEquals(List.of(a, c), savedBatch());
        assertEquals(TicketStatus.SERVING, b.getStatus());
        verify(auditLogRepository, times(2)).save(any());
        verify(lobbySse, never()).broadcastLobbyEvent(anyString(), anyString(), eq(b));
    }

    @Test
    @DisplayName("UTCID12 [N] Có dịch vụ khảo sát → chuẩn bị token phản hồi và gửi khảo sát cho vé tự hoàn tất")
    void utcid12_guiKhaoSatSauHoanTat() {
        calling.setFeedbackService(feedbackService);
        TenantQueueTicket t = servingTicket(15, NOW.minusMinutes(25));
        assertEquals(1, calling.autoCompleteOverdueTickets());
        verify(feedbackService).prepareFeedbackToken(t, NOW);
        verify(feedbackService).dispatchFeedbackSurvey(TENANT, t);
    }

    @Test
    @DisplayName("UTCID13 [A] Thiếu ngữ cảnh tổ chức → TENANT_008, không quét vé")
    void utcid13_thieuNguCanhToChuc() {
        TenantContextHolder.clear();
        BaseException ex = assertThrows(BaseException.class, () -> calling.autoCompleteOverdueTickets());
        assertEquals(TenantErrorCode.TENANT_CONTEXT_MISSING.code(), ex.getCode());
        verify(ticketRepository, never()).findAllServingWithDetails();
    }

    @Test
    @DisplayName("UTCID14 [B] Vé không gắn dịch vụ → dùng mặc định 15 phút; 23 phút → hoàn tất")
    void utcid14_veKhongGanDichVu() {
        TenantQueueTicket t = servingTicket(Integer.MIN_VALUE, NOW.minusMinutes(23));
        assertEquals(1, calling.autoCompleteOverdueTickets());
        assertEquals(TicketStatus.COMPLETED, t.getStatus());
    }
}
