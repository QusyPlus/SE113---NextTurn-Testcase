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
 * U03 – Tạm ngừng tổ chức và khóa toàn bộ tài khoản trên Keycloak (REQ-TNT-03).
 * Mã được kiểm thử: com.nextturn.service.tenant.impl.TenantLifecycleServiceImpl#suspendTenant (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F01 Tổ chức, bảng U03.
 */
@DisplayName("U03 - TenantLifecycleServiceImpl.suspendTenant(tenant)")
class TenantSuspendUtcTest {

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
    @DisplayName("UTCID01 [N] Tạm ngừng tổ chức ACTIVE: lưu DB rồi khóa Keycloak, xóa cache")
    void utcid01_tamNgungToChucActiveLuuDbRoi() {
        CentralTenant t = tenant(TenantStatus.ACTIVE, ORG);
        TenantResponse r = service.suspendTenant(t);
        assertEquals(TenantStatus.SUSPENDED, r.getStatus());
        assertEquals(3L, r.getQuotas().getCurrentActiveStaff());
        InOrder order = inOrder(tenantRepository, keycloak, cacheService);
        order.verify(tenantRepository).save(t);
        order.verify(keycloak).setOrganizationAndMembersActive(ORG, false);
        order.verify(cacheService).evictTenantConfigCache("tenant-001", CODE);
    }

    @Test
    @DisplayName("UTCID02 [B] Tổ chức chưa có quota → response không có quota")
    void utcid02_toChucChuaCoQuotaResponseKhongCo() {
        when(quotaRepository.findByTenantId("tenant-001")).thenReturn(Optional.empty());
        TenantResponse r = service.suspendTenant(tenant(TenantStatus.ACTIVE, ORG));
        assertEquals(TenantStatus.SUSPENDED, r.getStatus());
        assertNull(r.getQuotas());
    }

    @Test
    @DisplayName("UTCID03 [A] Tổ chức chưa có organization → không gọi Keycloak")
    void utcid03_toChucChuaCoOrganizationKhongGoiKeycloak() {
        TenantResponse r = service.suspendTenant(tenant(TenantStatus.ACTIVE, null));
        assertEquals(TenantStatus.SUSPENDED, r.getStatus());
        verifyNoInteractions(keycloak);
        verify(cacheService).evictTenantConfigCache("tenant-001", CODE);
    }

    @Test
    @DisplayName("UTCID04 [A] Tổ chức đã SUSPENDED")
    void utcid04_toChucDaSuspended() {
        assertError(TenantErrorCode.TENANT_ALREADY_SUSPENDED, () -> service.suspendTenant(tenant(TenantStatus.SUSPENDED, ORG)));
        verify(tenantRepository, never()).save(any());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID05 [A] Tổ chức đang chờ phê duyệt")
    void utcid05_toChucDangChoPheDuyet() {
        assertError(TenantErrorCode.TENANT_NOT_ACTIVE, () -> service.suspendTenant(tenant(TenantStatus.PENDING_APPROVAL, ORG)));
        verify(tenantRepository, never()).save(any());
        verifyNoInteractions(keycloak);
    }

    @Test
    @DisplayName("UTCID06 [A] Tổ chức đã bị từ chối")
    void utcid06_toChucDaBiTuChoi() {
        assertError(TenantErrorCode.TENANT_NOT_ACTIVE, () -> service.suspendTenant(tenant(TenantStatus.REJECTED, ORG)));
        verify(tenantRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID07 [A] Keycloak lỗi → trạng thái trở lại ACTIVE, không xóa cache")
    void utcid07_keycloakLoiTrangThaiTroLaiActiveKhong() {
        doThrow(new RuntimeException("Keycloak down")).when(keycloak).setOrganizationAndMembersActive(ORG, false);
        CentralTenant t = tenant(TenantStatus.ACTIVE, ORG);
        assertError(TenantErrorCode.AUTH_SERVICE_SYNC_FAILED, () -> service.suspendTenant(t));
        assertEquals(TenantStatus.ACTIVE, t.getStatus());
        verify(tenantRepository, times(2)).save(t);
        verifyNoInteractions(cacheService);
    }

    @Test
    @DisplayName("UTCID08 [A] Lưu DB lỗi → ném lại, chưa gọi Keycloak")
    void utcid08_luuDbLoiNemLaiChuaGoiKeycloak() {
        when(tenantRepository.save(any(CentralTenant.class))).thenThrow(new RuntimeException("DB error"));
        assertThrows(RuntimeException.class, () -> service.suspendTenant(tenant(TenantStatus.ACTIVE, ORG)));
        verifyNoInteractions(keycloak, cacheService);
    }
}
