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
 * U10 – Tạo hồ sơ nhân viên và tài khoản đăng nhập Keycloak (REQ-STAFF-01).
 * Mã được kiểm thử: com.nextturn.service.staff.impl.TenantStaffServiceImpl#createStaff (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F02 Dịch vụ - Nhân sự, bảng U10.
 */
@DisplayName("U10 - TenantStaffServiceImpl.createStaff(request)")
class StaffCreateUtcTest {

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
    @DisplayName("UTCID01 [N] Tạo COUNTER thành công, gửi email kích hoạt")
    void utcid01_taoCounterThanhCongGuiEmailKichHoat() {
        keycloakCreates("kc-001");
        StaffResponse r = service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.COUNTER).initialPassword("Temp@123").build());
        assertEquals(StaffRole.COUNTER, r.getRole());
        assertEquals(StaffStatus.ACTIVE, r.getStatus());
        assertEquals("kc-001", r.getKeycloakUserId());
        assertEquals("STAFF-0001", r.getStaffCode());
        verify(keycloak).createStaffUser(TENANT, "an@clinic.vn", "Nguyen Van An", "Temp@123", StaffRole.COUNTER);
        verify(keycloak).addMemberToOrganization(ORG, "kc-001");
        verify(keycloak, never()).ensureOrganizationExists(any(), any());
        verify(emailService).sendStaffActivationEmail(eq("an@clinic.vn"), eq("Nguyen Van An"), eq("Phong kham A"), anyString());
    }

    @Test
    @DisplayName("UTCID02 [N] Tạo ADMIN thành công")
    void utcid02_taoAdminThanhCong() {
        keycloakCreates("kc-001");
        StaffResponse r = service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.ADMIN).initialPassword("Temp@123").build());
        assertEquals(StaffRole.ADMIN, r.getRole());
        verify(keycloak).createStaffUser(TENANT, "an@clinic.vn", "Nguyen Van An", "Temp@123", StaffRole.ADMIN);
        verify(keycloak).addMemberToOrganization(ORG, "kc-001");
    }

    @Test
    @DisplayName("UTCID03 [B] role null → mặc định COUNTER")
    void utcid03_roleNullMacDinhCounter() {
        keycloakCreates("kc-001");
        StaffResponse r = service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(null).initialPassword("Temp@123").build());
        assertEquals(StaffRole.COUNTER, r.getRole());
        verify(keycloak).createStaffUser(TENANT, "an@clinic.vn", "Nguyen Van An", "Temp@123", StaffRole.COUNTER);
    }

    @Test
    @DisplayName("UTCID04 [B] Mã nhân viên tiếp nối mã lớn nhất STAFF-0041")
    void utcid04_maNhanVienTiepNoiMaLonNhat() {
        keycloakCreates("kc-001");
        when(staffRepository.findMaxStaffCode()).thenReturn(Optional.of("STAFF-0041"));
        StaffResponse r = service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.COUNTER).initialPassword("Temp@123").build());
        assertEquals("STAFF-0042", r.getStaffCode());
    }

    @Test
    @DisplayName("UTCID05 [N] SPECIALIST chỉ lưu danh sách, không tạo tài khoản Keycloak")
    void utcid05_specialistChiLuuDanhSachKhongTaoTai() {
        StaffResponse r = service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.SPECIALIST).initialPassword("Temp@123").build());
        assertEquals(StaffRole.SPECIALIST, r.getRole());
        assertNull(r.getKeycloakUserId());
        assertEquals(StaffStatus.ACTIVE, r.getStatus());
        verify(keycloak, never()).createStaffUser(any(), any(), any(), any(), any());
        verify(keycloak, never()).addMemberToOrganization(any(), any());
    }

    @Test
    @DisplayName("UTCID06 [B] Email, SĐT, họ tên có khoảng trắng / chữ hoa được chuẩn hóa")
    void utcid06_emailSdtHoTenCoKhoangTrangChu() {
        keycloakCreates("kc-001");
        StaffResponse r = service.createStaff(CreateStaffRequest.builder().fullName("  Nguyen Van An  ").email("  An@Clinic.VN  ")
                .phoneNumber(" 0901234567 ").role(StaffRole.COUNTER).build());
        verify(staffRepository).existsByEmail("an@clinic.vn");
        verify(staffRepository).existsByPhoneNumber("0901234567");
        assertEquals("an@clinic.vn", r.getEmail());
        assertEquals("0901234567", r.getPhoneNumber());
        assertEquals("Nguyen Van An", r.getFullName());
    }

    @Test
    @DisplayName("UTCID07 [A] Thiếu tenant context")
    void utcid07_thieuTenantContext() {
        TenantContextHolder.clear();
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING, () -> service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.COUNTER).initialPassword("Temp@123").build()));
        verifyNoInteractions(keycloak);
        verify(staffRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID08 [B] Tenant context chỉ có khoảng trắng")
    void utcid08_tenantContextChiCoKhoangTrang() {
        TenantContextHolder.setTenantCode("   ");
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING, () -> service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.COUNTER).initialPassword("Temp@123").build()));
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID09 [A] Email đã thuộc nhân viên khác")
    void utcid09_emailDaThuocNhanVienKhac() {
        when(staffRepository.existsByEmail("an@clinic.vn")).thenReturn(true);
        assertError(StaffErrorCode.STAFF_ALREADY_EXISTS, () -> service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.COUNTER).initialPassword("Temp@123").build()));
        verify(staffRepository, never()).existsByPhoneNumber(anyString());
        verifyNoInteractions(keycloak);
        verify(staffRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID10 [A] SĐT đã thuộc nhân viên khác")
    void utcid10_sdtDaThuocNhanVienKhac() {
        when(staffRepository.existsByPhoneNumber("0901234567")).thenReturn(true);
        assertError(StaffErrorCode.STAFF_ALREADY_EXISTS, () -> service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.COUNTER).initialPassword("Temp@123").build()));
        verifyNoInteractions(keycloak);
        verify(staffRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID11 [A] Không tìm thấy cơ sở trong danh mục")
    void utcid11_khongTimThayCoSoTrongDanhMuc() {
        when(tenantRepository.findByTenantCodeAndIsDeletedFalse(TENANT)).thenReturn(Optional.empty());
        assertError(TenantErrorCode.TENANT_NOT_FOUND, () -> service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.COUNTER).initialPassword("Temp@123").build()));
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID12 [N] Cơ sở chưa có organization (null) → tạo organization và lưu lại")
    void utcid12_coSoChuaCoOrganizationNullTaoOrganization() {
        when(tenantRepository.findByTenantCodeAndIsDeletedFalse(TENANT)).thenReturn(Optional.of(tenant(null)));
        when(keycloak.ensureOrganizationExists(TENANT, "Phong kham A")).thenReturn("org-new");
        keycloakCreates("kc-001");
        service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.COUNTER).initialPassword("Temp@123").build());
        verify(tenantRepository).save(argThat((CentralTenant t) -> "org-new".equals(t.getOrganisationId())));
        verify(keycloak).addMemberToOrganization("org-new", "kc-001");
    }

    @Test
    @DisplayName("UTCID13 [B] organisationId rỗng \"\" → cũng tạo organization")
    void utcid13_organisationidRongCungTaoOrganization() {
        when(tenantRepository.findByTenantCodeAndIsDeletedFalse(TENANT)).thenReturn(Optional.of(tenant("")));
        when(keycloak.ensureOrganizationExists(TENANT, "Phong kham A")).thenReturn("org-new");
        keycloakCreates("kc-001");
        service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.COUNTER).initialPassword("Temp@123").build());
        verify(keycloak).addMemberToOrganization("org-new", "kc-001");
    }

    @Test
    @DisplayName("UTCID14 [A] createStaffUser không trả mã → không gọi addMember")
    void utcid14_createstaffuserKhongTraMaKhongGoiAddmember() {
        keycloakCreates(null);
        StaffResponse r = service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.COUNTER).initialPassword("Temp@123").build());
        assertNull(r.getKeycloakUserId());
        verify(keycloak, never()).addMemberToOrganization(any(), any());
    }

    @Test
    @DisplayName("UTCID15 [A] createStaffUser lỗi → STAFF_KEYCLOAK_SYNC_FAILED, không lưu DB")
    void utcid15_createstaffuserLoiStaffKeycloakSyncFailedKhongLuu() {
        when(keycloak.createStaffUser(eq(TENANT), anyString(), anyString(), any(), any(StaffRole.class))).thenThrow(new RuntimeException("Keycloak error"));
        assertError(StaffErrorCode.STAFF_KEYCLOAK_SYNC_FAILED, () -> service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.COUNTER).initialPassword("Temp@123").build()));
        verify(staffRepository, never()).save(any());
        verifyNoInteractions(emailService);
    }

    @Test
    @DisplayName("UTCID16 [A] Lưu DB lỗi → xóa tài khoản Keycloak vừa tạo, ném lại lỗi DB")
    void utcid16_luuDbLoiXoaTaiKhoanKeycloakVua() {
        keycloakCreates("kc-001");
        dbSaveFails();
        RuntimeException ex = assertThrows(RuntimeException.class, () -> service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.COUNTER).initialPassword("Temp@123").build()));
        assertEquals("DB error", ex.getMessage());
        verify(keycloak).deleteStaffUserInKeycloak(ORG, "kc-001");
        verifyNoInteractions(emailService);
    }

    @Test
    @DisplayName("UTCID17 [A] SPECIALIST lưu DB lỗi → không gọi Keycloak")
    void utcid17_specialistLuuDbLoiKhongGoiKeycloak() {
        dbSaveFails();
        assertThrows(RuntimeException.class, () -> service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.SPECIALIST).initialPassword("Temp@123").build()));
        verify(keycloak, never()).deleteStaffUserInKeycloak(any(), any());
    }

    @Test
    @DisplayName("UTCID18 [A] Lưu DB lỗi, xóa Keycloak cũng lỗi → vẫn ném lỗi DB gốc")
    void utcid18_luuDbLoiXoaKeycloakCungLoiVan() {
        keycloakCreates("kc-001");
        dbSaveFails();
        doThrow(new RuntimeException("Keycloak error")).when(keycloak).deleteStaffUserInKeycloak(ORG, "kc-001");
        RuntimeException ex = assertThrows(RuntimeException.class, () -> service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.COUNTER).initialPassword("Temp@123").build()));
        assertEquals("DB error", ex.getMessage());
    }

    @Test
    @DisplayName("UTCID19 [A] addMemberToOrganization lỗi → tài khoản Keycloak vừa tạo phải bị xóa")
    void utcid19_addmembertoorganizationLoiTaiKhoanKeycloakVuaTaoPhai() {
        keycloakCreates("kc-001");
        doThrow(new RuntimeException("Keycloak error")).when(keycloak).addMemberToOrganization(ORG, "kc-001");
        assertError(StaffErrorCode.STAFF_KEYCLOAK_SYNC_FAILED, () -> service.createStaff(CreateStaffRequest.builder().fullName("Nguyen Van An").email("an@clinic.vn").phoneNumber("0901234567").role(StaffRole.COUNTER).initialPassword("Temp@123").build()));
        assertTrue(called("deleteStaffUserInKeycloak", ORG, "kc-001"), "Tài khoản Keycloak kc-001 vừa tạo không được xóa khi thêm vào organization lỗi");
    }
}
