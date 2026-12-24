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
 * U19 – Lưu chính sách đặt hẹn của cơ sở và cập nhật cache Valkey (REQ-CAL-05).
 * Mã được kiểm thử: com.nextturn.service.calendar.impl.TenantCalendarSettingsServiceImpl#updateSettings (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F03 Ca trực - Khung giờ, bảng U19.
 */
@DisplayName("U19 - TenantCalendarSettingsServiceImpl.updateSettings(request)")
class CalendarSettingsUpdateUtcTest {

    private static final String TENANT = "clinic-a";

    private TenantSettingsRepository settingsRepository;
    private TenantCacheService cache;
    private TenantCalendarSettingsServiceImpl settingsService;

    @BeforeEach
    void setUp() {
        settingsRepository = mock(TenantSettingsRepository.class);
        cache = mock(TenantCacheService.class);
        settingsService = new TenantCalendarSettingsServiceImpl(settingsRepository, cache, null);
        TenantContextHolder.setTenantCode(TENANT);
        when(settingsRepository.save(any(TenantSettings.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    /** Cấu hình đang có: set-001 (2 giờ / 30 ngày / 12 giờ). */
    private TenantSettings existing() {
        TenantSettings s = TenantSettings.builder().id("set-001").minLeadTimeHours(2).maxAdvanceBookingDays(30).cancellationDeadlineHours(12)
                .updatedAt(LocalDateTime.of(2020, 1, 1, 0, 0)).build();
        when(settingsRepository.findFirstByOrderByIdAsc()).thenReturn(Optional.of(s));
        return s;
    }

    private static CalendarSettingsRequest req(Integer minLead, Integer maxAdvance, Integer cancelDeadline) {
        return CalendarSettingsRequest.builder().minLeadTimeHours(minLead).maxAdvanceBookingDays(maxAdvance).cancellationDeadlineHours(cancelDeadline).build();
    }

    /** Kiểm tra lời gọi ném đúng mã lỗi nghiệp vụ; trả về ngoại lệ để kiểm tra thêm thông điệp. */
    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    @Test
    @DisplayName("UTCID01 [N] Cập nhật cấu hình đã có (2/30/12 → 4/14/2)")
    void utcid01_capNhatCauHinhDaCo230() {
        TenantSettings cur = existing();
        CalendarSettingsResponse r = settingsService.updateSettings(req(4, 14, 2));
        assertEquals("set-001", r.getId());
        assertEquals(4, r.getMinLeadTimeHours());
        assertEquals(14, r.getMaxAdvanceBookingDays());
        assertEquals(2, r.getCancellationDeadlineHours());
        assertEquals(4, cur.getMinLeadTimeHours());
        verify(settingsRepository).flush();
        verify(cache).cacheTenantCalendarSettings(eq(TENANT), argThat((CalendarSettingsResponse c) -> c.getMinLeadTimeHours() == 4 && c.getMaxAdvanceBookingDays() == 14 && c.getCancellationDeadlineHours() == 2));
    }

    @Test
    @DisplayName("UTCID02 [N] Chưa có cấu hình → tạo bản ghi mặc định và lưu giá trị gửi lên")
    void utcid02_chuaCoCauHinhTaoBanGhiMac() {
        CalendarSettingsResponse r = settingsService.updateSettings(req(2, 7, 2));
        assertEquals("tenant-settings-default", r.getId());
        assertEquals(7, r.getMaxAdvanceBookingDays());
        verify(settingsRepository).save(argThat((TenantSettings s) -> "tenant-settings-default".equals(s.getId())));
    }

    @Test
    @DisplayName("UTCID03 [B] Giá trị nhỏ nhất hợp lệ (0 / 1 / 0)")
    void utcid03_giaTriNhoNhatHopLe01() {
        existing();
        CalendarSettingsResponse r = settingsService.updateSettings(req(0, 1, 0));
        assertEquals(0, r.getMinLeadTimeHours());
        assertEquals(1, r.getMaxAdvanceBookingDays());
        assertEquals(0, r.getCancellationDeadlineHours());
    }

    @Test
    @DisplayName("UTCID04 [B] Giá trị lớn (720 giờ / 365 ngày / 168 giờ)")
    void utcid04_giaTriLon720Gio365Ngay168() {
        existing();
        CalendarSettingsResponse r = settingsService.updateSettings(req(720, 365, 168));
        assertEquals(720, r.getMinLeadTimeHours());
        assertEquals(365, r.getMaxAdvanceBookingDays());
    }

    @Test
    @DisplayName("UTCID05 [N] updatedAt được đặt lại thời điểm lưu")
    void utcid05_updatedatDuocDatLaiThoiDiemLuu() {
        existing();
        LocalDateTime before = LocalDateTime.now();
        CalendarSettingsResponse r = settingsService.updateSettings(req(4, 14, 2));
        assertFalse(r.getUpdatedAt().isBefore(before));
    }

    @Test
    @DisplayName("UTCID06 [B] Mã cơ sở trong context có khoảng trắng/chữ hoa → khóa cache chuẩn hóa")
    void utcid06_maCoSoTrongContextCoKhoangTrang() {
        TenantContextHolder.setTenantCode("  Clinic-A  ");
        existing();
        settingsService.updateSettings(req(4, 14, 2));
        verify(cache).cacheTenantCalendarSettings(eq("clinic-a"), any());
    }

    @Test
    @DisplayName("UTCID07 [A] Thiếu tenant context")
    void utcid07_thieuTenantContext() {
        TenantContextHolder.clear();
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING, () -> settingsService.updateSettings(req(4, 14, 2)));
        verifyNoInteractions(settingsRepository, cache);
    }

    @Test
    @DisplayName("UTCID08 [A] Lưu DB lỗi → ném lỗi, không ghi cache")
    void utcid08_luuDbLoiNemLoiKhongGhiCache() {
        existing();
        when(settingsRepository.save(any(TenantSettings.class))).thenThrow(new RuntimeException("DB error"));
        RuntimeException ex = assertThrows(RuntimeException.class, () -> settingsService.updateSettings(req(4, 14, 2)));
        assertEquals("DB error", ex.getMessage());
        verify(cache, never()).cacheTenantCalendarSettings(any(), any());
    }
}
