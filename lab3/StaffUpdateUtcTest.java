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
 * U11 – Cập nhật hồ sơ, vai trò, khóa / mở khóa nhân viên (REQ-STAFF-03).
 * Mã được kiểm thử: com.nextturn.service.staff.impl.TenantStaffServiceImpl#updateStaff (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F02 Dịch vụ - Nhân sự, bảng U11.
 */
@DisplayName("U11 - TenantStaffServiceImpl.updateStaff(staffId, request)")
class StaffUpdateUtcTest {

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
    @DisplayName("UTCID01 [B] Request rỗng → không đổi gì")
    void utcid01_requestRongKhongDoiGi() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        StaffResponse r = service.updateStaff("staff-001", UpdateStaffRequest.builder().build());
        assertEquals("Nguyen Van An", r.getFullName());
        assertEquals(StaffRole.COUNTER, r.getRole());
        assertEquals(StaffStatus.ACTIVE, r.getStatus());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID02 [N] Đổi họ tên (có khoảng trắng hai đầu)")
    void utcid02_doiHoTenCoKhoangTrangHaiDau() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        StaffResponse r = service.updateStaff("staff-001", UpdateStaffRequest.builder().fullName("  Tran Thi Binh  ").build());
        assertEquals("Tran Thi Binh", r.getFullName());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID03 [B] Họ tên chỉ có khoảng trắng → giữ tên cũ")
    void utcid03_hoTenChiCoKhoangTrangGiuTen() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        StaffResponse r = service.updateStaff("staff-001", UpdateStaffRequest.builder().fullName("   ").build());
        assertEquals("Nguyen Van An", r.getFullName());
    }

    @Test
    @DisplayName("UTCID04 [N] Đổi sang SĐT chưa ai dùng")
    void utcid04_doiSangSdtChuaAiDung() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        StaffResponse r = service.updateStaff("staff-001", UpdateStaffRequest.builder().phoneNumber("0909998887").build());
        assertEquals("0909998887", r.getPhoneNumber());
        verify(staffRepository).existsByPhoneNumberAndIsDeletedFalse("0909998887");
    }

    @Test
    @DisplayName("UTCID05 [A] SĐT mới đã thuộc nhân viên khác đang hoạt động")
    void utcid05_sdtMoiDaThuocNhanVienKhacDang() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        when(staffRepository.existsByPhoneNumberAndIsDeletedFalse("0909998887")).thenReturn(true);
        assertError(StaffErrorCode.STAFF_ALREADY_EXISTS, () -> service.updateStaff("staff-001", UpdateStaffRequest.builder().phoneNumber("0909998887").build()));
        verify(staffRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID06 [B] Gửi lại đúng SĐT cũ (có khoảng trắng) → không kiểm tra trùng")
    void utcid06_guiLaiDungSdtCuCoKhoangTrang() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        when(staffRepository.existsByPhoneNumberAndIsDeletedFalse("0901234567")).thenReturn(true);
        StaffResponse r = service.updateStaff("staff-001", UpdateStaffRequest.builder().phoneNumber(" 0901234567 ").build());
        assertEquals("0901234567", r.getPhoneNumber());
        verify(staffRepository, never()).existsByPhoneNumberAndIsDeletedFalse(anyString());
    }

    @Test
    @DisplayName("UTCID07 [A] SĐT mới thuộc nhân viên đã xóa mềm → phải báo trùng (STAFF_ALREADY_EXISTS)")
    void utcid07_sdtMoiThuocNhanVienDaXoaMem() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        when(staffRepository.existsByPhoneNumber("0909998887")).thenReturn(true);
        when(staffRepository.save(any(TenantStaff.class))).thenThrow(new DataIntegrityViolationException("Duplicate entry for key uk_tenant__staffs_phone_number"));
        assertError(StaffErrorCode.STAFF_ALREADY_EXISTS, () -> service.updateStaff("staff-001", UpdateStaffRequest.builder().phoneNumber("0909998887").build()));
    }

    @Test
    @DisplayName("UTCID08 [A] Thiếu tenant context")
    void utcid08_thieuTenantContext() {
        TenantContextHolder.clear();
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING, () -> service.updateStaff("staff-001", UpdateStaffRequest.builder().build()));
        verify(staffRepository, never()).findByIdAndIsDeletedFalse(any());
    }

    @Test
    @DisplayName("UTCID09 [A] Không tìm thấy nhân viên (hoặc đã xóa)")
    void utcid09_khongTimThayNhanVienHoacDaXoa() {
        assertError(StaffErrorCode.STAFF_NOT_FOUND, () -> service.updateStaff("staff-404", UpdateStaffRequest.builder().build()));
        verifyNoInteractions(keycloak);
        verify(staffRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID10 [N] COUNTER → ADMIN: vai trò trong DB được cập nhật")
    void utcid10_counterAdminVaiTroTrongDbDuocCap() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        StaffResponse r = service.updateStaff("staff-001", UpdateStaffRequest.builder().role(StaffRole.ADMIN).build());
        assertEquals(StaffRole.ADMIN, r.getRole());
        assertEquals("kc-001", r.getKeycloakUserId());
        verify(staffRepository).save(any(TenantStaff.class));
    }

    @Test
    @DisplayName("UTCID11 [N] COUNTER → ADMIN: vai trò trên Keycloak phải được cập nhật")
    void utcid11_counterAdminVaiTroTrenKeycloakPhaiDuoc() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        service.updateStaff("staff-001", UpdateStaffRequest.builder().role(StaffRole.ADMIN).build());
        boolean roleSynced = mockingDetails(keycloak).getInvocations().stream()
                .anyMatch(i -> i.getMethod().getName().toLowerCase().contains("role") && Arrays.asList(i.getArguments()).contains("kc-001"));
        assertTrue(roleSynced, "DB đã là ADMIN nhưng không có lời gọi nào cập nhật vai trò của kc-001 trên Keycloak");
    }

    @Test
    @DisplayName("UTCID12 [N] Hạ COUNTER → SPECIALIST: tài khoản Keycloak phải bị xóa hoặc vô hiệu hóa")
    void utcid12_haCounterSpecialistTaiKhoanKeycloakPhaiBi() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        StaffResponse r = service.updateStaff("staff-001", UpdateStaffRequest.builder().role(StaffRole.SPECIALIST).build());
        assertEquals(StaffRole.SPECIALIST, r.getRole());
        boolean revoked = called("updateUserStatusInKeycloak", "kc-001", false) || mockingDetails(keycloak).getInvocations().stream()
                .anyMatch(i -> i.getMethod().getName().equals("deleteStaffUserInKeycloak") && Arrays.asList(i.getArguments()).contains("kc-001"));
        assertTrue(revoked, "Đã hạ xuống SPECIALIST nhưng tài khoản Keycloak kc-001 vẫn hoạt động");
    }

    @Test
    @DisplayName("UTCID13 [N] Nâng SPECIALIST → COUNTER: phải có tài khoản đăng nhập Keycloak")
    void utcid13_nangSpecialistCounterPhaiCoTaiKhoanDang() {
        existing(StaffRole.SPECIALIST, StaffStatus.ACTIVE, null);
        keycloakCreates("kc-new");
        StaffResponse r = service.updateStaff("staff-001", UpdateStaffRequest.builder().role(StaffRole.COUNTER).build());
        assertEquals(StaffRole.COUNTER, r.getRole());
        assertNotNull(r.getKeycloakUserId(), "Đã nâng lên COUNTER nhưng nhân viên không có tài khoản đăng nhập Keycloak");
    }

    @Test
    @DisplayName("UTCID14 [B] Gửi role trùng role hiện tại → không gọi Keycloak")
    void utcid14_guiRoleTrungRoleHienTaiKhongGoi() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        StaffResponse r = service.updateStaff("staff-001", UpdateStaffRequest.builder().role(StaffRole.COUNTER).build());
        assertEquals(StaffRole.COUNTER, r.getRole());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID15 [N] Khóa nhân viên (ACTIVE → INACTIVE) → vô hiệu hóa và đăng xuất Keycloak, xóa cache")
    void utcid15_khoaNhanVienActiveInactiveVoHieuHoa() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        when(staffServiceRepository.findServiceIdsByStaffId("staff-001")).thenReturn(List.of("svc-001"));
        StaffResponse r = service.updateStaff("staff-001", UpdateStaffRequest.builder().status(StaffStatus.INACTIVE).build());
        assertEquals(StaffStatus.INACTIVE, r.getStatus());
        verify(keycloak).updateUserStatusInKeycloak("kc-001", false);
        verify(keycloak).logoutUserInKeycloak("kc-001");
        verify(cache).evictServiceStaffCache(TENANT, "svc-001");
    }

    @Test
    @DisplayName("UTCID16 [A] Khóa khi còn cuộc hẹn tương lai → từ chối")
    void utcid16_khoaKhiConCuocHenTuongLaiTu() {
        TenantStaff s = existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        when(staffRepository.findUpcomingAppointmentCodesByStaffId("staff-001")).thenReturn(List.of("APT-0001"));
        assertError(StaffErrorCode.STAFF_CANNOT_DEACTIVATE_ACTIVE_SCHEDULE, () -> service.updateStaff("staff-001", UpdateStaffRequest.builder().status(StaffStatus.INACTIVE).build()));
        assertEquals(StaffStatus.ACTIVE, s.getStatus());
        verify(staffRepository, never()).save(any());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID17 [B] Khóa khi còn đúng 1 ca trực tương lai → từ chối")
    void utcid17_khoaKhiConDung1CaTrucTuong() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        when(staffRepository.countUpcomingShiftsByStaffId("staff-001")).thenReturn(1L);
        assertError(StaffErrorCode.STAFF_CANNOT_DEACTIVATE_ACTIVE_SCHEDULE, () -> service.updateStaff("staff-001", UpdateStaffRequest.builder().status(StaffStatus.INACTIVE).build()));
        verify(staffRepository, never()).save(any());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID18 [B] Khóa SPECIALIST (không có tài khoản) → không gọi Keycloak")
    void utcid18_khoaSpecialistKhongCoTaiKhoanKhongGoi() {
        existing(StaffRole.SPECIALIST, StaffStatus.ACTIVE, null);
        StaffResponse r = service.updateStaff("staff-001", UpdateStaffRequest.builder().status(StaffStatus.INACTIVE).build());
        assertEquals(StaffStatus.INACTIVE, r.getStatus());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID19 [N] Mở khóa (INACTIVE → ACTIVE) → bật lại tài khoản Keycloak")
    void utcid19_moKhoaInactiveActiveBatLaiTaiKhoan() {
        existing(StaffRole.COUNTER, StaffStatus.INACTIVE, "kc-001");
        StaffResponse r = service.updateStaff("staff-001", UpdateStaffRequest.builder().status(StaffStatus.ACTIVE).build());
        assertEquals(StaffStatus.ACTIVE, r.getStatus());
        verify(keycloak).updateUserStatusInKeycloak("kc-001", true);
        verify(keycloak, never()).logoutUserInKeycloak(any());
    }

    @Test
    @DisplayName("UTCID20 [B] Mở khóa SPECIALIST (không có tài khoản) → không gọi Keycloak")
    void utcid20_moKhoaSpecialistKhongCoTaiKhoanKhong() {
        existing(StaffRole.SPECIALIST, StaffStatus.INACTIVE, null);
        StaffResponse r = service.updateStaff("staff-001", UpdateStaffRequest.builder().status(StaffStatus.ACTIVE).build());
        assertEquals(StaffStatus.ACTIVE, r.getStatus());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID21 [B] Gửi INACTIVE khi đã INACTIVE → không kiểm tra lịch, không gọi Keycloak")
    void utcid21_guiInactiveKhiDaInactiveKhongKiemTra() {
        existing(StaffRole.COUNTER, StaffStatus.INACTIVE, "kc-001");
        when(staffRepository.findUpcomingAppointmentCodesByStaffId("staff-001")).thenReturn(List.of("APT-0001"));
        StaffResponse r = service.updateStaff("staff-001", UpdateStaffRequest.builder().status(StaffStatus.INACTIVE).build());
        assertEquals(StaffStatus.INACTIVE, r.getStatus());
        verify(staffRepository, never()).findUpcomingAppointmentCodesByStaffId(any());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID22 [A] Khóa rồi lưu DB lỗi → tài khoản Keycloak phải được bật lại như cũ")
    void utcid22_khoaRoiLuuDbLoiTaiKhoanKeycloak() {
        existing(StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-001");
        dbSaveFails();
        RuntimeException ex = assertThrows(RuntimeException.class, () -> service.updateStaff("staff-001", UpdateStaffRequest.builder().status(StaffStatus.INACTIVE).build()));
        assertEquals("DB error", ex.getMessage());
        assertTrue(called("updateUserStatusInKeycloak", "kc-001", true), "Lưu DB lỗi (hồ sơ vẫn ACTIVE) nhưng tài khoản Keycloak kc-001 vẫn bị vô hiệu hóa");
    }
}
