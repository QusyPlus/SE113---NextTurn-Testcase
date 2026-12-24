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
import com.nextturn.infrastructure.valkey.ValkeyDistributedLockSupport;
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
 * U16 – Giữ chỗ tạm thời một khung giờ (khóa phân tán Valkey + khóa dòng MySQL) (REQ-CAL-03).
 * Mã được kiểm thử: com.nextturn.service.calendar.impl.TenantTimeSlotHoldingServiceImpl#holdSlot (repo NextTurn, branch main, commit 01ea0f6; cập nhật cho commit 5a9c615: khóa phân tán dùng mã chủ sở hữu ngẫu nhiên và nhả khóa bằng Lua).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F03 Ca trực - Khung giờ, bảng U16.
 */
@DisplayName("U16 - TenantTimeSlotHoldingServiceImpl.holdSlot(slotId, holdingMinutes)")
class CalendarSlotHoldUtcTest {

    private static final String TENANT = "clinic-a";
    private static final LocalDate D = LocalDate.of(2099, 3, 2);
    private static final String LOCK = ValkeyKeyConstant.slotLockKey(TENANT, "slot-001");

    private TenantTimeSlotRepository timeSlotRepository;
    private TenantTimeSlotGeneratorService slotGenerator;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> ops;
    private TenantTimeSlotHoldingServiceImpl holding;
    private TenantService svc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        timeSlotRepository = mock(TenantTimeSlotRepository.class);
        slotGenerator = mock(TenantTimeSlotGeneratorService.class);
        redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.setIfAbsent(eq(LOCK), anyString(), any(Duration.class))).thenReturn(true);
        holding = new TenantTimeSlotHoldingServiceImpl(timeSlotRepository, slotGenerator, redis, null);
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


    /** Khóa phân tán được nhả đúng một lần bằng script Lua, với đúng mã chủ sở hữu đã dùng khi SET NX. */
    private void verifyLockReleased() {
        org.mockito.ArgumentCaptor<String> owner = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(ops).setIfAbsent(eq(LOCK), owner.capture(), any(Duration.class));
        verify(redis).execute(eq(ValkeyDistributedLockSupport.UNLOCK_SCRIPT), eq(List.of(LOCK)), eq(owner.getValue()));
    }

    /** Không có lời gọi nhả khóa nào (DEL hoặc script Lua) tới Valkey. */
    private void verifyLockNotReleased() {
        boolean released = org.mockito.Mockito.mockingDetails(redis).getInvocations().stream()
                .anyMatch(i -> i.getMethod().getName().equals("execute") || i.getMethod().getName().equals("delete"));
        assertFalse(released, "Không lấy được khóa nhưng vẫn gọi nhả khóa Valkey");
    }

    /** Kiểm tra lời gọi ném đúng mã lỗi nghiệp vụ; trả về ngoại lệ để kiểm tra thêm thông điệp. */
    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    @Test
    @DisplayName("UTCID01 [N] Giữ chỗ slot AVAILABLE trong 10 phút")
    void utcid01_giuChoSlotAvailableTrong10Phut() {
        TenantTimeSlot s = slot(TimeSlotStatus.AVAILABLE, 1, 0, null, null);
        LocalDateTime before = LocalDateTime.now();
        SlotHoldingResponse r = holding.holdSlot("slot-001", 10);
        LocalDateTime after = LocalDateTime.now();
        assertEquals(TimeSlotStatus.HOLDING, r.getStatus());
        assertFalse(r.getHoldingExpiresAt().isBefore(before.plusMinutes(10)) || r.getHoldingExpiresAt().isAfter(after.plusMinutes(10)));
        assertEquals("Khung giờ đã được giữ chỗ tạm thời trong 10 phút", r.getMessage());
        assertNotNull(r.getHoldingToken());
        assertEquals(r.getHoldingToken(), s.getHoldingToken());
        assertEquals(TimeSlotStatus.HOLDING, s.getStatus());
        verify(slotGenerator).syncAvailableSlotsToValkey("svc-001", D);
        verifyLockReleased();
    }

    @Test
    @DisplayName("UTCID02 [B] holdingMinutes = 1 (biên dưới hợp lệ)")
    void utcid02_holdingminutes1BienDuoiHopLe() {
        slot(TimeSlotStatus.AVAILABLE, 1, 0, null, null);
        LocalDateTime before = LocalDateTime.now();
        SlotHoldingResponse r = holding.holdSlot("slot-001", 1);
        LocalDateTime after = LocalDateTime.now();
        assertEquals(TimeSlotStatus.HOLDING, r.getStatus());
        assertFalse(r.getHoldingExpiresAt().isBefore(before.plusMinutes(1)) || r.getHoldingExpiresAt().isAfter(after.plusMinutes(1)));
        assertEquals("Khung giờ đã được giữ chỗ tạm thời trong 1 phút", r.getMessage());
    }

    @Test
    @DisplayName("UTCID03 [B] holdingMinutes = 0 → dùng mặc định 10 phút")
    void utcid03_holdingminutes0DungMacDinh10Phut() {
        slot(TimeSlotStatus.AVAILABLE, 1, 0, null, null);
        LocalDateTime before = LocalDateTime.now();
        SlotHoldingResponse r = holding.holdSlot("slot-001", 0);
        LocalDateTime after = LocalDateTime.now();
        assertEquals(TimeSlotStatus.HOLDING, r.getStatus());
        assertFalse(r.getHoldingExpiresAt().isBefore(before.plusMinutes(10)) || r.getHoldingExpiresAt().isAfter(after.plusMinutes(10)));
        assertEquals("Khung giờ đã được giữ chỗ tạm thời trong 10 phút", r.getMessage());
    }

    @Test
    @DisplayName("UTCID04 [B] holdingMinutes âm (−5) → dùng mặc định 10 phút")
    void utcid04_holdingminutesAm5DungMacDinh10Phut() {
        slot(TimeSlotStatus.AVAILABLE, 1, 0, null, null);
        LocalDateTime before = LocalDateTime.now();
        SlotHoldingResponse r = holding.holdSlot("slot-001", -5);
        LocalDateTime after = LocalDateTime.now();
        assertEquals(TimeSlotStatus.HOLDING, r.getStatus());
        assertFalse(r.getHoldingExpiresAt().isBefore(before.plusMinutes(10)) || r.getHoldingExpiresAt().isAfter(after.plusMinutes(10)));
        assertEquals("Khung giờ đã được giữ chỗ tạm thời trong 10 phút", r.getMessage());
    }

    @Test
    @DisplayName("UTCID05 [B] Slot còn 1 chỗ (capacity 2, booked 1)")
    void utcid05_slotCon1ChoCapacity2Booked1() {
        slot(TimeSlotStatus.AVAILABLE, 2, 1, null, null);
        assertEquals(TimeSlotStatus.HOLDING, holding.holdSlot("slot-001", 10).getStatus());
    }

    @Test
    @DisplayName("UTCID06 [A] Người khác đang giữ khóa phân tán (SET NX trả false)")
    void utcid06_nguoiKhacDangGiuKhoaPhanTanSet() {
        when(ops.setIfAbsent(eq(LOCK), anyString(), any(Duration.class))).thenReturn(false);
        BaseException ex = assertError(CalendarErrorCode.SLOT_ALREADY_HOLDING_OR_BOOKED, () -> holding.holdSlot("slot-001", 10));
        assertEquals("Khung giờ này vừa có người khác nhanh tay chọn trước. Vui lòng chọn một khung giờ khác.", ex.getMessage());
        verify(timeSlotRepository, never()).findByIdForUpdate(any());
        verifyLockNotReleased();
    }

    @Test
    @DisplayName("UTCID07 [B] SET NX trả null → xem như không lấy được khóa")
    void utcid07_setNxTraNullXemNhuKhongLay() {
        when(ops.setIfAbsent(eq(LOCK), anyString(), any(Duration.class))).thenReturn(null);
        assertError(CalendarErrorCode.SLOT_ALREADY_HOLDING_OR_BOOKED, () -> holding.holdSlot("slot-001", 10));
        verify(timeSlotRepository, never()).findByIdForUpdate(any());
    }

    @Test
    @DisplayName("UTCID08 [A] Valkey lỗi khi lấy khóa → dự phòng khóa DB, vẫn giữ chỗ được")
    void utcid08_valkeyLoiKhiLayKhoaDuPhongKhoa() {
        when(ops.setIfAbsent(eq(LOCK), anyString(), any(Duration.class))).thenThrow(new RuntimeException("Valkey down"));
        slot(TimeSlotStatus.AVAILABLE, 1, 0, null, null);
        assertEquals(TimeSlotStatus.HOLDING, holding.holdSlot("slot-001", 10).getStatus());
        verify(timeSlotRepository).findByIdForUpdate("slot-001");
    }

    @Test
    @DisplayName("UTCID09 [N] Không cấu hình Valkey (redisTemplate = null)")
    void utcid09_khongCauHinhValkeyRedistemplateNull() {
        holding = new TenantTimeSlotHoldingServiceImpl(timeSlotRepository, slotGenerator, null, null);
        slot(TimeSlotStatus.AVAILABLE, 1, 0, null, null);
        assertEquals(TimeSlotStatus.HOLDING, holding.holdSlot("slot-001", 10).getStatus());
        verifyNoInteractions(redis);
    }

    @Test
    @DisplayName("UTCID10 [A] Không tìm thấy slot → vẫn nhả khóa phân tán")
    void utcid10_khongTimThaySlotVanNhaKhoaPhan() {
        assertError(CalendarErrorCode.SLOT_NOT_FOUND, () -> holding.holdSlot("slot-001", 10));
        verifyLockReleased();
    }

    @Test
    @DisplayName("UTCID11 [A] Slot đang được người khác giữ, còn 1 phút")
    void utcid11_slotDangDuocNguoiKhacGiuCon1() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, 1, 0, "tok-old", LocalDateTime.now().plusMinutes(1));
        BaseException ex = assertError(CalendarErrorCode.SLOT_ALREADY_HOLDING_OR_BOOKED, () -> holding.holdSlot("slot-001", 10));
        assertEquals("Khung giờ này vừa có người khác nhanh tay chọn trước. Vui lòng chọn một khung giờ khác.", ex.getMessage());
        assertEquals("tok-old", s.getHoldingToken());
        verify(timeSlotRepository, never()).save(any());
        verifyLockReleased();
    }

    @Test
    @DisplayName("UTCID12 [B] Slot HOLDING đã hết hạn 1 phút → giữ chỗ lại với mã mới")
    void utcid12_slotHoldingDaHetHan1PhutGiu() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, 1, 0, "tok-old", LocalDateTime.now().minusMinutes(1));
        SlotHoldingResponse r = holding.holdSlot("slot-001", 10);
        assertNotEquals("tok-old", r.getHoldingToken());
        assertEquals(r.getHoldingToken(), s.getHoldingToken());
    }

    @Test
    @DisplayName("UTCID13 [B] Slot HOLDING không có hạn (null) → được giữ chỗ lại")
    void utcid13_slotHoldingKhongCoHanNullDuocGiu() {
        slot(TimeSlotStatus.HOLDING, 1, 0, "tok-old", null);
        assertNotEquals("tok-old", holding.holdSlot("slot-001", 10).getHoldingToken());
    }

    @Test
    @DisplayName("UTCID14 [B] Slot capacity 3 đang được 1 khách giữ → khách thứ hai bị từ chối")
    void utcid14_slotCapacity3DangDuoc1KhachGiu() {
        slot(TimeSlotStatus.HOLDING, 3, 0, "tok-old", LocalDateTime.now().plusMinutes(5));
        assertError(CalendarErrorCode.SLOT_ALREADY_HOLDING_OR_BOOKED, () -> holding.holdSlot("slot-001", 10));
    }

    @Test
    @DisplayName("UTCID15 [A] Slot đã BOOKED")
    void utcid15_slotDaBooked() {
        slot(TimeSlotStatus.BOOKED, 1, 1, null, null);
        assertError(CalendarErrorCode.SLOT_ALREADY_HOLDING_OR_BOOKED, () -> holding.holdSlot("slot-001", 10));
        verify(timeSlotRepository, never()).save(any());
        verifyLockReleased();
    }

    @Test
    @DisplayName("UTCID16 [B] Slot AVAILABLE nhưng booked = capacity (2/2)")
    void utcid16_slotAvailableNhungBookedCapacity22() {
        slot(TimeSlotStatus.AVAILABLE, 2, 2, null, null);
        assertError(CalendarErrorCode.SLOT_ALREADY_HOLDING_OR_BOOKED, () -> holding.holdSlot("slot-001", 10));
    }

    @Test
    @DisplayName("UTCID17 [A] Thiếu tenant context")
    void utcid17_thieuTenantContext() {
        TenantContextHolder.clear();
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING, () -> holding.holdSlot("slot-001", 10));
        verifyNoInteractions(redis, timeSlotRepository);
    }

    @Test
    @DisplayName("UTCID18 [A] Nhả khóa Valkey lỗi → vẫn trả kết quả giữ chỗ")
    void utcid18_nhaKhoaValkeyLoiVanTraKetQua() {
        when(redis.execute(eq(ValkeyDistributedLockSupport.UNLOCK_SCRIPT), eq(List.of(LOCK)), anyString())).thenThrow(new RuntimeException("Valkey down"));
        slot(TimeSlotStatus.AVAILABLE, 1, 0, null, null);
        assertEquals(TimeSlotStatus.HOLDING, holding.holdSlot("slot-001", 10).getStatus());
        verifyLockReleased();
    }
}
