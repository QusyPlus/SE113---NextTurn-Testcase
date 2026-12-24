package com.nextturn.lab3;

import com.nextturn.dto.queue.TicketTransitionRequest;
import com.nextturn.dto.ticket.TicketResponse;
import com.nextturn.entity.TenantAppointment;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
import com.nextturn.entity.TenantTicketAuditLog;
import com.nextturn.enums.AppointmentStatus;
import com.nextturn.enums.ServiceStatus;
import com.nextturn.enums.TicketCustomerType;
import com.nextturn.enums.TicketStatus;
import com.nextturn.enums.UserRole;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.queue.QueueErrorCode;
import com.nextturn.exception.tenant.TenantErrorCode;
import com.nextturn.exception.ticket.TicketErrorCode;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.infrastructure.security.principal.AuthenticatedUser;
import com.nextturn.repository.appointment.TenantAppointmentRepository;
import com.nextturn.repository.service.TenantServiceRepository;
import com.nextturn.repository.staff.TenantStaffRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.repository.ticket.TenantTicketAuditLogRepository;
import com.nextturn.service.queue.TenantLobbySseBroadcaster;
import com.nextturn.service.queue.TenantSpecialistDispatchService;
import com.nextturn.service.queue.impl.TenantQueueCallingServiceImpl;
import com.nextturn.service.queue.impl.TenantTicketStateMachineImpl;
import com.nextturn.service.ticket.TenantTicketQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U41 – Đánh dấu khách vắng mặt tại quầy (CALLING → NO_SHOW) sau ≥ 3 lần gọi lại hoặc quá 3 phút (REQ-QC-04).
 * Mã được kiểm thử: com.nextturn.service.queue.impl.TenantQueueCallingServiceImpl#markNoShow (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F07 Gọi số, bảng U41.
 */
@DisplayName("U41 - TenantQueueCallingServiceImpl.markNoShow(ticketId, request, caller)")
class QueueCallingNoShowUtcTest {

    private static final String TENANT = "pk-alpha";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-11T02:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 11, 9, 0);
    private static final LocalDate D = NOW.toLocalDate();

    private TenantQueueTicketRepository ticketRepository;
    private TenantAppointmentRepository appointmentRepository;
    private TenantTicketAuditLogRepository auditLogRepository;
    private TenantLobbySseBroadcaster lobbySse;
    private TenantQueueCallingServiceImpl calling;
    private TenantService svc;
    private TenantStaff counterA;
    private TenantStaff counterB;
    private final AuthenticatedUser callerB = new AuthenticatedUser(
            "kc-counter-02", "quay02@pk-alpha.vn", "tenant-alpha", Set.of(UserRole.COUNTER_STAFF));

    @BeforeEach
    void setUp() {
        ticketRepository = mock(TenantQueueTicketRepository.class);
        appointmentRepository = mock(TenantAppointmentRepository.class);
        auditLogRepository = mock(TenantTicketAuditLogRepository.class);
        lobbySse = mock(TenantLobbySseBroadcaster.class);
        TenantStaffRepository staffRepository = mock(TenantStaffRepository.class);
        TenantTicketQueryService ticketQueryService = mock(TenantTicketQueryService.class);
        calling = new TenantQueueCallingServiceImpl(ticketRepository, mock(TenantServiceRepository.class), staffRepository,
                appointmentRepository, new TenantTicketStateMachineImpl(auditLogRepository),
                mock(TenantSpecialistDispatchService.class), ticketQueryService, null, lobbySse, null, CLOCK);
        TenantContextHolder.setTenantCode(TENANT);
        svc = TenantService.builder().id("svc-001").serviceCode("KTQ").serviceName("Khám tổng quát")
                .standardDuration(15).status(ServiceStatus.ACTIVE).build();
        counterA = TenantStaff.builder().id("staff-c01").staffCode("STAFF-001").fullName("Nguyễn Thị Hồng").build();
        counterB = TenantStaff.builder().id("staff-c02").staffCode("STAFF-003").fullName("Lê Văn Quầy").build();
        when(staffRepository.findByKeycloakUserIdAndIsDeletedFalse("kc-counter-02")).thenReturn(Optional.of(counterB));
        when(ticketRepository.save(any(TenantQueueTicket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketQueryService.enrichWithQueueMetrics(any(TenantQueueTicket.class))).thenAnswer(inv -> {
            TenantQueueTicket t = inv.getArgument(0);
            return TicketResponse.builder().id(t.getId()).ticketCode(t.getTicketCode()).status(t.getStatus()).build();
        });
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    /** Vé A-001 (version 4) với số lần gọi lại và thời điểm gọi cho trước. */
    private TenantQueueTicket ticket(TicketStatus status, Integer recalls, LocalDateTime calledAt) {
        TenantQueueTicket t = TenantQueueTicket.builder().id("tk-001").ticketCode("A-001").sequenceNumber(1).workDate(D)
                .service(svc).customerType(TicketCustomerType.WALK_IN).status(status).recallCount(recalls)
                .issuedAt(NOW.minusMinutes(30)).calledAt(calledAt).version(4).build();
        when(ticketRepository.findByIdWithDetails("tk-001")).thenReturn(Optional.of(t));
        return t;
    }

    private static TicketTransitionRequest req(Integer version) {
        return TicketTransitionRequest.builder().expectedVersion(version).build();
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    @Test
    @DisplayName("UTCID01 [N] Đã gọi lại 3 lần (mới gọi 1 phút) → NO_SHOW, completed_at, ghi nhật ký, phát SSE xóa khỏi sảnh")
    void utcid01_goiLai3LanVangMat() {
        TenantQueueTicket t = ticket(TicketStatus.CALLING, 3, NOW.minusMinutes(1));
        TicketResponse r = calling.markNoShow("tk-001", req(4), callerB);
        assertEquals(TicketStatus.NO_SHOW, r.getStatus());
        assertEquals(TicketStatus.NO_SHOW, t.getStatus());
        assertEquals(NOW, t.getCompletedAt());
        ArgumentCaptor<TenantTicketAuditLog> log = ArgumentCaptor.forClass(TenantTicketAuditLog.class);
        verify(auditLogRepository).save(log.capture());
        assertEquals(TicketStatus.CALLING, log.getValue().getPreviousState());
        assertEquals(TicketStatus.NO_SHOW, log.getValue().getNewState());
        verify(lobbySse).broadcastLobbyEvent(TENANT, "TICKET_NO_SHOW", t);
    }

    @Test
    @DisplayName("UTCID02 [B] Chưa gọi lại lần nào nhưng đã chờ đúng 3:00 → cho phép NO_SHOW")
    void utcid02_dungBaPhut() {
        TenantQueueTicket t = ticket(TicketStatus.CALLING, 0, NOW.minusMinutes(3));
        calling.markNoShow("tk-001", req(4), callerB);
        assertEquals(TicketStatus.NO_SHOW, t.getStatus());
    }

    @Test
    @DisplayName("UTCID03 [B] Gọi lại 2 lần, chờ 2:59 → QUEUE_011, vé giữ CALLING")
    void utcid03_haiLanVa259() {
        TenantQueueTicket t = ticket(TicketStatus.CALLING, 2, NOW.minusMinutes(3).plusSeconds(1));
        BaseException ex = assertError(QueueErrorCode.NO_SHOW_PRECONDITION_NOT_MET, () -> calling.markNoShow("tk-001", req(4), callerB));
        assertEquals("Chỉ được đánh dấu vắng mặt (No-show) sau khi đã gọi lại tối thiểu 3 lần hoặc quá 3 phút chờ.", ex.getMessage());
        assertEquals(TicketStatus.CALLING, t.getStatus());
        verify(ticketRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID04 [B] Vừa gọi (0 lần gọi lại, 0 phút) → QUEUE_011")
    void utcid04_vuaGoi() {
        ticket(TicketStatus.CALLING, 0, NOW);
        assertError(QueueErrorCode.NO_SHOW_PRECONDITION_NOT_MET, () -> calling.markNoShow("tk-001", req(4), callerB));
    }

    @Test
    @DisplayName("UTCID05 [B] recall_count null, called_at null → coi là 0 lần / 0 phút → QUEUE_011")
    void utcid05_recallVaCalledAtNull() {
        ticket(TicketStatus.CALLING, null, null);
        assertError(QueueErrorCode.NO_SHOW_PRECONDITION_NOT_MET, () -> calling.markNoShow("tk-001", req(null), callerB));
    }

    @Test
    @DisplayName("UTCID06 [B] Gọi lại 5 lần, called_at null → đủ điều kiện số lần gọi → NO_SHOW")
    void utcid06_namLanCalledAtNull() {
        TenantQueueTicket t = ticket(TicketStatus.CALLING, 5, null);
        calling.markNoShow("tk-001", req(4), callerB);
        assertEquals(TicketStatus.NO_SHOW, t.getStatus());
    }

    @Test
    @DisplayName("UTCID07 [B] called_at ở tương lai (lệch đồng hồ), 0 lần gọi lại → QUEUE_011")
    void utcid07_calledAtTuongLai() {
        ticket(TicketStatus.CALLING, 0, NOW.plusMinutes(10));
        assertError(QueueErrorCode.NO_SHOW_PRECONDITION_NOT_MET, () -> calling.markNoShow("tk-001", req(4), callerB));
    }

    @Test
    @DisplayName("UTCID08 [N] Vé gắn lịch hẹn → lịch hẹn cũng chuyển NO_SHOW và được lưu")
    void utcid08_dongBoLichHen() {
        TenantQueueTicket t = ticket(TicketStatus.CALLING, 3, NOW.minusMinutes(4));
        TenantAppointment appt = TenantAppointment.builder().id("ap-001").appointmentCode("APT-001")
                .customerName("Nguyễn Thị Hồng").customerPhone("0912345678").status(AppointmentStatus.CHECKED_IN).build();
        t.setAppointment(appt);
        calling.markNoShow("tk-001", req(4), callerB);
        assertEquals(AppointmentStatus.NO_SHOW, appt.getStatus());
        verify(appointmentRepository).save(appt);
    }

    @Test
    @DisplayName("UTCID09 [N] Vé vãng lai (không có lịch hẹn) → không cập nhật lịch hẹn")
    void utcid09_khongCoLichHen() {
        ticket(TicketStatus.CALLING, 3, NOW.minusMinutes(1));
        calling.markNoShow("tk-001", req(4), callerB);
        verify(appointmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID10 [N] Vé chưa gắn quầy → gán nhân viên thực hiện (STAFF-003) làm quầy, nhật ký ghi STAFF-003")
    void utcid10_ganNhanVienThucHien() {
        TenantQueueTicket t = ticket(TicketStatus.CALLING, 3, NOW.minusMinutes(1));
        calling.markNoShow("tk-001", req(4), callerB);
        assertSame(counterB, t.getCounterStaff());
        ArgumentCaptor<TenantTicketAuditLog> log = ArgumentCaptor.forClass(TenantTicketAuditLog.class);
        verify(auditLogRepository).save(log.capture());
        assertEquals("STAFF-003", log.getValue().getActorId());
    }

    @Test
    @DisplayName("UTCID11 [N] Vé đã gắn quầy STAFF-001, người khác thao tác → giữ quầy cũ, nhật ký ghi người thao tác")
    void utcid11_giuQuayCu() {
        TenantQueueTicket t = ticket(TicketStatus.CALLING, 3, NOW.minusMinutes(1));
        t.setCounterStaff(counterA);
        calling.markNoShow("tk-001", req(4), callerB);
        assertSame(counterA, t.getCounterStaff());
        ArgumentCaptor<TenantTicketAuditLog> log = ArgumentCaptor.forClass(TenantTicketAuditLog.class);
        verify(auditLogRepository).save(log.capture());
        assertEquals("STAFF-003", log.getValue().getActorId());
    }

    @Test
    @DisplayName("UTCID12 [A] Vé đang WAITING → TICKET_002")
    void utcid12_veDangWaiting() {
        ticket(TicketStatus.WAITING, 3, null);
        assertError(TicketErrorCode.INVALID_TICKET_STATE, () -> calling.markNoShow("tk-001", req(4), callerB));
    }

    @Test
    @DisplayName("UTCID13 [A] Vé đã SERVING → TICKET_002 (không được đánh vắng mặt khi đã phục vụ)")
    void utcid13_veDangServing() {
        ticket(TicketStatus.SERVING, 3, NOW.minusMinutes(5));
        assertError(TicketErrorCode.INVALID_TICKET_STATE, () -> calling.markNoShow("tk-001", req(4), callerB));
    }

    @Test
    @DisplayName("UTCID14 [A] expectedVersion cũ (3 ≠ 4) → QUEUE_012")
    void utcid14_phienBanCu() {
        ticket(TicketStatus.CALLING, 3, NOW.minusMinutes(5));
        assertError(QueueErrorCode.VERSION_CONFLICT, () -> calling.markNoShow("tk-001", req(3), callerB));
        verify(appointmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID15 [A] Mã vé không tồn tại → TICKET_001")
    void utcid15_maVeKhongTonTai() {
        when(ticketRepository.findByIdWithDetails("tk-404")).thenReturn(Optional.empty());
        assertError(TicketErrorCode.TICKET_NOT_FOUND, () -> calling.markNoShow("tk-404", req(null), callerB));
    }

    @Test
    @DisplayName("UTCID16 [A] Thiếu ngữ cảnh tổ chức → TENANT_008")
    void utcid16_thieuNguCanhToChuc() {
        TenantContextHolder.clear();
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING, () -> calling.markNoShow("tk-001", req(4), callerB));
        verify(ticketRepository, never()).findByIdWithDetails(anyString());
    }
}
