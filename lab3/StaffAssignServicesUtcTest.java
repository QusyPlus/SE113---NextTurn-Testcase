package com.nextturn.lab3;

import com.nextturn.dto.staff.AssignStaffServicesRequest;
import com.nextturn.dto.staff.StaffResponse;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
import com.nextturn.entity.TenantStaffServiceAssignment;
import com.nextturn.enums.ServiceStatus;
import com.nextturn.enums.StaffRole;
import com.nextturn.enums.StaffStatus;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.service.ServiceErrorCode;
import com.nextturn.exception.staff.StaffErrorCode;
import com.nextturn.exception.tenant.TenantErrorCode;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.repository.service.TenantServiceRepository;
import com.nextturn.repository.staff.TenantStaffRepository;
import com.nextturn.repository.staff.TenantStaffServiceRepository;
import com.nextturn.service.staff.TenantStaffAssignmentService;
import com.nextturn.service.staff.impl.TenantStaffAssignmentServiceImpl;
import com.nextturn.service.tenant.TenantCacheService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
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
 * U13 – Phân công dịch vụ cho nhân viên (REQ-STAFF-02).
 * Mã được kiểm thử: com.nextturn.service.staff.impl.TenantStaffAssignmentServiceImpl#assignServices (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F02 Dịch vụ - Nhân sự, bảng U13.
 */
@DisplayName("U13 - TenantStaffAssignmentServiceImpl.assignServices(staffId, request)")
class StaffAssignServicesUtcTest {

    private static final String TENANT = "clinic-a";

    private TenantStaffRepository staffRepository;
    private TenantStaffServiceRepository staffServiceRepository;
    private TenantServiceRepository serviceRepository;
    private TenantCacheService cache;
    private TenantStaffAssignmentService service;

    @BeforeEach
    void setUp() {
        staffRepository = mock(TenantStaffRepository.class);
        staffServiceRepository = mock(TenantStaffServiceRepository.class);
        serviceRepository = mock(TenantServiceRepository.class);
        cache = mock(TenantCacheService.class);
        service = new TenantStaffAssignmentServiceImpl(staffRepository, staffServiceRepository, serviceRepository, cache);
        TenantContextHolder.setTenantCode(TENANT);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    /** Nhân viên staff-001 đang có trong DB. */
    private TenantStaff staff(StaffStatus status) {
        TenantStaff s = TenantStaff.builder().id("staff-001").staffCode("STAFF-0001").fullName("Nguyen Van An").email("an@clinic.vn")
                .phoneNumber("0901234567").role(StaffRole.COUNTER).status(status).isDeleted(false).build();
        when(staffRepository.findByIdAndIsDeletedFalse("staff-001")).thenReturn(Optional.of(s));
        return s;
    }

    /** Dịch vụ chưa xóa có trong danh mục. */
    private TenantService svc(String id, String name, ServiceStatus status) {
        TenantService s = TenantService.builder().id(id).serviceCode("SVC-" + id.substring(4)).serviceName(name).standardDuration(15)
                .price(new BigDecimal("100000")).status(status).isDeleted(false).build();
        when(serviceRepository.findByIdAndIsDeletedFalse(id)).thenReturn(Optional.of(s));
        return s;
    }

    private static AssignStaffServicesRequest req(String... ids) {
        return AssignStaffServicesRequest.builder().serviceIds(Arrays.asList(ids)).build();
    }

    private long savedAssignments() {
        return mockingDetails(staffServiceRepository).getInvocations().stream().filter(i -> i.getMethod().getName().equals("save")).count();
    }

    private static void assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
    }

    @Test
    @DisplayName("UTCID01 [N] Phân công 2 dịch vụ, thay phân công cũ và xóa cache")
    void utcid01_phanCong2DichVuThayPhanCong() {
        staff(StaffStatus.ACTIVE);
        svc("svc-001", "Kham tong quat", ServiceStatus.ACTIVE);
        svc("svc-002", "Tu van", ServiceStatus.ACTIVE);
        when(staffServiceRepository.findServiceIdsByStaffId("staff-001")).thenReturn(List.of("svc-009"));
        StaffResponse r = service.assignServices("staff-001", req("svc-001", "svc-002"));
        assertEquals(2, r.getAssignedServices().size());
        assertEquals("svc-001", r.getAssignedServices().get(0).getId());
        InOrder order = inOrder(staffServiceRepository);
        order.verify(staffServiceRepository).deleteByStaffId("staff-001");
        order.verify(staffServiceRepository, times(2)).save(any(TenantStaffServiceAssignment.class));
        verify(cache).evictServiceStaffCache(TENANT, "svc-009");
        verify(cache).evictServiceStaffCache(TENANT, "svc-001");
        verify(cache).evictServiceStaffCache(TENANT, "svc-002");
    }

    @Test
    @DisplayName("UTCID02 [B] Phân công đúng 1 dịch vụ (tối thiểu)")
    void utcid02_phanCongDung1DichVuToiThieu() {
        staff(StaffStatus.ACTIVE);
        svc("svc-001", "Kham tong quat", ServiceStatus.ACTIVE);
        StaffResponse r = service.assignServices("staff-001", req("svc-001"));
        assertEquals(1, r.getAssignedServices().size());
        assertEquals(1, savedAssignments());
    }

    @Test
    @DisplayName("UTCID03 [B] Danh sách dịch vụ rỗng")
    void utcid03_danhSachDichVuRong() {
        staff(StaffStatus.ACTIVE);
        assertError(StaffErrorCode.STAFF_SERVICE_EMPTY, () -> service.assignServices("staff-001", req()));
        verify(staffServiceRepository, never()).deleteByStaffId(any());
    }

    @Test
    @DisplayName("UTCID04 [A] Danh sách dịch vụ null")
    void utcid04_danhSachDichVuNull() {
        staff(StaffStatus.ACTIVE);
        assertError(StaffErrorCode.STAFF_SERVICE_EMPTY, () -> service.assignServices("staff-001", AssignStaffServicesRequest.builder().build()));
        verify(staffServiceRepository, never()).deleteByStaffId(any());
    }

    @Test
    @DisplayName("UTCID05 [A] Thiếu tenant context")
    void utcid05_thieuTenantContext() {
        TenantContextHolder.clear();
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING, () -> service.assignServices("staff-001", req("svc-001")));
        verify(staffRepository, never()).findByIdAndIsDeletedFalse(any());
    }

    @Test
    @DisplayName("UTCID06 [A] Không tìm thấy nhân viên")
    void utcid06_khongTimThayNhanVien() {
        assertError(StaffErrorCode.STAFF_NOT_FOUND, () -> service.assignServices("staff-404", req("svc-001")));
        verify(staffServiceRepository, never()).deleteByStaffId(any());
    }

    @Test
    @DisplayName("UTCID07 [A] Nhân viên đang bị khóa (INACTIVE)")
    void utcid07_nhanVienDangBiKhoaInactive() {
        staff(StaffStatus.INACTIVE);
        svc("svc-001", "Kham tong quat", ServiceStatus.ACTIVE);
        assertError(StaffErrorCode.STAFF_NOT_ACTIVE, () -> service.assignServices("staff-001", req("svc-001")));
        verify(staffServiceRepository, never()).deleteByStaffId(any());
    }

    @Test
    @DisplayName("UTCID08 [A] Một dịch vụ không tồn tại → không thay đổi phân công nào")
    void utcid08_motDichVuKhongTonTaiKhongThay() {
        staff(StaffStatus.ACTIVE);
        svc("svc-001", "Kham tong quat", ServiceStatus.ACTIVE);
        assertError(ServiceErrorCode.SERVICE_NOT_FOUND, () -> service.assignServices("staff-001", req("svc-001", "svc-404")));
        verify(staffServiceRepository, never()).deleteByStaffId(any());
        verify(staffServiceRepository, never()).save(any());
        verifyNoInteractions(cache);
    }

    @Test
    @DisplayName("UTCID09 [A] Dịch vụ đang tạm ngưng (INACTIVE)")
    void utcid09_dichVuDangTamNgungInactive() {
        staff(StaffStatus.ACTIVE);
        svc("svc-003", "Xet nghiem", ServiceStatus.INACTIVE);
        assertError(ServiceErrorCode.SERVICE_NOT_FOUND, () -> service.assignServices("staff-001", req("svc-003")));
        verify(staffServiceRepository, never()).deleteByStaffId(any());
    }

    @Test
    @DisplayName("UTCID10 [A] Danh sách có ID dịch vụ lặp lại → chỉ lưu một phân công")
    void utcid10_danhSachCoIdDichVuLapLai() {
        staff(StaffStatus.ACTIVE);
        svc("svc-001", "Kham tong quat", ServiceStatus.ACTIVE);
        service.assignServices("staff-001", req("svc-001", "svc-001"));
        assertEquals(1, savedAssignments(), "ID dịch vụ lặp lại bị lưu thành nhiều phân công, vi phạm ràng buộc uk_tenant__staff_service");
    }
}
