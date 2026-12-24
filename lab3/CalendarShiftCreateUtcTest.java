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
import com.nextturn.enums.StaffRole;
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
 * U14 – Tạo ca trực (một ngày hoặc lặp lại) và kích hoạt sinh khung giờ (REQ-CAL-01).
 * Mã được kiểm thử: com.nextturn.service.calendar.impl.TenantCalendarServiceImpl#createShifts (repo NextTurn, branch main, commit 01ea0f6; cập nhật cho commit 5a9c615: chỉ nhân viên SPECIALIST được phân ca – CAL_020, thêm UTCID27–28).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F03 Ca trực - Khung giờ, bảng U14.
 */
@DisplayName("U14 - TenantCalendarServiceImpl.createShifts(request)")
class CalendarShiftCreateUtcTest {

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
        staff = TenantStaff.builder().id("staff-001").staffCode("STF-000001").fullName("Nguyen Van An").role(StaffRole.SPECIALIST).status(StaffStatus.ACTIVE).build();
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

    private static CreateShiftRequest req(LocalDate date, String start, String end) {
        return CreateShiftRequest.builder().staffId("staff-001").serviceId("svc-001").workDate(date)
                .shiftStart(t(start)).shiftEnd(t(end)).build();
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
    @DisplayName("UTCID01 [N] Tạo ca một ngày hợp lệ 08:00–12:00")
    void utcid01_taoCaMotNgayHopLe0800() {
        List<ShiftResponse> r = service.createShifts(req(D, "08:00", "12:00"));
        assertEquals(1, r.size());
        assertEquals(ShiftStatus.SCHEDULED, r.get(0).getStatus());
        assertEquals(D, r.get(0).getWorkDate());
        assertEquals("staff-001", r.get(0).getStaffId());
        assertEquals("svc-001", r.get(0).getServiceId());
        verify(shiftRepository).flush();
        verify(slotGenerator, times(1)).generateTimeSlotsForShift(any(TenantShift.class));
    }

    @Test
    @DisplayName("UTCID02 [B] Ngày làm việc đúng bằng hôm nay (biên dưới)")
    void utcid02_ngayLamViecDungBangHomNayBien() {
        List<ShiftResponse> r = service.createShifts(req(LocalDate.now(), "08:00", "12:00"));
        assertEquals(1, r.size());
        assertEquals(LocalDate.now(), r.get(0).getWorkDate());
    }

    @Test
    @DisplayName("UTCID03 [B] Ngày làm việc là hôm qua (lệch 1 ngày)")
    void utcid03_ngayLamViecLaHomQuaLech1() {
        assertError(CalendarErrorCode.DATE_IN_PAST, () -> service.createShifts(req(LocalDate.now().minusDays(1), "08:00", "12:00")));
        verify(shiftRepository, never()).save(any());
        verifyNoInteractions(slotGenerator);
    }

    @Test
    @DisplayName("UTCID04 [B] Thời lượng ca đúng bằng T (08:00–08:30)")
    void utcid04_thoiLuongCaDungBangT0800() {
        List<ShiftResponse> r = service.createShifts(req(D, "08:00", "08:30"));
        assertEquals(1, r.size());
        assertEquals(t("08:30"), r.get(0).getShiftEnd());
    }

    @Test
    @DisplayName("UTCID05 [B] Thời lượng ca ít hơn T 1 phút (08:00–08:29)")
    void utcid05_thoiLuongCaItHonT1Phut() {
        BaseException ex = assertError(CalendarErrorCode.DURATION_TOO_SHORT, () -> service.createShifts(req(D, "08:00", "08:29")));
        assertTrue(ex.getMessage().contains("(29 phút)") && ex.getMessage().contains("(30 phút)"), ex.getMessage());
        verify(shiftRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID06 [B] Dịch vụ chưa khai báo T → dùng mặc định 15 phút, ca 08:00–08:15 hợp lệ")
    void utcid06_dichVuChuaKhaiBaoTDungMac() {
        svc.setStandardDuration(null);
        assertEquals(1, service.createShifts(req(D, "08:00", "08:15")).size());
    }

    @Test
    @DisplayName("UTCID07 [B] Dịch vụ chưa khai báo T, ca 08:00–08:14 (ít hơn 15 phút)")
    void utcid07_dichVuChuaKhaiBaoTCa08() {
        svc.setStandardDuration(null);
        BaseException ex = assertError(CalendarErrorCode.DURATION_TOO_SHORT, () -> service.createShifts(req(D, "08:00", "08:14")));
        assertTrue(ex.getMessage().contains("(15 phút)"), ex.getMessage());
    }

    @Test
    @DisplayName("UTCID08 [B] Giờ bắt đầu bằng giờ kết thúc (08:00–08:00)")
    void utcid08_gioBatDauBangGioKetThuc08() {
        assertError(CalendarErrorCode.TIME_WINDOW_INVALID, () -> service.createShifts(req(D, "08:00", "08:00")));
        verify(shiftRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID09 [A] Giờ bắt đầu sau giờ kết thúc (12:00–08:00)")
    void utcid09_gioBatDauSauGioKetThuc12() {
        assertError(CalendarErrorCode.TIME_WINDOW_INVALID, () -> service.createShifts(req(D, "12:00", "08:00")));
    }

    @Test
    @DisplayName("UTCID10 [B] Ca kết thúc lúc nửa đêm (22:00–00:00) bị từ chối")
    void utcid10_caKetThucLucNuaDem2200() {
        assertError(CalendarErrorCode.TIME_WINDOW_INVALID, () -> service.createShifts(req(D, "22:00", "00:00")));
    }

    @Test
    @DisplayName("UTCID11 [B] Ca kết thúc sát nửa đêm (23:00–23:59)")
    void utcid11_caKetThucSatNuaDem2300() {
        List<ShiftResponse> r = service.createShifts(req(D, "23:00", "23:59"));
        assertEquals(t("23:59"), r.get(0).getShiftEnd());
    }

    @Test
    @DisplayName("UTCID12 [A] Chồng lấn ca 10:00–14:00 đã có của nhân viên")
    void utcid12_chongLanCa10001400Da() {
        TenantShift old = TenantShift.builder().id("shift-old").staff(staff).workDate(D).shiftStart(t("10:00")).shiftEnd(t("14:00")).build();
        when(shiftRepository.findOverlappingShifts("staff-001", D, t("08:00"), t("12:00"))).thenReturn(List.of(old));
        BaseException ex = assertError(CalendarErrorCode.SHIFT_OVERLAPPING, () -> service.createShifts(req(D, "08:00", "12:00")));
        assertEquals("Nhân viên đã được phân công ca trực khác từ 10:00 đến 14:00 trong ngày này. Vui lòng kiểm tra lại.", ex.getMessage());
        verify(shiftRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID13 [A] Nhân viên không tồn tại")
    void utcid13_nhanVienKhongTonTai() {
        CreateShiftRequest r = req(D, "08:00", "12:00");
        r.setStaffId("staff-404");
        assertError(CalendarErrorCode.STAFF_NOT_FOUND, () -> service.createShifts(r));
        verify(shiftRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID14 [A] Nhân viên đang INACTIVE")
    void utcid14_nhanVienDangInactive() {
        staff.setStatus(StaffStatus.INACTIVE);
        assertError(CalendarErrorCode.STAFF_NOT_ACTIVE, () -> service.createShifts(req(D, "08:00", "12:00")));
    }

    @Test
    @DisplayName("UTCID15 [A] Dịch vụ không tồn tại")
    void utcid15_dichVuKhongTonTai() {
        CreateShiftRequest r = req(D, "08:00", "12:00");
        r.setServiceId("svc-404");
        assertError(CalendarErrorCode.SERVICE_NOT_FOUND, () -> service.createShifts(r));
    }

    @Test
    @DisplayName("UTCID16 [A] Nhân viên không được phân công dịch vụ đã chọn")
    void utcid16_nhanVienKhongDuocPhanCongDichVu() {
        when(staffServiceRepository.existsByStaffIdAndServiceId("staff-001", "svc-001")).thenReturn(false);
        assertError(CalendarErrorCode.SERVICE_NOT_ASSIGNED, () -> service.createShifts(req(D, "08:00", "12:00")));
    }

    @Test
    @DisplayName("UTCID17 [N] Không gửi serviceId, nhân viên có đúng 1 dịch vụ → dùng dịch vụ đó")
    void utcid17_khongGuiServiceidNhanVienCoDung1() {
        when(staffServiceRepository.findByStaffIdWithService("staff-001")).thenReturn(List.of(TenantStaffServiceAssignment.builder().id("as-1").staff(staff).service(svc).build()));
        CreateShiftRequest r = req(D, "08:00", "12:00");
        r.setServiceId(null);
        assertEquals("svc-001", service.createShifts(r).get(0).getServiceId());
    }

    @Test
    @DisplayName("UTCID18 [A] Không gửi serviceId, nhân viên có 2 dịch vụ")
    void utcid18_khongGuiServiceidNhanVienCo2Dich() {
        TenantService other = TenantService.builder().id("svc-002").standardDuration(20).build();
        when(staffServiceRepository.findByStaffIdWithService("staff-001")).thenReturn(List.of(
                TenantStaffServiceAssignment.builder().id("as-1").staff(staff).service(svc).build(),
                TenantStaffServiceAssignment.builder().id("as-2").staff(staff).service(other).build()));
        CreateShiftRequest r = req(D, "08:00", "12:00");
        r.setServiceId(null);
        assertError(CalendarErrorCode.SERVICE_REQUIRED_FOR_MULTI_SERVICE_STAFF, () -> service.createShifts(r));
    }

    @Test
    @DisplayName("UTCID19 [B] serviceId chỉ có khoảng trắng, nhân viên chưa có dịch vụ nào")
    void utcid19_serviceidChiCoKhoangTrangNhanVienChua() {
        CreateShiftRequest r = req(D, "08:00", "12:00");
        r.setServiceId("   ");
        assertError(CalendarErrorCode.STAFF_NO_SERVICE, () -> service.createShifts(r));
    }

    @Test
    @DisplayName("UTCID20 [N] Lặp từ Thứ Hai đến Chủ nhật vào Thứ 2/4/6 → 3 ca")
    void utcid20_lapTuThuHaiDenChuNhatVao() {
        CreateShiftRequest r = req(D, "08:00", "12:00");
        r.setRepeatUntil(D.plusDays(6));
        r.setRepeatDays(List.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY));
        List<ShiftResponse> res = service.createShifts(r);
        assertEquals(List.of(D, D.plusDays(2), D.plusDays(4)), res.stream().map(ShiftResponse::getWorkDate).collect(Collectors.toList()));
        verify(slotGenerator, times(3)).generateTimeSlotsForShift(any(TenantShift.class));
    }

    @Test
    @DisplayName("UTCID21 [B] Lặp với repeatDays rỗng → mọi ngày trong khoảng (7 ca)")
    void utcid21_lapVoiRepeatdaysRongMoiNgayTrongKhoang() {
        CreateShiftRequest r = req(D, "08:00", "12:00");
        r.setRepeatUntil(D.plusDays(6));
        r.setRepeatDays(List.of());
        assertEquals(7, service.createShifts(r).size());
    }

    @Test
    @DisplayName("UTCID22 [B] repeatUntil đúng bằng workDate → 1 ca")
    void utcid22_repeatuntilDungBangWorkdate1Ca() {
        CreateShiftRequest r = req(D, "08:00", "12:00");
        r.setRepeatUntil(D);
        assertEquals(1, service.createShifts(r).size());
    }

    @Test
    @DisplayName("UTCID23 [B] repeatUntil trước workDate 1 ngày")
    void utcid23_repeatuntilTruocWorkdate1Ngay() {
        CreateShiftRequest r = req(D, "08:00", "12:00");
        r.setRepeatUntil(D.minusDays(1));
        BaseException ex = assertError(CalendarErrorCode.TIME_WINDOW_INVALID, () -> service.createShifts(r));
        assertEquals("Ngày kết thúc lặp lại phải lớn hơn hoặc bằng ngày bắt đầu.", ex.getMessage());
    }

    @Test
    @DisplayName("UTCID24 [A] Lặp Thứ Hai–Thứ Bảy nhưng chỉ chọn Chủ nhật")
    void utcid24_lapThuHaiThuBayNhungChiChon() {
        CreateShiftRequest r = req(D, "08:00", "12:00");
        r.setRepeatUntil(D.plusDays(5));
        r.setRepeatDays(List.of(DayOfWeek.SUNDAY));
        BaseException ex = assertError(CalendarErrorCode.TIME_WINDOW_INVALID, () -> service.createShifts(r));
        assertEquals("Không có ngày nào phù hợp với cấu hình lặp lại ca trực.", ex.getMessage());
    }

    @Test
    @DisplayName("UTCID25 [A] Lặp 3 ngày, ngày thứ 2 chồng lấn → không lưu ca nào")
    void utcid25_lap3NgayNgayThu2ChongLan() {
        TenantShift old = TenantShift.builder().id("shift-old").staff(staff).workDate(D.plusDays(1)).shiftStart(t("09:00")).shiftEnd(t("10:00")).build();
        when(shiftRepository.findOverlappingShifts(eq("staff-001"), eq(D.plusDays(1)), any(), any())).thenReturn(List.of(old));
        CreateShiftRequest r = req(D, "08:00", "12:00");
        r.setRepeatUntil(D.plusDays(2));
        assertError(CalendarErrorCode.SHIFT_OVERLAPPING, () -> service.createShifts(r));
        verify(shiftRepository, never()).save(any());
        verifyNoInteractions(slotGenerator);
    }

    @Test
    @DisplayName("UTCID26 [B] Lặp bắt đầu từ hôm qua → từ chối, không lưu ca nào")
    void utcid26_lapBatDauTuHomQuaTuChoi() {
        CreateShiftRequest r = req(LocalDate.now().minusDays(1), "08:00", "12:00");
        r.setRepeatUntil(LocalDate.now().plusDays(2));
        assertError(CalendarErrorCode.DATE_IN_PAST, () -> service.createShifts(r));
        verify(shiftRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID27 [A] Nhân viên quầy (COUNTER) → không được phân ca")
    void utcid27_nhanVienQuayCounterKhongDuocPhanCa() {
        staff.setRole(StaffRole.COUNTER);
        assertError(CalendarErrorCode.STAFF_NOT_SPECIALIST, () -> service.createShifts(req(D, "08:00", "12:00")));
        verify(shiftRepository, never()).save(any());
        verifyNoInteractions(slotGenerator);
    }

    @Test
    @DisplayName("UTCID28 [A] Quản trị viên (ADMIN) → không được phân ca")
    void utcid28_quanTriVienAdminKhongDuocPhanCa() {
        staff.setRole(StaffRole.ADMIN);
        assertError(CalendarErrorCode.STAFF_NOT_SPECIALIST, () -> service.createShifts(req(D, "08:00", "12:00")));
        verify(shiftRepository, never()).save(any());
    }
}
