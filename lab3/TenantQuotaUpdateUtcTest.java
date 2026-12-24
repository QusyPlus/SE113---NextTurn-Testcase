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
 * U02 – Cập nhật thông tin hành chính và hạn ngạch vận hành của tổ chức (REQ-TNT-02).
 * Mã được kiểm thử: com.nextturn.service.tenant.impl.TenantServiceImpl#updateTenant (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F01 Tổ chức, bảng U02.
 */
@DisplayName("U02 - TenantServiceImpl.updateTenant(tenantIdentifier, request)")
class TenantQuotaUpdateUtcTest {

    private static final String CODE = "pk-alpha";
    private static final String NAME = "Phong kham Alpha";
    private static final String EMAIL = "admin@pkalpha.vn";
    private static final String PHONE = "0912345678";
    private static final String ORG = "org-001";
    private static final String KC = "kc-admin";
    private static final String LINK = "http://localhost:8180/realms/nextturn/account";

    private CentralTenantRepository tenantRepository;
    private CentralTenantQuotaRepository quotaRepository;
    private TenantTelemetryService telemetry;
    private TenantCacheService cacheService;
    private TenantLifecycleService lifecycle;
    private TenantProvisioningService provisioning;
    private TenantServiceImpl service;
    private CentralTenant tenant;
    private CentralTenantQuota quota;

    @BeforeEach
    void setUp() {
        tenantRepository = mock(CentralTenantRepository.class);
        quotaRepository = mock(CentralTenantQuotaRepository.class);
        telemetry = mock(TenantTelemetryService.class);
        cacheService = mock(TenantCacheService.class);
        lifecycle = mock(TenantLifecycleService.class);
        // validateQuotaInputs chạy thật (hàm thuần, không phụ thuộc ngoài)
        provisioning = new TenantProvisioningServiceImpl(tenantRepository, quotaRepository, mock(KeycloakTokenService.class), null, mock(EmailService.class), cacheService);
        service = new TenantServiceImpl(tenantRepository, quotaRepository, provisioning, lifecycle, telemetry, cacheService, null);
        tenant = existing(TenantStatus.ACTIVE);
        quota = CentralTenantQuota.builder().id("quota-001").tenantId("tenant-001").maxStaffs(5).dailyTicketQuota(200).maxServices(20).maxAppointments(500).build();
        when(quotaRepository.findByTenantId("tenant-001")).thenReturn(Optional.of(quota));
        when(telemetry.countActiveStaff(CODE)).thenReturn(3L);
        when(tenantRepository.save(any(CentralTenant.class))).thenAnswer(inv -> inv.getArgument(0));
        when(quotaRepository.save(any(CentralTenantQuota.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    /** Tổ chức tenant-001 trong danh mục trung tâm. */
    private CentralTenant existing(TenantStatus status) {
        CentralTenant t = CentralTenant.builder().id("tenant-001").tenantCode(CODE).tenantName(NAME).adminEmail(EMAIL)
                .phoneNumber(PHONE).status(status).isDeleted(false).organisationId(ORG).build();
        when(tenantRepository.findById("tenant-001")).thenReturn(Optional.of(t));
        return t;
    }

    private static UpdateTenantRequest.UpdateTenantRequestBuilder req() {
        return UpdateTenantRequest.builder();
    }

    private static void assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
    }

    @Test
    @DisplayName("UTCID01 [N] Cập nhật đầy đủ tên, SĐT và 4 hạn ngạch")
    void utcid01_capNhatDayDuTenSdtVa4() {
        TenantResponse r = service.updateTenant("tenant-001", req().tenantName("Phong kham Alpha 2").phoneNumber("0987654321").maxStaffs(10).dailyTicketQuota(300).maxServices(25).maxAppointments(600).build());
        assertEquals("Phong kham Alpha 2", r.getTenantName());
        assertEquals("0987654321", r.getPhoneNumber());
        assertEquals(10, r.getQuotas().getMaxStaffs());
        assertEquals(300, r.getQuotas().getDailyTicketQuota());
        assertEquals(25, r.getQuotas().getMaxServices());
        assertEquals(600, r.getQuotas().getMaxAppointments());
        assertEquals(3L, r.getQuotas().getCurrentActiveStaff());
        verify(tenantRepository).save(tenant);
        verify(quotaRepository).save(quota);
        verify(cacheService).cacheTenantConfig(r);
    }

    @Test
    @DisplayName("UTCID02 [B] Request rỗng → giữ nguyên, vẫn lưu và làm mới cache")
    void utcid02_requestRongGiuNguyenVanLuuVaLam() {
        TenantResponse r = service.updateTenant("tenant-001", req().build());
        assertEquals(NAME, r.getTenantName());
        assertEquals(5, r.getQuotas().getMaxStaffs());
        assertEquals(200, r.getQuotas().getDailyTicketQuota());
        verify(cacheService).cacheTenantConfig(r);
    }

    @Test
    @DisplayName("UTCID03 [B] Tên chỉ có khoảng trắng → giữ tên cũ")
    void utcid03_tenChiCoKhoangTrangGiuTenCu() {
        TenantResponse r = service.updateTenant("tenant-001", req().tenantName("   ").phoneNumber("   ").build());
        assertEquals(NAME, r.getTenantName());
        assertEquals(PHONE, r.getPhoneNumber());
    }

    @Test
    @DisplayName("UTCID04 [N] Đổi tên có khoảng trắng hai đầu → được cắt")
    void utcid04_doiTenCoKhoangTrangHaiDauDuoc() {
        TenantResponse r = service.updateTenant("tenant-001", req().tenantName("  Phong kham Beta  ").build());
        assertEquals("Phong kham Beta", r.getTenantName());
    }

    @Test
    @DisplayName("UTCID05 [N] Đổi số điện thoại liên hệ")
    void utcid05_doiSoDienThoaiLienHe() {
        TenantResponse r = service.updateTenant("tenant-001", req().phoneNumber(" 0987654321 ").build());
        assertEquals("0987654321", r.getPhoneNumber());
    }

    @Test
    @DisplayName("UTCID06 [A] Tổ chức chưa có quota → tạo quota mặc định 5/200/20/500")
    void utcid06_toChucChuaCoQuotaTaoQuotaMac() {
        when(quotaRepository.findByTenantId("tenant-001")).thenReturn(Optional.empty());
        TenantResponse r = service.updateTenant("tenant-001", req().build());
        assertEquals("tenant-001", r.getQuotas().getTenantId());
        assertEquals(5, r.getQuotas().getMaxStaffs());
        assertEquals(200, r.getQuotas().getDailyTicketQuota());
        assertEquals(20, r.getQuotas().getMaxServices());
        assertEquals(500, r.getQuotas().getMaxAppointments());
        verify(quotaRepository).save(argThat((CentralTenantQuota q) -> "tenant-001".equals(q.getTenantId()) && q.getId() != null));
    }

    @Test
    @DisplayName("UTCID07 [B] max_staffs mới bằng đúng số nhân sự hiện có (3 = 3)")
    void utcid07_maxStaffsMoiBangDungSoNhanSu() {
        TenantResponse r = service.updateTenant("tenant-001", req().maxStaffs(3).build());
        assertEquals(3, r.getQuotas().getMaxStaffs());
    }

    @Test
    @DisplayName("UTCID08 [B] max_staffs = 1 khi chưa có nhân sự (biên dưới hợp lệ)")
    void utcid08_maxStaffs1KhiChuaCoNhanSu() {
        when(telemetry.countActiveStaff(CODE)).thenReturn(0L);
        TenantResponse r = service.updateTenant("tenant-001", req().maxStaffs(1).build());
        assertEquals(1, r.getQuotas().getMaxStaffs());
    }

    @Test
    @DisplayName("UTCID09 [B] Vé/ngày = -1 (không giới hạn)")
    void utcid09_veNgay1KhongGioiHan() {
        TenantResponse r = service.updateTenant("tenant-001", req().dailyTicketQuota(-1).build());
        assertEquals(-1, r.getQuotas().getDailyTicketQuota());
        assertEquals(5, r.getQuotas().getMaxStaffs());
    }

    @Test
    @DisplayName("UTCID10 [B] Số dịch vụ tối đa = 1 (biên dưới)")
    void utcid10_soDichVuToiDa1BienDuoi() {
        TenantResponse r = service.updateTenant("tenant-001", req().maxServices(1).build());
        assertEquals(1, r.getQuotas().getMaxServices());
    }

    @Test
    @DisplayName("UTCID11 [B] Số cuộc hẹn tối đa = -1 (không giới hạn)")
    void utcid11_soCuocHenToiDa1KhongGioi() {
        TenantResponse r = service.updateTenant("tenant-001", req().maxAppointments(-1).build());
        assertEquals(-1, r.getQuotas().getMaxAppointments());
    }

    @Test
    @DisplayName("UTCID12 [A] Request null")
    void utcid12_requestNull() {
        assertError(TenantErrorCode.TENANT_NOT_FOUND, () -> service.updateTenant("tenant-001", null));
        verify(tenantRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID13 [A] Mã tổ chức không tồn tại")
    void utcid13_maToChucKhongTonTai() {
        assertError(TenantErrorCode.TENANT_NOT_FOUND, () -> service.updateTenant("tenant-404", req().maxStaffs(10).build()));
        verify(tenantRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID14 [B] Định danh tổ chức chỉ có khoảng trắng")
    void utcid14_dinhDanhToChucChiCoKhoangTrang() {
        assertError(TenantErrorCode.TENANT_NOT_FOUND, () -> service.updateTenant("   ", req().maxStaffs(10).build()));
        verify(tenantRepository, never()).findById(any());
    }

    @Test
    @DisplayName("UTCID15 [A] Tổ chức đang tạm ngừng (SUSPENDED)")
    void utcid15_toChucDangTamNgungSuspended() {
        existing(TenantStatus.SUSPENDED);
        assertError(TenantErrorCode.TENANT_NOT_ACTIVE, () -> service.updateTenant("tenant-001", req().maxStaffs(10).build()));
        verify(tenantRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID16 [A] Tổ chức đang chờ phê duyệt (PENDING_APPROVAL)")
    void utcid16_toChucDangChoPheDuyetPendingApproval() {
        existing(TenantStatus.PENDING_APPROVAL);
        assertError(TenantErrorCode.TENANT_NOT_ACTIVE, () -> service.updateTenant("tenant-001", req().maxStaffs(10).build()));
    }

    @Test
    @DisplayName("UTCID17 [B] max_staffs = 0 (dưới biên 1)")
    void utcid17_maxStaffs0DuoiBien1() {
        assertError(TenantErrorCode.INVALID_QUOTA_VALUE, () -> service.updateTenant("tenant-001", req().maxStaffs(0).build()));
        verify(tenantRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID18 [B] Vé/ngày = 0 (không dương, không phải -1)")
    void utcid18_veNgay0KhongDuongKhongPhai1() {
        assertError(TenantErrorCode.INVALID_QUOTA_VALUE, () -> service.updateTenant("tenant-001", req().dailyTicketQuota(0).build()));
    }

    @Test
    @DisplayName("UTCID19 [B] Vé/ngày = -2 (âm khác -1)")
    void utcid19_veNgay2AmKhac1() {
        assertError(TenantErrorCode.INVALID_QUOTA_VALUE, () -> service.updateTenant("tenant-001", req().dailyTicketQuota(-2).build()));
    }

    @Test
    @DisplayName("UTCID20 [B] Số dịch vụ tối đa = 0")
    void utcid20_soDichVuToiDa0() {
        assertError(TenantErrorCode.INVALID_QUOTA_VALUE, () -> service.updateTenant("tenant-001", req().maxServices(0).build()));
    }

    @Test
    @DisplayName("UTCID21 [B] Số cuộc hẹn tối đa = 0")
    void utcid21_soCuocHenToiDa0() {
        assertError(TenantErrorCode.INVALID_QUOTA_VALUE, () -> service.updateTenant("tenant-001", req().maxAppointments(0).build()));
    }

    @Test
    @DisplayName("UTCID22 [B] max_staffs = 2 < 3 nhân sự đang hoạt động")
    void utcid22_maxStaffs23NhanSuDangHoat() {
        assertError(TenantErrorCode.STAFF_QUOTA_BELOW_CURRENT, () -> service.updateTenant("tenant-001", req().maxStaffs(2).build()));
        verify(tenantRepository, never()).save(any());
        verify(quotaRepository, never()).save(any());
        verify(cacheService, never()).cacheTenantConfig(any());
    }

    @Test
    @DisplayName("UTCID23 [A] Không gửi max_staffs dù nhân sự nhiều hơn quota cũ → bỏ qua so sánh")
    void utcid23_khongGuiMaxStaffsDuNhanSuNhieu() {
        when(telemetry.countActiveStaff(CODE)).thenReturn(100L);
        TenantResponse r = service.updateTenant("tenant-001", req().dailyTicketQuota(300).build());
        assertEquals(300, r.getQuotas().getDailyTicketQuota());
    }

    @Test
    @DisplayName("UTCID24 [A] Lưu DB lỗi → ném lại, không cập nhật cache")
    void utcid24_luuDbLoiNemLaiKhongCapNhat() {
        when(quotaRepository.save(any(CentralTenantQuota.class))).thenThrow(new RuntimeException("DB error"));
        RuntimeException ex = assertThrows(RuntimeException.class, () -> service.updateTenant("tenant-001", req().build()));
        assertEquals("DB error", ex.getMessage());
        verify(cacheService, never()).cacheTenantConfig(any());
    }

    @Test
    @DisplayName("UTCID25 [A] Số nhân sự trong cache đã cũ (2) nhưng thực tế 5 → max_staffs = 3 phải bị từ chối")
    void utcid25_soNhanSuTrongCacheDaCu2() {
        TenantStaffRepository staffRepository = mock(TenantStaffRepository.class);
        when(staffRepository.countByStatusAndIsDeletedFalse(StaffStatus.ACTIVE)).thenReturn(5L);
        when(cacheService.getCachedCount(anyString())).thenReturn(2L);
        TenantServiceImpl realTelemetryService = new TenantServiceImpl(tenantRepository, quotaRepository, provisioning, lifecycle,
                new TenantTelemetryServiceImpl(cacheService, staffRepository, null), cacheService, null);
        assertError(TenantErrorCode.STAFF_QUOTA_BELOW_CURRENT, () -> realTelemetryService.updateTenant("tenant-001", req().maxStaffs(3).build()));
    }
}
