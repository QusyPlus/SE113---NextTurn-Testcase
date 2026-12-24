package com.nextturn.lab3;

import com.nextturn.dto.appointment.AppointmentResponse;
import com.nextturn.dto.appointment.RescheduleAppointmentRequest;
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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U26 – Đổi khung giờ lịch hẹn (giải phóng slot cũ, chiếm slot mới trong cùng giao dịch) (REQ-APT-04).
 * Mã được kiểm thử: com.nextturn.service.appointment.impl.TenantAppointmentServiceImpl#rescheduleAppointment (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F04 Đặt lịch hẹn, bảng U26.
 */
@DisplayName("U26 - TenantAppointmentServiceImpl.rescheduleAppointment(appointmentIdentifier, request, authenticatedUserId, isAdminOrStaff)")
class AppointmentRescheduleUtcTest {

    private static final String TENANT = "pk-alpha";
    private static final String PHONE = "0901234567";
    private static final String APT_ID = "apt-001";

    private TenantAppointmentRepository appointmentRepository;
    private TenantTimeSlotRepository timeSlotRepository;
    private TenantTimeSlotGeneratorService slotGenerator;
    private TenantAppointmentServiceImpl service;
    private TenantService svc;
    private TenantTimeSlot oldSlot;
    private TenantAppointment apt;

    @BeforeEach
    void setUp() {
        appointmentRepository = mock(TenantAppointmentRepository.class);
        timeSlotRepository = mock(TenantTimeSlotRepository.class);
        slotGenerator = mock(TenantTimeSlotGeneratorService.class);
        TenantCalendarSettingsService settingsService = mock(TenantCalendarSettingsService.class);
        CentralTenantRepository tenantRepository = mock(CentralTenantRepository.class);
        service = new TenantAppointmentServiceImpl(appointmentRepository, timeSlotRepository,
                mock(TenantTimeSlotQueryService.class), mock(TenantTimeSlotHoldingService.class), slotGenerator,
                settingsService, mock(CentralGlobalUserAppointmentRepository.class), tenantRepository, null, null, null,
                mock(TenantAppointmentNotificationService.class), null, null);
        TenantContextHolder.setTenantCode(TENANT);
        svc = TenantService.builder().id("svc-001").serviceCode("KTQ").serviceName("Khám tổng quát").build();
        when(tenantRepository.findByTenantCodeIgnoreCaseAndIsDeletedFalse(TENANT))
                .thenReturn(Optional.of(CentralTenant.builder().id("tenant-001").tenantCode(TENANT).tenantName("Phòng khám Alpha").build()));
        when(settingsService.getSettings()).thenReturn(CalendarSettingsResponse.builder()
                .minLeadTimeHours(2).maxAdvanceBookingDays(30).cancellationDeadlineHours(2).build());
        when(timeSlotRepository.save(any(TenantTimeSlot.class))).thenAnswer(inv -> inv.getArgument(0));
        when(appointmentRepository.save(any(TenantAppointment.class))).thenAnswer(inv -> inv.getArgument(0));
        // Cuộc hẹn CONFIRMED của khách PHONE trên slot-001 (ngày mai 09:00, capacity 1, BOOKED)
        oldSlot = slot("slot-001", svc, LocalDateTime.of(LocalDate.now().plusDays(1), LocalTime.of(9, 0)), TimeSlotStatus.BOOKED, 1, 1);
        apt = TenantAppointment.builder().id(APT_ID).appointmentCode("APT-20991201-0001").userId("user-001")
                .service(svc).slot(oldSlot).customerName("Nguyễn Thị Hồng").customerPhone(PHONE).qrToken("NTQR-X")
                .status(AppointmentStatus.CONFIRMED).build();
        when(appointmentRepository.findByIdWithDetails(APT_ID)).thenReturn(Optional.of(apt));
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    private TenantTimeSlot slot(String id, TenantService service, LocalDateTime start, TimeSlotStatus status, int capacity, int booked) {
        TenantTimeSlot s = TenantTimeSlot.builder().id(id).service(service).workDate(start.toLocalDate())
                .slotStart(start.toLocalTime()).slotEnd(start.toLocalTime().plusMinutes(15))
                .capacityPerSlot(capacity).bookedCount(booked).status(status).build();
        when(timeSlotRepository.findByIdForUpdate(id)).thenReturn(Optional.of(s));
        return s;
    }

    /** Slot mới slot-002 cùng dịch vụ, AVAILABLE, bắt đầu tại thời điểm {@code start}. */
    private TenantTimeSlot newSlot(LocalDateTime start) {
        return slot("slot-002", svc, start, TimeSlotStatus.AVAILABLE, 1, 0);
    }

    private static RescheduleAppointmentRequest req(String phone, String newSlotId, String token) {
        return RescheduleAppointmentRequest.builder().customerPhone(phone).newSlotId(newSlotId).holdingToken(token).build();
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    /** Sau khi bị từ chối: cuộc hẹn vẫn ở slot cũ, slot cũ giữ nguyên sức chứa, không lưu gì. */
    private void assertUnchanged() {
        assertSame(oldSlot, apt.getSlot(), "Bị từ chối nhưng cuộc hẹn đã bị chuyển slot");
        assertEquals(1, oldSlot.getBookedCount(), "Bị từ chối nhưng slot cũ đã bị giải phóng");
        assertEquals(TimeSlotStatus.BOOKED, oldSlot.getStatus());
        verify(appointmentRepository, never()).save(any(TenantAppointment.class));
    }

    @Test
    @DisplayName("UTCID01 [N] Khách đổi sang slot ngày khác → slot cũ AVAILABLE, slot mới BOOKED, đồng bộ Valkey 2 ngày")
    void utcid01_doiSangSlotNgayKhac() {
        TenantTimeSlot ns = newSlot(LocalDateTime.of(LocalDate.now().plusDays(3), LocalTime.of(10, 0)));
        AppointmentResponse r = service.rescheduleAppointment(APT_ID, req(PHONE, "slot-002", null), null, false);
        assertEquals("slot-002", r.getSlotId());
        assertEquals(ns.getWorkDate(), r.getWorkDate());
        assertEquals(AppointmentStatus.CONFIRMED, r.getStatus());
        assertEquals(0, oldSlot.getBookedCount());
        assertEquals(TimeSlotStatus.AVAILABLE, oldSlot.getStatus());
        assertEquals(1, ns.getBookedCount());
        assertEquals(TimeSlotStatus.BOOKED, ns.getStatus());
        assertTrue(r.getCanModify());
        verify(slotGenerator).syncAvailableSlotsToValkey("svc-001", oldSlot.getWorkDate());
        verify(slotGenerator).syncAvailableSlotsToValkey("svc-001", ns.getWorkDate());
    }

    @Test
    @DisplayName("UTCID02 [N] Đổi sang slot cùng ngày → chỉ đồng bộ Valkey một lần")
    void utcid02_doiSangSlotCungNgay() {
        TenantTimeSlot ns = newSlot(LocalDateTime.of(oldSlot.getWorkDate(), LocalTime.of(15, 0)));
        AppointmentResponse r = service.rescheduleAppointment(APT_ID, req(PHONE, "slot-002", null), null, false);
        assertEquals("slot-002", r.getSlotId());
        assertEquals(TimeSlotStatus.BOOKED, ns.getStatus());
        verify(slotGenerator, times(1)).syncAvailableSlotsToValkey("svc-001", oldSlot.getWorkDate());
    }

    @Test
    @DisplayName("UTCID03 [N] Quản trị viên đổi sang slot chỉ cách 30 phút (bỏ qua min_lead_time)")
    void utcid03_quanTriVienBoQuaLeadTime() {
        LocalDateTime soon = LocalDateTime.now().plusMinutes(30);
        if (!soon.toLocalDate().equals(LocalDate.now())) {
            soon = LocalDateTime.now().plusMinutes(1);
        }
        newSlot(soon);
        assertEquals("slot-002", service.rescheduleAppointment(APT_ID, req(null, "slot-002", null), "admin-sub", true).getSlotId());
    }

    @Test
    @DisplayName("UTCID04 [N] Slot mới đang HOLDING bằng token của chính khách → đổi thành công, token bị xóa")
    void utcid04_slotMoiDoChinhKhachGiu() {
        TenantTimeSlot ns = newSlot(LocalDateTime.of(LocalDate.now().plusDays(2), LocalTime.of(9, 0)));
        ns.setStatus(TimeSlotStatus.HOLDING);
        ns.setHoldingToken("tok-001");
        ns.setHoldingExpiresAt(LocalDateTime.now().plusMinutes(5));
        assertEquals("slot-002", service.rescheduleAppointment(APT_ID, req(PHONE, "slot-002", " tok-001 "), null, false).getSlotId());
        assertNull(ns.getHoldingToken());
        assertEquals(TimeSlotStatus.BOOKED, ns.getStatus());
    }

    @Test
    @DisplayName("UTCID05 [B] Slot mới trùng slot hiện tại → trả về cuộc hẹn không đổi, không thay đổi sức chứa")
    void utcid05_slotMoiTrungSlotHienTai() {
        AppointmentResponse r = service.rescheduleAppointment(APT_ID, req(PHONE, " slot-001 ", null), null, false);
        assertEquals("slot-001", r.getSlotId());
        assertEquals(1, oldSlot.getBookedCount());
        assertEquals(TimeSlotStatus.BOOKED, oldSlot.getStatus());
        verify(appointmentRepository, never()).save(any(TenantAppointment.class));
    }

    @Test
    @DisplayName("UTCID06 [A] request = null → INVALID_CUSTOMER_INFO")
    void utcid06_requestNull() {
        assertError(AppointmentErrorCode.INVALID_CUSTOMER_INFO, () -> service.rescheduleAppointment(APT_ID, null, null, false));
        assertUnchanged();
    }

    @Test
    @DisplayName("UTCID07 [A] newSlotId chỉ có khoảng trắng → INVALID_CUSTOMER_INFO")
    void utcid07_newSlotIdRong() {
        BaseException ex = assertError(AppointmentErrorCode.INVALID_CUSTOMER_INFO, () -> service.rescheduleAppointment(APT_ID, req(PHONE, "  ", null), null, false));
        assertEquals("Mã khung giờ mới là bắt buộc.", ex.getMessage());
        assertUnchanged();
    }

    @Test
    @DisplayName("UTCID08 [A] SĐT không khớp, chưa đăng nhập → APPOINTMENT_NOT_FOUND")
    void utcid08_sdtKhongKhop() {
        newSlot(LocalDateTime.of(LocalDate.now().plusDays(3), LocalTime.of(10, 0)));
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> service.rescheduleAppointment(APT_ID, req("0999999999", "slot-002", null), null, false));
        assertUnchanged();
    }

    @Test
    @DisplayName("UTCID09 [A] Cuộc hẹn đã CANCELLED → APPOINTMENT_NOT_CONFIRMED")
    void utcid09_cuocHenDaHuy() {
        apt.setStatus(AppointmentStatus.CANCELLED);
        newSlot(LocalDateTime.of(LocalDate.now().plusDays(3), LocalTime.of(10, 0)));
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_CONFIRMED, () -> service.rescheduleAppointment(APT_ID, req(PHONE, "slot-002", null), null, false));
        assertUnchanged();
    }

    @Test
    @DisplayName("UTCID10 [A] Khách đổi lịch khi cuộc hẹn chỉ còn 1 giờ → CANCELLATION_DEADLINE_PASSED")
    void utcid10_khachDoiQuaHanChot() {
        LocalDateTime inOneHour = LocalDateTime.now().plusHours(1);
        oldSlot.setWorkDate(inOneHour.toLocalDate());
        oldSlot.setSlotStart(inOneHour.toLocalTime());
        newSlot(LocalDateTime.of(LocalDate.now().plusDays(3), LocalTime.of(10, 0)));
        assertError(AppointmentErrorCode.CANCELLATION_DEADLINE_PASSED, () -> service.rescheduleAppointment(APT_ID, req(PHONE, "slot-002", null), null, false));
        assertUnchanged();
    }

    @Test
    @DisplayName("UTCID11 [A] Không khóa được slot cũ (đã bị xóa) → APPOINTMENT_NOT_FOUND")
    void utcid11_slotCuKhongTonTai() {
        when(timeSlotRepository.findByIdForUpdate("slot-001")).thenReturn(Optional.empty());
        newSlot(LocalDateTime.of(LocalDate.now().plusDays(3), LocalTime.of(10, 0)));
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> service.rescheduleAppointment(APT_ID, req(PHONE, "slot-002", null), null, false));
        assertUnchanged();
    }

    @Test
    @DisplayName("UTCID12 [A] Slot mới không tồn tại → APPOINTMENT_NOT_FOUND")
    void utcid12_slotMoiKhongTonTai() {
        when(timeSlotRepository.findByIdForUpdate("slot-404")).thenReturn(Optional.empty());
        BaseException ex = assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> service.rescheduleAppointment(APT_ID, req(PHONE, "slot-404", null), null, false));
        assertEquals("Khung giờ mới không tồn tại.", ex.getMessage());
        assertUnchanged();
    }

    @Test
    @DisplayName("UTCID13 [B] Slot mới ở ngày hôm nay + 31 (vượt max_advance_booking_days = 30) → BOOKING_WINDOW_INVALID")
    void utcid13_slotMoiVuotCuaSoMoLich() {
        newSlot(LocalDateTime.of(LocalDate.now().plusDays(31), LocalTime.of(10, 0)));
        assertError(AppointmentErrorCode.BOOKING_WINDOW_INVALID, () -> service.rescheduleAppointment(APT_ID, req(PHONE, "slot-002", null), null, false));
        assertUnchanged();
    }

    @Test
    @DisplayName("UTCID14 [B] Slot mới ở ngày hôm nay + 30 (biên trên cửa sổ mở lịch) → đổi thành công")
    void utcid14_slotMoiBienTrenCuaSoMoLich() {
        newSlot(LocalDateTime.of(LocalDate.now().plusDays(30), LocalTime.of(10, 0)));
        assertEquals("slot-002", service.rescheduleAppointment(APT_ID, req(PHONE, "slot-002", null), null, false).getSlotId());
    }

    @Test
    @DisplayName("UTCID15 [A] Khách đổi sang slot chỉ cách 1 giờ (min_lead_time = 2 giờ) → LEAD_TIME_VIOLATED")
    void utcid15_slotMoiViPhamLeadTime() {
        LocalDateTime inOneHour = LocalDateTime.now().plusHours(1);
        if (!inOneHour.toLocalDate().equals(LocalDate.now())) {
            inOneHour = LocalDateTime.now().plusSeconds(30);
        }
        newSlot(inOneHour);
        assertError(AppointmentErrorCode.LEAD_TIME_VIOLATED, () -> service.rescheduleAppointment(APT_ID, req(PHONE, "slot-002", null), null, false));
        assertUnchanged();
    }

    @Test
    @DisplayName("UTCID16 [A] Slot mới đã BOOKED → SLOT_UNAVAILABLE")
    void utcid16_slotMoiDaBooked() {
        TenantTimeSlot ns = newSlot(LocalDateTime.of(LocalDate.now().plusDays(3), LocalTime.of(10, 0)));
        ns.setStatus(TimeSlotStatus.BOOKED);
        ns.setBookedCount(1);
        assertError(AppointmentErrorCode.SLOT_UNAVAILABLE, () -> service.rescheduleAppointment(APT_ID, req(PHONE, "slot-002", null), null, false));
        assertUnchanged();
    }

    @Test
    @DisplayName("UTCID17 [A] Slot mới đang được người khác giữ chỗ (còn hạn) → SLOT_UNAVAILABLE")
    void utcid17_slotMoiDoNguoiKhacGiu() {
        TenantTimeSlot ns = newSlot(LocalDateTime.of(LocalDate.now().plusDays(3), LocalTime.of(10, 0)));
        ns.setStatus(TimeSlotStatus.HOLDING);
        ns.setHoldingToken("tok-nguoi-khac");
        ns.setHoldingExpiresAt(LocalDateTime.now().plusMinutes(5));
        assertError(AppointmentErrorCode.SLOT_UNAVAILABLE, () -> service.rescheduleAppointment(APT_ID, req(PHONE, "slot-002", null), null, false));
        assertEquals("tok-nguoi-khac", ns.getHoldingToken());
        assertUnchanged();
    }

    @Test
    @DisplayName("UTCID18 [B] Slot mới HOLDING nhưng phiên giữ đã hết hạn → được đổi vào")
    void utcid18_slotMoiHoldingDaHetHan() {
        TenantTimeSlot ns = newSlot(LocalDateTime.of(LocalDate.now().plusDays(3), LocalTime.of(10, 0)));
        ns.setStatus(TimeSlotStatus.HOLDING);
        ns.setHoldingToken("tok-nguoi-khac");
        ns.setHoldingExpiresAt(LocalDateTime.now().minusMinutes(1));
        assertEquals("slot-002", service.rescheduleAppointment(APT_ID, req(PHONE, "slot-002", null), null, false).getSlotId());
        assertEquals(TimeSlotStatus.BOOKED, ns.getStatus());
    }

    @Test
    @DisplayName("UTCID19 [A] Slot mới thuộc dịch vụ khác → phải bị từ chối, cuộc hẹn giữ nguyên dịch vụ")
    void utcid19_slotMoiThuocDichVuKhac() {
        TenantService other = TenantService.builder().id("svc-002").serviceCode("XN").serviceName("Xét nghiệm máu").build();
        TenantTimeSlot ns = slot("slot-002", other, LocalDateTime.of(LocalDate.now().plusDays(3), LocalTime.of(10, 0)), TimeSlotStatus.AVAILABLE, 1, 0);
        Executable call = () -> service.rescheduleAppointment(APT_ID, req(PHONE, "slot-002", null), null, false);
        assertThrows(BaseException.class, call,
                () -> "Đổi khung giờ sang slot của dịch vụ \"Xét nghiệm máu\" được chấp nhận: cuộc hẹn bị đổi luôn dịch vụ thành " + apt.getService().getId());
        assertEquals("svc-001", apt.getService().getId());
        assertEquals(0, ns.getBookedCount());
        assertUnchanged();
    }

    @Test
    @DisplayName("UTCID20 [A] SĐT đã có lịch hẹn CONFIRMED ở slot mới → CUSTOMER_DOUBLE_BOOKING")
    void utcid20_trungLichTaiSlotMoi() {
        TenantTimeSlot ns = slot("slot-002", svc, LocalDateTime.of(LocalDate.now().plusDays(3), LocalTime.of(10, 0)), TimeSlotStatus.AVAILABLE, 3, 1);
        when(appointmentRepository.existsBySlotIdAndCustomerPhoneAndStatusIn(eq("slot-002"), eq(PHONE), anyList())).thenReturn(true);
        BaseException ex = assertThrows(BaseException.class,
                () -> service.rescheduleAppointment(APT_ID, req(PHONE, "slot-002", null), null, false),
                () -> "Đổi lịch vào slot-002 được chấp nhận dù SĐT " + PHONE + " đã có lịch hẹn CONFIRMED tại đó (bookedCount slot mới tăng lên " + ns.getBookedCount() + ")");
        assertEquals(AppointmentErrorCode.CUSTOMER_DOUBLE_BOOKING.code(), ex.getCode());
        assertEquals(1, ns.getBookedCount());
        assertUnchanged();
    }
}
