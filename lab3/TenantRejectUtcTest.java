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
 * U06 – Từ chối hồ sơ đăng ký tổ chức kèm lý do (REQ-TNT-06).
 * Mã được kiểm thử: com.nextturn.service.tenant.impl.TenantLifecycleServiceImpl#rejectTenantRegistration (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F01 Tổ chức, bảng U06.
 */
@DisplayName("U06 - TenantLifecycleServiceImpl.rejectTenantRegistration(tenant, request)")
class TenantRejectUtcTest {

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
    private TenantTelemetryService telemetry;
    private TenantCacheService cacheService;
    private TenantDatabaseProvisioningService dbProvisioning;
    private TenantLifecycleServiceImpl service;

    @BeforeEach
    void setUp() {
        tenantRepository = mock(CentralTenantRepository.class);
        quotaRepository = mock(CentralTenantQuotaRepository.class);
        keycloak = mock(KeycloakTokenService.class);
        emailService = mock(EmailService.class);
        telemetry = mock(TenantTelemetryService.class);
        cacheService = mock(TenantCacheService.class);
        dbProvisioning = mock(TenantDatabaseProvisioningService.class);
        service = new TenantLifecycleServiceImpl(tenantRepository, quotaRepository, keycloak, null, emailService, telemetry, cacheService, dbProvisioning, null);
        when(tenantRepository.save(any(CentralTenant.class))).thenAnswer(inv -> inv.getArgument(0));
        when(quotaRepository.findByTenantId("tenant-001")).thenReturn(Optional.of(quota()));
        when(telemetry.countActiveStaff(CODE)).thenReturn(3L);
    }

    /** Tổ chức đang có trong danh mục trung tâm (id tenant-001). */
    private static CentralTenant tenant(TenantStatus status, String orgId) {
        return CentralTenant.builder().id("tenant-001").tenantCode(CODE).tenantName(NAME).adminEmail(EMAIL)
                .phoneNumber(PHONE).status(status).isDeleted(false).organisationId(orgId).build();
    }

    private static CentralTenantQuota quota() {
        return CentralTenantQuota.builder().id("quota-001").tenantId("tenant-001")
                .maxStaffs(5).dailyTicketQuota(200).maxServices(20).maxAppointments(500).build();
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
    @DisplayName("UTCID01 [N] Từ chối hồ sơ: REJECTED, lưu lý do, xóa organization, gửi email")
    void utcid01_tuChoiHoSoRejectedLuuLyDo() {
        CentralTenant t = tenant(TenantStatus.PENDING_APPROVAL, ORG);
        TenantResponse r = service.rejectTenantRegistration(t, new RejectTenantRequest("Giay phep het han"));
        assertEquals(TenantStatus.REJECTED, r.getStatus());
        assertEquals("Giay phep het han", r.getRejectionReason());
        assertEquals(0L, r.getQuotas().getCurrentActiveStaff());
        verify(tenantRepository).save(t);
        verify(keycloak).deleteOrganizationInKeycloak(ORG);
        verify(cacheService).evictTenantConfigCache("tenant-001", CODE);
        verify(emailService).sendTenantRegistrationRejectedEmail(EMAIL, NAME, CODE, "Giay phep het han");
    }

    @Test
    @DisplayName("UTCID02 [B] Lý do 1 ký tự có khoảng trắng hai đầu → được cắt")
    void utcid02_lyDo1KyTuCoKhoangTrang() {
        TenantResponse r = service.rejectTenantRegistration(tenant(TenantStatus.PENDING_APPROVAL, ORG), new RejectTenantRequest("  x  "));
        assertEquals("x", r.getRejectionReason());
        verify(emailService).sendTenantRegistrationRejectedEmail(EMAIL, NAME, CODE, "x");
    }

    @Test
    @DisplayName("UTCID03 [A] Gửi email từ chối lỗi → vẫn từ chối thành công")
    void utcid03_guiEmailTuChoiLoiVanTuChoi() {
        when(emailService.sendTenantRegistrationRejectedEmail(anyString(), anyString(), anyString(), anyString())).thenThrow(new RuntimeException("SMTP down"));
        TenantResponse r = service.rejectTenantRegistration(tenant(TenantStatus.PENDING_APPROVAL, ORG), new RejectTenantRequest("Giay phep het han"));
        assertEquals(TenantStatus.REJECTED, r.getStatus());
    }

    @Test
    @DisplayName("UTCID04 [A] Request null")
    void utcid04_requestNull() {
        CentralTenant t = tenant(TenantStatus.PENDING_APPROVAL, ORG);
        assertError(TenantErrorCode.REJECTION_REASON_REQUIRED, () -> service.rejectTenantRegistration(t, null));
        assertEquals(TenantStatus.PENDING_APPROVAL, t.getStatus());
        verify(tenantRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID05 [A] Lý do null")
    void utcid05_lyDoNull() {
        assertError(TenantErrorCode.REJECTION_REASON_REQUIRED, () -> service.rejectTenantRegistration(tenant(TenantStatus.PENDING_APPROVAL, ORG), new RejectTenantRequest(null)));
        verify(tenantRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID06 [B] Lý do rỗng \"\"")
    void utcid06_lyDoRong() {
        assertError(TenantErrorCode.REJECTION_REASON_REQUIRED, () -> service.rejectTenantRegistration(tenant(TenantStatus.PENDING_APPROVAL, ORG), new RejectTenantRequest("")));
    }

    @Test
    @DisplayName("UTCID07 [B] Lý do chỉ có khoảng trắng")
    void utcid07_lyDoChiCoKhoangTrang() {
        assertError(TenantErrorCode.REJECTION_REASON_REQUIRED, () -> service.rejectTenantRegistration(tenant(TenantStatus.PENDING_APPROVAL, ORG), new RejectTenantRequest("   ")));
        verifyNoInteractions(keycloak, emailService);
    }

    @Test
    @DisplayName("UTCID08 [A] Tổ chức đang ACTIVE")
    void utcid08_toChucDangActive() {
        CentralTenant t = tenant(TenantStatus.ACTIVE, ORG);
        assertError(TenantErrorCode.TENANT_NOT_PENDING_APPROVAL, () -> service.rejectTenantRegistration(t, new RejectTenantRequest("Giay phep het han")));
        assertEquals(TenantStatus.ACTIVE, t.getStatus());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID09 [A] Hồ sơ đã bị từ chối trước đó")
    void utcid09_hoSoDaBiTuChoiTruocDo() {
        assertError(TenantErrorCode.TENANT_NOT_PENDING_APPROVAL, () -> service.rejectTenantRegistration(tenant(TenantStatus.REJECTED, ORG), new RejectTenantRequest("Giay phep het han")));
        verify(tenantRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID10 [A] Không có organization → không gọi Keycloak")
    void utcid10_khongCoOrganizationKhongGoiKeycloak() {
        TenantResponse r = service.rejectTenantRegistration(tenant(TenantStatus.PENDING_APPROVAL, null), new RejectTenantRequest("Giay phep het han"));
        assertEquals(TenantStatus.REJECTED, r.getStatus());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID11 [A] Xóa organization lỗi → vẫn REJECTED và gửi email")
    void utcid11_xoaOrganizationLoiVanRejectedVaGuiEmail() {
        doThrow(new RuntimeException("Keycloak down")).when(keycloak).deleteOrganizationInKeycloak(ORG);
        TenantResponse r = service.rejectTenantRegistration(tenant(TenantStatus.PENDING_APPROVAL, ORG), new RejectTenantRequest("Giay phep het han"));
        assertEquals(TenantStatus.REJECTED, r.getStatus());
        verify(emailService).sendTenantRegistrationRejectedEmail(EMAIL, NAME, CODE, "Giay phep het han");
    }

    @Test
    @DisplayName("UTCID12 [N] Từ chối → tài khoản Admin tạm kc-admin trên Keycloak phải bị xóa")
    void utcid12_tuChoiTaiKhoanAdminTamKcAdmin() {
        when(keycloak.getOrganizationMemberUserIds(ORG)).thenReturn(List.of(KC));
        service.rejectTenantRegistration(tenant(TenantStatus.PENDING_APPROVAL, ORG), new RejectTenantRequest("Giay phep het han"));
        assertTrue(calledWith("deleteStaffUserInKeycloak", KC), "Tài khoản Admin tạm kc-admin không bị xóa khỏi Keycloak khi từ chối hồ sơ");
    }
}
