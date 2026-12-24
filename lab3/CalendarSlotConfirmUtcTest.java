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
 * U17 – Xác nhận đặt chỗ trên khung giờ đang giữ (REQ-CAL-03).
 * Mã được kiểm thử: com.nextturn.service.calendar.impl.TenantTimeSlotHoldingServiceImpl#confirmSlot (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F03 Ca trực - Khung giờ, bảng U17.
 */
@DisplayName("U17 - TenantTimeSlotHoldingServiceImpl.confirmSlot(slotId, holdingToken)")
class CalendarSlotConfirmUtcTest {

    private static final String TENANT = "clinic-a";
    private static final LocalDate D = LocalDate.of(2099, 3, 2);

    private TenantTimeSlotRepository timeSlotRepository;
    private TenantTimeSlotGeneratorService slotGenerator;
    private TenantTimeSlotHoldingServiceImpl holding;
    private TenantService svc;

    @BeforeEach
    void setUp() {
        timeSlotRepository = mock(TenantTimeSlotRepository.class);
        slotGenerator = mock(TenantTimeSlotGeneratorService.class);
        holding = new TenantTimeSlotHoldingServiceImpl(timeSlotRepository, slotGenerator, null, null);
        TenantContextHolder.setTenantCode(TENANT);
        svc = TenantService.builder().id("svc-001").serviceCode("SV-01").standardDuration(30).build();
        when(timeSlotRepository.save(any(TenantTimeSlot.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    /** Khung giờ slot-001 (09:00–09:30 ngày D) được trả về khi khóa dòng SELECT … FOR UPDATE. */
    private TenantTimeSlot slot(TimeSlotStatus status, int capacity, Integer booked, String token, LocalDateTime expiresAt) {
        TenantTimeSlot s = TenantTimeSlot.builder().id("slot-001").service(svc).workDate(D).slotStart(LocalTime.of(9, 0)).slotEnd(LocalTime.of(9, 30))
                .capacityPerSlot(capacity).bookedCount(booked).status(status).holdingToken(token).holdingExpiresAt(expiresAt).build();
        when(timeSlotRepository.findByIdForUpdate("slot-001")).thenReturn(Optional.of(s));
        return s;
    }

    /** Kiểm tra lời gọi ném đúng mã lỗi nghiệp vụ; trả về ngoại lệ để kiểm tra thêm thông điệp. */
    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    @Test
    @DisplayName("UTCID01 [N] Slot 1 chỗ (0/1) → đặt xong BOOKED, xóa mã giữ chỗ")
    void utcid01_slot1Cho01DatXongBooked() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, 1, 0, "tok-1", LocalDateTime.now().plusMinutes(5));
        holding.confirmSlot("slot-001", "tok-1");
        assertEquals(1, s.getBookedCount());
        assertEquals(TimeSlotStatus.BOOKED, s.getStatus());
        assertNull(s.getHoldingToken());
        assertNull(s.getHoldingExpiresAt());
        verify(timeSlotRepository).save(s);
        verify(slotGenerator).syncAvailableSlotsToValkey("svc-001", D);
    }

    @Test
    @DisplayName("UTCID02 [N] Slot 3 chỗ (0/3) → đặt xong vẫn AVAILABLE")
    void utcid02_slot3Cho03DatXongVan() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, 3, 0, "tok-1", LocalDateTime.now().plusMinutes(5));
        holding.confirmSlot("slot-001", "tok-1");
        assertEquals(1, s.getBookedCount());
        assertEquals(TimeSlotStatus.AVAILABLE, s.getStatus());
        assertNull(s.getHoldingToken());
    }

    @Test
    @DisplayName("UTCID03 [B] Đặt lượt thứ capacity − 1 (1/3 → 2/3)")
    void utcid03_datLuotThuCapacity1132() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, 3, 1, "tok-1", LocalDateTime.now().plusMinutes(5));
        holding.confirmSlot("slot-001", "tok-1");
        assertEquals(2, s.getBookedCount());
        assertEquals(TimeSlotStatus.AVAILABLE, s.getStatus());
    }

    @Test
    @DisplayName("UTCID04 [B] Đặt lượt cuối, đạt đúng capacity (2/3 → 3/3)")
    void utcid04_datLuotCuoiDatDungCapacity23() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, 3, 2, "tok-1", LocalDateTime.now().plusMinutes(5));
        holding.confirmSlot("slot-001", "tok-1");
        assertEquals(3, s.getBookedCount());
        assertEquals(TimeSlotStatus.BOOKED, s.getStatus());
    }

    @Test
    @DisplayName("UTCID05 [B] bookedCount = null được tính là 0")
    void utcid05_bookedcountNullDuocTinhLa0() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, 1, null, "tok-1", LocalDateTime.now().plusMinutes(5));
        holding.confirmSlot("slot-001", "tok-1");
        assertEquals(1, s.getBookedCount());
        assertEquals(TimeSlotStatus.BOOKED, s.getStatus());
    }

    @Test
    @DisplayName("UTCID06 [B] Hạn giữ chỗ = null → vẫn xác nhận được")
    void utcid06_hanGiuChoNullVanXacNhanDuoc() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, 1, 0, "tok-1", null);
        holding.confirmSlot("slot-001", "tok-1");
        assertEquals(1, s.getBookedCount());
    }

    @Test
    @DisplayName("UTCID07 [A] Không tìm thấy slot")
    void utcid07_khongTimThaySlot() {
        assertError(CalendarErrorCode.SLOT_NOT_FOUND, () -> holding.confirmSlot("slot-001", "tok-1"));
        verify(timeSlotRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID08 [A] Mã giữ chỗ không khớp")
    void utcid08_maGiuChoKhongKhop() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, 1, 0, "tok-1", LocalDateTime.now().plusMinutes(5));
        assertError(CalendarErrorCode.HOLDING_TOKEN_INVALID, () -> holding.confirmSlot("slot-001", "tok-x"));
        assertEquals(0, s.getBookedCount());
        verify(timeSlotRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID09 [A] Slot không có mã giữ chỗ (đã được giải phóng)")
    void utcid09_slotKhongCoMaGiuChoDaDuoc() {
        slot(TimeSlotStatus.AVAILABLE, 1, 0, null, null);
        assertError(CalendarErrorCode.HOLDING_TOKEN_INVALID, () -> holding.confirmSlot("slot-001", "tok-1"));
    }

    @Test
    @DisplayName("UTCID10 [B] Mã gửi lên = null")
    void utcid10_maGuiLenNull() {
        slot(TimeSlotStatus.HOLDING, 1, 0, "tok-1", LocalDateTime.now().plusMinutes(5));
        assertError(CalendarErrorCode.HOLDING_TOKEN_INVALID, () -> holding.confirmSlot("slot-001", null));
    }

    @Test
    @DisplayName("UTCID11 [B] Hết hạn giữ chỗ 1 phút")
    void utcid11_hetHanGiuCho1Phut() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, 1, 0, "tok-1", LocalDateTime.now().minusMinutes(1));
        assertError(CalendarErrorCode.HOLDING_TOKEN_EXPIRED, () -> holding.confirmSlot("slot-001", "tok-1"));
        assertEquals(0, s.getBookedCount());
        assertEquals(TimeSlotStatus.HOLDING, s.getStatus());
    }

    @Test
    @DisplayName("UTCID12 [A] Slot đã đủ chỗ (BOOKED 1/1) nhưng còn mã giữ chỗ hợp lệ → không được đặt vượt capacity")
    void utcid12_slotDaDuChoBooked11Nhung() {
        TenantTimeSlot s = slot(TimeSlotStatus.BOOKED, 1, 1, "tok-1", LocalDateTime.now().plusMinutes(5));
        try {
            holding.confirmSlot("slot-001", "tok-1");
        } catch (BaseException ignored) {
            // từ chối là hành vi mong đợi
        }
        assertTrue(s.getBookedCount() <= s.getCapacityPerSlot(),
                "Số lượt đặt (" + s.getBookedCount() + ") vượt quá sức chứa (" + s.getCapacityPerSlot() + ") của khung giờ");
    }
}
