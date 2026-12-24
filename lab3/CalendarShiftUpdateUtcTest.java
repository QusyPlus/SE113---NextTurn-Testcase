package com.nextturn.lab3;

import com.nextturn.constant.ValkeyKeyConstant;
import com.nextturn.dto.calendar.CalendarSettingsRequest;
import com.nextturn.dto.calendar.CalendarSettingsResponse;
import com.nextturn.dto.calendar.CreateShiftRequest;
import com.nextturn.dto.calendar.ShiftResponse;
import com.nextturn.dto.calendar.SlotHoldingResponse;
import com.nextturn.dto.calendar.TimeSlotResponse;
import com.nextturn.dto.calendar.UpdateShiftRequest;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantSettings;
import com.nextturn.entity.TenantShift;
import com.nextturn.entity.TenantStaff;
import com.nextturn.entity.TenantStaffServiceAssignment;
import com.nextturn.entity.TenantTimeSlot;
import com.nextturn.enums.ShiftStatus;
import com.nextturn.enums.StaffStatus;
import com.nextturn.enums.TimeSlotStatus;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.calendar.CalendarErrorCode;
import com.nextturn.exception.tenant.TenantErrorCode;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.repository.calendar.TenantSettingsRepository;
import com.nextturn.repository.calendar.TenantShiftRepository;
import com.nextturn.repository.calendar.TenantTimeSlotRepository;
import com.nextturn.repository.service.TenantServiceRepository;
import com.nextturn.repository.staff.TenantStaffRepository;
import com.nextturn.repository.staff.TenantStaffServiceRepository;
import com.nextturn.service.calendar.TenantTimeSlotGeneratorService;
import com.nextturn.service.calendar.impl.TenantCalendarServiceImpl;
import com.nextturn.service.calendar.impl.TenantCalendarSettingsServiceImpl;
import com.nextturn.service.calendar.impl.TenantCalendarValidatorImpl;
import com.nextturn.service.calendar.impl.TenantTimeSlotGeneratorServiceImpl;
import com.nextturn.service.calendar.impl.TenantTimeSlotHoldingServiceImpl;
import com.nextturn.service.tenant.TenantCacheService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * U18 – Điều chỉnh / rút ngắn ca trực, chặn khi phần bị cắt có lịch hẹn (REQ-CAL-04).
 * Mã được kiểm thử: com.nextturn.service.calendar.impl.TenantCalendarServiceImpl#updateShift (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F03 Ca trực - Khung giờ, bảng U18.
 */
@DisplayName("U18 - TenantCalendarServiceImpl.updateShift(shiftId, request)")
class CalendarShiftUpdateUtcTest {

    private static final String TENANT = "clinic-a";
    /** Ngày làm việc ở tương lai xa (Thứ Hai) để kết quả không phụ thuộc ngày chạy test. */
    private static final LocalDate D = LocalDate.of(2099, 3, 2);

    private TenantStaffRepository staffRepository;
    private TenantServiceRepository serviceRepository;
    private TenantStaffServiceRepository staffServiceRepository;
    private TenantShiftRepository shiftRepository;
    private TenantTimeSlotRepository timeSlotRepository;
    private TenantTimeSlotGeneratorService slotGenerator;
    private TenantCalendarServiceImpl service;
    private TenantStaff staff;
    private TenantService svc;

    @BeforeEach
    void setUp() {
        staffRepository = mock(TenantStaffRepository.class);
        serviceRepository = mock(TenantServiceRepository.class);
        staffServiceRepository = mock(TenantStaffServiceRepository.class);
        shiftRepository = mock(TenantShiftRepository.class);
        timeSlotRepository = mock(TenantTimeSlotRepository.class);
        slotGenerator = mock(TenantTimeSlotGeneratorService.class);
        // Bộ kiểm tra hợp lệ dùng lớp thật (TenantCalendarValidatorImpl), chỉ repository là giả lập.
        TenantCalendarValidatorImpl validator = new TenantCalendarValidatorImpl(staffRepository, serviceRepository, staffServiceRepository, shiftRepository);
        service = new TenantCalendarServiceImpl(shiftRepository, timeSlotRepository, validator, slotGenerator, null);
        TenantContextHolder.setTenantCode(TENANT);
        staff = TenantStaff.builder().id("staff-001").staffCode("STF-000001").fullName("Nguyen Van An").status(StaffStatus.ACTIVE).build();
        svc = TenantService.builder().id("svc-001").serviceCode("SV-01").serviceName("Kham tong quat").standardDuration(30).build();
        when(staffRepository.findByIdAndIsDeletedFalse("staff-001")).thenReturn(Optional.of(staff));
        when(serviceRepository.findByIdAndIsDeletedFalse("svc-001")).thenReturn(Optional.of(svc));
        when(staffServiceRepository.existsByStaffIdAndServiceId("staff-001", "svc-001")).thenReturn(true);
        when(shiftRepository.save(any(TenantShift.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    /** Ca shift-001: staff-001, svc-001, ngày D, 08:00–12:00. */
    private TenantShift existing(ShiftStatus status) {
        TenantShift s = TenantShift.builder().id("shift-001").staff(staff).service(svc).workDate(D)
                .shiftStart(t("08:00")).shiftEnd(t("12:00")).status(status).build();
        when(shiftRepository.findByIdWithDetails("shift-001")).thenReturn(Optional.of(s));
        return s;
    }

    private ShiftResponse update(String start, String end) {
        return service.updateShift("shift-001", UpdateShiftRequest.builder().shiftStart(t(start)).shiftEnd(t(end)).build());
    }

    /** Một khung giờ [start, end) đã có `booked` khách; hai truy vấn đếm áp dụng đúng điều kiện slotStart >= :start AND slotEnd <= :end của JPQL. */
    private void bookedSlot(String start, String end, int booked) {
        LocalTime ss = t(start);
        LocalTime se = t(end);
        when(timeSlotRepository.sumBookedCountInWindow(eq("svc-001"), eq(D), any(), any()))
                .thenAnswer(inv -> inside(inv, ss, se) ? (long) booked : 0L);
        when(timeSlotRepository.countBookedSlotsInWindow(eq("svc-001"), eq(D), any(), any()))
                .thenAnswer(inv -> inside(inv, ss, se) ? 1L : 0L);
    }

    private static boolean inside(InvocationOnMock inv, LocalTime slotStart, LocalTime slotEnd) {
        LocalTime from = inv.getArgument(2);
        LocalTime to = inv.getArgument(3);
        return !slotStart.isBefore(from) && !slotEnd.isAfter(to);
    }

    /** Kiểm tra lời gọi ném đúng mã lỗi nghiệp vụ; trả về ngoại lệ để kiểm tra thêm thông điệp. */
    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    private static LocalTime t(String hhmm) {
        return LocalTime.parse(hhmm);
    }

    @Test
    @DisplayName("UTCID01 [N] Kéo dài ca 08:00–12:00 thành 07:00–13:00")
    void utcid01_keoDaiCa08001200Thanh() {
        TenantShift s = existing(ShiftStatus.SCHEDULED);
        ShiftResponse r = update("07:00", "13:00");
        assertEquals(t("07:00"), r.getShiftStart());
        assertEquals(t("13:00"), r.getShiftEnd());
        verify(slotGenerator).recalculateSlotsForShiftAdjustment(s, t("08:00"), t("12:00"));
        verify(timeSlotRepository, never()).sumBookedCountInWindow(any(), any(), any(), any());
    }

    @Test
    @DisplayName("UTCID02 [B] Gửi lại đúng giờ cũ 08:00–12:00")
    void utcid02_guiLaiDungGioCu080012() {
        existing(ShiftStatus.SCHEDULED);
        ShiftResponse r = update("08:00", "12:00");
        assertEquals(t("08:00"), r.getShiftStart());
        verify(timeSlotRepository, never()).countBookedSlotsInWindow(any(), any(), any(), any());
    }

    @Test
    @DisplayName("UTCID03 [N] Lùi giờ bắt đầu 08:00 → 09:00, phần cắt không có khách")
    void utcid03_luiGioBatDau08000900() {
        existing(ShiftStatus.SCHEDULED);
        assertEquals(t("09:00"), update("09:00", "12:00").getShiftStart());
        verify(timeSlotRepository).sumBookedCountInWindow("svc-001", D, t("08:00"), t("09:00"));
        verify(timeSlotRepository).countBookedSlotsInWindow("svc-001", D, t("08:00"), t("09:00"));
    }

    @Test
    @DisplayName("UTCID04 [N] Kết thúc sớm 12:00 → 11:00, phần cắt không có khách")
    void utcid04_ketThucSom12001100Phan() {
        existing(ShiftStatus.SCHEDULED);
        assertEquals(t("11:00"), update("08:00", "11:00").getShiftEnd());
        verify(timeSlotRepository).sumBookedCountInWindow("svc-001", D, t("11:00"), t("12:00"));
    }

    @Test
    @DisplayName("UTCID05 [B] Rút ngắn còn đúng T (08:00–08:30)")
    void utcid05_rutNganConDungT080008() {
        existing(ShiftStatus.SCHEDULED);
        assertEquals(t("08:30"), update("08:00", "08:30").getShiftEnd());
    }

    @Test
    @DisplayName("UTCID06 [B] Có khách ở 09:00–09:30, chỉ cắt 08:00–08:30 → cho phép")
    void utcid06_coKhachO09000930Chi() {
        existing(ShiftStatus.SCHEDULED);
        bookedSlot("09:00", "09:30", 1);
        assertEquals(t("08:30"), update("08:30", "12:00").getShiftStart());
    }

    @Test
    @DisplayName("UTCID07 [A] Lùi giờ bắt đầu sang 09:00, slot 08:00–08:30 đã có khách")
    void utcid07_luiGioBatDauSang0900Slot() {
        TenantShift s = existing(ShiftStatus.SCHEDULED);
        bookedSlot("08:00", "08:30", 1);
        assertError(CalendarErrorCode.SHIFT_CANNOT_TRUNCATE_WITH_BOOKED_SLOTS, () -> update("09:00", "12:00"));
        assertEquals(t("08:00"), s.getShiftStart());
        verify(shiftRepository, never()).save(any());
        verifyNoInteractions(slotGenerator);
    }

    @Test
    @DisplayName("UTCID08 [A] Kết thúc sớm 11:00, slot 11:30–12:00 đã có khách")
    void utcid08_ketThucSom1100Slot1130() {
        existing(ShiftStatus.SCHEDULED);
        bookedSlot("11:30", "12:00", 1);
        assertError(CalendarErrorCode.SHIFT_CANNOT_TRUNCATE_WITH_BOOKED_SLOTS, () -> update("08:00", "11:00"));
        verify(shiftRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID09 [A] Bị chặn khi cắt 1 lịch hẹn → thông báo phải ghi đúng \"có 1 lịch hẹn\"")
    void utcid09_biChanKhiCat1LichHenThong() {
        existing(ShiftStatus.SCHEDULED);
        bookedSlot("11:00", "11:30", 1);
        BaseException ex = assertError(CalendarErrorCode.SHIFT_CANNOT_TRUNCATE_WITH_BOOKED_SLOTS, () -> update("08:00", "11:00"));
        assertTrue(ex.getMessage().startsWith("Ca trực hiện có 1 lịch hẹn"), "Thông báo sai số lịch hẹn: " + ex.getMessage());
    }

    @Test
    @DisplayName("UTCID10 [B] Kết thúc sớm 15 phút (11:45) cắt ngang slot 11:30–12:00 đã có khách → phải chặn")
    void utcid10_ketThucSom15Phut1145Cat() {
        TenantShift s = existing(ShiftStatus.SCHEDULED);
        bookedSlot("11:30", "12:00", 1);
        BaseException ex = assertThrows(BaseException.class, () -> update("08:00", "11:45"),
                "Ca đã được rút ngắn còn 08:00–11:45 dù khung giờ 11:30–12:00 đã có khách đặt");
        assertEquals(CalendarErrorCode.SHIFT_CANNOT_TRUNCATE_WITH_BOOKED_SLOTS.code(), ex.getCode());
    }

    @Test
    @DisplayName("UTCID11 [B] Lùi giờ bắt đầu 15 phút (08:15) cắt ngang slot 08:00–08:30 đã có khách → phải chặn")
    void utcid11_luiGioBatDau15Phut0815() {
        existing(ShiftStatus.SCHEDULED);
        bookedSlot("08:00", "08:30", 1);
        BaseException ex = assertThrows(BaseException.class, () -> update("08:15", "12:00"),
                "Ca đã được dời giờ bắt đầu sang 08:15 dù khung giờ 08:00–08:30 đã có khách đặt");
        assertEquals(CalendarErrorCode.SHIFT_CANNOT_TRUNCATE_WITH_BOOKED_SLOTS.code(), ex.getCode());
    }

    @Test
    @DisplayName("UTCID12 [B] Thời lượng mới ít hơn T 1 phút (08:00–08:29)")
    void utcid12_thoiLuongMoiItHonT1Phut() {
        existing(ShiftStatus.SCHEDULED);
        assertError(CalendarErrorCode.DURATION_TOO_SHORT, () -> update("08:00", "08:29"));
        verify(shiftRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID13 [B] Giờ bắt đầu bằng giờ kết thúc (09:00–09:00)")
    void utcid13_gioBatDauBangGioKetThuc09() {
        existing(ShiftStatus.SCHEDULED);
        assertError(CalendarErrorCode.TIME_WINDOW_INVALID, () -> update("09:00", "09:00"));
    }

    @Test
    @DisplayName("UTCID14 [A] Giờ kết thúc trước giờ bắt đầu (12:00–08:00)")
    void utcid14_gioKetThucTruocGioBatDau12() {
        existing(ShiftStatus.SCHEDULED);
        assertError(CalendarErrorCode.TIME_WINDOW_INVALID, () -> update("12:00", "08:00"));
    }

    @Test
    @DisplayName("UTCID15 [A] Kéo dài đến 13:00 chồng lấn ca 12:30–15:00")
    void utcid15_keoDaiDen1300ChongLanCa() {
        existing(ShiftStatus.SCHEDULED);
        TenantShift other = TenantShift.builder().id("shift-002").staff(staff).workDate(D).shiftStart(t("12:30")).shiftEnd(t("15:00")).build();
        when(shiftRepository.findOverlappingShiftsExcludingShift("staff-001", D, t("08:00"), t("13:00"), "shift-001")).thenReturn(List.of(other));
        BaseException ex = assertError(CalendarErrorCode.SHIFT_OVERLAPPING, () -> update("08:00", "13:00"));
        assertTrue(ex.getMessage().contains("từ 12:30 đến 15:00"), ex.getMessage());
    }

    @Test
    @DisplayName("UTCID16 [A] Không tìm thấy ca")
    void utcid16_khongTimThayCa() {
        assertError(CalendarErrorCode.SHIFT_NOT_FOUND, () -> service.updateShift("shift-404", UpdateShiftRequest.builder().shiftStart(t("09:00")).shiftEnd(t("12:00")).build()));
    }

    @Test
    @DisplayName("UTCID17 [A] Ca đã bị hủy")
    void utcid17_caDaBiHuy() {
        existing(ShiftStatus.CANCELLED);
        assertError(CalendarErrorCode.SHIFT_ALREADY_CANCELLED, () -> update("09:00", "12:00"));
        verify(shiftRepository, never()).save(any());
    }
}
