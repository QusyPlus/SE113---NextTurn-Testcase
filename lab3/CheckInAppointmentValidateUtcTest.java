package com.nextturn.lab3;

import com.nextturn.dto.ticket.IssueTicketRequest;
import com.nextturn.entity.TenantAppointment;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantTimeSlot;
import com.nextturn.enums.AppointmentStatus;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.appointment.AppointmentErrorCode;
import com.nextturn.exception.ticket.TicketErrorCode;
import com.nextturn.repository.appointment.TenantAppointmentRepository;
import com.nextturn.repository.service.TenantServiceRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.ticket.impl.TenantTicketValidatorImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U34 – Xác thực cuộc hẹn khi check-in bằng mã QR: trạng thái, ngày hẹn và cửa sổ [−15', +10'] (REQ-CHECK-IN-01).
 * Mã được kiểm thử: com.nextturn.service.ticket.impl.TenantTicketValidatorImpl#validateAppointmentForCheckIn (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F06 Check-in, bảng U34.
 * Ghi chú: cửa sổ thời gian dùng LocalDateTime.now() (không dùng Clock được tiêm) nên giờ hẹn được dựng tương đối so với giờ thực.
 */
@DisplayName("U34 - TenantTicketValidatorImpl.validateAppointmentForCheckIn(request, today)")
class CheckInAppointmentValidateUtcTest {

    private TenantAppointmentRepository appointmentRepository;
    private TenantTicketValidatorImpl validator;
    private TenantService svc;
    private LocalDate today;

    @BeforeEach
    void setUp() {
        LocalTime now = LocalTime.now();
        assumeTrue(now.isAfter(LocalTime.of(0, 30)) && now.isBefore(LocalTime.of(23, 30)),
                "Bỏ qua khi chạy sát nửa đêm vì giờ hẹn tương đối có thể sang ngày khác");
        appointmentRepository = mock(TenantAppointmentRepository.class);
        validator = new TenantTicketValidatorImpl(mock(TenantServiceRepository.class), appointmentRepository,
                mock(TenantQueueTicketRepository.class), null, null, null, null);
        svc = TenantService.builder().id("svc-001").serviceCode("SVC-0001").serviceName("Khám tổng quát").build();
        today = LocalDate.now();
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    /** Cuộc hẹn APT-001 có giờ bắt đầu = giờ hiện tại + offsetMinutes (âm = đã qua). */
    private TenantAppointment apt(AppointmentStatus status, LocalDate date, Long offsetMinutes) {
        LocalTime start = offsetMinutes == null ? null
                : LocalTime.now().truncatedTo(ChronoUnit.SECONDS).plusMinutes(offsetMinutes);
        TenantTimeSlot slot = TenantTimeSlot.builder().id("slot-001").service(svc).workDate(date)
                .slotStart(start).slotEnd(start == null ? null : start.plusMinutes(30)).build();
        return TenantAppointment.builder().id("apt-001").appointmentCode("APT-001").service(svc).slot(slot)
                .customerName("Nguyễn Thị Hồng").customerPhone("0912345678").qrToken("qr-apt-001").status(status).build();
    }

    private IssueTicketRequest byQr() {
        return IssueTicketRequest.builder().qrToken(" qr-apt-001 ").build();
    }

    private void qrReturns(TenantAppointment a) {
        when(appointmentRepository.findByQrToken("qr-apt-001")).thenReturn(Optional.ofNullable(a));
    }

    @Test
    @DisplayName("UTCID01 [N] QR hợp lệ, CONFIRMED, hôm nay, giờ hẹn sau 5' → trả cuộc hẹn")
    void utcid01_qrHopLeTrongCuaSo() {
        TenantAppointment a = apt(AppointmentStatus.CONFIRMED, today, 5L);
        qrReturns(a);
        assertSame(a, validator.validateAppointmentForCheckIn(byQr(), today));
        assertEquals(AppointmentStatus.CONFIRMED, a.getStatus());
        verify(appointmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID02 [N] Tra theo mã cuộc hẹn (không có UUID trùng) → tìm theo appointmentCode")
    void utcid02_traTheoMaCuocHen() {
        TenantAppointment a = apt(AppointmentStatus.CONFIRMED, today, 0L);
        when(appointmentRepository.findByIdWithDetails("APT-001")).thenReturn(Optional.empty());
        when(appointmentRepository.findByAppointmentCodeIgnoreCase("APT-001")).thenReturn(Optional.of(a));
        assertSame(a, validator.validateAppointmentForCheckIn(IssueTicketRequest.builder().appointmentId(" APT-001 ").build(), today));
    }

    @Test
    @DisplayName("UTCID03 [N] Tra theo UUID cuộc hẹn → không cần tra theo mã")
    void utcid03_traTheoUuid() {
        TenantAppointment a = apt(AppointmentStatus.CONFIRMED, today, 0L);
        when(appointmentRepository.findByIdWithDetails("apt-001")).thenReturn(Optional.of(a));
        assertSame(a, validator.validateAppointmentForCheckIn(IssueTicketRequest.builder().appointmentId("apt-001").build(), today));
        verify(appointmentRepository, never()).findByAppointmentCodeIgnoreCase(anyString());
    }

    @Test
    @DisplayName("UTCID04 [A] Mã QR không tồn tại → APPT_001")
    void utcid04_maQrKhongTonTai() {
        qrReturns(null);
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> validator.validateAppointmentForCheckIn(byQr(), today));
    }

    @Test
    @DisplayName("UTCID05 [A] Cuộc hẹn đã CANCELLED → APPT_001 (đã bị hủy hoặc vắng mặt)")
    void utcid05_cuocHenDaHuy() {
        qrReturns(apt(AppointmentStatus.CANCELLED, today, 0L));
        BaseException ex = assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND,
                () -> validator.validateAppointmentForCheckIn(byQr(), today));
        assertEquals("Cuộc hẹn đã bị hủy hoặc đánh dấu vắng mặt.", ex.getMessage());
    }

    @Test
    @DisplayName("UTCID06 [A] Cuộc hẹn đã NO_SHOW → APPT_001")
    void utcid06_cuocHenDaNoShow() {
        qrReturns(apt(AppointmentStatus.NO_SHOW, today, 0L));
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> validator.validateAppointmentForCheckIn(byQr(), today));
    }

    @Test
    @DisplayName("UTCID07 [A] Cuộc hẹn không gắn khung giờ → APPT_001")
    void utcid07_cuocHenKhongGanKhungGio() {
        TenantAppointment a = apt(AppointmentStatus.CONFIRMED, today, 0L);
        a.setSlot(null);
        qrReturns(a);
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> validator.validateAppointmentForCheckIn(byQr(), today));
    }

    @Test
    @DisplayName("UTCID08 [A] Cuộc hẹn của ngày mai → TICKET_014")
    void utcid08_cuocHenNgayMai() {
        qrReturns(apt(AppointmentStatus.CONFIRMED, today.plusDays(1), 0L));
        assertError(TicketErrorCode.APPOINTMENT_WRONG_DATE, () -> validator.validateAppointmentForCheckIn(byQr(), today));
    }

    @Test
    @DisplayName("UTCID09 [A] Cuộc hẹn của hôm qua → TICKET_014")
    void utcid09_cuocHenHomQua() {
        qrReturns(apt(AppointmentStatus.CONFIRMED, today.minusDays(1), 0L));
        assertError(TicketErrorCode.APPOINTMENT_WRONG_DATE, () -> validator.validateAppointmentForCheckIn(byQr(), today));
    }

    @Test
    @DisplayName("UTCID10 [N] Cuộc hẹn đã CHECKED_IN → trả về ngay để xử lý idempotent (không xét cửa sổ)")
    void utcid10_cuocHenDaCheckIn() {
        TenantAppointment a = apt(AppointmentStatus.CHECKED_IN, today, -60L);
        qrReturns(a);
        assertSame(a, validator.validateAppointmentForCheckIn(byQr(), today));
        assertEquals(AppointmentStatus.CHECKED_IN, a.getStatus());
    }

    @Test
    @DisplayName("UTCID11 [A] Cuộc hẹn PENDING → APPT_013")
    void utcid11_cuocHenPending() {
        qrReturns(apt(AppointmentStatus.PENDING, today, 0L));
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_CONFIRMED, () -> validator.validateAppointmentForCheckIn(byQr(), today));
    }

    @Test
    @DisplayName("UTCID12 [A] Cuộc hẹn COMPLETED → APPT_013")
    void utcid12_cuocHenCompleted() {
        qrReturns(apt(AppointmentStatus.COMPLETED, today, 0L));
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_CONFIRMED, () -> validator.validateAppointmentForCheckIn(byQr(), today));
    }

    @Test
    @DisplayName("UTCID13 [A] Khung giờ không có giờ bắt đầu → bỏ qua cửa sổ, chấp nhận")
    void utcid13_khungGioKhongCoGioBatDau() {
        TenantAppointment a = apt(AppointmentStatus.CONFIRMED, today, null);
        qrReturns(a);
        assertSame(a, validator.validateAppointmentForCheckIn(byQr(), today));
    }

    @Test
    @DisplayName("UTCID14 [B] Đến sớm 14' (trong cửa sổ −15') → chấp nhận")
    void utcid14_denSom14Phut() {
        TenantAppointment a = apt(AppointmentStatus.CONFIRMED, today, 14L);
        qrReturns(a);
        assertSame(a, validator.validateAppointmentForCheckIn(byQr(), today));
    }

    @Test
    @DisplayName("UTCID15 [B] Đến sớm 16' (ngoài cửa sổ) → TICKET_012 với thông báo giờ hẹn và giờ được phép")
    void utcid15_denSom16Phut() {
        TenantAppointment a = apt(AppointmentStatus.CONFIRMED, today, 16L);
        qrReturns(a);
        BaseException ex = assertError(TicketErrorCode.CHECKIN_TOO_EARLY, () -> validator.validateAppointmentForCheckIn(byQr(), today));
        LocalTime start = a.getSlot().getSlotStart();
        assertEquals("Bạn đến quá sớm so với giờ hẹn (" + start + "). Vui lòng quét mã lại trong khoảng thời gian từ "
                + start.minusMinutes(15) + " để được xếp hàng.", ex.getMessage());
        assertEquals(AppointmentStatus.CONFIRMED, a.getStatus());
    }

    @Test
    @DisplayName("UTCID16 [B] Trễ 9' (trong cửa sổ +10') → chấp nhận, không đổi trạng thái")
    void utcid16_tre9Phut() {
        TenantAppointment a = apt(AppointmentStatus.CONFIRMED, today, -9L);
        qrReturns(a);
        assertSame(a, validator.validateAppointmentForCheckIn(byQr(), today));
        assertEquals(AppointmentStatus.CONFIRMED, a.getStatus());
    }

    @Test
    @DisplayName("UTCID17 [B] Trễ 11' (ngoài cửa sổ) → TICKET_013 và cuộc hẹn bị đánh dấu NO_SHOW")
    void utcid17_tre11Phut() {
        TenantAppointment a = apt(AppointmentStatus.CONFIRMED, today, -11L);
        qrReturns(a);
        BaseException ex = assertError(TicketErrorCode.CHECKIN_TOO_LATE, () -> validator.validateAppointmentForCheckIn(byQr(), today));
        assertEquals("Lịch hẹn của bạn đã quá hạn tiếp nhận. Vui lòng đăng ký lượt mới theo diện khách vãng lai tại màn hình tiếp đón.",
                ex.getMessage());
        assertEquals(AppointmentStatus.NO_SHOW, a.getStatus(), "Trễ quá 10 phút nhưng cuộc hẹn không bị chuyển NO_SHOW");
        verify(appointmentRepository).save(a);
    }
}
