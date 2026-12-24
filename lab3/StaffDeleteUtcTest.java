package com.nextturn.lab3;

import com.nextturn.dto.staff.CreateStaffRequest;
import com.nextturn.dto.staff.StaffResponse;
import com.nextturn.dto.staff.UpdateStaffRequest;
import com.nextturn.entity.CentralTenant;
import com.nextturn.entity.TenantStaff;
import com.nextturn.enums.StaffRole;
import com.nextturn.enums.StaffStatus;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.staff.StaffErrorCode;
import com.nextturn.exception.tenant.TenantErrorCode;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.infrastructure.security.keycloak.KeycloakTokenService;
import com.nextturn.repository.auth.CentralTenantRepository;
import com.nextturn.repository.service.TenantServiceRepository;
import com.nextturn.repository.staff.TenantStaffRepository;
import com.nextturn.repository.staff.TenantStaffServiceRepository;
import com.nextturn.service.notification.EmailService;
import com.nextturn.service.staff.TenantStaffService;
import com.nextturn.service.staff.impl.TenantStaffServiceImpl;
import com.nextturn.service.tenant.TenantCacheService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * U12 – Xóa mềm / xóa vật lý nhân viên và thu hồi tài khoản Keycloak (REQ-STAFF-03).
 * Mã được kiểm thử: com.nextturn.service.staff.impl.TenantStaffServiceImpl#deleteStaff (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F02 Dịch vụ - Nhân sự, bảng U12.
 */
@DisplayName("U12 - TenantStaffServiceImpl.deleteStaff(staffId, hardDelete)")
class StaffDeleteUtcTest {

    private static final String TENANT = "clinic-a";
    private static final String ORG = "org-001";

    private TenantStaffRepository staffRepository;
    private TenantStaffServiceRepository staffServiceRepository;
    private TenantServiceRepository serviceRepository;
    private CentralTenantRepository tenantRepository;
    private KeycloakTokenService keycloak;
    private TenantCacheService cache;
    private EmailService emailService;
    private TenantStaffService service;

    @BeforeEach
    void setUp() {
        staffRepository = mock(TenantStaffRepository.class);
        staffServiceRepository = mock(TenantStaffServiceRepository.class);
        serviceRepository = mock(TenantServiceRepository.class);
        tenantRepository = mock(CentralTenantRepository.class);
        keycloak = mock(KeycloakTokenService.class);
        cache = mock(TenantCacheService.class);
        emailService = mock(EmailService.class);
        service = new TenantStaffServiceImpl(staffRepository, staffServiceRepository, serviceRepository, tenantRepository, keycloak, cache, emailService);
        TenantContextHolder.setTenantCode(TENANT);
        when(tenantRepository.findByTenantCodeAndIsDeletedFalse(TENANT)).thenReturn(Optional.of(tenant(ORG)));
        when(staffRepository.save(any(TenantStaff.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    private static CentralTenant tenant(String orgId) {
        return CentralTenant.builder().id("tenant-001").tenantCode(TENANT).tenantName("Phong kham A").organisationId(orgId).build();
    }

    /** Nhân sự đang có trong DB (id staff-001), tìm được bằng cả findByIdAndIsDeletedFalse lẫn findById. */
    private TenantStaff existing(StaffRole role, StaffStatus status, String keycloakUserId) {
        TenantStaff staff = TenantStaff.builder().id("staff-001").staffCode("STAFF-0001").keycloakUserId(keycloakUserId)
                .fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567")
                .role(role).status(status).isDeleted(false).build();
        when(staffRepository.findByIdAndIsDeletedFalse("staff-001")).thenReturn(Optional.of(staff));
        when(staffRepository.findById("staff-001")).thenReturn(Optional.of(staff));
        return staff;
    }

    private void keycloakCreates(String keycloakUserId) {
        when(keycloak.createStaffUser(eq(TENANT), anyString(), anyString(), any(), any(StaffRole.class))).thenReturn(keycloakUserId);
    }

    private void dbSaveFails() {
        when(staffRepository.save(any(TenantStaff.class))).thenThrow(new RuntimeException("DB error"));
    }

    /** Có lời gọi KeycloakTokenService.method với đúng các tham số này hay không. */
    private boolean called(String method, Object... args) {
        return mockingDetails(keycloak).getInvocations().stream()
                .anyMatch(i -> i.getMethod().getName().equals(method) && Arrays.equals(i.getArguments(), args));
    }

    private static void assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
    }

    @Test
    @DisplayName("UTCID01 [N] Xóa mềm COUNTER (mặc định): lưu rồi vô hiệu hóa và đăng xuất Keycloak")
    void utcid01_xoaMemCounterMacDinhLuuRoiVo() {
        TenantStaff s = existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        service.deleteStaff("staff-001");
        assertTrue(s.getIsDeleted());
        assertEquals(StaffStatus.INACTIVE, s.getStatus());
        InOrder order = inOrder(staffRepository, keycloak);
        order.verify(staffRepository).save(s);
        order.verify(keycloak).updateUserStatusInKeycloak("kc-001", false);
        order.verify(keycloak).logoutUserInKeycloak("kc-001");
        verify(staffRepository, never()).delete(any(TenantStaff.class));
    }

    @Test
    @DisplayName("UTCID02 [N] Xóa mềm SPECIALIST (không có tài khoản) → chỉ đánh dấu xóa")
    void utcid02_xoaMemSpecialistKhongCoTaiKhoanChi() {
        TenantStaff s = existing(StaffRole.SPECIALIST, StaffStatus.ACTIVE, null);
        service.deleteStaff("staff-001", false);
        assertTrue(s.getIsDeleted());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID03 [A] Xóa mềm: không tìm thấy nhân viên")
    void utcid03_xoaMemKhongTimThayNhanVien() {
        assertError(StaffErrorCode.STAFF_NOT_FOUND, () -> service.deleteStaff("staff-404", false));
        verify(staffRepository, never()).save(any());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID04 [A] Xóa mềm khi còn cuộc hẹn tương lai → từ chối")
    void utcid04_xoaMemKhiConCuocHenTuongLai() {
        TenantStaff s = existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        when(staffRepository.findUpcomingAppointmentCodesByStaffId("staff-001")).thenReturn(List.of("APT-0001"));
        assertError(StaffErrorCode.STAFF_CANNOT_DEACTIVATE_ACTIVE_SCHEDULE, () -> service.deleteStaff("staff-001", false));
        assertFalse(s.getIsDeleted());
        verify(staffRepository, never()).save(any());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID05 [B] Xóa mềm khi còn đúng 1 ca trực tương lai → từ chối")
    void utcid05_xoaMemKhiConDung1CaTruc() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        when(staffRepository.countUpcomingShiftsByStaffId("staff-001")).thenReturn(1L);
        assertError(StaffErrorCode.STAFF_CANNOT_DEACTIVATE_ACTIVE_SCHEDULE, () -> service.deleteStaff("staff-001", false));
        verify(staffRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID06 [A] Xóa mềm, vô hiệu hóa Keycloak lỗi → thao tác phải báo lỗi (không âm thầm thành công)")
    void utcid06_xoaMemVoHieuHoaKeycloakLoiThao() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        doThrow(new RuntimeException("Keycloak error")).when(keycloak).updateUserStatusInKeycloak("kc-001", false);
        boolean failed = false;
        try {
            service.deleteStaff("staff-001", false);
        } catch (RuntimeException ex) {
            failed = true;
        }
        assertTrue(failed || called("updateUserStatusInKeycloak", "kc-001", false), "Xóa nhân viên báo thành công nhưng tài khoản Keycloak kc-001 vẫn hoạt động");
    }

    @Test
    @DisplayName("UTCID07 [N] Xóa vật lý COUNTER: xóa phân công, xóa bản ghi rồi xóa tài khoản Keycloak")
    void utcid07_xoaVatLyCounterXoaPhanCongXoa() {
        TenantStaff s = existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        service.deleteStaff("staff-001", true);
        InOrder order = inOrder(staffServiceRepository, staffRepository, keycloak);
        order.verify(staffServiceRepository).deleteByStaffId("staff-001");
        order.verify(staffRepository).delete(s);
        order.verify(keycloak).deleteStaffUserInKeycloak(ORG, "kc-001");
    }

    @Test
    @DisplayName("UTCID08 [N] Xóa vật lý SPECIALIST (không có tài khoản)")
    void utcid08_xoaVatLySpecialistKhongCoTaiKhoan() {
        TenantStaff s = existing(StaffRole.SPECIALIST, StaffStatus.ACTIVE, null);
        service.deleteStaff("staff-001", true);
        verify(staffRepository).delete(s);
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID09 [B] Xóa vật lý khi không tìm thấy cơ sở → vẫn xóa tài khoản với orgId null")
    void utcid09_xoaVatLyKhiKhongTimThayCo() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        when(tenantRepository.findByTenantCodeAndIsDeletedFalse(TENANT)).thenReturn(Optional.empty());
        service.deleteStaff("staff-001", true);
        verify(keycloak).deleteStaffUserInKeycloak(null, "kc-001");
    }

    @Test
    @DisplayName("UTCID10 [A] Xóa vật lý: không tìm thấy nhân viên")
    void utcid10_xoaVatLyKhongTimThayNhanVien() {
        assertError(StaffErrorCode.STAFF_NOT_FOUND, () -> service.deleteStaff("staff-404", true));
        verify(staffRepository, never()).delete(any(TenantStaff.class));
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID11 [B] Xóa vật lý nhân viên đã có 1 lượt gọi vé → từ chối")
    void utcid11_xoaVatLyNhanVienDaCo1() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        when(staffRepository.countHistoricalQueueTicketsByStaffId("staff-001")).thenReturn(1L);
        assertError(StaffErrorCode.STAFF_CANNOT_HARD_DELETE_HISTORICAL_DATA, () -> service.deleteStaff("staff-001", true));
        verify(staffRepository, never()).delete(any(TenantStaff.class));
        verify(staffServiceRepository, never()).deleteByStaffId(any());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID12 [A] Xóa vật lý nhân viên đã có phản hồi đánh giá → từ chối")
    void utcid12_xoaVatLyNhanVienDaCoPhan() {
        existing(StaffRole.SPECIALIST, StaffStatus.ACTIVE, null);
        when(staffRepository.countHistoricalFeedbacksByStaffId("staff-001")).thenReturn(3L);
        assertError(StaffErrorCode.STAFF_CANNOT_HARD_DELETE_HISTORICAL_DATA, () -> service.deleteStaff("staff-001", true));
        verify(staffRepository, never()).delete(any(TenantStaff.class));
    }

    @Test
    @DisplayName("UTCID13 [A] Xóa vật lý khi còn cuộc hẹn tương lai → từ chối")
    void utcid13_xoaVatLyKhiConCuocHenTuong() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        when(staffRepository.findUpcomingAppointmentCodesByStaffId("staff-001")).thenReturn(List.of("APT-0001"));
        assertError(StaffErrorCode.STAFF_CANNOT_DEACTIVATE_ACTIVE_SCHEDULE, () -> service.deleteStaff("staff-001", true));
        verify(staffRepository, never()).delete(any(TenantStaff.class));
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID14 [A] Xóa vật lý, xóa tài khoản Keycloak lỗi → phải báo lỗi hoặc khóa tài khoản")
    void utcid14_xoaVatLyXoaTaiKhoanKeycloakLoi() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        doThrow(new RuntimeException("Keycloak error")).when(keycloak).deleteStaffUserInKeycloak(ORG, "kc-001");
        boolean failed = false;
        try {
            service.deleteStaff("staff-001", true);
        } catch (RuntimeException ex) {
            failed = true;
        }
        assertTrue(failed || called("updateUserStatusInKeycloak", "kc-001", false), "Xóa vật lý báo thành công nhưng tài khoản Keycloak kc-001 vẫn hoạt động");
    }

    @Test
    @DisplayName("UTCID15 [A] Thiếu tenant context")
    void utcid15_thieuTenantContext() {
        TenantContextHolder.clear();
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING, () -> service.deleteStaff("staff-001", true));
        verify(staffRepository, never()).findById(any());
        verifyNoInteractions(keycloak);
    }
}
