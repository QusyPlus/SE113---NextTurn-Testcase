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
 * U15 – Phân rã ca trực thành các khung giờ và tính hạn ngạch (capacity) (REQ-CAL-02).
 * Mã được kiểm thử: com.nextturn.service.calendar.impl.TenantTimeSlotGeneratorServiceImpl#generateTimeSlotsForShift (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F03 Ca trực - Khung giờ, bảng U15.
 */
@DisplayName("U15 - TenantTimeSlotGeneratorServiceImpl.generateTimeSlotsForShift(shift)")
class CalendarSlotGenerateUtcTest {

    private static final String TENANT = "clinic-a";
    private static final LocalDate D = LocalDate.of(2099, 3, 2);

    private TenantTimeSlotRepository timeSlotRepository;
    private TenantShiftRepository shiftRepository;
    private TenantCacheService cache;
    private TenantTimeSlotGeneratorServiceImpl generator;
    private TenantService svc;

    @BeforeEach
    void setUp() {
        timeSlotRepository = mock(TenantTimeSlotRepository.class);
        shiftRepository = mock(TenantShiftRepository.class);
        cache = mock(TenantCacheService.class);
        generator = new TenantTimeSlotGeneratorServiceImpl(timeSlotRepository, shiftRepository, cache, null);
        TenantContextHolder.setTenantCode(TENANT);
        svc = TenantService.builder().id("svc-001").serviceCode("SV-01").serviceName("Kham tong quat").standardDuration(30).build();
        when(shiftRepository.countActiveStaffCoveringSlot(eq("svc-001"), eq(D), any(), any())).thenReturn(1);
        when(timeSlotRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    private TenantShift shift(String start, String end) {
        return TenantShift.builder().id("shift-001").service(svc).workDate(D).shiftStart(t(start)).shiftEnd(t(end)).status(ShiftStatus.SCHEDULED).build();
    }

    /** Khung giờ đã có trong DB (id slot-old). */
    private TenantTimeSlot existing(String start, String end, int capacity, int booked, TimeSlotStatus status) {
        TenantTimeSlot slot = TenantTimeSlot.builder().id("slot-old").service(svc).workDate(D).slotStart(t(start)).slotEnd(t(end))
                .capacityPerSlot(capacity).bookedCount(booked).status(status).build();
        when(timeSlotRepository.findByServiceIdAndWorkDateAndSlotStartAndSlotEnd("svc-001", D, t(start), t(end))).thenReturn(Optional.of(slot));
        return slot;
    }

    /** Chuỗi "start-end" của các khung giờ, cách nhau bởi dấu phẩy. */
    private static String windows(List<TimeSlotResponse> slots) {
        return slots.stream().map(s -> s.getSlotStart() + "-" + s.getSlotEnd()).collect(Collectors.joining(","));
    }

    private static LocalTime t(String hhmm) {
        return LocalTime.parse(hhmm);
    }

    @Test
    @DisplayName("UTCID01 [N] Ca 08:00–08:30 (đúng T) → 1 khung giờ AVAILABLE")
    void utcid01_ca08000830DungT1() {
        List<TimeSlotResponse> r = generator.generateTimeSlotsForShift(shift("08:00", "08:30"));
        assertEquals("08:00-08:30", windows(r));
        assertEquals(1, r.get(0).getCapacityPerSlot());
        assertEquals(0, r.get(0).getBookedCount());
        assertEquals(TimeSlotStatus.AVAILABLE, r.get(0).getStatus());
        verify(timeSlotRepository).flush();
        verify(cache).cacheTenantSlots(eq(TENANT), eq("svc-001"), eq(D), anyList());
    }

    @Test
    @DisplayName("UTCID02 [N] Ca 08:00–10:00, T = 30 → 4 khung giờ liên tiếp")
    void utcid02_ca08001000T304() {
        List<TimeSlotResponse> r = generator.generateTimeSlotsForShift(shift("08:00", "10:00"));
        assertEquals("08:00-08:30,08:30-09:00,09:00-09:30,09:30-10:00", windows(r));
    }

    @Test
    @DisplayName("UTCID03 [B] Ca 08:00–08:45 (dư 15 phút < T) → chỉ 1 khung giờ")
    void utcid03_ca08000845Du15Phut() {
        assertEquals("08:00-08:30", windows(generator.generateTimeSlotsForShift(shift("08:00", "08:45"))));
    }

    @Test
    @DisplayName("UTCID04 [B] Ca 08:00–08:59 (thiếu 1 phút cho slot thứ 2)")
    void utcid04_ca08000859Thieu1Phut() {
        assertEquals("08:00-08:30", windows(generator.generateTimeSlotsForShift(shift("08:00", "08:59"))));
    }

    @Test
    @DisplayName("UTCID05 [B] Ca 08:00–08:29 ngắn hơn T → không sinh, không lưu")
    void utcid05_ca08000829NganHonT() {
        assertTrue(generator.generateTimeSlotsForShift(shift("08:00", "08:29")).isEmpty());
        verify(timeSlotRepository, never()).saveAll(anyList());
        verifyNoInteractions(cache);
    }

    @Test
    @DisplayName("UTCID06 [B] T = null → mặc định 15 phút, ca 08:00–08:15")
    void utcid06_tNullMacDinh15PhutCa08() {
        svc.setStandardDuration(null);
        assertEquals("08:00-08:15", windows(generator.generateTimeSlotsForShift(shift("08:00", "08:15"))));
    }

    @Test
    @DisplayName("UTCID07 [B] Ca 23:00–23:59, T = 15 → slot 23:45–00:00 không được sinh")
    void utcid07_ca23002359T15Slot() {
        svc.setStandardDuration(15);
        assertEquals("23:00-23:15,23:15-23:30,23:30-23:45", windows(generator.generateTimeSlotsForShift(shift("23:00", "23:59"))));
    }

    @Test
    @DisplayName("UTCID08 [B] Ca 23:00–23:59, T = 59 → slot cuối kết thúc đúng 23:59")
    void utcid08_ca23002359T59Slot() {
        svc.setStandardDuration(59);
        assertEquals("23:00-23:59", windows(generator.generateTimeSlotsForShift(shift("23:00", "23:59"))));
    }

    @Test
    @DisplayName("UTCID09 [N] 3 nhân viên cùng phủ khung giờ → capacity = 3")
    void utcid09_3NhanVienCungPhuKhungGioCapacity() {
        when(shiftRepository.countActiveStaffCoveringSlot("svc-001", D, t("08:00"), t("08:30"))).thenReturn(3);
        assertEquals(3, generator.generateTimeSlotsForShift(shift("08:00", "08:30")).get(0).getCapacityPerSlot());
    }

    @Test
    @DisplayName("UTCID10 [B] Truy vấn đếm trả 0 nhân viên → capacity tối thiểu 1")
    void utcid10_truyVanDemTra0NhanVienCapacity() {
        when(shiftRepository.countActiveStaffCoveringSlot("svc-001", D, t("08:00"), t("08:30"))).thenReturn(0);
        assertEquals(1, generator.generateTimeSlotsForShift(shift("08:00", "08:30")).get(0).getCapacityPerSlot());
    }

    @Test
    @DisplayName("UTCID11 [A] shift = null")
    void utcid11_shiftNull() {
        assertTrue(generator.generateTimeSlotsForShift(null).isEmpty());
        verifyNoInteractions(timeSlotRepository, shiftRepository, cache);
    }

    @Test
    @DisplayName("UTCID12 [A] Ca không gắn dịch vụ (service = null)")
    void utcid12_caKhongGanDichVuServiceNull() {
        TenantShift s = shift("08:00", "12:00");
        s.setService(null);
        assertTrue(generator.generateTimeSlotsForShift(s).isEmpty());
        verifyNoInteractions(timeSlotRepository);
    }

    @Test
    @DisplayName("UTCID13 [B] Slot đã có booked 2, capacity mới 2 → BOOKED")
    void utcid13_slotDaCoBooked2CapacityMoi2() {
        when(shiftRepository.countActiveStaffCoveringSlot("svc-001", D, t("08:00"), t("08:30"))).thenReturn(2);
        TenantTimeSlot old = existing("08:00", "08:30", 1, 2, TimeSlotStatus.AVAILABLE);
        generator.generateTimeSlotsForShift(shift("08:00", "08:30"));
        assertEquals(2, old.getCapacityPerSlot());
        assertEquals(TimeSlotStatus.BOOKED, old.getStatus());
        assertEquals("slot-old", old.getId());
    }

    @Test
    @DisplayName("UTCID14 [N] Slot BOOKED (1/1), thêm nhân viên → capacity 2, mở lại AVAILABLE")
    void utcid14_slotBooked11ThemNhanVienCapacity() {
        when(shiftRepository.countActiveStaffCoveringSlot("svc-001", D, t("08:00"), t("08:30"))).thenReturn(2);
        TenantTimeSlot old = existing("08:00", "08:30", 1, 1, TimeSlotStatus.BOOKED);
        generator.generateTimeSlotsForShift(shift("08:00", "08:30"));
        assertEquals(2, old.getCapacityPerSlot());
        assertEquals(TimeSlotStatus.AVAILABLE, old.getStatus());
        assertEquals(1, old.getBookedCount());
    }

    @Test
    @DisplayName("UTCID15 [N] Slot AVAILABLE (0/1) → cập nhật capacity 2, giữ AVAILABLE")
    void utcid15_slotAvailable01CapNhatCapacity2() {
        when(shiftRepository.countActiveStaffCoveringSlot("svc-001", D, t("08:00"), t("08:30"))).thenReturn(2);
        TenantTimeSlot old = existing("08:00", "08:30", 1, 0, TimeSlotStatus.AVAILABLE);
        List<TimeSlotResponse> r = generator.generateTimeSlotsForShift(shift("08:00", "08:30"));
        assertEquals(1, r.size());
        assertEquals("slot-old", r.get(0).getId());
        assertEquals(TimeSlotStatus.AVAILABLE, old.getStatus());
    }

    @Test
    @DisplayName("UTCID16 [B] Slot đang HOLDING còn chỗ → giữ nguyên HOLDING")
    void utcid16_slotDangHoldingConChoGiuNguyenHolding() {
        when(shiftRepository.countActiveStaffCoveringSlot("svc-001", D, t("08:00"), t("08:30"))).thenReturn(2);
        TenantTimeSlot old = existing("08:00", "08:30", 1, 0, TimeSlotStatus.HOLDING);
        generator.generateTimeSlotsForShift(shift("08:00", "08:30"));
        assertEquals(TimeSlotStatus.HOLDING, old.getStatus());
        assertEquals(2, old.getCapacityPerSlot());
    }

    @Test
    @DisplayName("UTCID17 [A] Valkey lỗi khi đồng bộ → vẫn trả danh sách slot đã lưu")
    void utcid17_valkeyLoiKhiDongBoVanTraDanh() {
        doThrow(new RuntimeException("Valkey down")).when(cache).cacheTenantSlots(any(), any(), any(), anyList());
        assertEquals(1, generator.generateTimeSlotsForShift(shift("08:00", "08:30")).size());
        verify(timeSlotRepository).saveAll(anyList());
    }
}
