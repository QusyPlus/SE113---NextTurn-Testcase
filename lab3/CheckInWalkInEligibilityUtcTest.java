package com.nextturn.lab3;

import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantShift;
import com.nextturn.enums.ShiftStatus;
import com.nextturn.enums.TicketStatus;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.ticket.TicketErrorCode;
import com.nextturn.repository.appointment.TenantAppointmentRepository;
import com.nextturn.repository.calendar.TenantShiftRepository;
import com.nextturn.repository.service.TenantServiceRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.ticket.impl.TenantTicketValidatorImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * U35 – Kiểm tra điều kiện cấp vé vãng lai: SĐT 10 chữ số, chống trùng vé, ca trực đang mở và năng lực ca (REQ-CHECK-IN-02).
 * Mã được kiểm thử: com.nextturn.service.ticket.impl.TenantTicketValidatorImpl#validateWalkInEligibility (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F06 Check-in, bảng U35.
 */
@DisplayName("U35 - TenantTicketValidatorImpl.validateWalkInEligibility(service, customerPhone, today)")
class CheckInWalkInEligibilityUtcTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final LocalDate D = LocalDate.of(2099, 3, 2);
    private static final String PHONE = "0901234567";
    private static final List<TicketStatus> ACTIVE = List.of(TicketStatus.WAITING, TicketStatus.CALLING, TicketStatus.SERVING);

    private TenantQueueTicketRepository ticketRepository;
    private TenantShiftRepository shiftRepository;
    private TenantTicketValidatorImpl validator;
    private TenantService svc;

    @BeforeEach
    void setUp() {
        ticketRepository = mock(TenantQueueTicketRepository.class);
        shiftRepository = mock(TenantShiftRepository.class);
        validator = validatorAt(LocalTime.of(10, 0));
        svc = service(15);
    }

    /** Validator có đồng hồ cố định tại giờ t của ngày D. */
    private TenantTicketValidatorImpl validatorAt(LocalTime t) {
        Clock clock = Clock.fixed(LocalDateTime.of(D, t).atZone(VN).toInstant(), VN);
        return new TenantTicketValidatorImpl(mock(TenantServiceRepository.class), mock(TenantAppointmentRepository.class),
                ticketRepository, shiftRepository, null, null, clock);
    }

    private static TenantService service(Integer std) {
        return TenantService.builder().id("svc-001").serviceCode("SVC-0001").serviceName("Khám tổng quát").standardDuration(std).build();
    }

    private static TenantShift shift(int fromH, int fromM, int toH, int toM) {
        return TenantShift.builder().id("sh-" + fromH + fromM).workDate(D).shiftStart(LocalTime.of(fromH, fromM))
                .shiftEnd(LocalTime.of(toH, toM)).status(ShiftStatus.SCHEDULED).build();
    }

    private void shifts(TenantShift... s) {
        when(shiftRepository.searchShifts(D, null, null, null, "svc-001", ShiftStatus.SCHEDULED)).thenReturn(Arrays.asList(s));
    }

    private void issued(long n) {
        when(ticketRepository.countByServiceIdAndWorkDate("svc-001", D)).thenReturn(n);
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    @Test
    @DisplayName("UTCID01 [N] SĐT hợp lệ, ca 08:00–12:00 đang mở, đã cấp 5/16 vé → hợp lệ")
    void utcid01_hopLe() {
        shifts(shift(8, 0, 12, 0));
        issued(5);
        assertDoesNotThrow(() -> validator.validateWalkInEligibility(svc, PHONE, D));
        verify(ticketRepository).existsByServiceIdAndCustomerPhoneAndWorkDateAndStatusIn("svc-001", PHONE, D, ACTIVE);
    }

    @Test
    @DisplayName("UTCID02 [A] SĐT null → TICKET_002")
    void utcid02_sdtNull() {
        assertError(TicketErrorCode.INVALID_TICKET_STATE, () -> validator.validateWalkInEligibility(svc, null, D));
        verifyNoInteractions(ticketRepository, shiftRepository);
    }

    @Test
    @DisplayName("UTCID03 [B] SĐT 9 chữ số → TICKET_002 với thông báo yêu cầu 10 chữ số")
    void utcid03_sdt9ChuSo() {
        BaseException ex = assertError(TicketErrorCode.INVALID_TICKET_STATE,
                () -> validator.validateWalkInEligibility(svc, "090123456", D));
        assertEquals("Số điện thoại khách hàng phải chuẩn định dạng 10 chữ số để lấy phiếu số thứ tự.", ex.getMessage());
    }

    @Test
    @DisplayName("UTCID04 [B] SĐT 11 chữ số → TICKET_002")
    void utcid04_sdt11ChuSo() {
        assertError(TicketErrorCode.INVALID_TICKET_STATE, () -> validator.validateWalkInEligibility(svc, "09012345678", D));
    }

    @Test
    @DisplayName("UTCID05 [A] SĐT chứa chữ/ký tự (090-123-456) → TICKET_002")
    void utcid05_sdtChuaKyTu() {
        assertError(TicketErrorCode.INVALID_TICKET_STATE, () -> validator.validateWalkInEligibility(svc, "090-123-45", D));
    }

    @Test
    @DisplayName("UTCID06 [B] SĐT 10 chữ số có khoảng trắng đầu/cuối → được cắt và hợp lệ")
    void utcid06_sdtCoKhoangTrang() {
        shifts(shift(8, 0, 12, 0));
        issued(0);
        assertDoesNotThrow(() -> validator.validateWalkInEligibility(svc, " " + PHONE + " ", D));
        verify(ticketRepository).existsByServiceIdAndCustomerPhoneAndWorkDateAndStatusIn("svc-001", PHONE, D, ACTIVE);
    }

    @Test
    @DisplayName("UTCID07 [A] SĐT đang có vé WAITING/CALLING/SERVING cùng dịch vụ hôm nay → TICKET_015")
    void utcid07_sdtDangCoVeHoatDong() {
        when(ticketRepository.existsByServiceIdAndCustomerPhoneAndWorkDateAndStatusIn("svc-001", PHONE, D, ACTIVE)).thenReturn(true);
        assertError(TicketErrorCode.DUPLICATE_ACTIVE_TICKET, () -> validator.validateWalkInEligibility(svc, PHONE, D));
        verifyNoInteractions(shiftRepository);
    }

    @Test
    @DisplayName("UTCID08 [A] Không có ca trực nào hôm nay → TICKET_011 (thông báo ngưng phát số theo SRS)")
    void utcid08_khongCoCaTruc() {
        shifts();
        BaseException ex = assertError(TicketErrorCode.WALK_IN_CAPACITY_FULL, () -> validator.validateWalkInEligibility(svc, PHONE, D));
        assertEquals("Dịch vụ này hiện đã ngưng phát số tiếp nhận trực tiếp cho ca làm việc hôm nay. "
                + "Quý khách vui lòng đặt lịch hẹn trước vào các ngày tiếp theo trên hệ thống.", ex.getMessage());
    }

    @Test
    @DisplayName("UTCID09 [A] Chỉ có ca 07:00–09:30 đã kết thúc → TICKET_011")
    void utcid09_caDaKetThuc() {
        shifts(shift(7, 0, 9, 30));
        assertError(TicketErrorCode.WALK_IN_CAPACITY_FULL, () -> validator.validateWalkInEligibility(svc, PHONE, D));
        verify(ticketRepository, never()).countByServiceIdAndWorkDate(anyString(), any());
    }

    @Test
    @DisplayName("UTCID10 [A] Chỉ có ca 13:00–17:00 chưa bắt đầu → TICKET_011")
    void utcid10_caChuaBatDau() {
        shifts(shift(13, 0, 17, 0));
        assertError(TicketErrorCode.WALK_IN_CAPACITY_FULL, () -> validator.validateWalkInEligibility(svc, PHONE, D));
    }

    @Test
    @DisplayName("UTCID11 [B] Ca bắt đầu đúng 10:00 (bây giờ) → đang mở, hợp lệ")
    void utcid11_caBatDauDungBayGio() {
        shifts(shift(10, 0, 11, 0));
        issued(0);
        assertDoesNotThrow(() -> validator.validateWalkInEligibility(svc, PHONE, D));
    }

    @Test
    @DisplayName("UTCID12 [B] Ca kết thúc đúng 10:00 (bây giờ) → không còn mở, TICKET_011")
    void utcid12_caKetThucDungBayGio() {
        shifts(shift(8, 0, 10, 0));
        assertError(TicketErrorCode.WALK_IN_CAPACITY_FULL, () -> validator.validateWalkInEligibility(svc, PHONE, D));
    }

    @Test
    @DisplayName("UTCID13 [B] Đã cấp 15/16 vé (còn 1 chỉ tiêu) → hợp lệ")
    void utcid13_daCap15Tren16() {
        shifts(shift(8, 0, 12, 0));
        issued(15);
        assertDoesNotThrow(() -> validator.validateWalkInEligibility(svc, PHONE, D));
    }

    @Test
    @DisplayName("UTCID14 [B] Đã cấp 16/16 vé (đạt năng lực ca) → TICKET_011")
    void utcid14_daCap16Tren16() {
        shifts(shift(8, 0, 12, 0));
        issued(16);
        assertError(TicketErrorCode.WALK_IN_CAPACITY_FULL, () -> validator.validateWalkInEligibility(svc, PHONE, D));
    }

    @Test
    @DisplayName("UTCID15 [N] Năng lực cộng dồn các ca đã bắt đầu (07:00–09:30 + 09:30–12:00 = 300' / 15 = 20): đã cấp 19 → hợp lệ, 20 → từ chối")
    void utcid15_nangLucCongDonCacCa() {
        shifts(shift(7, 0, 9, 30), shift(9, 30, 12, 0), shift(13, 0, 17, 0));
        issued(19);
        assertDoesNotThrow(() -> validator.validateWalkInEligibility(svc, PHONE, D));
        issued(20);
        assertError(TicketErrorCode.WALK_IN_CAPACITY_FULL, () -> validator.validateWalkInEligibility(svc, PHONE, D));
    }

    @Test
    @DisplayName("UTCID16 [A] Thời lượng chuẩn null → mặc định 15' (ca 4 giờ = 16 vé, đã cấp 16 → từ chối)")
    void utcid16_thoiLuongChuanNull() {
        shifts(shift(8, 0, 12, 0));
        issued(16);
        assertError(TicketErrorCode.WALK_IN_CAPACITY_FULL, () -> validator.validateWalkInEligibility(service(null), PHONE, D));
    }

    @Test
    @DisplayName("UTCID17 [B] Thời lượng chuẩn = 0 → mặc định 15' (đã cấp 15 → hợp lệ)")
    void utcid17_thoiLuongChuan0() {
        shifts(shift(8, 0, 12, 0));
        issued(15);
        assertDoesNotThrow(() -> validator.validateWalkInEligibility(service(0), PHONE, D));
    }

    @Test
    @DisplayName("UTCID18 [B] Ca rất ngắn 09:55–10:05 (10' < 15') → năng lực tối thiểu 1 vé")
    void utcid18_caRatNganNangLucToiThieu1() {
        shifts(shift(9, 55, 10, 5));
        issued(0);
        assertDoesNotThrow(() -> validator.validateWalkInEligibility(svc, PHONE, D));
        issued(1);
        assertError(TicketErrorCode.WALK_IN_CAPACITY_FULL, () -> validator.validateWalkInEligibility(svc, PHONE, D));
    }

    @Test
    @DisplayName("UTCID19 [A] Không cấu hình repository ca trực → chỉ kiểm tra SĐT và trùng vé")
    void utcid19_khongCoRepositoryCaTruc() {
        TenantTicketValidatorImpl v = new TenantTicketValidatorImpl(mock(TenantServiceRepository.class),
                mock(TenantAppointmentRepository.class), ticketRepository, null, null, null, null);
        assertDoesNotThrow(() -> v.validateWalkInEligibility(svc, PHONE, D));
        verify(ticketRepository, never()).countByServiceIdAndWorkDate(anyString(), any());
    }
}
