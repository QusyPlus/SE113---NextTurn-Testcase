package com.nextturn.lab3;

import com.nextturn.dto.queue.ServeTicketRequest;
import com.nextturn.dto.ticket.TicketResponse;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
import com.nextturn.enums.ServiceStatus;
import com.nextturn.enums.StaffRole;
import com.nextturn.enums.TicketCustomerType;
import com.nextturn.enums.TicketStatus;
import com.nextturn.enums.UserRole;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.queue.QueueErrorCode;
import com.nextturn.exception.queue.QueueException;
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
import org.springframework.dao.OptimisticLockingFailureException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U39 – Tiếp nhận khách tại quầy và chuyển giao chuyên viên phục vụ (CALLING → SERVING) (REQ-QC-02).
 * Mã được kiểm thử: com.nextturn.service.queue.impl.TenantQueueCallingServiceImpl#serveTicket (kèm hàm riêng selectSpecialistForServe)
 * (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F07 Gọi số, bảng U39.
 */
@DisplayName("U39 - TenantQueueCallingServiceImpl.serveTicket(ticketId, request, caller)")
class QueueCallingServeUtcTest {

    private static final String TENANT = "pk-alpha";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-11T02:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 11, 9, 0);
    private static final LocalDate D = NOW.toLocalDate();
    private static final LocalTime T = LocalTime.of(9, 0);

    private TenantQueueTicketRepository ticketRepository;
    private TenantStaffRepository staffRepository;
    private TenantTicketAuditLogRepository auditLogRepository;
    private TenantSpecialistDispatchService dispatchService;
    private TenantLobbySseBroadcaster lobbySse;
    private TenantQueueCallingServiceImpl calling;

    private TenantService svc;
    private TenantStaff specA;
    private TenantStaff specB;
    private final AuthenticatedUser caller = new AuthenticatedUser(
            "kc-counter-01", "quay01@pk-alpha.vn", "tenant-alpha", Set.of(UserRole.COUNTER_STAFF));

    @BeforeEach
    void setUp() {
        ticketRepository = mock(TenantQueueTicketRepository.class);
        staffRepository = mock(TenantStaffRepository.class);
        auditLogRepository = mock(TenantTicketAuditLogRepository.class);
        dispatchService = mock(TenantSpecialistDispatchService.class);
        TenantTicketQueryService ticketQueryService = mock(TenantTicketQueryService.class);
        lobbySse = mock(TenantLobbySseBroadcaster.class);
        calling = new TenantQueueCallingServiceImpl(ticketRepository, mock(TenantServiceRepository.class), staffRepository,
                mock(TenantAppointmentRepository.class), new TenantTicketStateMachineImpl(auditLogRepository),
                dispatchService, ticketQueryService, null, lobbySse, null, CLOCK);
        TenantContextHolder.setTenantCode(TENANT);

        svc = TenantService.builder().id("svc-001").serviceCode("KTQ").serviceName("Khám tổng quát")
                .standardDuration(15).status(ServiceStatus.ACTIVE).build();
        specA = TenantStaff.builder().id("spec-A").staffCode("STAFF-002").fullName("BS. Trần Văn An").role(StaffRole.SPECIALIST).build();
        specB = TenantStaff.builder().id("spec-B").staffCode("STAFF-004").fullName("BS. Lê Thị Bình").role(StaffRole.SPECIALIST).build();
        TenantStaff counter = TenantStaff.builder().id("staff-c01").staffCode("STAFF-001").fullName("Nguyễn Thị Hồng").build();
        when(staffRepository.findByKeycloakUserIdAndIsDeletedFalse("kc-counter-01")).thenReturn(Optional.of(counter));
        when(ticketRepository.save(any(TenantQueueTicket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketQueryService.enrichWithQueueMetrics(any(TenantQueueTicket.class))).thenAnswer(inv -> {
            TenantQueueTicket t = inv.getArgument(0);
            return TicketResponse.builder().id(t.getId()).ticketCode(t.getTicketCode()).status(t.getStatus())
                    .providerId(t.getProvider() != null ? t.getProvider().getId() : null)
                    .servedAt(t.getServedAt()).build();
        });
        when(dispatchService.selectOrValidateSpecialist("svc-001", null, D, T)).thenReturn(specA);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    /** Vé A-001 (version 3) đang ở trạng thái cho trước, tải bằng findByIdWithDetails. */
    private TenantQueueTicket ticket(TicketStatus status, TenantStaff preferred) {
        TenantQueueTicket t = TenantQueueTicket.builder().id("tk-001").ticketCode("A-001").sequenceNumber(1).workDate(D)
                .service(svc).customerType(TicketCustomerType.APPOINTMENT).status(status).provider(preferred)
                .issuedAt(NOW.minusMinutes(20)).calledAt(NOW.minusMinutes(1)).version(3).recallCount(0).build();
        when(ticketRepository.findByIdWithDetails("tk-001")).thenReturn(Optional.of(t));
        return t;
    }

    private static ServeTicketRequest req(String providerId, Integer version) {
        return ServeTicketRequest.builder().providerId(providerId).expectedVersion(version).build();
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    @Test
    @DisplayName("UTCID01 [N] Không chỉ định chuyên viên, vé không có chuyên viên ưu tiên → tự phân bổ chuyên viên rảnh nhất, SERVING")
    void utcid01_tuDongPhanBoChuyenVien() {
        TenantQueueTicket t = ticket(TicketStatus.CALLING, null);
        TicketResponse r = calling.serveTicket("tk-001", req(null, 3), caller);
        assertEquals(TicketStatus.SERVING, r.getStatus());
        assertEquals("spec-A", r.getProviderId());
        assertSame(specA, t.getProvider());
        assertEquals(NOW, t.getServedAt(), "served_at phải bằng thời điểm tiếp nhận");
        verify(ticketRepository).flush();
        verify(auditLogRepository).save(any());
        verify(lobbySse).broadcastLobbyEvent(TENANT, "TICKET_SERVING", t);
    }

    @Test
    @DisplayName("UTCID02 [N] Chỉ định chuyên viên spec-B hợp lệ → gán spec-B")
    void utcid02_chiDinhChuyenVienHopLe() {
        when(dispatchService.selectOrValidateSpecialist("svc-001", "spec-B", D, T)).thenReturn(specB);
        TenantQueueTicket t = ticket(TicketStatus.CALLING, null);
        calling.serveTicket("tk-001", req("spec-B", 3), caller);
        assertSame(specB, t.getProvider());
        assertEquals(TicketStatus.SERVING, t.getStatus());
    }

    @Test
    @DisplayName("UTCID03 [A] Chuyên viên được chỉ định không khả dụng → QUEUE_010, không tự chuyển sang người khác")
    void utcid03_chiDinhChuyenVienKhongKhaDung() {
        when(dispatchService.selectOrValidateSpecialist("svc-001", "spec-B", D, T))
                .thenThrow(new QueueException(QueueErrorCode.SPECIALIST_NOT_AVAILABLE));
        TenantQueueTicket t = ticket(TicketStatus.CALLING, null);
        assertError(QueueErrorCode.SPECIALIST_NOT_AVAILABLE, () -> calling.serveTicket("tk-001", req("spec-B", 3), caller));
        assertEquals(TicketStatus.CALLING, t.getStatus());
        verify(dispatchService, never()).selectOrValidateSpecialist(eq("svc-001"), isNull(), any(), any());
        verify(ticketRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID04 [N] Vé hẹn có chuyên viên ưu tiên đang rảnh → giữ chuyên viên ưu tiên")
    void utcid04_chuyenVienUuTienRanh() {
        when(dispatchService.selectOrValidateSpecialist("svc-001", "spec-B", D, T)).thenReturn(specB);
        TenantQueueTicket t = ticket(TicketStatus.CALLING, specB);
        calling.serveTicket("tk-001", req(null, null), caller);
        assertSame(specB, t.getProvider());
        verify(dispatchService, never()).selectOrValidateSpecialist(eq("svc-001"), isNull(), any(), any());
    }

    @Test
    @DisplayName("UTCID05 [N] Chuyên viên ưu tiên đang bận → tự động chuyển sang phân bổ cân bằng tải")
    void utcid05_chuyenVienUuTienBanFallback() {
        when(dispatchService.selectOrValidateSpecialist("svc-001", "spec-B", D, T))
                .thenThrow(new QueueException(QueueErrorCode.SPECIALIST_NOT_AVAILABLE));
        TenantQueueTicket t = ticket(TicketStatus.CALLING, specB);
        calling.serveTicket("tk-001", req(null, 3), caller);
        assertSame(specA, t.getProvider());
        assertEquals(TicketStatus.SERVING, t.getStatus());
    }

    @Test
    @DisplayName("UTCID06 [A] Không còn chuyên viên nào rảnh khi tự phân bổ → QUEUE_010")
    void utcid06_khongConChuyenVienRanh() {
        when(dispatchService.selectOrValidateSpecialist("svc-001", null, D, T))
                .thenThrow(new QueueException(QueueErrorCode.SPECIALIST_NOT_AVAILABLE));
        TenantQueueTicket t = ticket(TicketStatus.CALLING, null);
        assertError(QueueErrorCode.SPECIALIST_NOT_AVAILABLE, () -> calling.serveTicket("tk-001", req(null, 3), caller));
        assertEquals(TicketStatus.CALLING, t.getStatus());
    }

    @Test
    @DisplayName("UTCID07 [A] expectedVersion cũ (2 ≠ 3) → QUEUE_012 (409), không chọn chuyên viên")
    void utcid07_phienBanCu() {
        ticket(TicketStatus.CALLING, null);
        assertError(QueueErrorCode.VERSION_CONFLICT, () -> calling.serveTicket("tk-001", req(null, 2), caller));
        verify(dispatchService, never()).selectOrValidateSpecialist(anyString(), any(), any(), any());
    }

    @Test
    @DisplayName("UTCID08 [N] Request rỗng (null) → bỏ qua kiểm tra version, tự phân bổ")
    void utcid08_requestNull() {
        TenantQueueTicket t = ticket(TicketStatus.CALLING, null);
        calling.serveTicket("tk-001", null, caller);
        assertSame(specA, t.getProvider());
    }

    @Test
    @DisplayName("UTCID09 [A] Vé đang WAITING (chưa được gọi) → TICKET_002")
    void utcid09_veDangWaiting() {
        ticket(TicketStatus.WAITING, null);
        assertError(TicketErrorCode.INVALID_TICKET_STATE, () -> calling.serveTicket("tk-001", req(null, 3), caller));
    }

    @Test
    @DisplayName("UTCID10 [A] Vé đã COMPLETED → TICKET_002")
    void utcid10_veDaHoanTat() {
        ticket(TicketStatus.COMPLETED, null);
        assertError(TicketErrorCode.INVALID_TICKET_STATE, () -> calling.serveTicket("tk-001", req(null, null), caller));
    }

    @Test
    @DisplayName("UTCID11 [A] Mã vé rỗng/khoảng trắng → TICKET_001")
    void utcid11_maVeRong() {
        assertError(TicketErrorCode.TICKET_NOT_FOUND, () -> calling.serveTicket("   ", req(null, null), caller));
        verify(ticketRepository, never()).findByIdWithDetails(anyString());
    }

    @Test
    @DisplayName("UTCID12 [A] Mã vé không tồn tại → TICKET_001 (404)")
    void utcid12_maVeKhongTonTai() {
        when(ticketRepository.findByIdWithDetails("tk-404")).thenReturn(Optional.empty());
        assertError(TicketErrorCode.TICKET_NOT_FOUND, () -> calling.serveTicket("tk-404", req(null, null), caller));
    }

    @Test
    @DisplayName("UTCID13 [A] Xung đột khóa lạc quan khi lưu (thao tác đồng thời) → QUEUE_012")
    void utcid13_xungDotKhiLuu() {
        ticket(TicketStatus.CALLING, null);
        when(ticketRepository.save(any(TenantQueueTicket.class))).thenThrow(new OptimisticLockingFailureException("stale"));
        assertError(QueueErrorCode.VERSION_CONFLICT, () -> calling.serveTicket("tk-001", req(null, 3), caller));
        verify(lobbySse, never()).broadcastLobbyEvent(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("UTCID14 [B] providerId chỉ gồm khoảng trắng → coi như không chỉ định, tự phân bổ")
    void utcid14_providerIdKhoangTrang() {
        TenantQueueTicket t = ticket(TicketStatus.CALLING, null);
        calling.serveTicket("tk-001", req("   ", 3), caller);
        assertSame(specA, t.getProvider());
    }

    @Test
    @DisplayName("UTCID15 [A] Thiếu ngữ cảnh tổ chức → TENANT_008")
    void utcid15_thieuNguCanhToChuc() {
        TenantContextHolder.clear();
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING, () -> calling.serveTicket("tk-001", req(null, 3), caller));
        verify(ticketRepository, never()).findByIdWithDetails(anyString());
    }

    @Test
    @DisplayName("UTCID16 [B] Mã vé có khoảng trắng hai đầu → được cắt, tiếp nhận thành công")
    void utcid16_maVeCoKhoangTrang() {
        TenantQueueTicket t = ticket(TicketStatus.CALLING, null);
        calling.serveTicket("  tk-001  ", req(null, 3), caller);
        assertEquals(TicketStatus.SERVING, t.getStatus());
    }
}
