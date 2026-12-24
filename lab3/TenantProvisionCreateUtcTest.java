package com.nextturn.lab3;

import com.nextturn.dto.tenant.CreateTenantRequest;
import com.nextturn.dto.tenant.RejectTenantRequest;
import com.nextturn.dto.tenant.TenantQuotaDto;
import com.nextturn.dto.tenant.TenantRegistrationRequest;
import com.nextturn.dto.tenant.TenantResponse;
import com.nextturn.dto.tenant.UpdateTenantRequest;
import com.nextturn.entity.CentralTenant;
import com.nextturn.entity.CentralTenantQuota;
import com.nextturn.enums.StaffRole;
import com.nextturn.enums.StaffStatus;
import com.nextturn.enums.TenantStatus;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.tenant.TenantErrorCode;
import com.nextturn.exception.tenant.TenantException;
import com.nextturn.infrastructure.security.keycloak.KeycloakTokenService;
import com.nextturn.repository.auth.CentralTenantRepository;
import com.nextturn.repository.staff.TenantStaffRepository;
import com.nextturn.repository.tenant.CentralTenantQuotaRepository;
import com.nextturn.service.notification.EmailService;
import com.nextturn.service.tenant.TenantCacheService;
import com.nextturn.service.tenant.TenantDatabaseProvisioningService;
import com.nextturn.service.tenant.TenantLifecycleService;
import com.nextturn.service.tenant.TenantProvisioningService;
import com.nextturn.service.tenant.TenantTelemetryService;
import com.nextturn.service.tenant.impl.TenantLifecycleServiceImpl;
import com.nextturn.service.tenant.impl.TenantProvisioningServiceImpl;
import com.nextturn.service.tenant.impl.TenantServiceImpl;
import com.nextturn.service.tenant.impl.TenantTelemetryServiceImpl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.InOrder;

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
 * U01 – Khởi tạo tổ chức mới, organization + admin Keycloak, CSDL riêng và bù trừ khi lỗi (REQ-TNT-01).
 * Mã được kiểm thử: com.nextturn.service.tenant.impl.TenantProvisioningServiceImpl#createTenant (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F01 Tổ chức, bảng U01.
 */
@DisplayName("U01 - TenantProvisioningServiceImpl.createTenant(request)")
class TenantProvisionCreateUtcTest {

    private static final String CODE = "pk-alpha";
    private static final String NAME = "Phong kham Alpha";
    private static final String EMAIL = "admin@pkalpha.vn";
    private static final String PHONE = "0912345678";
    private static final String ORG = "org-001";
    private static final String KC = "kc-admin";
    private static final String LINK = "http://localhost:8180/realms/nextturn/account";

    private CentralTenantRepository tenantRepository;
    private CentralTenantQuotaRepository quotaRepository;
    private KeycloakTokenService keycloak;
    private EmailService emailService;
    private TenantCacheService cacheService;
    private TenantDatabaseProvisioningService dbProvisioning;
    private TenantProvisioningServiceImpl service;

    @BeforeEach
    void setUp() {
        tenantRepository = mock(CentralTenantRepository.class);
        quotaRepository = mock(CentralTenantQuotaRepository.class);
        keycloak = mock(KeycloakTokenService.class);
        emailService = mock(EmailService.class);
        cacheService = mock(TenantCacheService.class);
        dbProvisioning = mock(TenantDatabaseProvisioningService.class);
        service = new TenantProvisioningServiceImpl(tenantRepository, quotaRepository, keycloak, null, emailService, cacheService, dbProvisioning, null);
        when(tenantRepository.findByAdminEmailIgnoreCaseAndIsDeletedFalse(anyString())).thenReturn(Optional.empty());
        when(tenantRepository.save(any(CentralTenant.class))).thenAnswer(inv -> inv.getArgument(0));
        when(quotaRepository.save(any(CentralTenantQuota.class))).thenAnswer(inv -> inv.getArgument(0));
        when(keycloak.createOrganization(anyString(), anyString())).thenReturn(ORG);
        when(keycloak.createStaffUser(anyString(), anyString(), anyString(), any(), eq(StaffRole.ADMIN))).thenReturn(KC);
    }

    private static CreateTenantRequest request() {
        return CreateTenantRequest.builder().tenantName(NAME).tenantCode(CODE).adminEmail(EMAIL).adminFullName("Nguyen Van Quan")
                .phoneNumber(PHONE).initialPassword("Temp@123").build();
    }

    private void schemaFails(RuntimeException error) {
        doThrow(error).when(dbProvisioning).provisionTenantDatabase(anyString(), anyString(), anyString(), any(), any());
    }

    private void verifyCentralRecordsDeleted() {
        verify(quotaRepository).deleteByTenantId(anyString());
        verify(tenantRepository).deleteById(anyString());
    }

    /** Có lời gọi KeycloakTokenService.method nhận giá trị value trong các tham số hay không. */
    private boolean calledWith(String method, Object value) {
        return mockingDetails(keycloak).getInvocations().stream()
                .anyMatch(i -> i.getMethod().getName().equals(method) && Arrays.asList(i.getArguments()).contains(value));
    }

    private static void assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
    }

    @Test
    @DisplayName("UTCID01 [N] Khởi tạo thành công với hạn ngạch mặc định")
    void utcid01_khoiTaoThanhCongVoiHanNgachMac() {
        TenantResponse r = service.createTenant(request());
        assertEquals(TenantStatus.ACTIVE, r.getStatus());
        assertEquals(CODE, r.getTenantCode());
        assertEquals(ORG, r.getOrganisationId());
        assertTrue(r.getWidgetApiKey().startsWith("nt_pub_"));
        assertEquals(5, r.getQuotas().getMaxStaffs());
        assertEquals(200, r.getQuotas().getDailyTicketQuota());
        assertEquals(20, r.getQuotas().getMaxServices());
        assertEquals(500, r.getQuotas().getMaxAppointments());
        verify(keycloak).createOrganization(CODE, NAME);
        verify(keycloak).createStaffUser(CODE, EMAIL, "Nguyen Van Quan", "Temp@123", StaffRole.ADMIN);
        verify(keycloak).addMemberToOrganization(ORG, KC);
        verify(dbProvisioning).provisionTenantDatabase(CODE, EMAIL, "Nguyen Van Quan", PHONE, KC);
        verify(emailService).sendTenantAdminActivationEmail(EMAIL, NAME, LINK);
        verify(cacheService).cacheTenantConfig(r);
    }

    @Test
    @DisplayName("UTCID02 [N] Khởi tạo với hạn ngạch tùy chỉnh (vé/ngày = -1 không giới hạn)")
    void utcid02_khoiTaoVoiHanNgachTuyChinhVe() {
        CreateTenantRequest req = request();
        req.setQuotas(TenantQuotaDto.builder().maxStaffs(10).dailyTicketQuota(-1).maxServices(30).maxAppointments(1000).build());
        TenantResponse r = service.createTenant(req);
        assertEquals(10, r.getQuotas().getMaxStaffs());
        assertEquals(-1, r.getQuotas().getDailyTicketQuota());
        assertEquals(30, r.getQuotas().getMaxServices());
        assertEquals(1000, r.getQuotas().getMaxAppointments());
        verify(quotaRepository).save(argThat((CentralTenantQuota q) -> q.getMaxStaffs() == 10 && q.getDailyTicketQuota() == -1));
    }

    @Test
    @DisplayName("UTCID03 [B] Mã, email, SĐT, tên có chữ hoa / khoảng trắng được chuẩn hóa")
    void utcid03_maEmailSdtTenCoChuHoaKhoang() {
        CreateTenantRequest req = request();
        req.setTenantCode("  PK-Alpha  ");
        req.setAdminEmail(" Admin@PKAlpha.VN ");
        req.setPhoneNumber(" 0912345678 ");
        req.setTenantName("  Phong kham Alpha  ");
        TenantResponse r = service.createTenant(req);
        verify(tenantRepository).existsByTenantCodeIgnoreCaseAndIsDeletedFalse(CODE);
        verify(keycloak).userExistsByEmail(EMAIL);
        assertEquals(CODE, r.getTenantCode());
        assertEquals(EMAIL, r.getAdminEmail());
        assertEquals(PHONE, r.getPhoneNumber());
        assertEquals(NAME, r.getTenantName());
    }

    @Test
    @DisplayName("UTCID04 [B] Họ tên admin chỉ có khoảng trắng → dùng \"Admin \" + tên tổ chức")
    void utcid04_hoTenAdminChiCoKhoangTrangDung() {
        CreateTenantRequest req = request();
        req.setAdminFullName("   ");
        service.createTenant(req);
        verify(keycloak).createStaffUser(CODE, EMAIL, "Admin Phong kham Alpha", "Temp@123", StaffRole.ADMIN);
        verify(dbProvisioning).provisionTenantDatabase(CODE, EMAIL, "Admin Phong kham Alpha", PHONE, KC);
    }

    @Test
    @DisplayName("UTCID05 [A] Gửi email kích hoạt lỗi → vẫn tạo thành công")
    void utcid05_guiEmailKichHoatLoiVanTaoThanh() {
        when(emailService.sendTenantAdminActivationEmail(anyString(), anyString(), anyString())).thenThrow(new RuntimeException("SMTP down"));
        TenantResponse r = service.createTenant(request());
        assertEquals(TenantStatus.ACTIVE, r.getStatus());
        verify(cacheService).cacheTenantConfig(r);
    }

    @Test
    @DisplayName("UTCID06 [A] Request null")
    void utcid06_requestNull() {
        assertError(TenantErrorCode.TENANT_NOT_FOUND, () -> service.createTenant(null));
        verifyNoInteractions(tenantRepository, keycloak);
    }

    @Test
    @DisplayName("UTCID07 [A] Email admin chứa dấu \"+\"")
    void utcid07_emailAdminChuaDau() {
        CreateTenantRequest req = request();
        req.setAdminEmail("admin+1@pkalpha.vn");
        assertError(TenantErrorCode.INVALID_ADMIN_EMAIL_FORMAT, () -> service.createTenant(req));
        verifyNoInteractions(tenantRepository, keycloak);
    }

    @Test
    @DisplayName("UTCID08 [B] Email admin bắt đầu bằng dấu chấm")
    void utcid08_emailAdminBatDauBangDauCham() {
        CreateTenantRequest req = request();
        req.setAdminEmail(".admin@pkalpha.vn");
        assertError(TenantErrorCode.INVALID_ADMIN_EMAIL_FORMAT, () -> service.createTenant(req));
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID09 [A] Mã tổ chức đã tồn tại trong DB")
    void utcid09_maToChucDaTonTaiTrongDb() {
        when(tenantRepository.existsByTenantCodeIgnoreCaseAndIsDeletedFalse(CODE)).thenReturn(true);
        assertError(TenantErrorCode.TENANT_OR_EMAIL_ALREADY_EXISTS, () -> service.createTenant(request()));
        verify(tenantRepository, never()).save(any());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID10 [A] Email admin đã thuộc tổ chức khác trong DB")
    void utcid10_emailAdminDaThuocToChucKhacTrong() {
        when(tenantRepository.findByAdminEmailIgnoreCaseAndIsDeletedFalse(EMAIL)).thenReturn(Optional.of(new CentralTenant()));
        assertError(TenantErrorCode.TENANT_OR_EMAIL_ALREADY_EXISTS, () -> service.createTenant(request()));
        verify(tenantRepository, never()).save(any());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID11 [A] Organization cùng mã đã có trên Keycloak")
    void utcid11_organizationCungMaDaCoTrenKeycloak() {
        when(keycloak.organizationExists(CODE)).thenReturn(true);
        assertError(TenantErrorCode.TENANT_OR_EMAIL_ALREADY_EXISTS, () -> service.createTenant(request()));
        verify(tenantRepository, never()).save(any());
        verify(keycloak, never()).createOrganization(anyString(), anyString());
    }

    @Test
    @DisplayName("UTCID12 [A] Email đã có tài khoản trên Keycloak")
    void utcid12_emailDaCoTaiKhoanTrenKeycloak() {
        when(keycloak.userExistsByEmail(EMAIL)).thenReturn(true);
        assertError(TenantErrorCode.TENANT_OR_EMAIL_ALREADY_EXISTS, () -> service.createTenant(request()));
        verify(tenantRepository, never()).save(any());
        verify(keycloak, never()).createOrganization(anyString(), anyString());
    }

    @Test
    @DisplayName("UTCID13 [B] maxStaffs = 0 (dưới biên 1)")
    void utcid13_maxstaffs0DuoiBien1() {
        CreateTenantRequest req = request();
        req.setQuotas(TenantQuotaDto.builder().maxStaffs(0).build());
        assertError(TenantErrorCode.INVALID_QUOTA_VALUE, () -> service.createTenant(req));
        verify(tenantRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID14 [B] maxAppointments = -2 (không phải -1, không dương)")
    void utcid14_maxappointments2KhongPhai1KhongDuong() {
        CreateTenantRequest req = request();
        req.setQuotas(TenantQuotaDto.builder().maxAppointments(-2).build());
        assertError(TenantErrorCode.INVALID_QUOTA_VALUE, () -> service.createTenant(req));
        verify(tenantRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID15 [A] Lưu DB trung tâm lỗi → ném lại, chưa gọi Keycloak")
    void utcid15_luuDbTrungTamLoiNemLaiChua() {
        when(tenantRepository.save(any(CentralTenant.class))).thenThrow(new RuntimeException("DB error"));
        RuntimeException ex = assertThrows(RuntimeException.class, () -> service.createTenant(request()));
        assertEquals("DB error", ex.getMessage());
        verify(keycloak, never()).createOrganization(anyString(), anyString());
    }

    @Test
    @DisplayName("UTCID16 [A] createStaffUser không trả mã → không addMember, CSDL riêng nhận kcId null")
    void utcid16_createstaffuserKhongTraMaKhongAddmemberCsdlRieng() {
        when(keycloak.createStaffUser(anyString(), anyString(), anyString(), any(), eq(StaffRole.ADMIN))).thenReturn(null);
        TenantResponse r = service.createTenant(request());
        assertEquals(TenantStatus.ACTIVE, r.getStatus());
        verify(keycloak, never()).addMemberToOrganization(any(), any());
        verify(dbProvisioning).provisionTenantDatabase(CODE, EMAIL, "Nguyen Van Quan", PHONE, null);
    }

    @Test
    @DisplayName("UTCID17 [A] createOrganization trả null → không addMember")
    void utcid17_createorganizationTraNullKhongAddmember() {
        when(keycloak.createOrganization(CODE, NAME)).thenReturn(null);
        TenantResponse r = service.createTenant(request());
        assertNull(r.getOrganisationId());
        verify(keycloak, never()).addMemberToOrganization(any(), any());
    }

    @Test
    @DisplayName("UTCID18 [A] createOrganization lỗi → xóa bản ghi DB, báo lỗi đồng bộ")
    void utcid18_createorganizationLoiXoaBanGhiDbBaoLoi() {
        when(keycloak.createOrganization(CODE, NAME)).thenThrow(new RuntimeException("Keycloak down"));
        assertError(TenantErrorCode.AUTH_SERVICE_SYNC_FAILED, () -> service.createTenant(request()));
        verifyCentralRecordsDeleted();
        verify(keycloak, never()).createStaffUser(any(), any(), any(), any(), any());
        verify(keycloak, never()).deleteOrganizationInKeycloak(any());
        verifyNoInteractions(dbProvisioning, emailService, cacheService);
    }

    @Test
    @DisplayName("UTCID19 [A] createStaffUser lỗi → xóa DB và organization vừa tạo")
    void utcid19_createstaffuserLoiXoaDbVaOrganizationVuaTao() {
        when(keycloak.createStaffUser(anyString(), anyString(), anyString(), any(), eq(StaffRole.ADMIN))).thenThrow(new RuntimeException("Keycloak down"));
        assertError(TenantErrorCode.AUTH_SERVICE_SYNC_FAILED, () -> service.createTenant(request()));
        verifyCentralRecordsDeleted();
        verify(keycloak).deleteOrganizationInKeycloak(ORG);
        verify(keycloak, never()).deleteStaffUserInKeycloak(any(), any());
        verifyNoInteractions(dbProvisioning);
    }

    @Test
    @DisplayName("UTCID20 [A] addMemberToOrganization lỗi → xóa DB, user và organization")
    void utcid20_addmembertoorganizationLoiXoaDbUserVaOrganization() {
        doThrow(new RuntimeException("Keycloak down")).when(keycloak).addMemberToOrganization(ORG, KC);
        assertError(TenantErrorCode.AUTH_SERVICE_SYNC_FAILED, () -> service.createTenant(request()));
        verifyCentralRecordsDeleted();
        InOrder order = inOrder(keycloak);
        order.verify(keycloak).deleteStaffUserInKeycloak(ORG, KC);
        order.verify(keycloak).deleteOrganizationInKeycloak(ORG);
    }

    @Test
    @DisplayName("UTCID21 [A] addMember lỗi, các bước hoàn tác cũng lỗi → vẫn báo lỗi đồng bộ")
    void utcid21_addmemberLoiCacBuocHoanTacCungLoi() {
        doThrow(new RuntimeException("Keycloak down")).when(keycloak).addMemberToOrganization(ORG, KC);
        doThrow(new RuntimeException("DB down")).when(tenantRepository).deleteById(anyString());
        doThrow(new RuntimeException("Keycloak down")).when(keycloak).deleteStaffUserInKeycloak(ORG, KC);
        doThrow(new RuntimeException("Keycloak down")).when(keycloak).deleteOrganizationInKeycloak(ORG);
        assertError(TenantErrorCode.AUTH_SERVICE_SYNC_FAILED, () -> service.createTenant(request()));
        verify(keycloak).deleteOrganizationInKeycloak(ORG);
    }

    @Test
    @DisplayName("UTCID22 [A] Cấp CSDL riêng lỗi → xóa CSDL, user, organization, bản ghi DB")
    void utcid22_capCsdlRiengLoiXoaCsdlUserOrganization() {
        schemaFails(new RuntimeException("Flyway error"));
        assertError(TenantErrorCode.TENANT_SCHEMA_MIGRATION_FAILED, () -> service.createTenant(request()));
        verify(dbProvisioning).dropTenantDatabase(CODE);
        verify(keycloak).deleteStaffUserInKeycloak(ORG, KC);
        verify(keycloak).deleteOrganizationInKeycloak(ORG);
        verifyCentralRecordsDeleted();
        verifyNoInteractions(emailService, cacheService);
    }

    @Test
    @DisplayName("UTCID23 [A] Cấp CSDL riêng lỗi, drop CSDL và dọn Keycloak cũng lỗi → vẫn xóa DB và báo lỗi")
    void utcid23_capCsdlRiengLoiDropCsdlVaDon() {
        schemaFails(new RuntimeException("Flyway error"));
        doThrow(new RuntimeException("drop error")).when(dbProvisioning).dropTenantDatabase(CODE);
        doThrow(new RuntimeException("Keycloak down")).when(keycloak).deleteStaffUserInKeycloak(ORG, KC);
        doThrow(new RuntimeException("Keycloak down")).when(keycloak).deleteOrganizationInKeycloak(ORG);
        assertError(TenantErrorCode.TENANT_SCHEMA_MIGRATION_FAILED, () -> service.createTenant(request()));
        verifyCentralRecordsDeleted();
    }

    @Test
    @DisplayName("UTCID24 [A] Cấp CSDL riêng ném TenantException → ném lại đúng lỗi gốc")
    void utcid24_capCsdlRiengNemTenantexceptionNemLaiDung() {
        schemaFails(new TenantException(TenantErrorCode.TENANT_SCHEMA_CREATION_FAILED, "create db failed"));
        assertError(TenantErrorCode.TENANT_SCHEMA_CREATION_FAILED, () -> service.createTenant(request()));
        verifyCentralRecordsDeleted();
    }

    @Test
    @DisplayName("UTCID25 [A] kcId rỗng, cấp CSDL riêng lỗi → chỉ xóa organization")
    void utcid25_kcidRongCapCsdlRiengLoiChiXoa() {
        when(keycloak.createStaffUser(anyString(), anyString(), anyString(), any(), eq(StaffRole.ADMIN))).thenReturn(null);
        schemaFails(new RuntimeException("Flyway error"));
        assertError(TenantErrorCode.TENANT_SCHEMA_MIGRATION_FAILED, () -> service.createTenant(request()));
        verify(keycloak).deleteOrganizationInKeycloak(ORG);
        verify(keycloak, never()).deleteStaffUserInKeycloak(any(), any());
    }

    @Test
    @DisplayName("UTCID26 [A] orgId rỗng, cấp CSDL riêng lỗi → tài khoản admin vừa tạo phải bị xóa")
    void utcid26_orgidRongCapCsdlRiengLoiTaiKhoan() {
        when(keycloak.createOrganization(CODE, NAME)).thenReturn(null);
        schemaFails(new RuntimeException("Flyway error"));
        assertError(TenantErrorCode.TENANT_SCHEMA_MIGRATION_FAILED, () -> service.createTenant(request()));
        assertTrue(calledWith("deleteStaffUserInKeycloak", KC), "Tài khoản admin Keycloak kc-admin vừa tạo không được xóa khi hoàn tác");
    }
}
