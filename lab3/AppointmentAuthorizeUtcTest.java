package com.nextturn.lab3;

import com.nextturn.entity.TenantAppointment;
import com.nextturn.enums.AppointmentStatus;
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

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U28 – Xác định và kiểm tra quyền thao tác trên cuộc hẹn (mã cuộc hẹn + SĐT, hoặc chủ tài khoản, hoặc nhân viên) (REQ-APT-04, REQ-APT-05).
 * Mã được kiểm thử: com.nextturn.service.appointment.impl.TenantAppointmentValidatorImpl#resolveAndAuthorizeAppointment (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F04 Đặt lịch hẹn, bảng U28.
 */
@DisplayName("U28 - TenantAppointmentValidatorImpl.resolveAndAuthorizeAppointment(appointmentIdentifier, customerPhone, authenticatedUserId, isAdminOrStaff)")
class AppointmentAuthorizeUtcTest {

    private static final String APT_ID = "apt-001";
    private static final String APT_CODE = "APT-20991201-0001";
    private static final String PHONE = "0901234567";

    private TenantAppointmentRepository appointmentRepository;
    private TenantAppointmentValidatorImpl validator;
    private TenantAppointment apt;

    @BeforeEach
    void setUp() {
        appointmentRepository = mock(TenantAppointmentRepository.class);
        validator = new TenantAppointmentValidatorImpl(appointmentRepository, mock(TenantTimeSlotRepository.class));
        apt = appointment("user-001");
    }

    private TenantAppointment appointment(String userId) {
        TenantAppointment a = TenantAppointment.builder().id(APT_ID).appointmentCode(APT_CODE).userId(userId)
                .customerName("Nguyễn Thị Hồng").customerPhone(PHONE).qrToken("NTQR-X").status(AppointmentStatus.CONFIRMED).build();
        when(appointmentRepository.findByIdWithDetails(anyString())).thenReturn(Optional.empty());
        when(appointmentRepository.findByAppointmentCodeIgnoreCase(anyString())).thenReturn(Optional.empty());
        when(appointmentRepository.findByIdWithDetails(APT_ID)).thenReturn(Optional.of(a));
        when(appointmentRepository.findByAppointmentCodeIgnoreCase(APT_CODE)).thenReturn(Optional.of(a));
        return a;
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    @Test
    @DisplayName("UTCID01 [N] Nhân viên/quản trị viên tìm theo id → trả về cuộc hẹn, không cần SĐT")
    void utcid01_nhanVienTimTheoId() {
        assertSame(apt, validator.resolveAndAuthorizeAppointment(APT_ID, null, "admin-sub", true));
        verify(appointmentRepository, never()).findByAppointmentCodeIgnoreCase(anyString());
    }

    @Test
    @DisplayName("UTCID02 [N] Khách tra cứu bằng mã APT và SĐT khớp → trả về cuộc hẹn")
    void utcid02_khachTraCuuMaVaSdtKhop() {
        assertSame(apt, validator.resolveAndAuthorizeAppointment(APT_CODE, PHONE, null, false));
    }

    @Test
    @DisplayName("UTCID03 [N] Khách đã đăng nhập, userId khớp, không gửi SĐT → trả về cuộc hẹn")
    void utcid03_khachDangNhapUserIdKhop() {
        assertSame(apt, validator.resolveAndAuthorizeAppointment(APT_ID, null, "user-001", false));
    }

    @Test
    @DisplayName("UTCID04 [B] SĐT có khoảng trắng hai đầu → khớp sau khi trim")
    void utcid04_sdtCoKhoangTrang() {
        assertSame(apt, validator.resolveAndAuthorizeAppointment(APT_CODE, "  " + PHONE + " ", null, false));
    }

    @Test
    @DisplayName("UTCID05 [B] Định danh có khoảng trắng hai đầu → được trim trước khi tìm")
    void utcid05_dinhDanhCoKhoangTrang() {
        assertSame(apt, validator.resolveAndAuthorizeAppointment("  " + APT_ID + "  ", PHONE, null, false));
    }

    @Test
    @DisplayName("UTCID06 [A] Định danh null → APPOINTMENT_NOT_FOUND")
    void utcid06_dinhDanhNull() {
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> validator.resolveAndAuthorizeAppointment(null, PHONE, null, false));
        verify(appointmentRepository, never()).findByIdWithDetails(anyString());
    }

    @Test
    @DisplayName("UTCID07 [A] Định danh chỉ có khoảng trắng → APPOINTMENT_NOT_FOUND")
    void utcid07_dinhDanhRong() {
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> validator.resolveAndAuthorizeAppointment("   ", PHONE, null, true));
    }

    @Test
    @DisplayName("UTCID08 [A] Validator không có repository → APPOINTMENT_NOT_FOUND")
    void utcid08_khongCoRepository() {
        TenantAppointmentValidatorImpl noRepo = new TenantAppointmentValidatorImpl(null, null);
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> noRepo.resolveAndAuthorizeAppointment(APT_ID, PHONE, null, true));
    }

    @Test
    @DisplayName("UTCID09 [A] Mã cuộc hẹn không tồn tại (kể cả nhân viên) → APPOINTMENT_NOT_FOUND")
    void utcid09_maKhongTonTai() {
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> validator.resolveAndAuthorizeAppointment("APT-00000000-9999", PHONE, "admin-sub", true));
        verify(appointmentRepository).findByAppointmentCodeIgnoreCase("APT-00000000-9999");
    }

    @Test
    @DisplayName("UTCID10 [A] SĐT sai, chưa đăng nhập → APPOINTMENT_NOT_FOUND (không lộ thông tin cuộc hẹn)")
    void utcid10_sdtSaiChuaDangNhap() {
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> validator.resolveAndAuthorizeAppointment(APT_CODE, "0999999999", null, false));
    }

    @Test
    @DisplayName("UTCID11 [A] Khách đăng nhập tài khoản khác, không gửi SĐT → APPOINTMENT_NOT_FOUND")
    void utcid11_userIdKhacKhongCoSdt() {
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> validator.resolveAndAuthorizeAppointment(APT_ID, null, "user-khac", false));
    }

    @Test
    @DisplayName("UTCID12 [B] Cuộc hẹn của khách vãng lai (userId null), userId rỗng và SĐT rỗng → APPOINTMENT_NOT_FOUND")
    void utcid12_userIdRongSdtRong() {
        apt = appointment(null);
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> validator.resolveAndAuthorizeAppointment(APT_ID, " ", "", false));
    }

    @Test
    @DisplayName("UTCID13 [B] SĐT chỉ khác 1 chữ số cuối → APPOINTMENT_NOT_FOUND")
    void utcid13_sdtKhacMotChuSo() {
        assertError(AppointmentErrorCode.APPOINTMENT_NOT_FOUND, () -> validator.resolveAndAuthorizeAppointment(APT_CODE, "0901234568", null, false));
    }
}
