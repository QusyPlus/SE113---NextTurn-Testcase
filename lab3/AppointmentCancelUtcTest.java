package com.nextturn.lab3;

import com.nextturn.dto.appointment.AppointmentResponse;
import com.nextturn.dto.appointment.CancelAppointmentRequest;
import com.nextturn.dto.calendar.CalendarSettingsResponse;
import com.nextturn.entity.CentralTenant;
import com.nextturn.entity.TenantAppointment;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantTimeSlot;
import com.nextturn.enums.AppointmentStatus;
import com.nextturn.enums.TimeSlotStatus;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.appointment.AppointmentErrorCode;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.repository.appointment.CentralGlobalUserAppointmentRepository;
import com.nextturn.repository.appointment.TenantAppointmentRepository;
import com.nextturn.repository.auth.CentralTenantRepository;
import com.nextturn.repository.calendar.TenantTimeSlotRepository;
import com.nextturn.service.appointment.TenantAppointmentNotificationService;
import com.nextturn.service.appointment.impl.TenantAppointmentServiceImpl;
import com.nextturn.service.calendar.TenantCalendarSettingsService;
import com.nextturn.service.calendar.TenantTimeSlotGeneratorService;
import com.nextturn.service.calendar.TenantTimeSlotHoldingService;
import com.nextturn.service.calendar.TenantTimeSlotQueryService;
import com.nextturn.service.dashboard.DashboardAnalyticsSyncService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U25 – Hủy lịch hẹn theo hạn chót tự hủy của cơ sở (REQ-APT-04).
 * Mã được kiểm thử: com.nextturn.service.appointment.impl.TenantAppointmentServiceImpl#cancelAppointment (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F04 Đặt lịch hẹn, bảng U25.
 */
@DisplayName("U25 - TenantAppointmentServiceImpl.cancelAppointment(appointmentIdentifier, request, authenticatedUserId, isAdminOrStaff)")
class AppointmentCancelUtcTest {

    private static final String TENANT = "pk-alpha";
    private static final String PHONE = "0901234567";
    private static final String APT_ID = "apt-001";
    private static final String APT_CODE = "APT-20991201-0001";

    private TenantAppointmentRepository appointmentRepository;
    private TenantTimeSlotRepository timeSlotRepository;
    private TenantTimeSlotGeneratorService slotGenerator;
    private TenantCalendarSettingsService settingsService;
    private TenantAppointmentNotificationService notificationService;
    private DashboardAnalyticsSyncService dashboardSync;
    private TenantAppointmentServiceImpl service;
    private TenantService svc;

    @BeforeEach
    void setUp() {
        appointmentRepository = mock(TenantAppointmentRepository.class);
        timeSlotRepository = mock(TenantTimeSlotRepository.class);
        slotGenerator = mock(TenantTimeSlotGeneratorService.class);
        settingsService = mock(TenantCalendarSettingsService.class);
        CentralTenantRepository tenantRepository = mock(CentralTenantRepository.class);
        notificationService = mock(TenantAppointmentNotificationService.class);
        dashboardSync = mock(DashboardAnalyticsSyncService.class);
        service = new TenantAppointmentServiceImpl(appointmentRepository, timeSlotRepository,
                mock(TenantTimeSlotQueryService.class), mock(TenantTimeSlotHoldingService.class), slotGenerator,
                settingsService, mock(CentralGlobalUserAppointmentRepository.class), tenantRepository, null, null, null, notificationService, null, null);
        service.setDashboardAnalyticsSyncService(dashboardSync);
        TenantContextHolder.setTenantCode(TENANT);
        svc = TenantService.builder().id("svc-001").serviceCode("KTQ").serviceName("Khám tổng quát").build();
        when(tenantRepository.findByTenantCodeIgnoreCaseAndIsDeletedFalse(TENANT))
                .thenReturn(Optional.of(CentralTenant.builder().id("tenant-001").tenantCode(TENANT).tenantName("Phòng khám Alpha").build()));
        when(settingsService.getSettings()).thenReturn(CalendarSettingsResponse.builder()
                .minLeadTimeHours(2).maxAdvanceBookingDays(30).cancellationDeadlineHours(2).build());
        when(timeSlotRepository.save(any(TenantTimeSlot.class))).thenAnswer(inv -> inv.getArgument(0));
        when(appointmentRepository.save(any(TenantAppointment.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    /** Cuộc hẹn APT_ID của khách PHONE trên slot-001 bắt đầu sau {@code minutesFromNow} phút. */
    private TenantAppointment appointment(long minutesFromNow, AppointmentStatus status, String userId, TenantTimeSlot slot) {
        TenantAppointment a = TenantAppointment.builder().id(APT_ID).appointmentCode(APT_CODE).userId(userId)
                .service(svc).slot(slot).customerName("Nguyễn Thị Hồng").customerPhone(PHONE).qrToken("NTQR-X").status(status).build();
        when(appointmentRepository.findByIdWithDetails(APT_ID)).thenReturn(Optional.of(a));
        when(appointmentRepository.findByIdWithDetails(APT_CODE)).thenReturn(Optional.empty());
        when(appointmentRepository.findByAppointmentCodeIgnoreCase(APT_CODE)).thenReturn(Optional.of(a));
        return a;
    }

    private TenantTimeSlot slot(long minutesFromNow, TimeSlotStatus status, int capacity, int booked) {
        LocalDateTime start = LocalDateTime.now().plusMinutes(minutesFromNow);
        TenantTimeSlot s = TenantTimeSlot.builder().id("slot-001").service(svc).workDate(start.toLocalDate())
                .slotStart(start.toLocalTime()).slotEnd(start.toLocalTime().plusMinutes(15))
                .capacityPerSlot(capacity).bookedCount(booked).status(status).build();
        when(timeSlotRepository.findByIdForUpdate("slot-001")).thenReturn(Optional.of(s));
        return s;
    }

    private static CancelAppointmentRequest reason(String phone, String reason) {
        return CancelAppointmentRequest.builder().customerPhone(phone).cancellationReason(reason).build();
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    private void assertNotCancelled(TenantAppointment a) {
        if (a != null) {
            assertNotEquals(AppointmentStatus.CANCELLED, a.getStatus(), "Bị từ chối nhưng cuộc hẹn vẫn chuyển CANCELLED");
        }
        verify(appointmentRepository, never()).save(any(TenantAppointment.class));
        verify(timeSlotRepository, never()).save(any(TenantTimeSlot.class));
        verify(notificationService, never()).sendCancellationEmailAsync(any(), anyString());
    }

    @Test
    @DisplayName("UTCID01 [N] Khách tra cứu bằng SĐT hủy lịch còn 24 giờ → CANCELLED, slot BOOKED trở lại AVAILABLE")
    void utcid01_khachHuyBangSdtThanhCong() {
        TenantTimeSlot s = slot(24 * 60, TimeSlotStatus.BOOKED, 1, 1);
        TenantAppointment a = appointment(24 * 60, AppointmentStatus.CONFIRMED, null, s);
        AppointmentResponse r = service.cancelAppointment(APT_ID, reason(PHONE, "Bận công tác đột xuất"), null, false);
        assertEquals(AppointmentStatus.CANCELLED, r.getStatus());
        assertEquals(AppointmentStatus.CANCELLED, a.getStatus());
        assertEquals("Bận công tác đột xuất", r.getCancellationReason());
        assertFalse(r.getCanModify());
        assertEquals(0, s.getBookedCount());
        assertEquals(TimeSlotStatus.AVAILABLE, s.getStatus());
        verify(notificationService).sendCancellationEmailAsync(a, "Phòng khám Alpha");
        verify(slotGenerator).syncAvailableSlotsToValkey("svc-001", s.getWorkDate());
        verify(dashboardSync).onAppointmentCancelled(TENANT, a);
    }

    @Test
    @DisplayName("UTCID02 [N] Khách đã đăng nhập (userId khớp, không gửi SĐT) hủy lịch")
    void utcid02_khachDangNhapHuyLich() {
        TenantTimeSlot s = slot(24 * 60, TimeSlotStatus.BOOKED, 1, 1);
        appointment(24 * 60, AppointmentStatus.CONFIRMED, "user-001", s);
        assertEquals(AppointmentStatus.CANCELLED, service.cancelAppointment(APT_ID, reason(null, "Đổi kế hoạch"), "user-001", false).getStatus());
    }

    @Test
    @DisplayName("UTCID03 [N] Quản trị viên hủy lịch chỉ còn 30 phút (được bỏ qua hạn chót)")
    void utcid03_quanTriVienHuyQuaHanChot() {
        TenantTimeSlot s = slot(30, TimeSlotStatus.BOOKED, 1, 1);
        appointment(30, AppointmentStatus.CONFIRMED, null, s);
        assertEquals(AppointmentStatus.CANCELLED, service.cancelAppointment(APT_ID, reason(null, "Bác sĩ nghỉ đột xuất"), "admin-sub", true).getStatus());
        assertEquals(TimeSlotStatus.AVAILABLE, s.getStatus());
    }

    @Test
    @DisplayName("UTCID04 [N] Slot capacity 3, đã đặt 2 (AVAILABLE) → bookedCount 1, trạng thái giữ AVAILABLE")
    void utcid04_slotConChoGiamBookedCount() {
        TenantTimeSlot s = slot(24 * 60, TimeSlotStatus.AVAILABLE, 3, 2);
        appointment(24 * 60, AppointmentStatus.CONFIRMED, null, s);
        service.cancelAppointment(APT_ID, reason(PHONE, "Bận"), null, false);
        assertEquals(1, s.getBookedCount());
        assertEquals(TimeSlotStatus.AVAILABLE, s.getStatus());
    }

    @Test
    @DisplayName("UTCID05 [B] Không có dịch vụ đồng bộ dashboard → vẫn hủy thành công")
    void utcid05_khongCoDashboardSync() {
        service.setDashboardAnalyticsSyncService(null);
        TenantTimeSlot s = slot(24 * 60, TimeSlotStatus.BOOKED, 1, 1);
        appointment(24 * 60, AppointmentStatus.CONFIRMED, null, s);
        assertEquals(AppointmentStatus.CANCELLED, service.cancelAppointment(APT_ID, reason(PHONE, "Bận"), null, false).getStatus());
        verify(dashboardSync, never()).onAppointmentCancelled(anyString(), any());
    }

    @Test
    @DisplayName("UTCID06 [N] Hủy bằng mã cuộc hẹn APT-YYYYMMDD-XXXX thay cho id")
    void utcid06_huyBangMaCuocHen() {
        TenantTimeSlot s = slot(24 * 60, TimeSlotStatus.BOOKED, 1, 1);
        appointment(24 * 60, AppointmentStatus.CONFIRMED, null, s);
        AppointmentResponse r = service.cancelAppointment(" " + APT_CODE + " ", reason(" " + PHONE + " ", "  Bận việc gia đình  "), null, false);
        assertEquals(AppointmentStatus.CANCELLED, r.getStatus());
        assertEquals("Bận việc gia đình", r.getCancellationReason());
    }

    @Test
    @DisplayName("UTCID07 [A] request = null → INVALID_CUSTOMER_INFO")
    void utcid07_requestNull() {
        assertError(AppointmentErrorCode.INVALID_CUSTOMER_INFO, () -> service.cancelAppointment(APT_ID, null, null, false));
        assertNotCancelled(null);
    }

    @Test
    @DisplayName("UTCID08 [A] Lý do hủy chỉ có khoảng trắng → INVALID_CUSTOMER_INFO")
    void utcid08_lyDoHuyRong() {
        TenantTimeSlot s = slot(24 * 60, TimeSlotStatus.BOOKED, 1, 1);
        TenantAppointment a = appointment(24 * 60, AppointmentStatus.CONFIRMED, null, s);
        BaseException ex = assertError(AppointmentErrorCode.INVALID_CUSTOMER_INFO, () -> service.cancelAppointment(APT_ID, reason(PHONE, "   "), null, false));
        assertEquals("Vui lòng nhập lý do hủy lịch hẹn.", ex.getMessage());
        assertNotCancelled(a);
    }

    @Test
    @DisplayName("UTCID09 [A] Mã cuộc hẹn không tồn tại → APPOINTMENT_NOT_FOUND")
    void utcid09_maCuocHenKhongTonTai() {
        when(appointmentRepository.findByIdWithDetails("APT-00000000-9999")).thenReturn(Optional.empty());
        when(appointmentRepository.findByAppointmentCodeIgnoreCase("APT-00000000-9999")).thenReturn(Optional.empty());
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> service.cancelAppointment("APT-00000000-9999", reason(PHONE, "Bận"), null, false));
        assertNotCancelled(null);
    }

    @Test
    @DisplayName("UTCID10 [A] SĐT không khớp, chưa đăng nhập → APPOINTMENT_NOT_FOUND")
    void utcid10_sdtKhongKhop() {
        TenantTimeSlot s = slot(24 * 60, TimeSlotStatus.BOOKED, 1, 1);
        TenantAppointment a = appointment(24 * 60, AppointmentStatus.CONFIRMED, "user-001", s);
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> service.cancelAppointment(APT_ID, reason("0999999999", "Bận"), "user-khac", false));
        assertNotCancelled(a);
    }

    @Test
    @DisplayName("UTCID11 [A] Cuộc hẹn đã CANCELLED → APPOINTMENT_NOT_CONFIRMED")
    void utcid11_cuocHenDaHuy() {
        TenantTimeSlot s = slot(24 * 60, TimeSlotStatus.AVAILABLE, 1, 0);
        TenantAppointment a = appointment(24 * 60, AppointmentStatus.CANCELLED, null, s);
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_CONFIRMED, () -> service.cancelAppointment(APT_ID, reason(PHONE, "Bận"), null, false));
        assertEquals(0, s.getBookedCount(), "Hủy lần hai làm giảm sức chứa slot");
        verify(appointmentRepository, never()).save(any(TenantAppointment.class));
        assertEquals(AppointmentStatus.CANCELLED, a.getStatus());
    }

    @Test
    @DisplayName("UTCID12 [A] Cuộc hẹn đã CHECKED_IN (kể cả quản trị viên) → APPOINTMENT_NOT_CONFIRMED")
    void utcid12_cuocHenDaCheckIn() {
        TenantTimeSlot s = slot(24 * 60, TimeSlotStatus.BOOKED, 1, 1);
        TenantAppointment a = appointment(24 * 60, AppointmentStatus.CHECKED_IN, null, s);
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_CONFIRMED, () -> service.cancelAppointment(APT_ID, reason(null, "Bận"), "admin-sub", true));
        assertNotCancelled(a);
    }

    @Test
    @DisplayName("UTCID13 [B] Khách hủy khi còn 1 giờ 59 phút (hạn chót 2 giờ) → CANCELLATION_DEADLINE_PASSED")
    void utcid13_khachHuyQuaHanChot() {
        TenantTimeSlot s = slot(119, TimeSlotStatus.BOOKED, 1, 1);
        TenantAppointment a = appointment(119, AppointmentStatus.CONFIRMED, null, s);
        BaseException ex = assertError(AppointmentErrorCode.CANCELLATION_DEADLINE_PASSED, () -> service.cancelAppointment(APT_ID, reason(PHONE, "Bận"), null, false));
        assertTrue(ex.getMessage().contains("tối thiểu trước 2 giờ"), ex.getMessage());
        assertNotCancelled(a);
    }

    @Test
    @DisplayName("UTCID14 [B] Khách hủy khi còn 2 giờ 1 phút (trên biên hạn chót) → hủy thành công")
    void utcid14_khachHuyTrenBienHanChot() {
        TenantTimeSlot s = slot(121, TimeSlotStatus.BOOKED, 1, 1);
        appointment(121, AppointmentStatus.CONFIRMED, null, s);
        assertEquals(AppointmentStatus.CANCELLED, service.cancelAppointment(APT_ID, reason(PHONE, "Bận"), null, false).getStatus());
    }

    @Test
    @DisplayName("UTCID15 [B] bookedCount null trên slot → về 0, không âm")
    void utcid15_bookedCountNull() {
        TenantTimeSlot s = slot(24 * 60, TimeSlotStatus.BOOKED, 1, 0);
        s.setBookedCount(null);
        appointment(24 * 60, AppointmentStatus.CONFIRMED, null, s);
        service.cancelAppointment(APT_ID, reason(PHONE, "Bận"), null, false);
        assertEquals(0, s.getBookedCount());
        assertEquals(TimeSlotStatus.AVAILABLE, s.getStatus());
    }

    @Test
    @DisplayName("UTCID16 [A] Định danh cuộc hẹn rỗng → APPOINTMENT_NOT_FOUND")
    void utcid16_dinhDanhRong() {
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> service.cancelAppointment("  ", reason(PHONE, "Bận"), null, false));
        verify(appointmentRepository, never()).findByIdWithDetails(eq("  "));
        assertNotCancelled(null);
    }
}
