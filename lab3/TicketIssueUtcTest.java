package com.nextturn.lab3;

import com.nextturn.constant.ValkeyKeyConstant;
import com.nextturn.dto.ticket.IssueTicketRequest;
import com.nextturn.dto.ticket.TicketResponse;
import com.nextturn.entity.TenantAppointment;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantReceptionPoint;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
import com.nextturn.entity.TenantTicketAuditLog;
import com.nextturn.entity.TenantTimeSlot;
import com.nextturn.enums.AppointmentStatus;
import com.nextturn.enums.ServiceStatus;
import com.nextturn.enums.StaffRole;
import com.nextturn.enums.StaffStatus;
import com.nextturn.enums.TicketCustomerType;
import com.nextturn.enums.TicketStatus;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.checkin.CheckInErrorCode;
import com.nextturn.exception.ticket.TicketErrorCode;
import com.nextturn.exception.ticket.TicketException;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.repository.appointment.TenantAppointmentRepository;
import com.nextturn.repository.calendar.TenantShiftRepository;
import com.nextturn.repository.staff.TenantStaffServiceRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.repository.ticket.TenantTicketAuditLogRepository;
import com.nextturn.service.checkin.TenantReceptionQrTokenService;
import com.nextturn.service.tenant.TenantCacheService;
import com.nextturn.service.ticket.TenantTicketQueryService;
import com.nextturn.service.ticket.TenantTicketSequenceGenerator;
import com.nextturn.service.ticket.TenantTicketSequenceGenerator.GeneratedTicketNumber;
import com.nextturn.service.ticket.TenantTicketSseBroadcaster;
import com.nextturn.service.ticket.TenantTicketValidator;
import com.nextturn.service.ticket.impl.TenantTicketServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * U30 – Cấp phát phiếu số thứ tự điện tử (vãng lai / cuộc hẹn) dưới khóa phân tán (REQ-TICKET-01).
 * Mã được kiểm thử: com.nextturn.service.ticket.impl.TenantTicketServiceImpl#issueTicket (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F05 Hàng đợi - Vé, bảng U30.
 */
@DisplayName("U30 - TenantTicketServiceImpl.issueTicket(request)")
class TicketIssueUtcTest {

    private static final String TENANT = "pk-alpha";
    private static final String PHONE = "0901234567";
    private static final String OWNER = "lock-owner-01";

    private TenantQueueTicketRepository ticketRepository;
    private TenantTicketAuditLogRepository auditLogRepository;
    private TenantAppointmentRepository appointmentRepository;
    private TenantTicketSequenceGenerator sequenceGenerator;
    private TenantTicketValidator validator;
    private TenantTicketQueryService queryService;
    private TenantTicketSseBroadcaster sseBroadcaster;
    private TenantCacheService cacheService;
    private TenantReceptionQrTokenService qrTokenService;
    private TenantShiftRepository shiftRepository;
    private TenantStaffServiceRepository staffServiceRepository;
    private TenantTicketServiceImpl service;
    private TenantService svc;
    private LocalDate today;

    @BeforeEach
    void setUp() {
        ticketRepository = mock(TenantQueueTicketRepository.class);
        auditLogRepository = mock(TenantTicketAuditLogRepository.class);
        appointmentRepository = mock(TenantAppointmentRepository.class);
        sequenceGenerator = mock(TenantTicketSequenceGenerator.class);
        validator = mock(TenantTicketValidator.class);
        queryService = mock(TenantTicketQueryService.class);
        sseBroadcaster = mock(TenantTicketSseBroadcaster.class);
        cacheService = mock(TenantCacheService.class);
        qrTokenService = mock(TenantReceptionQrTokenService.class);
        shiftRepository = mock(TenantShiftRepository.class);
        staffServiceRepository = mock(TenantStaffServiceRepository.class);
        service = new TenantTicketServiceImpl(ticketRepository, auditLogRepository, appointmentRepository,
                sequenceGenerator, validator, queryService, sseBroadcaster, cacheService, qrTokenService, null);
        service.setShiftRepository(shiftRepository);
        service.setStaffServiceRepository(staffServiceRepository);
        TenantContextHolder.setTenantCode(TENANT);
        today = LocalDate.now();

        svc = TenantService.builder().id("svc-001").serviceCode("SVC-0001").serviceName("Khám tổng quát")
                .standardDuration(15).status(ServiceStatus.ACTIVE).isDeleted(false).build();
        when(validator.validateActiveService("svc-001")).thenReturn(svc);
        when(sequenceGenerator.acquireTicketLock(eq(TENANT), eq("svc-001"), any(LocalDate.class))).thenReturn(OWNER);
        when(sequenceGenerator.nextTicketNumber(eq(TENANT), eq(svc), any(LocalDate.class)))
                .thenReturn(new GeneratedTicketNumber(1, "A-001"));
        when(ticketRepository.save(any(TenantQueueTicket.class))).thenAnswer(inv -> inv.getArgument(0));
        when(ticketRepository.findByIdWithDetails(anyString())).thenReturn(Optional.empty());
        when(ticketRepository.findByAppointmentIdWithDetails(anyString())).thenReturn(Optional.empty());
        when(queryService.enrichWithQueueMetrics(any(TenantQueueTicket.class)))
                .thenAnswer(inv -> TicketResponse.fromEntity(inv.getArgument(0), null, 0, 1, 0));
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    private IssueTicketRequest walkIn(String serviceId, String phone, String name, String receptionToken) {
        return IssueTicketRequest.builder().serviceId(serviceId).customerPhone(phone)
                .customerName(name).receptionQrToken(receptionToken).build();
    }

    /** Cuộc hẹn APT-001 của "Nguyễn Thị Hồng" cho dịch vụ svc, đã được validator chấp nhận. */
    private TenantAppointment appointment(AppointmentStatus status, TenantService s) {
        TenantTimeSlot slot = TenantTimeSlot.builder().id("slot-001").service(s).workDate(today)
                .slotStart(LocalTime.of(9, 0)).slotEnd(LocalTime.of(9, 30)).build();
        return TenantAppointment.builder().id("apt-001").appointmentCode("APT-001").service(s).slot(slot)
                .customerName("Nguyễn Thị Hồng").customerPhone("0912345678").qrToken("qr-apt-001").status(status).build();
    }

    private TenantReceptionPoint point(TenantService scoped) {
        return TenantReceptionPoint.builder().id("rp-001").pointCode("REC-01").pointName("Quầy tiếp đón sảnh A")
                .service(scoped).build();
    }

    private TenantQueueTicket savedTicket() {
        ArgumentCaptor<TenantQueueTicket> cap = ArgumentCaptor.forClass(TenantQueueTicket.class);
        verify(ticketRepository).save(cap.capture());
        return cap.getValue();
    }

    @Test
    @DisplayName("UTCID01 [N] Khách vãng lai hợp lệ, không quét QR điểm tiếp đón → vé A-001 WAITING")
    void utcid01_khachVangLaiHopLeKhongQuetQr() {
        TicketResponse r = service.issueTicket(walkIn("svc-001", PHONE, "Nguyễn Văn An", null));
        assertEquals("A-001", r.getTicketCode());
        assertEquals(1, r.getSequenceNumber());
        assertEquals(TicketStatus.WAITING, r.getStatus());
        assertEquals(TicketCustomerType.WALK_IN, r.getCustomerType());
        assertEquals(PHONE, r.getCustomerPhone());
        assertEquals(today, r.getWorkDate());
        TenantQueueTicket t = savedTicket();
        assertNull(t.getAppointment());
        assertNull(t.getReceptionPoint());
        assertEquals(0, t.getRecallCount());
        assertNotNull(t.getIssuedAt());
        verify(validator).validateTenantDailyTicketQuota(TENANT, today);
        verify(validator, times(2)).validateWalkInEligibility(svc, PHONE, today);
        verify(sequenceGenerator).releaseTicketLock(TENANT, "svc-001", today, OWNER);
        verifyNoInteractions(qrTokenService);
    }

    @Test
    @DisplayName("UTCID02 [N] Ghi nhật ký kiểm toán WAITING→WAITING với actor là SĐT khách")
    void utcid02_ghiNhatKyKiemToanVoiActorLaSdt() {
        service.issueTicket(walkIn("svc-001", PHONE, null, null));
        ArgumentCaptor<TenantTicketAuditLog> cap = ArgumentCaptor.forClass(TenantTicketAuditLog.class);
        verify(auditLogRepository).save(cap.capture());
        assertEquals(PHONE, cap.getValue().getActorId());
        assertEquals(TicketStatus.WAITING, cap.getValue().getPreviousState());
        assertEquals(TicketStatus.WAITING, cap.getValue().getNewState());
    }

    @Test
    @DisplayName("UTCID03 [N] Sau khi cấp vé: phát SSE TICKET_ISSUED và làm mới bộ đếm vé trong ngày (TTL 60s)")
    void utcid03_phatSseVaLamMoiBoDemVe() {
        when(ticketRepository.countByWorkDate(today)).thenReturn(7L);
        service.issueTicket(walkIn("svc-001", PHONE, null, null));
        verify(sseBroadcaster).broadcastQueueUpdate(TENANT, "svc-001", today, "TICKET_ISSUED");
        verify(cacheService).setCachedCount(ValkeyKeyConstant.tenantTodayTicketsKey(TENANT), 7L, Duration.ofSeconds(60));
    }

    @Test
    @DisplayName("UTCID04 [B] Họ tên có khoảng trắng đầu/cuối → được cắt; họ tên toàn khoảng trắng → null")
    void utcid04_hoTenDuocCatKhoangTrang() {
        TicketResponse r = service.issueTicket(walkIn("svc-001", " " + PHONE + " ", "  Nguyễn Văn An  ", null));
        assertEquals("Nguyễn Văn An", r.getCustomerName());
        assertEquals(PHONE, r.getCustomerPhone());
        TenantContextHolder.setTenantCode(TENANT);
        TicketResponse r2 = service.issueTicket(walkIn("svc-001", PHONE, "   ", null));
        assertNull(r2.getCustomerName());
    }

    @Test
    @DisplayName("UTCID05 [A] request = null → TICKET_002, không lấy khóa")
    void utcid05_requestNull() {
        assertError(TicketErrorCode.INVALID_TICKET_STATE, () -> service.issueTicket(null));
        verifyNoInteractions(sequenceGenerator, ticketRepository);
    }

    @Test
    @DisplayName("UTCID06 [N] Chưa có tenant, quét QR điểm tiếp đón → lấy tenant nhúng trong token, gắn điểm tiếp đón vào vé")
    void utcid06_chuaCoTenantLayTenantTuToken() {
        TenantContextHolder.clear();
        when(qrTokenService.extractTenantCodeFromToken("NTRS.tok")).thenReturn(TENANT);
        when(qrTokenService.validateAndResolveToken("NTRS.tok")).thenReturn(point(svc));
        TicketResponse r = service.issueTicket(walkIn(null, PHONE, null, "NTRS.tok"));
        assertEquals("rp-001", r.getReceptionPointId());
        assertEquals("svc-001", r.getServiceId());
        verify(sequenceGenerator).acquireTicketLock(TENANT, "svc-001", today);
        assertSame(svc, savedTicket().getService());
    }

    @Test
    @DisplayName("UTCID07 [N] Đã có tenant, QR điểm tiếp đón gắn dịch vụ → dùng dịch vụ của điểm, không đọc tenant từ token")
    void utcid07_daCoTenantDungDichVuCuaDiem() {
        when(qrTokenService.validateAndResolveToken("NTRD.tok")).thenReturn(point(svc));
        TicketResponse r = service.issueTicket(walkIn(null, PHONE, null, "NTRD.tok"));
        assertEquals("svc-001", r.getServiceId());
        assertEquals("rp-001", r.getReceptionPointId());
        verify(qrTokenService, never()).extractTenantCodeFromToken(anyString());
    }

    @Test
    @DisplayName("UTCID08 [A] Vãng lai chọn dịch vụ khác dịch vụ của điểm tiếp đón → CHECKIN_006")
    void utcid08_vangLaiChonDichVuKhacDiemTiepDon() {
        when(qrTokenService.validateAndResolveToken("NTRD.tok")).thenReturn(point(svc));
        assertError(CheckInErrorCode.SERVICE_MISMATCH_WITH_RECEPTION,
                () -> service.issueTicket(walkIn("svc-002", PHONE, null, "NTRD.tok")));
        verify(sequenceGenerator, never()).acquireTicketLock(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("UTCID09 [N] Check-in cuộc hẹn CONFIRMED → vé APPOINTMENT, lấy tên/SĐT từ lịch hẹn, lịch hẹn chuyển CHECKED_IN")
    void utcid09_checkInCuocHenConfirmed() {
        TenantAppointment apt = appointment(AppointmentStatus.CONFIRMED, svc);
        IssueTicketRequest req = IssueTicketRequest.builder().qrToken("qr-apt-001").build();
        when(validator.validateAppointmentForCheckIn(req, today)).thenReturn(apt);
        TicketResponse r = service.issueTicket(req);
        assertEquals(TicketCustomerType.APPOINTMENT, r.getCustomerType());
        assertEquals("apt-001", r.getAppointmentId());
        assertEquals("Nguyễn Thị Hồng", r.getCustomerName());
        assertEquals("0912345678", r.getCustomerPhone());
        assertEquals(AppointmentStatus.CHECKED_IN, apt.getStatus());
        verify(appointmentRepository).save(apt);
        verify(validator, never()).validateWalkInEligibility(any(), any(), any());
        verify(sequenceGenerator).releaseTicketLock(TENANT, "svc-001", today, OWNER);
    }

    @Test
    @DisplayName("UTCID10 [N] Cuộc hẹn đã CHECKED_IN và đã có vé → trả lại vé cũ (idempotent), không lấy khóa")
    void utcid10_cuocHenDaCheckInTraVeCu() {
        TenantAppointment apt = appointment(AppointmentStatus.CHECKED_IN, svc);
        IssueTicketRequest req = IssueTicketRequest.builder().appointmentId("APT-001").build();
        when(validator.validateAppointmentForCheckIn(req, today)).thenReturn(apt);
        TenantQueueTicket old = TenantQueueTicket.builder().id("t-old").ticketCode("A-004").sequenceNumber(4)
                .service(svc).appointment(apt).workDate(today).status(TicketStatus.WAITING).build();
        when(ticketRepository.findByAppointmentIdWithDetails("apt-001")).thenReturn(Optional.of(old));
        TicketResponse r = service.issueTicket(req);
        assertEquals("A-004", r.getTicketCode());
        verify(ticketRepository, never()).save(any());
        verify(sequenceGenerator, never()).acquireTicketLock(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("UTCID11 [A] Vé của cuộc hẹn được tạo đồng thời trước khi lấy được khóa → trả vé đó, không sinh số mới, vẫn nhả khóa")
    void utcid11_veDuocTaoDongThoiTruocKhiLayKhoa() {
        TenantAppointment apt = appointment(AppointmentStatus.CONFIRMED, svc);
        IssueTicketRequest req = IssueTicketRequest.builder().qrToken("qr-apt-001").build();
        when(validator.validateAppointmentForCheckIn(req, today)).thenReturn(apt);
        TenantQueueTicket concurrent = TenantQueueTicket.builder().id("t-con").ticketCode("A-002").sequenceNumber(2)
                .service(svc).appointment(apt).workDate(today).status(TicketStatus.WAITING).build();
        when(ticketRepository.findByAppointmentIdWithDetails("apt-001")).thenReturn(Optional.of(concurrent));
        TicketResponse r = service.issueTicket(req);
        assertEquals("A-002", r.getTicketCode());
        verify(sequenceGenerator, never()).nextTicketNumber(any(), any(), any());
        verify(ticketRepository, never()).save(any());
        verify(sequenceGenerator).releaseTicketLock(TENANT, "svc-001", today, OWNER);
    }

    @Test
    @DisplayName("UTCID12 [A] Cuộc hẹn dịch vụ svc-001 nhưng quét QR điểm tiếp đón của svc-002 → CHECKIN_006")
    void utcid12_cuocHenKhacDichVuDiemTiepDon() {
        TenantService other = TenantService.builder().id("svc-002").serviceCode("SVC-0002").status(ServiceStatus.ACTIVE).build();
        TenantAppointment apt = appointment(AppointmentStatus.CONFIRMED, svc);
        IssueTicketRequest req = IssueTicketRequest.builder().qrToken("qr-apt-001").receptionQrToken("NTRD.tok").build();
        when(qrTokenService.validateAndResolveToken("NTRD.tok")).thenReturn(point(other));
        when(validator.validateAppointmentForCheckIn(req, today)).thenReturn(apt);
        assertError(CheckInErrorCode.SERVICE_MISMATCH_WITH_RECEPTION, () -> service.issueTicket(req));
        verify(ticketRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID13 [A] Dịch vụ không hoạt động → TICKET_010, không lấy khóa")
    void utcid13_dichVuKhongHoatDong() {
        when(validator.validateActiveService("svc-009")).thenThrow(new TicketException(TicketErrorCode.SERVICE_UNAVAILABLE_FOR_TICKET));
        assertError(TicketErrorCode.SERVICE_UNAVAILABLE_FOR_TICKET, () -> service.issueTicket(walkIn("svc-009", PHONE, null, null)));
        verify(sequenceGenerator, never()).acquireTicketLock(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("UTCID14 [A] Đã đạt hạn ngạch vé trong ngày → TICKET_017, không lấy khóa")
    void utcid14_datHanNgachVeTrongNgay() {
        doThrow(new TicketException(TicketErrorCode.DAILY_TICKET_QUOTA_EXCEEDED))
                .when(validator).validateTenantDailyTicketQuota(TENANT, today);
        assertError(TicketErrorCode.DAILY_TICKET_QUOTA_EXCEEDED, () -> service.issueTicket(walkIn("svc-001", PHONE, null, null)));
        verify(sequenceGenerator, never()).acquireTicketLock(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("UTCID15 [A] SĐT đang có vé chờ cùng dịch vụ → TICKET_015, không lưu vé")
    void utcid15_sdtDangCoVeCho() {
        doThrow(new TicketException(TicketErrorCode.DUPLICATE_ACTIVE_TICKET))
                .when(validator).validateWalkInEligibility(svc, PHONE, today);
        assertError(TicketErrorCode.DUPLICATE_ACTIVE_TICKET, () -> service.issueTicket(walkIn("svc-001", PHONE, null, null)));
        verify(ticketRepository, never()).save(any());
        verify(sequenceGenerator, never()).acquireTicketLock(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("UTCID16 [A] Sinh số thứ tự lỗi trong giao dịch → ngoại lệ lan ra nhưng khóa vẫn được nhả")
    void utcid16_sinhSoLoiKhoaVanDuocNha() {
        when(sequenceGenerator.nextTicketNumber(eq(TENANT), eq(svc), any(LocalDate.class)))
                .thenThrow(new IllegalStateException("valkey down"));
        assertThrows(IllegalStateException.class, () -> service.issueTicket(walkIn("svc-001", PHONE, null, null)));
        verify(sequenceGenerator).releaseTicketLock(TENANT, "svc-001", today, OWNER);
        verify(ticketRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID17 [A] Kênh SSE lỗi sau khi cấp vé → vẫn trả vé (chỉ ghi log DEGRADED)")
    void utcid17_kenhSseLoiVanTraVe() {
        doThrow(new RuntimeException("sse broken")).when(sseBroadcaster)
                .broadcastQueueUpdate(anyString(), anyString(), any(), anyString());
        TicketResponse r = assertDoesNotThrow(() -> service.issueTicket(walkIn("svc-001", PHONE, null, null)));
        assertEquals("A-001", r.getTicketCode());
    }

    @Test
    @DisplayName("UTCID18 [N] Cuộc hẹn chỉ định chuyên viên đang ACTIVE, được phân công và còn ca → gán sẵn provider cho vé")
    void utcid18_cuocHenChiDinhChuyenVienHopLe() {
        TenantStaff doctor = TenantStaff.builder().id("st-001").fullName("BS. Trần Minh").role(StaffRole.SPECIALIST)
                .status(StaffStatus.ACTIVE).isDeleted(false).build();
        TenantAppointment apt = appointment(AppointmentStatus.CONFIRMED, svc);
        apt.setRequestedProvider(doctor);
        IssueTicketRequest req = IssueTicketRequest.builder().qrToken("qr-apt-001").build();
        when(validator.validateAppointmentForCheckIn(req, today)).thenReturn(apt);
        when(staffServiceRepository.existsByStaffIdAndServiceId("st-001", "svc-001")).thenReturn(true);
        when(shiftRepository.existsScheduledShiftNotEndedOnDate(eq("st-001"), eq("svc-001"), eq(today), any(LocalTime.class)))
                .thenReturn(true);
        TicketResponse r = service.issueTicket(req);
        assertEquals("st-001", r.getProviderId());
    }

    @Test
    @DisplayName("UTCID19 [A] Chuyên viên được chỉ định đã hết ca → vé vẫn được cấp, không gán provider")
    void utcid19_chuyenVienHetCaKhongGanProvider() {
        TenantStaff doctor = TenantStaff.builder().id("st-001").role(StaffRole.SPECIALIST)
                .status(StaffStatus.ACTIVE).isDeleted(false).build();
        TenantAppointment apt = appointment(AppointmentStatus.CONFIRMED, svc);
        apt.setRequestedProvider(doctor);
        IssueTicketRequest req = IssueTicketRequest.builder().qrToken("qr-apt-001").build();
        when(validator.validateAppointmentForCheckIn(req, today)).thenReturn(apt);
        when(staffServiceRepository.existsByStaffIdAndServiceId("st-001", "svc-001")).thenReturn(true);
        when(shiftRepository.existsScheduledShiftNotEndedOnDate(eq("st-001"), eq("svc-001"), eq(today), any(LocalTime.class)))
                .thenReturn(false);
        TicketResponse r = service.issueTicket(req);
        assertEquals("A-001", r.getTicketCode());
        assertNull(r.getProviderId());
    }

    @Test
    @DisplayName("UTCID20 [A] Kiểm tra cửa sổ check-in thất bại (đến quá sớm) → TICKET_012, không lấy khóa")
    void utcid20_kiemTraCuaSoCheckInThatBai() {
        IssueTicketRequest req = IssueTicketRequest.builder().qrToken("qr-apt-001").build();
        when(validator.validateAppointmentForCheckIn(req, today))
                .thenThrow(new TicketException(TicketErrorCode.CHECKIN_TOO_EARLY, "Bạn đến quá sớm"));
        assertError(TicketErrorCode.CHECKIN_TOO_EARLY, () -> service.issueTicket(req));
        verify(sequenceGenerator, never()).acquireTicketLock(anyString(), anyString(), any());
    }
}
