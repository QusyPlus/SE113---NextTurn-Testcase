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
 * U09 – Xóa logic dịch vụ khi không còn lịch hẹn / vé chờ (REQ-SVC-03).
 * Mã được kiểm thử: com.nextturn.service.service.impl.TenantServiceServiceImpl#deleteService (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F02 Dịch vụ - Nhân sự, bảng U09.
 */
@DisplayName("U09 - TenantServiceServiceImpl.deleteService(serviceId)")
class ServiceDeleteUtcTest {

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
    @DisplayName("UTCID01 [N] Không còn lịch hẹn / vé chờ → xóa logic và làm mới cache")
    void utcid01_khongConLichHenVeChoXoaLogic() {
        TenantService s = existing(ServiceStatus.ACTIVE);
        service.deleteService("svc-001");
        assertTrue(s.getIsDeleted());
        verify(serviceRepository).save(s);
        verify(serviceRepository, never()).delete(any(TenantService.class));
        verifyCacheRefreshed();
    }

    @Test
    @DisplayName("UTCID02 [N] Xóa dịch vụ đang tạm ngưng (INACTIVE)")
    void utcid02_xoaDichVuDangTamNgungInactive() {
        TenantService s = existing(ServiceStatus.INACTIVE);
        service.deleteService("svc-001");
        assertTrue(s.getIsDeleted());
    }

    @Test
    @DisplayName("UTCID03 [B] Còn đúng 1 lịch hẹn chờ → từ chối xóa")
    void utcid03_conDung1LichHenChoTuChoi() {
        TenantService s = existing(ServiceStatus.ACTIVE);
        when(serviceRepository.countPendingAppointmentsByServiceId("svc-001")).thenReturn(1L);
        assertError(ServiceErrorCode.SERVICE_CANNOT_DELETE_ACTIVE_BOOKINGS, () -> service.deleteService("svc-001"));
        assertFalse(s.getIsDeleted());
        verify(serviceRepository, never()).save(any());
        verifyNoInteractions(cache);
    }

    @Test
    @DisplayName("UTCID04 [A] Còn cả lịch hẹn và vé chờ → từ chối xóa")
    void utcid04_conCaLichHenVaVeChoTu() {
        existing(ServiceStatus.ACTIVE);
        when(serviceRepository.countPendingAppointmentsByServiceId("svc-001")).thenReturn(3L);
        when(serviceRepository.countPendingQueueTicketsByServiceId("svc-001")).thenReturn(2L);
        assertError(ServiceErrorCode.SERVICE_CANNOT_DELETE_ACTIVE_BOOKINGS, () -> service.deleteService("svc-001"));
        verify(serviceRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID05 [B] Không có lịch hẹn nhưng còn đúng 1 vé chờ → từ chối xóa")
    void utcid05_khongCoLichHenNhungConDung1() {
        TenantService s = existing(ServiceStatus.ACTIVE);
        when(serviceRepository.countPendingQueueTicketsByServiceId("svc-001")).thenReturn(1L);
        assertError(ServiceErrorCode.SERVICE_CANNOT_DELETE_ACTIVE_BOOKINGS, () -> service.deleteService("svc-001"));
        assertFalse(s.getIsDeleted());
        verify(serviceRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID06 [A] Thiếu tenant context")
    void utcid06_thieuTenantContext() {
        TenantContextHolder.clear();
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING, () -> service.deleteService("svc-001"));
        verify(serviceRepository, never()).findByIdAndIsDeletedFalse(any());
    }

    @Test
    @DisplayName("UTCID07 [A] Không tìm thấy dịch vụ (hoặc đã xóa trước đó)")
    void utcid07_khongTimThayDichVuHoacDaXoa() {
        assertError(ServiceErrorCode.SERVICE_NOT_FOUND, () -> service.deleteService("svc-404"));
        verify(serviceRepository, never()).countPendingAppointmentsByServiceId(any());
        verify(serviceRepository, never()).save(any());
    }
}
