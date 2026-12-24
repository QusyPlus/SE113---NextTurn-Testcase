package com.nextturn.lab3;

import com.nextturn.dto.appointment.AppointmentResponse;
import com.nextturn.dto.appointment.CreateAppointmentRequest;
import com.nextturn.dto.calendar.CalendarSettingsResponse;
import com.nextturn.entity.CentralGlobalUserAppointment;
import com.nextturn.entity.CentralTenant;
import com.nextturn.entity.TenantAppointment;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
import com.nextturn.entity.TenantTimeSlot;
import com.nextturn.enums.AppointmentStatus;
import com.nextturn.enums.SpecialistSelectionMode;
import com.nextturn.enums.StaffRole;
import com.nextturn.enums.StaffStatus;
import com.nextturn.enums.TimeSlotStatus;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.appointment.AppointmentErrorCode;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.repository.appointment.CentralGlobalUserAppointmentRepository;
import com.nextturn.repository.appointment.TenantAppointmentRepository;
import com.nextturn.repository.auth.CentralTenantRepository;
import com.nextturn.repository.calendar.TenantShiftRepository;
import com.nextturn.repository.calendar.TenantTimeSlotRepository;
import com.nextturn.repository.staff.TenantStaffRepository;
import com.nextturn.repository.staff.TenantStaffServiceRepository;
import com.nextturn.service.appointment.TenantAppointmentNotificationService;
import com.nextturn.service.appointment.impl.TenantAppointmentServiceImpl;
import com.nextturn.service.calendar.TenantCalendarSettingsService;
import com.nextturn.service.calendar.TenantTimeSlotGeneratorService;
import com.nextturn.service.calendar.TenantTimeSlotHoldingService;
import com.nextturn.service.calendar.TenantTimeSlotQueryService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;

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
 * U24 – Xác nhận thông tin và khởi tạo cuộc hẹn (REQ-APT-03).
 * Mã được kiểm thử: com.nextturn.service.appointment.impl.TenantAppointmentServiceImpl#createAppointment (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F04 Đặt lịch hẹn, bảng U24.
 */
@DisplayName("U24 - TenantAppointmentServiceImpl.createAppointment(request, authenticatedUserId)")
class AppointmentCreateUtcTest {

    private static final String TENANT = "pk-alpha";
    private static final String TOKEN = "hold-token-001";
    private static final String PHONE = "0901234567";

    private TenantAppointmentRepository appointmentRepository;
    private TenantTimeSlotRepository timeSlotRepository;
    private TenantTimeSlotGeneratorService slotGenerator;
    private TenantCalendarSettingsService settingsService;
    private CentralGlobalUserAppointmentRepository globalRepository;
    private CentralTenantRepository tenantRepository;
    private TenantAppointmentNotificationService notificationService;
    private TenantStaffRepository staffRepository;
    private TenantStaffServiceRepository staffServiceRepository;
    private TenantShiftRepository shiftRepository;
    private TenantAppointmentServiceImpl service;
    private TenantService svc;

    @BeforeEach
    void setUp() {
        appointmentRepository = mock(TenantAppointmentRepository.class);
        timeSlotRepository = mock(TenantTimeSlotRepository.class);
        slotGenerator = mock(TenantTimeSlotGeneratorService.class);
        settingsService = mock(TenantCalendarSettingsService.class);
        globalRepository = mock(CentralGlobalUserAppointmentRepository.class);
        tenantRepository = mock(CentralTenantRepository.class);
        notificationService = mock(TenantAppointmentNotificationService.class);
        staffRepository = mock(TenantStaffRepository.class);
        staffServiceRepository = mock(TenantStaffServiceRepository.class);
        shiftRepository = mock(TenantShiftRepository.class);
        service = new TenantAppointmentServiceImpl(appointmentRepository, timeSlotRepository,
                mock(TenantTimeSlotQueryService.class), mock(TenantTimeSlotHoldingService.class), slotGenerator,
                settingsService, globalRepository, tenantRepository, null, null, null, notificationService, null, null);
        service.setStaffRepository(staffRepository);
        service.setStaffServiceRepository(staffServiceRepository);
        service.setShiftRepository(shiftRepository);
        TenantContextHolder.setTenantCode(TENANT);
        svc = TenantService.builder().id("svc-001").serviceCode("KTQ").serviceName("Khám tổng quát").standardDuration(15).build();
        when(tenantRepository.findByTenantCodeIgnoreCaseAndIsDeletedFalse(TENANT))
                .thenReturn(Optional.of(CentralTenant.builder().id("tenant-001").tenantCode(TENANT).tenantName("Phòng khám Alpha").build()));
        settings(2, SpecialistSelectionMode.NONE);
        when(timeSlotRepository.save(any(TenantTimeSlot.class))).thenAnswer(inv -> inv.getArgument(0));
        when(appointmentRepository.save(any(TenantAppointment.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    private void settings(int minLead, SpecialistSelectionMode mode) {
        when(settingsService.getSettings()).thenReturn(CalendarSettingsResponse.builder()
                .minLeadTimeHours(minLead).maxAdvanceBookingDays(30).cancellationDeadlineHours(2)
                .specialistSelectionMode(mode).build());
    }

    /** Khung giờ slot-001 bắt đầu sau thời điểm hiện tại một khoảng {@code minutesFromNow} phút, trả về khi khóa dòng. */
    private TenantTimeSlot slot(long minutesFromNow, TimeSlotStatus status, int capacity, int booked, String token, LocalDateTime expiresAt) {
        LocalDateTime start = LocalDateTime.now().plusMinutes(minutesFromNow).withSecond(0).withNano(0);
        TenantTimeSlot s = TenantTimeSlot.builder().id("slot-001").service(svc).workDate(start.toLocalDate())
                .slotStart(start.toLocalTime()).slotEnd(start.toLocalTime().plusMinutes(15))
                .capacityPerSlot(capacity).bookedCount(booked).status(status).holdingToken(token).holdingExpiresAt(expiresAt).build();
        when(timeSlotRepository.findByIdForUpdate("slot-001")).thenReturn(Optional.of(s));
        return s;
    }

    /** Slot đang được giữ hợp lệ bằng TOKEN, còn 8 phút, bắt đầu sau 1 ngày. */
    private TenantTimeSlot heldSlot(int capacity, int booked) {
        return slot(24 * 60, TimeSlotStatus.HOLDING, capacity, booked, TOKEN, LocalDateTime.now().plusMinutes(8));
    }

    private static CreateAppointmentRequest.CreateAppointmentRequestBuilder req() {
        return CreateAppointmentRequest.builder().slotId("slot-001").holdingToken(TOKEN)
                .customerName("Nguyễn Thị Hồng").customerPhone(PHONE).customerEmail("hong@example.com");
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    private void assertNothingPersisted() {
        verify(appointmentRepository, never()).save(any(TenantAppointment.class));
        verify(notificationService, never()).sendConfirmationEmailAsync(any(), anyString());
    }

    @Test
    @DisplayName("UTCID01 [N] Khách vãng lai đặt hẹn thành công, slot capacity 1 chuyển BOOKED")
    void utcid01_khachVangLaiDatHenThanhCong() {
        TenantTimeSlot s = heldSlot(1, 0);
        AppointmentResponse r = service.createAppointment(req().build(), null);
        String expectedPrefix = "APT-" + s.getWorkDate().format(DateTimeFormatter.ofPattern("yyyyMMdd")) + "-";
        assertEquals(AppointmentStatus.CONFIRMED, r.getStatus());
        assertEquals(expectedPrefix + "0001", r.getAppointmentCode());
        assertTrue(r.getQrToken().startsWith("NTQR-PK-ALPHA-" + expectedPrefix + "0001-"), "QR token sai định dạng: " + r.getQrToken());
        assertEquals("Phòng khám Alpha", r.getTenantName());
        assertEquals("svc-001", r.getServiceId());
        assertEquals("slot-001", r.getSlotId());
        assertEquals(1, s.getBookedCount());
        assertEquals(TimeSlotStatus.BOOKED, s.getStatus());
        assertNull(s.getHoldingToken(), "Đặt hẹn xong nhưng token giữ chỗ chưa được xóa");
        assertNull(s.getHoldingExpiresAt());
        assertTrue(r.getCanModify());
        verify(notificationService).sendConfirmationEmailAsync(any(TenantAppointment.class), eq("Phòng khám Alpha"));
        verify(slotGenerator).syncAvailableSlotsToValkey("svc-001", s.getWorkDate());
        verify(globalRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID02 [N] Khách đã đăng nhập đặt hẹn → ghi chỉ mục global_user_appointments")
    void utcid02_khachDaDangNhapGhiChiMucGlobal() {
        heldSlot(1, 0);
        AppointmentResponse r = service.createAppointment(req().build(), "user-001");
        assertEquals("user-001", r.getUserId());
        ArgumentCaptor<CentralGlobalUserAppointment> cap = ArgumentCaptor.forClass(CentralGlobalUserAppointment.class);
        verify(globalRepository).save(cap.capture());
        assertEquals("user-001", cap.getValue().getUserId());
        assertEquals("tenant-001", cap.getValue().getTenantId());
        assertEquals(TENANT, cap.getValue().getTenantCode());
        assertEquals(r.getId(), cap.getValue().getAppointmentId());
        assertEquals(r.getAppointmentCode(), cap.getValue().getAppointmentCode());
    }

    @Test
    @DisplayName("UTCID03 [N] Slot capacity 3, đã đặt 0 → bookedCount 1, slot vẫn AVAILABLE")
    void utcid03_slotCapacity3VanAvailable() {
        TenantTimeSlot s = heldSlot(3, 0);
        service.createAppointment(req().build(), null);
        assertEquals(1, s.getBookedCount());
        assertEquals(TimeSlotStatus.AVAILABLE, s.getStatus());
    }

    @Test
    @DisplayName("UTCID04 [B] Slot capacity 2, đã đặt 1 (chỗ cuối) → slot chuyển BOOKED")
    void utcid04_choCuoiCungSlotChuyenBooked() {
        TenantTimeSlot s = heldSlot(2, 1);
        service.createAppointment(req().build(), null);
        assertEquals(2, s.getBookedCount());
        assertEquals(TimeSlotStatus.BOOKED, s.getStatus());
    }

    @Test
    @DisplayName("UTCID05 [B] Chuẩn hóa dữ liệu: trim tên/SĐT, email chữ thường, email & ghi chú rỗng → null")
    void utcid05_chuanHoaDuLieuKhachHang() {
        heldSlot(1, 0);
        AppointmentResponse r = service.createAppointment(req().customerName("  Nguyễn Thị Hồng  ").customerPhone(" " + PHONE + " ")
                .customerEmail("   ").notes("  ").slotId(" slot-001 ").holdingToken(" " + TOKEN + " ").build(), null);
        assertEquals("Nguyễn Thị Hồng", r.getCustomerName());
        assertEquals(PHONE, r.getCustomerPhone());
        assertNull(r.getCustomerEmail());
        assertNull(r.getNotes());
    }

    @Test
    @DisplayName("UTCID06 [N] Email chữ hoa được chuyển về chữ thường, ghi chú được lưu")
    void utcid06_emailChuHoaChuyenChuThuong() {
        heldSlot(1, 0);
        AppointmentResponse r = service.createAppointment(req().customerEmail(" Hong@Example.COM ").notes(" Khám định kỳ ").build(), null);
        assertEquals("hong@example.com", r.getCustomerEmail());
        assertEquals("Khám định kỳ", r.getNotes());
    }

    @Test
    @DisplayName("UTCID07 [A] request = null → INVALID_CUSTOMER_INFO")
    void utcid07_requestNull() {
        assertError(AppointmentErrorCode.INVALID_CUSTOMER_INFO, () -> service.createAppointment(null, null));
        verify(timeSlotRepository, never()).findByIdForUpdate(anyString());
    }

    @Test
    @DisplayName("UTCID08 [A] Khung giờ không tồn tại → APPOINTMENT_NOT_FOUND")
    void utcid08_khungGioKhongTonTai() {
        when(timeSlotRepository.findByIdForUpdate("slot-001")).thenReturn(Optional.empty());
        BaseException ex = assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> service.createAppointment(req().build(), null));
        assertEquals("Khung giờ không tồn tại trong hệ thống.", ex.getMessage());
        assertNothingPersisted();
    }

    @Test
    @DisplayName("UTCID09 [B] Phiên giữ chỗ vừa hết hạn (1 giây trước) → HOLDING_SESSION_EXPIRED, slot được giải phóng")
    void utcid09_phienGiuChoHetHan() {
        TenantTimeSlot s = slot(24 * 60, TimeSlotStatus.HOLDING, 1, 0, TOKEN, LocalDateTime.now().minusSeconds(1));
        assertError(AppointmentErrorCode.HOLDING_SESSION_EXPIRED, () -> service.createAppointment(req().build(), null));
        assertEquals(TimeSlotStatus.AVAILABLE, s.getStatus());
        assertNull(s.getHoldingToken());
        assertNothingPersisted();
    }

    @Test
    @DisplayName("UTCID10 [A] Token giữ chỗ không khớp → HOLDING_TOKEN_MISMATCH")
    void utcid10_tokenGiuChoKhongKhop() {
        heldSlot(1, 0);
        assertError(AppointmentErrorCode.HOLDING_TOKEN_MISMATCH, () -> service.createAppointment(req().holdingToken("token-cua-nguoi-khac").build(), null));
        assertNothingPersisted();
    }

    @Test
    @DisplayName("UTCID11 [A] Slot AVAILABLE chưa được giữ chỗ → HOLDING_SESSION_EXPIRED")
    void utcid11_slotChuaDuocGiuCho() {
        slot(24 * 60, TimeSlotStatus.AVAILABLE, 1, 0, null, null);
        assertError(AppointmentErrorCode.HOLDING_SESSION_EXPIRED, () -> service.createAppointment(req().build(), null));
        assertNothingPersisted();
    }

    @Test
    @DisplayName("UTCID12 [A] Slot đã BOOKED → SLOT_UNAVAILABLE")
    void utcid12_slotDaBooked() {
        slot(24 * 60, TimeSlotStatus.BOOKED, 1, 1, null, null);
        assertError(AppointmentErrorCode.SLOT_UNAVAILABLE, () -> service.createAppointment(req().build(), null));
        assertNothingPersisted();
    }

    @Test
    @DisplayName("UTCID13 [A] Slot bắt đầu sau 1 giờ, min_lead_time = 2 giờ → LEAD_TIME_VIOLATED (HTTP 400)")
    void utcid13_viPhamThoiGianDatTruoc() {
        slot(60, TimeSlotStatus.HOLDING, 1, 0, TOKEN, LocalDateTime.now().plusMinutes(8));
        BaseException ex = assertError(AppointmentErrorCode.LEAD_TIME_VIOLATED, () -> service.createAppointment(req().build(), null));
        assertEquals("Khung giờ này đã quá thời hạn đặt trước tối thiểu (2 giờ) theo quy định của cơ sở. Vui lòng chọn khung giờ khác.", ex.getMessage());
        assertNothingPersisted();
    }

    @Test
    @DisplayName("UTCID14 [B] Slot bắt đầu sau 1 giờ 58 phút (dưới biên 2 giờ) → LEAD_TIME_VIOLATED")
    void utcid14_duoiBienThoiGianDatTruoc() {
        slot(119, TimeSlotStatus.HOLDING, 1, 0, TOKEN, LocalDateTime.now().plusMinutes(8));
        assertError(AppointmentErrorCode.LEAD_TIME_VIOLATED, () -> service.createAppointment(req().build(), null));
    }

    @Test
    @DisplayName("UTCID15 [B] Slot bắt đầu sau 2 giờ 2 phút (trên biên 2 giờ) → đặt thành công")
    void utcid15_trenBienThoiGianDatTruoc() {
        slot(122, TimeSlotStatus.HOLDING, 1, 0, TOKEN, LocalDateTime.now().plusMinutes(8));
        assertEquals(AppointmentStatus.CONFIRMED, service.createAppointment(req().build(), null).getStatus());
    }

    @Test
    @DisplayName("UTCID16 [A] SĐT đã có lịch hẹn CONFIRMED cùng khung giờ → CUSTOMER_DOUBLE_BOOKING")
    void utcid16_trungLichCungKhungGio() {
        TenantTimeSlot s = heldSlot(3, 1);
        when(appointmentRepository.existsBySlotIdAndCustomerPhoneAndStatusIn(eq("slot-001"), eq(PHONE), anyList())).thenReturn(true);
        assertError(AppointmentErrorCode.CUSTOMER_DOUBLE_BOOKING, () -> service.createAppointment(req().build(), null));
        assertEquals(1, s.getBookedCount(), "Bị từ chối nhưng sức chứa slot vẫn bị thay đổi");
        assertNothingPersisted();
    }

    @Test
    @DisplayName("UTCID17 [A] Chọn chuyên viên khi cơ sở tắt chế độ chọn (NONE) → SPECIALIST_SELECTION_DISABLED")
    void utcid17_chonChuyenVienKhiCheDoNone() {
        heldSlot(1, 0);
        assertError(AppointmentErrorCode.SPECIALIST_SELECTION_DISABLED, () -> service.createAppointment(req().requestedProviderId("staff-spec").build(), null));
        assertNothingPersisted();
    }

    @Test
    @DisplayName("UTCID18 [A] Chuyên viên được chọn là nhân viên quầy (không phải SPECIALIST) → SPECIALIST_NOT_AVAILABLE")
    void utcid18_chuyenVienKhongHopLe() {
        settings(2, SpecialistSelectionMode.OPTIONAL);
        heldSlot(1, 0);
        when(staffRepository.findByIdAndIsDeletedFalse("staff-counter")).thenReturn(Optional.of(TenantStaff.builder()
                .id("staff-counter").role(StaffRole.COUNTER).status(StaffStatus.ACTIVE).isDeleted(false).build()));
        when(staffServiceRepository.existsByStaffIdAndServiceId(anyString(), anyString())).thenReturn(true);
        when(shiftRepository.existsScheduledShiftCoveringSlot(anyString(), anyString(), any(LocalDate.class), any(LocalTime.class), any(LocalTime.class))).thenReturn(true);
        assertError(AppointmentErrorCode.SPECIALIST_NOT_AVAILABLE, () -> service.createAppointment(req().requestedProviderId("staff-counter").build(), null));
        assertNothingPersisted();
    }

    @Test
    @DisplayName("UTCID19 [N] Chọn chuyên viên SPECIALIST có ca trực phủ khung giờ (chế độ OPTIONAL) → lưu requestedProvider")
    void utcid19_chonChuyenVienHopLe() {
        settings(2, SpecialistSelectionMode.OPTIONAL);
        TenantTimeSlot s = heldSlot(1, 0);
        when(staffRepository.findByIdAndIsDeletedFalse("staff-spec")).thenReturn(Optional.of(TenantStaff.builder()
                .id("staff-spec").staffCode("BS-01").fullName("Nguyễn Thị Hồng").role(StaffRole.SPECIALIST).status(StaffStatus.ACTIVE).isDeleted(false).build()));
        when(staffServiceRepository.existsByStaffIdAndServiceId("staff-spec", "svc-001")).thenReturn(true);
        when(shiftRepository.existsScheduledShiftCoveringSlot("staff-spec", "svc-001", s.getWorkDate(), s.getSlotStart(), s.getSlotEnd())).thenReturn(true);
        AppointmentResponse r = service.createAppointment(req().requestedProviderId(" staff-spec ").build(), null);
        assertEquals("staff-spec", r.getRequestedProviderId());
        assertEquals("BS-01", r.getRequestedProviderCode());
    }

    @Test
    @DisplayName("UTCID20 [A] Slot HOLDING đúng token nhưng đã đầy sức chứa (booked = capacity) → SLOT_UNAVAILABLE")
    void utcid20_slotDaDaySucChua() {
        TenantTimeSlot s = heldSlot(2, 2);
        BaseException ex = assertError(AppointmentErrorCode.SLOT_UNAVAILABLE, () -> service.createAppointment(req().build(), null));
        assertEquals("Khung giờ này đã đạt giới hạn tiếp nhận tối đa.", ex.getMessage());
        assertEquals(2, s.getBookedCount());
        assertNothingPersisted();
    }

    @Test
    @DisplayName("UTCID21 [B] Ngữ cảnh tenant không xác định được tên cơ sở → dùng mã tenant làm tên")
    void utcid21_khongTimThayTenCoSo() {
        when(tenantRepository.findByTenantCodeIgnoreCaseAndIsDeletedFalse(TENANT)).thenReturn(Optional.empty());
        heldSlot(1, 0);
        AppointmentResponse r = service.createAppointment(req().build(), "user-001");
        assertEquals(TENANT, r.getTenantName());
        ArgumentCaptor<CentralGlobalUserAppointment> cap = ArgumentCaptor.forClass(CentralGlobalUserAppointment.class);
        verify(globalRepository).save(cap.capture());
        assertEquals(TENANT, cap.getValue().getTenantId());
    }
}
