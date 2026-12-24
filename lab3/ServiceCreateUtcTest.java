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
 * U07 – Khởi tạo dịch vụ mới và sinh mã SVC-xxxx (REQ-SVC-01).
 * Mã được kiểm thử: com.nextturn.service.service.impl.TenantServiceServiceImpl#createService (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F02 Dịch vụ - Nhân sự, bảng U07.
 */
@DisplayName("U07 - TenantServiceServiceImpl.createService(request)")
class ServiceCreateUtcTest {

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
    @DisplayName("UTCID01 [N] Tạo dịch vụ đầu tiên → SVC-0001, ACTIVE, làm mới cache")
    void utcid01_taoDichVuDauTienSvc0001Active() {
        ServiceResponse r = service.createService(create("Kham tong quat", 15, "150000"));
        assertEquals("SVC-0001", r.getServiceCode());
        assertEquals("Kham tong quat", r.getServiceName());
        assertEquals(ServiceStatus.ACTIVE, r.getStatus());
        assertEquals(15, r.getStandardDuration());
        assertEquals(new BigDecimal("150000"), r.getPrice());
        verify(serviceRepository).save(argThat((TenantService s) -> !s.getIsDeleted() && s.getId() != null));
        verifyCacheRefreshed();
    }

    @Test
    @DisplayName("UTCID02 [N] Mã lớn nhất SVC-0007 → SVC-0008")
    void utcid02_maLonNhatSvc0007Svc0008() {
        when(serviceRepository.findMaxServiceCode()).thenReturn(Optional.of("SVC-0007"));
        ServiceResponse r = service.createService(create("Tu van", 30, "200000"));
        assertEquals("SVC-0008", r.getServiceCode());
    }

    @Test
    @DisplayName("UTCID03 [B] Mã lớn nhất SVC-9999 → SVC-10000 (vượt 4 chữ số)")
    void utcid03_maLonNhatSvc9999Svc10000Vuot() {
        when(serviceRepository.findMaxServiceCode()).thenReturn(Optional.of("SVC-9999"));
        ServiceResponse r = service.createService(create("Tu van", 30, "200000"));
        assertEquals("SVC-10000", r.getServiceCode());
    }

    @Test
    @DisplayName("UTCID04 [B] Tên có khoảng trắng hai đầu → cắt trước khi kiểm tra trùng và lưu")
    void utcid04_tenCoKhoangTrangHaiDauCatTruoc() {
        ServiceResponse r = service.createService(create("  Kham tong quat  ", 15, "150000"));
        verify(serviceRepository).existsByServiceNameIgnoreCaseAndIsDeletedFalse("Kham tong quat");
        assertEquals("Kham tong quat", r.getServiceName());
    }

    @Test
    @DisplayName("UTCID05 [B] Dịch vụ miễn phí (giá 0), thời lượng tối thiểu 1 phút")
    void utcid05_dichVuMienPhiGia0ThoiLuong() {
        ServiceResponse r = service.createService(create("Tiep nhan", 1, "0"));
        assertEquals(0, BigDecimal.ZERO.compareTo(r.getPrice()));
        assertEquals(1, r.getStandardDuration());
    }

    @Test
    @DisplayName("UTCID06 [A] Thiếu tenant context")
    void utcid06_thieuTenantContext() {
        TenantContextHolder.clear();
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING, () -> service.createService(create("Kham tong quat", 15, "150000")));
        verify(serviceRepository, never()).save(any());
        verifyNoInteractions(cache);
    }

    @Test
    @DisplayName("UTCID07 [A] Tên dịch vụ đã tồn tại trong danh mục")
    void utcid07_tenDichVuDaTonTaiTrongDanh() {
        when(serviceRepository.existsByServiceNameIgnoreCaseAndIsDeletedFalse("Kham tong quat")).thenReturn(true);
        assertError(ServiceErrorCode.SERVICE_NAME_ALREADY_EXISTS, () -> service.createService(create("Kham tong quat", 15, "150000")));
        verify(serviceRepository, never()).save(any());
        verifyNoInteractions(cache);
    }

    @Test
    @DisplayName("UTCID08 [A] Mã lớn nhất không có tiền tố SVC- → bắt đầu từ SVC-0001")
    void utcid08_maLonNhatKhongCoTienToSvc() {
        when(serviceRepository.findMaxServiceCode()).thenReturn(Optional.of("XYZ-0003"));
        ServiceResponse r = service.createService(create("Tu van", 30, "200000"));
        assertEquals("SVC-0001", r.getServiceCode());
    }

    @Test
    @DisplayName("UTCID09 [A] Phần số của mã lớn nhất không hợp lệ → đếm số dịch vụ + 1")
    void utcid09_phanSoCuaMaLonNhatKhongHop() {
        when(serviceRepository.findMaxServiceCode()).thenReturn(Optional.of("SVC-OLD1"));
        when(serviceRepository.countByIsDeletedFalse()).thenReturn(4L);
        ServiceResponse r = service.createService(create("Tu van", 30, "200000"));
        assertEquals("SVC-0005", r.getServiceCode());
    }

    @Test
    @DisplayName("UTCID10 [A] Mã ứng viên đầu đã được dùng → lấy mã kế tiếp")
    void utcid10_maUngVienDauDaDuocDungLay() {
        when(serviceRepository.existsByServiceCodeAndIsDeletedFalse("SVC-0001")).thenReturn(true);
        ServiceResponse r = service.createService(create("Tu van", 30, "200000"));
        assertEquals("SVC-0002", r.getServiceCode());
    }

    @Test
    @DisplayName("UTCID11 [B] Cả 20 mã ứng viên đều đã dùng → mã ngẫu nhiên SVC-xxxx")
    void utcid11_ca20MaUngVienDeuDaDung() {
        when(serviceRepository.existsByServiceCodeAndIsDeletedFalse(anyString())).thenReturn(true);
        ServiceResponse r = service.createService(create("Tu van", 30, "200000"));
        assertTrue(r.getServiceCode().matches("SVC-[0-9A-F]{4}"), r.getServiceCode());
        verify(serviceRepository, times(20)).existsByServiceCodeAndIsDeletedFalse(anyString());
    }

    @Test
    @DisplayName("UTCID12 [A] Tên trùng với dịch vụ đã xóa mềm → phải báo trùng tên (409)")
    void utcid12_tenTrungVoiDichVuDaXoaMem() {
        when(serviceRepository.save(any(TenantService.class))).thenThrow(new DataIntegrityViolationException("Duplicate entry for key uk_tenant__services_service_name"));
        assertError(ServiceErrorCode.SERVICE_NAME_ALREADY_EXISTS, () -> service.createService(create("Kham tong quat", 15, "150000")));
    }

    @Test
    @DisplayName("UTCID13 [A] Mã ứng viên trùng mã của dịch vụ đã xóa mềm → không được dùng lại")
    void utcid13_maUngVienTrungMaCuaDichVu() {
        when(serviceRepository.findMaxServiceCode()).thenReturn(Optional.of("SVC-OLD1"));
        when(serviceRepository.countByIsDeletedFalse()).thenReturn(2L);
        when(serviceRepository.existsByServiceCode("SVC-0003")).thenReturn(true);
        ServiceResponse r = service.createService(create("Tu van", 30, "200000"));
        assertNotEquals("SVC-0003", r.getServiceCode(), "Sinh lại mã SVC-0003 đang thuộc dịch vụ đã xóa mềm (vi phạm uk_tenant__services_service_code)");
    }
}
