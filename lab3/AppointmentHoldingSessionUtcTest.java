package com.nextturn.lab3;

import com.nextturn.entity.TenantTimeSlot;
import com.nextturn.enums.TimeSlotStatus;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.appointment.AppointmentErrorCode;
import com.nextturn.repository.appointment.TenantAppointmentRepository;
import com.nextturn.repository.calendar.TenantTimeSlotRepository;
import com.nextturn.service.appointment.impl.TenantAppointmentValidatorImpl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * U27 – Kiểm tra phiên giữ chỗ (holding_session_token, TTL 10 phút) trước khi xác nhận đặt hẹn (REQ-APT-02, REQ-APT-03).
 * Mã được kiểm thử: com.nextturn.service.appointment.impl.TenantAppointmentValidatorImpl#validateHoldingSession (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F04 Đặt lịch hẹn, bảng U27.
 */
@DisplayName("U27 - TenantAppointmentValidatorImpl.validateHoldingSession(slot, providedHoldingToken, now)")
class AppointmentHoldingSessionUtcTest {

    /** Mốc "bây giờ" cố định truyền vào hàm, giúp kiểm tra biên chính xác. */
    private static final LocalDateTime NOW = LocalDateTime.of(2099, 3, 2, 8, 30, 0);
    private static final String TOKEN = "hold-token-001";

    private TenantTimeSlotRepository timeSlotRepository;
    private TenantAppointmentValidatorImpl validator;

    @BeforeEach
    void setUp() {
        timeSlotRepository = mock(TenantTimeSlotRepository.class);
        validator = new TenantAppointmentValidatorImpl(mock(TenantAppointmentRepository.class), timeSlotRepository);
    }

    private static TenantTimeSlot slot(TimeSlotStatus status, String token, LocalDateTime expiresAt) {
        return TenantTimeSlot.builder().id("slot-001").workDate(LocalDate.of(2099, 3, 2)).slotStart(LocalTime.of(14, 0)).slotEnd(LocalTime.of(14, 15))
                .capacityPerSlot(1).bookedCount(0).status(status).holdingToken(token).holdingExpiresAt(expiresAt).build();
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    @Test
    @DisplayName("UTCID01 [N] Slot HOLDING, token khớp, còn 5 phút → hợp lệ")
    void utcid01_tokenKhopConHan() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, TOKEN, NOW.plusMinutes(5));
        assertDoesNotThrow(() -> validator.validateHoldingSession(s, TOKEN, NOW));
        assertEquals(TimeSlotStatus.HOLDING, s.getStatus());
        verify(timeSlotRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID02 [B] Hạn giữ chỗ đúng bằng thời điểm xác nhận → vẫn hợp lệ")
    void utcid02_hanGiuChoBangThoiDiemXacNhan() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, TOKEN, NOW);
        assertDoesNotThrow(() -> validator.validateHoldingSession(s, TOKEN, NOW));
    }

    @Test
    @DisplayName("UTCID03 [B] Hạn giữ chỗ trước thời điểm xác nhận 1 giây → HOLDING_SESSION_EXPIRED, slot trả về AVAILABLE")
    void utcid03_hanGiuChoQuaMotGiay() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, TOKEN, NOW.minusSeconds(1));
        BaseException ex = assertError(AppointmentErrorCode.HOLDING_SESSION_EXPIRED, () -> validator.validateHoldingSession(s, TOKEN, NOW));
        assertEquals("Phiên giữ chỗ của bạn đã hết hạn (quá 10 phút). Vui lòng chọn lại khung giờ để tiếp tục.", ex.getMessage());
        assertEquals(TimeSlotStatus.AVAILABLE, s.getStatus());
        assertNull(s.getHoldingToken());
        assertNull(s.getHoldingExpiresAt());
        verify(timeSlotRepository).save(s);
    }

    @Test
    @DisplayName("UTCID04 [A] Phiên giữ chỗ hết hạn, validator không có repository → HOLDING_SESSION_EXPIRED, không lưu")
    void utcid04_hetHanKhongCoRepository() {
        TenantAppointmentValidatorImpl noRepo = new TenantAppointmentValidatorImpl(null, null);
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, TOKEN, NOW.minusMinutes(1));
        assertError(AppointmentErrorCode.HOLDING_SESSION_EXPIRED, () -> noRepo.validateHoldingSession(s, TOKEN, NOW));
        assertEquals(TimeSlotStatus.AVAILABLE, s.getStatus());
    }

    @Test
    @DisplayName("UTCID05 [A] Token gửi lên khác token của slot → HOLDING_TOKEN_MISMATCH")
    void utcid05_tokenKhongKhop() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, TOKEN, NOW.plusMinutes(5));
        BaseException ex = assertError(AppointmentErrorCode.HOLDING_TOKEN_MISMATCH, () -> validator.validateHoldingSession(s, "token-gia-mao", NOW));
        assertEquals("Mã giữ chỗ không hợp lệ hoặc không khớp với khung giờ đã chọn.", ex.getMessage());
        assertEquals(TimeSlotStatus.HOLDING, s.getStatus(), "Token sai nhưng phiên giữ chỗ của người khác bị hủy");
        assertEquals(TOKEN, s.getHoldingToken());
    }

    @Test
    @DisplayName("UTCID06 [A] Token gửi lên null → HOLDING_TOKEN_MISMATCH")
    void utcid06_tokenGuiLenNull() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, TOKEN, NOW.plusMinutes(5));
        assertError(AppointmentErrorCode.HOLDING_TOKEN_MISMATCH, () -> validator.validateHoldingSession(s, null, NOW));
    }

    @Test
    @DisplayName("UTCID07 [A] Slot HOLDING nhưng không có token lưu → HOLDING_TOKEN_MISMATCH")
    void utcid07_slotKhongCoToken() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, null, NOW.plusMinutes(5));
        assertError(AppointmentErrorCode.HOLDING_TOKEN_MISMATCH, () -> validator.validateHoldingSession(s, TOKEN, NOW));
    }

    @Test
    @DisplayName("UTCID08 [B] Token khác hoa/thường → HOLDING_TOKEN_MISMATCH (so khớp phân biệt hoa thường)")
    void utcid08_tokenKhacHoaThuong() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, TOKEN, NOW.plusMinutes(5));
        assertError(AppointmentErrorCode.HOLDING_TOKEN_MISMATCH, () -> validator.validateHoldingSession(s, TOKEN.toUpperCase(), NOW));
    }

    @Test
    @DisplayName("UTCID09 [B] Slot HOLDING không có hạn (expiresAt null), token khớp → hợp lệ")
    void utcid09_khongCoHanTokenKhop() {
        TenantTimeSlot s = slot(TimeSlotStatus.HOLDING, TOKEN, null);
        assertDoesNotThrow(() -> validator.validateHoldingSession(s, TOKEN, NOW));
    }

    @Test
    @DisplayName("UTCID10 [A] Slot AVAILABLE chưa từng được giữ → HOLDING_SESSION_EXPIRED")
    void utcid10_slotAvailableChuaGiu() {
        TenantTimeSlot s = slot(TimeSlotStatus.AVAILABLE, null, null);
        assertError(AppointmentErrorCode.HOLDING_SESSION_EXPIRED, () -> validator.validateHoldingSession(s, TOKEN, NOW));
        verify(timeSlotRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID11 [A] Slot BOOKED → SLOT_UNAVAILABLE với thông báo khung giờ vừa có người chọn")
    void utcid11_slotDaBooked() {
        TenantTimeSlot s = slot(TimeSlotStatus.BOOKED, null, null);
        BaseException ex = assertError(AppointmentErrorCode.SLOT_UNAVAILABLE, () -> validator.validateHoldingSession(s, TOKEN, NOW));
        assertEquals("Khung giờ này vừa được người khác chọn giữ chỗ. Vui lòng chọn khung giờ khác.", ex.getMessage());
    }

    @Test
    @DisplayName("UTCID12 [A] Slot AVAILABLE còn dấu hạn giữ chỗ cũ đã qua → HOLDING_SESSION_EXPIRED")
    void utcid12_slotAvailableConHanCu() {
        TenantTimeSlot s = slot(TimeSlotStatus.AVAILABLE, TOKEN, NOW.minusMinutes(3));
        assertError(AppointmentErrorCode.HOLDING_SESSION_EXPIRED, () -> validator.validateHoldingSession(s, TOKEN, NOW));
        verify(timeSlotRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID13 [A] Slot AVAILABLE còn hạn giữ cũ trong tương lai (đã bị giải phóng) → HOLDING_SESSION_EXPIRED")
    void utcid13_slotAvailableHanTuongLai() {
        TenantTimeSlot s = slot(TimeSlotStatus.AVAILABLE, TOKEN, NOW.plusMinutes(3));
        assertError(AppointmentErrorCode.HOLDING_SESSION_EXPIRED, () -> validator.validateHoldingSession(s, TOKEN, NOW));
    }
}
