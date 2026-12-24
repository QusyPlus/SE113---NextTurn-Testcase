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
 * U04 – Đăng ký tổ chức từ phía người dùng (chờ phê duyệt) (REQ-TNT-05).
 * Mã được kiểm thử: com.nextturn.service.tenant.impl.TenantProvisioningServiceImpl#registerTenant (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F01 Tổ chức, bảng U04.
 */
@DisplayName("U04 - TenantProvisioningServiceImpl.registerTenant(request)")
class TenantSelfRegisterUtcTest {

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
        when(keycloak.createOrganization(anyString(), anyString(), eq(false))).thenReturn(ORG);
        when(keycloak.createStaffUser(anyString(), anyString(), anyString(), any(), eq(StaffRole.ADMIN), eq(false))).thenReturn(KC);
    }

    private static TenantRegistrationRequest request() {
        return TenantRegistrationRequest.builder().tenantName(NAME).tenantCode(CODE).adminEmail(EMAIL).adminFullName("Nguyen Van Quan")
                .phoneNumber(PHONE).initialPassword("Temp@123").build();
    }

    private void verifyCentralRecordsDeleted() {
        verify(quotaRepository).deleteByTenantId(anyString());
        verify(tenantRepository).deleteById(anyString());
    }

    private static void assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
    }

    @Test
    @DisplayName("UTCID01 [N] Đăng ký thành công: PENDING_APPROVAL, Keycloak ở trạng thái tắt, gửi 2 email")
    void utcid01_dangKyThanhCongPendingApprovalKeycloakO() {
        TenantResponse r = service.registerTenant(request());
        assertEquals(TenantStatus.PENDING_APPROVAL, r.getStatus());
        assertEquals(ORG, r.getOrganisationId());
        assertEquals(5, r.getQuotas().getMaxStaffs());
        assertEquals(200, r.getQuotas().getDailyTicketQuota());
        assertEquals(20, r.getQuotas().getMaxServices());
        assertEquals(500, r.getQuotas().getMaxAppointments());
        assertEquals(0L, r.getQuotas().getCurrentActiveStaff());
        verify(keycloak).createOrganization(CODE, NAME, false);
        verify(keycloak).createStaffUser(CODE, EMAIL, "Nguyen Van Quan", "Temp@123", StaffRole.ADMIN, false);
        verify(keycloak).addMemberToOrganization(ORG, KC);
        verify(emailService).sendTenantRegistrationReceivedEmail(EMAIL, NAME, CODE);
        verify(emailService).sendTenantRegistrationInternalNotification("sa@nextturn.internal", NAME, CODE, EMAIL);
        verify(cacheService).cacheTenantConfig(r);
        verifyNoInteractions(dbProvisioning);
    }

    @Test
    @DisplayName("UTCID02 [B] Mã/email/tên có chữ hoa và khoảng trắng được chuẩn hóa")
    void utcid02_maEmailTenCoChuHoaVaKhoang() {
        TenantRegistrationRequest req = request();
        req.setTenantCode(" PK-Alpha ");
        req.setAdminEmail(" Admin@PKAlpha.VN ");
        req.setTenantName("  Phong kham Alpha ");
        TenantResponse r = service.registerTenant(req);
        assertEquals(CODE, r.getTenantCode());
        assertEquals(EMAIL, r.getAdminEmail());
        assertEquals(NAME, r.getTenantName());
        verify(keycloak).organizationExists(CODE);
        verify(keycloak).userExistsByEmail(EMAIL);
    }

    @Test
    @DisplayName("UTCID03 [B] Không có họ tên admin → dùng \"Admin \" + tên tổ chức")
    void utcid03_khongCoHoTenAdminDungAdminTen() {
        TenantRegistrationRequest req = request();
        req.setAdminFullName(null);
        service.registerTenant(req);
        verify(keycloak).createStaffUser(CODE, EMAIL, "Admin Phong kham Alpha", "Temp@123", StaffRole.ADMIN, false);
    }

    @Test
    @DisplayName("UTCID04 [A] Cả hai email gửi lỗi → vẫn đăng ký thành công")
    void utcid04_caHaiEmailGuiLoiVanDangKy() {
        when(emailService.sendTenantRegistrationReceivedEmail(anyString(), anyString(), anyString())).thenThrow(new RuntimeException("SMTP down"));
        when(emailService.sendTenantRegistrationInternalNotification(anyString(), anyString(), anyString(), anyString())).thenThrow(new RuntimeException("SMTP down"));
        TenantResponse r = service.registerTenant(request());
        assertEquals(TenantStatus.PENDING_APPROVAL, r.getStatus());
        verify(cacheService).cacheTenantConfig(r);
    }

    @Test
    @DisplayName("UTCID05 [A] Request null")
    void utcid05_requestNull() {
        assertError(TenantErrorCode.TENANT_NOT_FOUND, () -> service.registerTenant(null));
        verifyNoInteractions(tenantRepository, keycloak);
    }

    @Test
    @DisplayName("UTCID06 [B] Thiếu email (null → chuỗi rỗng)")
    void utcid06_thieuEmailNullChuoiRong() {
        TenantRegistrationRequest req = request();
        req.setAdminEmail(null);
        assertError(TenantErrorCode.INVALID_ADMIN_EMAIL_FORMAT, () -> service.registerTenant(req));
        verifyNoInteractions(tenantRepository, keycloak);
    }

    @Test
    @DisplayName("UTCID07 [A] Email có hai dấu chấm liên tiếp")
    void utcid07_emailCoHaiDauChamLienTiep() {
        TenantRegistrationRequest req = request();
        req.setAdminEmail("admin..x@pkalpha.vn");
        assertError(TenantErrorCode.INVALID_ADMIN_EMAIL_FORMAT, () -> service.registerTenant(req));
    }

    @Test
    @DisplayName("UTCID08 [A] Mã tổ chức đã tồn tại trong DB")
    void utcid08_maToChucDaTonTaiTrongDb() {
        when(tenantRepository.existsByTenantCodeIgnoreCaseAndIsDeletedFalse(CODE)).thenReturn(true);
        assertError(TenantErrorCode.TENANT_OR_EMAIL_ALREADY_EXISTS, () -> service.registerTenant(request()));
        verify(tenantRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID09 [A] Email đã thuộc tổ chức khác")
    void utcid09_emailDaThuocToChucKhac() {
        when(tenantRepository.findByAdminEmailIgnoreCaseAndIsDeletedFalse(EMAIL)).thenReturn(Optional.of(new CentralTenant()));
        assertError(TenantErrorCode.TENANT_OR_EMAIL_ALREADY_EXISTS, () -> service.registerTenant(request()));
        verify(tenantRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID10 [A] Organization cùng mã đã có trên Keycloak")
    void utcid10_organizationCungMaDaCoTrenKeycloak() {
        when(keycloak.organizationExists(CODE)).thenReturn(true);
        assertError(TenantErrorCode.TENANT_OR_EMAIL_ALREADY_EXISTS, () -> service.registerTenant(request()));
        verify(tenantRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID11 [A] Email đã có tài khoản Keycloak")
    void utcid11_emailDaCoTaiKhoanKeycloak() {
        when(keycloak.userExistsByEmail(EMAIL)).thenReturn(true);
        assertError(TenantErrorCode.TENANT_OR_EMAIL_ALREADY_EXISTS, () -> service.registerTenant(request()));
        verify(tenantRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID12 [A] Lưu DB lỗi → ném lại, không gọi Keycloak, không gửi email")
    void utcid12_luuDbLoiNemLaiKhongGoiKeycloak() {
        when(quotaRepository.save(any(CentralTenantQuota.class))).thenThrow(new RuntimeException("DB error"));
        RuntimeException ex = assertThrows(RuntimeException.class, () -> service.registerTenant(request()));
        assertEquals("DB error", ex.getMessage());
        verify(keycloak, never()).createOrganization(anyString(), anyString(), eq(false));
        verifyNoInteractions(emailService);
    }

    @Test
    @DisplayName("UTCID13 [A] createStaffUser không trả mã → không addMember, vẫn PENDING_APPROVAL")
    void utcid13_createstaffuserKhongTraMaKhongAddmemberVanPending() {
        when(keycloak.createStaffUser(anyString(), anyString(), anyString(), any(), eq(StaffRole.ADMIN), eq(false))).thenReturn(null);
        TenantResponse r = service.registerTenant(request());
        assertEquals(TenantStatus.PENDING_APPROVAL, r.getStatus());
        verify(keycloak, never()).addMemberToOrganization(any(), any());
    }

    @Test
    @DisplayName("UTCID14 [A] createOrganization lỗi → xóa DB, báo lỗi đồng bộ, không gửi email")
    void utcid14_createorganizationLoiXoaDbBaoLoiDongBo() {
        when(keycloak.createOrganization(CODE, NAME, false)).thenThrow(new RuntimeException("Keycloak down"));
        assertError(TenantErrorCode.AUTH_SERVICE_SYNC_FAILED, () -> service.registerTenant(request()));
        verifyCentralRecordsDeleted();
        verify(keycloak, never()).deleteOrganizationInKeycloak(any());
        verifyNoInteractions(emailService, cacheService);
    }

    @Test
    @DisplayName("UTCID15 [A] createStaffUser lỗi → xóa DB và organization tạm")
    void utcid15_createstaffuserLoiXoaDbVaOrganizationTam() {
        when(keycloak.createStaffUser(anyString(), anyString(), anyString(), any(), eq(StaffRole.ADMIN), eq(false))).thenThrow(new RuntimeException("Keycloak down"));
        assertError(TenantErrorCode.AUTH_SERVICE_SYNC_FAILED, () -> service.registerTenant(request()));
        verifyCentralRecordsDeleted();
        verify(keycloak).deleteOrganizationInKeycloak(ORG);
        verify(keycloak, never()).deleteStaffUserInKeycloak(any(), any());
    }

    @Test
    @DisplayName("UTCID16 [A] addMember lỗi → xóa DB, tài khoản admin tạm và organization")
    void utcid16_addmemberLoiXoaDbTaiKhoanAdminTam() {
        doThrow(new RuntimeException("Keycloak down")).when(keycloak).addMemberToOrganization(ORG, KC);
        assertError(TenantErrorCode.AUTH_SERVICE_SYNC_FAILED, () -> service.registerTenant(request()));
        verifyCentralRecordsDeleted();
        verify(keycloak).deleteStaffUserInKeycloak(ORG, KC);
        verify(keycloak).deleteOrganizationInKeycloak(ORG);
        verifyNoInteractions(emailService);
    }

    @Test
    @DisplayName("UTCID17 [A] addMember lỗi, xóa DB và dọn Keycloak cũng lỗi → vẫn báo lỗi đồng bộ")
    void utcid17_addmemberLoiXoaDbVaDonKeycloakCung() {
        doThrow(new RuntimeException("Keycloak down")).when(keycloak).addMemberToOrganization(ORG, KC);
        doThrow(new RuntimeException("DB down")).when(quotaRepository).deleteByTenantId(anyString());
        doThrow(new RuntimeException("Keycloak down")).when(keycloak).deleteStaffUserInKeycloak(ORG, KC);
        doThrow(new RuntimeException("Keycloak down")).when(keycloak).deleteOrganizationInKeycloak(ORG);
        assertError(TenantErrorCode.AUTH_SERVICE_SYNC_FAILED, () -> service.registerTenant(request()));
        verify(keycloak).deleteOrganizationInKeycloak(ORG);
    }
}
