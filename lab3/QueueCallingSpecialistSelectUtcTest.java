package com.nextturn.lab3;

import com.nextturn.entity.TenantStaff;
import com.nextturn.enums.StaffRole;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.queue.QueueErrorCode;
import com.nextturn.repository.calendar.TenantShiftRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.queue.impl.TenantSpecialistDispatchServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U42 – Chọn / kiểm tra chuyên viên phục vụ theo ca trực, hạn ngạch Cmax = 1 và cân bằng tải (REQ-QC-01, REQ-QC-02).
 * Mã được kiểm thử: com.nextturn.service.queue.impl.TenantSpecialistDispatchServiceImpl#selectOrValidateSpecialist
 * (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F07 Gọi số, bảng U42.
 */
@DisplayName("U42 - TenantSpecialistDispatchServiceImpl.selectOrValidateSpecialist(serviceId, requestedProviderId, workDate, currentTime)")
class QueueCallingSpecialistSelectUtcTest {

    private static final LocalDate D = LocalDate.of(2026, 12, 11);
    private static final LocalTime T = LocalTime.of(9, 0);

    private TenantShiftRepository shiftRepository;
    private TenantQueueTicketRepository ticketRepository;
    private TenantSpecialistDispatchServiceImpl dispatch;
    private TenantStaff specA;
    private TenantStaff specB;
    private TenantStaff specC;

    @BeforeEach
    void setUp() {
        shiftRepository = mock(TenantShiftRepository.class);
        ticketRepository = mock(TenantQueueTicketRepository.class);
        dispatch = new TenantSpecialistDispatchServiceImpl(shiftRepository, ticketRepository);
        specA = TenantStaff.builder().id("spec-A").staffCode("STAFF-002").fullName("BS. Trần Văn An").role(StaffRole.SPECIALIST).build();
        specB = TenantStaff.builder().id("spec-B").staffCode("STAFF-004").fullName("BS. Lê Thị Bình").role(StaffRole.SPECIALIST).build();
        specC = TenantStaff.builder().id("spec-C").staffCode("STAFF-005").fullName("BS. Phạm Văn Cường").role(StaffRole.SPECIALIST).build();
        when(ticketRepository.countServingTicketsGroupedByProvider(D)).thenReturn(List.of());
        when(ticketRepository.countHandledTicketsGroupedByProvider(D)).thenReturn(List.of());
    }

    private void inShift(TenantStaff... staffs) {
        when(shiftRepository.findActiveSpecialistsInShiftForService("svc-001", D, T)).thenReturn(Arrays.asList(staffs));
    }

    private void serving(Object[]... rows) {
        when(ticketRepository.countServingTicketsGroupedByProvider(D)).thenReturn(Arrays.asList(rows));
    }

    private void handled(Object[]... rows) {
        when(ticketRepository.countHandledTicketsGroupedByProvider(D)).thenReturn(Arrays.asList(rows));
    }

    private static Object[] row(String id, long count) {
        return new Object[]{id, count};
    }

    private static void assertNotAvailable(Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(QueueErrorCode.SPECIALIST_NOT_AVAILABLE.code(), ex.getCode());
        assertEquals(QueueErrorCode.SPECIALIST_NOT_AVAILABLE.httpStatus(), ex.getHttpStatus());
    }

    @Test
    @DisplayName("UTCID01 [N] Chỉ định spec-A đang trong ca và rảnh → trả về spec-A")
    void utcid01_chiDinhHopLe() {
        inShift(specA, specB);
        assertSame(specA, dispatch.selectOrValidateSpecialist("svc-001", "spec-A", D, T));
        verify(ticketRepository, never()).countHandledTicketsGroupedByProvider(D);
    }

    @Test
    @DisplayName("UTCID02 [A] Chỉ định chuyên viên không thuộc ca trực của dịch vụ → QUEUE_010")
    void utcid02_chiDinhNgoaiCa() {
        inShift(specA);
        assertNotAvailable(() -> dispatch.selectOrValidateSpecialist("svc-001", "spec-B", D, T));
    }

    @Test
    @DisplayName("UTCID03 [A] Chỉ định chuyên viên trong ca nhưng đang phục vụ 1 vé (= Cmax) → QUEUE_010")
    void utcid03_chiDinhDangBan() {
        inShift(specA, specB);
        serving(row("spec-A", 1L));
        assertNotAvailable(() -> dispatch.selectOrValidateSpecialist("svc-001", "spec-A", D, T));
    }

    @Test
    @DisplayName("UTCID04 [B] Mã chỉ định có khoảng trắng \" spec-A \" → được cắt, trả về spec-A")
    void utcid04_maChiDinhCoKhoangTrang() {
        inShift(specA);
        assertSame(specA, dispatch.selectOrValidateSpecialist("svc-001", " spec-A ", D, T));
    }

    @Test
    @DisplayName("UTCID05 [B] Mã chỉ định rỗng \"\" → chuyển sang tự phân bổ")
    void utcid05_maChiDinhRong() {
        inShift(specB);
        assertSame(specB, dispatch.selectOrValidateSpecialist("svc-001", "", D, T));
        verify(ticketRepository).countHandledTicketsGroupedByProvider(D);
    }

    @Test
    @DisplayName("UTCID06 [N] Tự phân bổ: A đã xử lý 5, B đã xử lý 2, cả hai rảnh → chọn B (ít tải nhất)")
    void utcid06_chonNguoiItTaiNhat() {
        inShift(specA, specB);
        handled(row("spec-A", 5L), row("spec-B", 2L));
        assertSame(specB, dispatch.selectOrValidateSpecialist("svc-001", null, D, T));
    }

    @Test
    @DisplayName("UTCID07 [N] Tự phân bổ: B ít tải hơn nhưng đang bận → chọn A")
    void utcid07_boQuaNguoiDangBan() {
        inShift(specA, specB);
        handled(row("spec-A", 5L), row("spec-B", 2L));
        serving(row("spec-B", 1L));
        assertSame(specA, dispatch.selectOrValidateSpecialist("svc-001", null, D, T));
    }

    @Test
    @DisplayName("UTCID08 [N] Tự phân bổ: số lượt bằng nhau → chọn theo mã nhân viên tăng dần (STAFF-002)")
    void utcid08_hoaThiChonTheoMa() {
        inShift(specB, specA);
        handled(row("spec-A", 3L), row("spec-B", 3L));
        assertSame(specA, dispatch.selectOrValidateSpecialist("svc-001", null, D, T));
    }

    @Test
    @DisplayName("UTCID09 [A] Tự phân bổ: mọi chuyên viên trong ca đều đang phục vụ → QUEUE_010")
    void utcid09_tatCaDangBan() {
        inShift(specA, specB);
        serving(row("spec-A", 1L), row("spec-B", 1L));
        assertNotAvailable(() -> dispatch.selectOrValidateSpecialist("svc-001", null, D, T));
    }

    @Test
    @DisplayName("UTCID10 [A] Tự phân bổ: không có chuyên viên nào trong ca → QUEUE_010")
    void utcid10_khongCoAiTrongCa() {
        inShift();
        assertNotAvailable(() -> dispatch.selectOrValidateSpecialist("svc-001", null, D, T));
    }

    @Test
    @DisplayName("UTCID11 [B] Dòng thống kê null / thiếu cột / giá trị null bị bỏ qua (coi như 0)")
    void utcid11_dongThongKeLoi() {
        inShift(specA);
        List<Object[]> rows = new ArrayList<>();
        rows.add(null);
        rows.add(new Object[]{"spec-A"});
        rows.add(new Object[]{"spec-A", null});
        when(ticketRepository.countServingTicketsGroupedByProvider(D)).thenReturn(rows);
        assertSame(specA, dispatch.selectOrValidateSpecialist("svc-001", "spec-A", D, T));
    }

    @Test
    @DisplayName("UTCID12 [B] Hòa số lượt, một chuyên viên không có mã nhân viên (null) → được xếp trước")
    void utcid12_maNhanVienNull() {
        TenantStaff noCode = TenantStaff.builder().id("spec-X").fullName("BS. Không Mã").role(StaffRole.SPECIALIST).build();
        inShift(specA, noCode);
        assertSame(noCode, dispatch.selectOrValidateSpecialist("svc-001", null, D, T));
    }

    @Test
    @DisplayName("UTCID13 [N] Không chỉ định (null), 3 chuyên viên: A bận, B 4 lượt, C 1 lượt → chọn C")
    void utcid13_baChuyenVien() {
        inShift(specA, specB, specC);
        serving(row("spec-A", 1L));
        handled(row("spec-A", 0L), row("spec-B", 4L), row("spec-C", 1L));
        assertSame(specC, dispatch.selectOrValidateSpecialist("svc-001", null, D, T));
    }

    @Test
    @DisplayName("UTCID14 [B] Thống kê đang phục vụ trả về null → coi như mọi người rảnh")
    void utcid14_thongKeNull() {
        inShift(specA);
        when(ticketRepository.countServingTicketsGroupedByProvider(D)).thenReturn(null);
        when(ticketRepository.countHandledTicketsGroupedByProvider(D)).thenReturn(null);
        assertSame(specA, dispatch.selectOrValidateSpecialist("svc-001", null, D, T));
    }
}
