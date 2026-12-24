package com.nextturn.lab3;

import com.nextturn.dto.service.CreateServiceRequest;
import com.nextturn.dto.service.ServiceResponse;
import com.nextturn.dto.service.UpdateServiceRequest;
import com.nextturn.entity.TenantService;
import com.nextturn.enums.ServiceStatus;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.service.ServiceErrorCode;
import com.nextturn.exception.tenant.TenantErrorCode;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.repository.service.TenantServiceRepository;
import com.nextturn.service.service.TenantServiceService;
import com.nextturn.service.service.impl.TenantServiceServiceImpl;
import com.nextturn.service.tenant.TenantCacheService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * U08 – Chỉnh sửa dịch vụ, thời lượng chuẩn và trạng thái (REQ-SVC-02).
 * Mã được kiểm thử: com.nextturn.service.service.impl.TenantServiceServiceImpl#updateService (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F02 Dịch vụ - Nhân sự, bảng U08.
 */
@DisplayName("U08 - TenantServiceServiceImpl.updateService(serviceId, request)")
class ServiceUpdateUtcTest {

    private static final String TENANT = "clinic-a";

    private TenantServiceRepository serviceRepository;
    private TenantCacheService cache;
    private TenantServiceService service;

    @BeforeEach
    void setUp() {
        serviceRepository = mock(TenantServiceRepository.class);
        cache = mock(TenantCacheService.class);
        service = new TenantServiceServiceImpl(serviceRepository, cache);
        TenantContextHolder.setTenantCode(TENANT);
        when(serviceRepository.save(any(TenantService.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    private static CreateServiceRequest create(String name, Integer duration, String price) {
        return CreateServiceRequest.builder().serviceName(name).standardDuration(duration).price(new BigDecimal(price)).build();
    }

    private static UpdateServiceRequest update(String name, Integer duration, String price, ServiceStatus status) {
        return UpdateServiceRequest.builder().serviceName(name).standardDuration(duration).price(new BigDecimal(price)).status(status).build();
    }

    /** Dịch vụ svc-001 (SVC-0001, "Kham tong quat", 15 phút, 100000) đang có trong DB, chưa xóa. */
    private TenantService existing(ServiceStatus status) {
        TenantService s = TenantService.builder().id("svc-001").serviceCode("SVC-0001").serviceName("Kham tong quat").standardDuration(15)
                .price(new BigDecimal("100000")).status(status).isDeleted(false).build();
        when(serviceRepository.findByIdAndIsDeletedFalse("svc-001")).thenReturn(Optional.of(s));
        return s;
    }

    /** Cache danh mục dịch vụ đã bị xóa rồi nạp lại từ danh sách dịch vụ đang hoạt động. */
    private void verifyCacheRefreshed() {
        InOrder order = inOrder(cache);
        order.verify(cache).evictTenantServiceCache(TENANT);
        order.verify(cache).cacheTenantServices(eq(TENANT), any());
    }

    private static void assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
    }

    @Test
    @DisplayName("UTCID01 [N] Đổi tên và giá, giữ thời lượng, không gửi trạng thái")
    void utcid01_doiTenVaGiaGiuThoiLuongKhong() {
        existing(ServiceStatus.ACTIVE);
        ServiceResponse r = service.updateService("svc-001", update("Kham tong quat VIP", 15, "250000", null));
        assertEquals("Kham tong quat VIP", r.getServiceName());
        assertEquals(new BigDecimal("250000"), r.getPrice());
        assertEquals(ServiceStatus.ACTIVE, r.getStatus());
        assertEquals("SVC-0001", r.getServiceCode());
        verifyCacheRefreshed();
    }

    @Test
    @DisplayName("UTCID02 [N] Đổi thời lượng chuẩn 15 → 30 phút")
    void utcid02_doiThoiLuongChuan1530Phut() {
        TenantService s = existing(ServiceStatus.ACTIVE);
        ServiceResponse r = service.updateService("svc-001", update("Kham tong quat", 30, "100000", null));
        assertEquals(30, r.getStandardDuration());
        assertEquals(30, s.getStandardDuration());
        verify(serviceRepository).save(s);
        verifyCacheRefreshed();
    }

    @Test
    @DisplayName("UTCID03 [B] Đổi thời lượng về giá trị tối thiểu 1 phút")
    void utcid03_doiThoiLuongVeGiaTriToiThieu() {
        existing(ServiceStatus.ACTIVE);
        ServiceResponse r = service.updateService("svc-001", update("Kham tong quat", 1, "100000", null));
        assertEquals(1, r.getStandardDuration());
    }

    @Test
    @DisplayName("UTCID04 [N] Tạm ngưng dịch vụ (ACTIVE → INACTIVE)")
    void utcid04_tamNgungDichVuActiveInactive() {
        existing(ServiceStatus.ACTIVE);
        ServiceResponse r = service.updateService("svc-001", update("Kham tong quat", 15, "100000", ServiceStatus.INACTIVE));
        assertEquals(ServiceStatus.INACTIVE, r.getStatus());
        verify(serviceRepository).findAllByStatusAndIsDeletedFalse(ServiceStatus.ACTIVE);
        verifyCacheRefreshed();
    }

    @Test
    @DisplayName("UTCID05 [B] Gửi lại trạng thái ACTIVE khi đang ACTIVE")
    void utcid05_guiLaiTrangThaiActiveKhiDangActive() {
        existing(ServiceStatus.ACTIVE);
        ServiceResponse r = service.updateService("svc-001", update("Kham tong quat", 15, "100000", ServiceStatus.ACTIVE));
        assertEquals(ServiceStatus.ACTIVE, r.getStatus());
    }

    @Test
    @DisplayName("UTCID06 [B] Giữ nguyên tên của chính nó (có khoảng trắng) → không báo trùng")
    void utcid06_giuNguyenTenCuaChinhNoCoKhoang() {
        existing(ServiceStatus.ACTIVE);
        ServiceResponse r = service.updateService("svc-001", update("  Kham tong quat  ", 15, "100000", null));
        verify(serviceRepository).existsByServiceNameIgnoreCaseAndIdNotAndIsDeletedFalse("Kham tong quat", "svc-001");
        assertEquals("Kham tong quat", r.getServiceName());
    }

    @Test
    @DisplayName("UTCID07 [A] Thiếu tenant context")
    void utcid07_thieuTenantContext() {
        TenantContextHolder.clear();
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING, () -> service.updateService("svc-001", update("Kham tong quat", 15, "100000", null)));
        verify(serviceRepository, never()).findByIdAndIsDeletedFalse(any());
    }

    @Test
    @DisplayName("UTCID08 [A] Không tìm thấy dịch vụ (hoặc đã xóa)")
    void utcid08_khongTimThayDichVuHoacDaXoa() {
        assertError(ServiceErrorCode.SERVICE_NOT_FOUND, () -> service.updateService("svc-404", update("Kham tong quat", 15, "100000", null)));
        verify(serviceRepository, never()).save(any());
        verifyNoInteractions(cache);
    }

    @Test
    @DisplayName("UTCID09 [A] Tên mới đã được dịch vụ khác dùng")
    void utcid09_tenMoiDaDuocDichVuKhacDung() {
        TenantService s = existing(ServiceStatus.ACTIVE);
        when(serviceRepository.existsByServiceNameIgnoreCaseAndIdNotAndIsDeletedFalse("Tu van", "svc-001")).thenReturn(true);
        assertError(ServiceErrorCode.SERVICE_NAME_ALREADY_EXISTS, () -> service.updateService("svc-001", update("Tu van", 15, "100000", null)));
        assertEquals("Kham tong quat", s.getServiceName());
        verify(serviceRepository, never()).save(any());
        verifyNoInteractions(cache);
    }

    @Test
    @DisplayName("UTCID10 [A] Đổi sang tên của dịch vụ đã xóa mềm → phải báo trùng tên (409)")
    void utcid10_doiSangTenCuaDichVuDaXoa() {
        existing(ServiceStatus.ACTIVE);
        when(serviceRepository.save(any(TenantService.class))).thenThrow(new DataIntegrityViolationException("Duplicate entry for key uk_tenant__services_service_name"));
        assertError(ServiceErrorCode.SERVICE_NAME_ALREADY_EXISTS, () -> service.updateService("svc-001", update("Xet nghiem", 15, "100000", null)));
    }
}
