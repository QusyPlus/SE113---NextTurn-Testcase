package com.nextturn.lab3;

import com.nextturn.dto.queue.CallNextTicketRequest;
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
import com.nextturn.exception.counter.CounterErrorCode;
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
import com.nextturn.service.ticket.TenantTicketSseBroadcaster;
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
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U38 – Nhân viên quầy bấm gọi số tiếp theo theo điểm ưu tiên động (REQ-QC-01).
 * Mã được kiểm thử: com.nextturn.service.queue.impl.TenantQueueCallingServiceImpl#callNextTicket (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F07 Gọi số, bảng U38.
 */
@DisplayName("U38 - TenantQueueCallingServiceImpl.callNextTicket(request, caller)")
class QueueCallingCallNextUtcTest {

    private static final String TENANT = "pk-alpha";
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    /** Giờ hệ thống cố định: 11/12/2026 09:00 (giờ Việt Nam). */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-11T02:00:00Z"), ZONE);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 11, 9, 0);
    private static final LocalDate D = NOW.toLocalDate();

    private TenantQueueTicketRepository ticketRepository;
    private TenantServiceRepository serviceRepository;
    private TenantStaffRepository staffRepository;
    private TenantTicketAuditLogRepository auditLogRepository;
    private TenantSpecialistDispatchService dispatchService;
    private TenantTicketQueryService ticketQueryService;
    private TenantTicketSseBroadcaster ticketSse;
    private TenantLobbySseBroadcaster lobbySse;
    private TenantQueueCallingServiceImpl calling;

    private TenantService svc;
    private TenantStaff counter;
    private final AuthenticatedUser caller = new AuthenticatedUser(
            "kc-counter-01", "quay01@pk-alpha.vn", "tenant-alpha", Set.of(UserRole.COUNTER_STAFF));

    @BeforeEach
    void setUp() {
        ticketRepository = mock(TenantQueueTicketRepository.class);
        serviceRepository = mock(TenantServiceRepository.class);
        staffRepository = mock(TenantStaffRepository.class);
        auditLogRepository = mock(TenantTicketAuditLogRepository.class);
        dispatchService = mock(TenantSpecialistDispatchService.class);
        ticketQueryService = mock(TenantTicketQueryService.class);
        ticketSse = mock(TenantTicketSseBroadcaster.class);
        lobbySse = mock(TenantLobbySseBroadcaster.class);
        calling = new TenantQueueCallingServiceImpl(ticketRepository, serviceRepository, staffRepository,
                mock(TenantAppointmentRepository.class), new TenantTicketStateMachineImpl(auditLogRepository),
                dispatchService, ticketQueryService, ticketSse, lobbySse, null, CLOCK);
        TenantContextHolder.setTenantCode(TENANT);

        svc = TenantService.builder().id("svc-001").serviceCode("KTQ").serviceName("Khám tổng quát")
                .standardDuration(15).status(ServiceStatus.ACTIVE).isDeleted(false).build();
        counter = TenantStaff.builder().id("staff-c01").staffCode("STAFF-001").fullName("Nguyễn Thị Hồng")
                .email("quay01@pk-alpha.vn").keycloakUserId("kc-counter-01").role(StaffRole.COUNTER).build();
        when(serviceRepository.findByIdAndIsDeletedFalse("svc-001")).thenReturn(Optional.of(svc));
        when(staffRepository.findByKeycloakUserIdAndIsDeletedFalse("kc-counter-01")).thenReturn(Optional.of(counter));
        when(ticketRepository.save(any(TenantQueueTicket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketQueryService.enrichWithQueueMetrics(any(TenantQueueTicket.class))).thenAnswer(inv -> {
            TenantQueueTicket t = inv.getArgument(0);
            return TicketResponse.builder().id(t.getId()).ticketCode(t.getTicketCode()).status(t.getStatus())
                    .counterLabel(t.getCounterLabel()).customerType(t.getCustomerType())
                    .counterStaffId(t.getCounterStaff() != null ? t.getCounterStaff().getId() : null)
                    .calledAt(t.getCalledAt()).build();
        });
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    /** Vé A-001 đang chờ (WAITING) được truy vấn FOR UPDATE SKIP LOCKED trả về là vé ưu tiên cao nhất. */
    private TenantQueueTicket nextWaiting(TicketStatus status) {
        TenantQueueTicket t = TenantQueueTicket.builder().id("tk-001").ticketCode("A-001").sequenceNumber(1)
                .workDate(D).service(svc).customerType(TicketCustomerType.APPOINTMENT).status(status)
                .issuedAt(NOW.minusMinutes(12)).version(0).recallCount(0).build();
        when(ticketRepository.findNextPriorityWaitingTicketForUpdate("svc-001", D, NOW)).thenReturn(Optional.of(t));
        when(ticketRepository.findByIdWithDetails("tk-001")).thenReturn(Optional.of(t));
        return t;
    }

    private static CallNextTicketRequest req(String serviceId, String counterStaffId, String label) {
        return CallNextTicketRequest.builder().serviceId(serviceId).counterStaffId(counterStaffId).counterLabel(label).build();
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    @Test
    @DisplayName("UTCID01 [N] Gọi số thành công: vé WAITING → CALLING, gán quầy, called_at, nhãn quầy, ghi nhật ký và phát SSE")
    void utcid01_goiSoThanhCongDayDu() {
        TenantQueueTicket t = nextWaiting(TicketStatus.WAITING);
        TicketResponse r = calling.callNextTicket(req("svc-001", null, "  Quầy 01  "), caller);
        assertEquals(TicketStatus.CALLING, r.getStatus());
        assertEquals("A-001", r.getTicketCode());
        assertEquals(TicketStatus.CALLING, t.getStatus());
        assertSame(counter, t.getCounterStaff(), "Vé phải được gán cho nhân viên quầy đang gọi");
        assertEquals(NOW, t.getCalledAt(), "called_at phải bằng thời điểm gọi");
        assertEquals("Quầy 01", t.getCounterLabel(), "Nhãn quầy phải được cắt khoảng trắng");
        verify(ticketRepository).save(t);
        verify(ticketRepository).flush();
        verify(auditLogRepository).save(any());
        verify(dispatchService).assertSpecialistCapacityAvailable(svc, D, LocalTime.of(9, 0));
        verify(lobbySse).broadcastLobbyEvent(TENANT, "TICKET_CALLED", t);
        verify(ticketSse).broadcastQueueUpdate(TENANT, "svc-001", D, "TICKET_CALLED");
    }

    @Test
    @DisplayName("UTCID02 [N] Không gửi nhãn quầy (null) → vẫn gọi số, nhãn quầy giữ nguyên")
    void utcid02_khongGuiNhanQuay() {
        TenantQueueTicket t = nextWaiting(TicketStatus.WAITING);
        calling.callNextTicket(req("svc-001", null, null), caller);
        assertEquals(TicketStatus.CALLING, t.getStatus());
        assertNull(t.getCounterLabel());
    }

    @Test
    @DisplayName("UTCID03 [B] Nhãn quầy chỉ gồm khoảng trắng → bỏ qua, không ghi đè")
    void utcid03_nhanQuayToanKhoangTrang() {
        TenantQueueTicket t = nextWaiting(TicketStatus.WAITING);
        t.setCounterLabel("Quầy cũ");
        calling.callNextTicket(req("svc-001", null, "   "), caller);
        assertEquals("Quầy cũ", t.getCounterLabel());
    }

    @Test
    @DisplayName("UTCID04 [A] Thiếu ngữ cảnh tổ chức → TENANT_008, không truy vấn dữ liệu")
    void utcid04_thieuNguCanhToChuc() {
        TenantContextHolder.clear();
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING, () -> calling.callNextTicket(req("svc-001", null, null), caller));
        verify(serviceRepository, never()).findByIdAndIsDeletedFalse(anyString());
    }

    @Test
    @DisplayName("UTCID05 [A] Dịch vụ không tồn tại → TICKET_010")
    void utcid05_dichVuKhongTonTai() {
        assertError(TicketErrorCode.SERVICE_UNAVAILABLE_FOR_TICKET,
                () -> calling.callNextTicket(req("svc-404", null, null), caller));
        verify(ticketRepository, never()).findNextPriorityWaitingTicketForUpdate(anyString(), any(), any());
    }

    @Test
    @DisplayName("UTCID06 [A] Dịch vụ đang tạm ngưng (INACTIVE) → TICKET_010")
    void utcid06_dichVuTamNgung() {
        svc.setStatus(ServiceStatus.INACTIVE);
        assertError(TicketErrorCode.SERVICE_UNAVAILABLE_FOR_TICKET,
                () -> calling.callNextTicket(req("svc-001", null, null), caller));
        verify(ticketRepository, never()).findNextPriorityWaitingTicketForUpdate(anyString(), any(), any());
    }

    @Test
    @DisplayName("UTCID07 [A] Quầy đang có vé CALLING chưa xử lý → COUNTER_007 (409), không bốc vé mới")
    void utcid07_quayDangBan() {
        nextWaiting(TicketStatus.WAITING);
        when(ticketRepository.existsByCounterStaffIdAndWorkDateAndStatus("staff-c01", D, TicketStatus.CALLING)).thenReturn(true);
        BaseException ex = assertError(CounterErrorCode.COUNTER_HAS_ACTIVE_CALL,
                () -> calling.callNextTicket(req("svc-001", null, null), caller));
        assertEquals("Quầy đang có lượt giao dịch chưa hoàn tất. Vui lòng xử lý xong lượt hiện tại trước khi gọi số kế tiếp.", ex.getMessage());
        verify(ticketRepository, never()).findNextPriorityWaitingTicketForUpdate(anyString(), any(), any());
        verify(ticketRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID08 [A] Toàn bộ chuyên viên đang bận → QUEUE_009 (409), không bốc vé")
    void utcid08_chuyenVienBanHet() {
        nextWaiting(TicketStatus.WAITING);
        doThrow(new QueueException(QueueErrorCode.NO_AVAILABLE_SPECIALIST,
                String.format(QueueErrorCode.NO_AVAILABLE_SPECIALIST.message(), "Khám tổng quát")))
                .when(dispatchService).assertSpecialistCapacityAvailable(svc, D, LocalTime.of(9, 0));
        BaseException ex = assertError(QueueErrorCode.NO_AVAILABLE_SPECIALIST,
                () -> calling.callNextTicket(req("svc-001", null, null), caller));
        assertTrue(ex.getMessage().contains("Khám tổng quát"));
        verify(ticketRepository, never()).findNextPriorityWaitingTicketForUpdate(anyString(), any(), any());
    }

    @Test
    @DisplayName("UTCID09 [A] Hàng đợi trống → QUEUE_008 \"Hàng đợi hiện đang trống...\"")
    void utcid09_hangDoiTrong() {
        when(ticketRepository.findNextPriorityWaitingTicketForUpdate("svc-001", D, NOW)).thenReturn(Optional.empty());
        BaseException ex = assertError(QueueErrorCode.QUEUE_EMPTY,
                () -> calling.callNextTicket(req("svc-001", null, null), caller));
        assertEquals("Hàng đợi hiện đang trống, không có khách chờ gọi số.", ex.getMessage());
        verify(lobbySse, never()).broadcastLobbyEvent(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("UTCID10 [A] Xung đột khóa lạc quan khi lưu → QUEUE_012, không phát SSE")
    void utcid10_xungDotKhoaLacQuan() {
        nextWaiting(TicketStatus.WAITING);
        when(ticketRepository.save(any(TenantQueueTicket.class))).thenThrow(new OptimisticLockingFailureException("stale"));
        assertError(QueueErrorCode.VERSION_CONFLICT, () -> calling.callNextTicket(req("svc-001", null, null), caller));
        verify(lobbySse, never()).broadcastLobbyEvent(anyString(), anyString(), any());
        verify(auditLogRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID11 [N] counterStaffId chỉ định rõ → dùng nhân viên đó để kiểm tra quầy bận và gán vé")
    void utcid11_chiDinhCounterStaffId() {
        TenantStaff other = TenantStaff.builder().id("staff-c02").staffCode("STAFF-003").fullName("Lê Văn Quầy").build();
        when(staffRepository.findByIdAndIsDeletedFalse("staff-c02")).thenReturn(Optional.of(other));
        TenantQueueTicket t = nextWaiting(TicketStatus.WAITING);
        calling.callNextTicket(req("svc-001", " staff-c02 ", null), caller);
        assertSame(other, t.getCounterStaff());
        verify(ticketRepository).existsByCounterStaffIdAndWorkDateAndStatus("staff-c02", D, TicketStatus.CALLING);
        verify(staffRepository, never()).findByKeycloakUserIdAndIsDeletedFalse(anyString());
    }

    @Test
    @DisplayName("UTCID12 [N] Không khớp keycloak sub → tìm nhân viên quầy theo email")
    void utcid12_timNhanVienTheoEmail() {
        when(staffRepository.findByKeycloakUserIdAndIsDeletedFalse("kc-counter-01")).thenReturn(Optional.empty());
        when(staffRepository.findByEmailAndIsDeletedFalse("quay01@pk-alpha.vn")).thenReturn(Optional.of(counter));
        TenantQueueTicket t = nextWaiting(TicketStatus.WAITING);
        calling.callNextTicket(req("svc-001", null, null), caller);
        assertSame(counter, t.getCounterStaff());
        verify(ticketRepository).existsByCounterStaffIdAndWorkDateAndStatus("staff-c01", D, TicketStatus.CALLING);
    }

    @Test
    @DisplayName("UTCID13 [A] counterStaffId không tồn tại → phải từ chối, không gọi số với quầy rỗng")
    void utcid13_counterStaffIdKhongTonTai() {
        when(staffRepository.findByIdAndIsDeletedFalse("staff-ma")).thenReturn(Optional.empty());
        TenantQueueTicket t = nextWaiting(TicketStatus.WAITING);
        assertThrows(BaseException.class, () -> calling.callNextTicket(req("svc-001", "staff-ma", null), caller),
                "Mã nhân viên quầy không tồn tại nhưng hệ thống vẫn gọi số (vé CALLING không gắn quầy, bỏ qua kiểm tra quầy bận)");
        assertEquals(TicketStatus.WAITING, t.getStatus(), "Vé không được chuyển sang CALLING khi không xác định được quầy");
    }

    @Test
    @DisplayName("UTCID14 [B] serviceId có khoảng trắng hai đầu → được cắt trước khi tra cứu")
    void utcid14_serviceIdCoKhoangTrang() {
        TenantQueueTicket t = nextWaiting(TicketStatus.WAITING);
        calling.callNextTicket(req("  svc-001  ", null, null), caller);
        assertEquals(TicketStatus.CALLING, t.getStatus());
        verify(serviceRepository).findByIdAndIsDeletedFalse("svc-001");
    }

    @Test
    @DisplayName("UTCID15 [A] Vé được bốc không còn ở trạng thái WAITING → TICKET_002")
    void utcid15_veKhongConWaiting() {
        nextWaiting(TicketStatus.SERVING);
        assertError(TicketErrorCode.INVALID_TICKET_STATE, () -> calling.callNextTicket(req("svc-001", null, null), caller));
        verify(ticketRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID16 [N] Mã tổ chức viết hoa → chuẩn hóa chữ thường khi phát SSE; truy vấn theo ngày và giờ hiện tại")
    void utcid16_chuanHoaMaToChuc() {
        TenantContextHolder.setTenantCode(" PK-Alpha ");
        TenantQueueTicket t = nextWaiting(TicketStatus.WAITING);
        calling.callNextTicket(req("svc-001", null, "Quầy 02"), caller);
        verify(ticketRepository).findNextPriorityWaitingTicketForUpdate("svc-001", D, NOW);
        verify(lobbySse).broadcastLobbyEvent(eq("pk-alpha"), eq("TICKET_CALLED"), eq(t));
    }
}
