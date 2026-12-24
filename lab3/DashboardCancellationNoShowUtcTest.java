package com.nextturn.lab3;

import com.nextturn.dto.dashboard.CancellationNoShowAnalyticsResponse;
import com.nextturn.dto.dashboard.CancellationNoShowAnalyticsResponse.ServiceOutcomeBreakdown;
import com.nextturn.entity.TenantAppointment;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
import com.nextturn.enums.AppointmentStatus;
import com.nextturn.enums.DashboardDatePreset;
import com.nextturn.enums.TicketCustomerType;
import com.nextturn.enums.TicketStatus;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.dashboard.DashboardErrorCode;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.repository.appointment.TenantAppointmentRepository;
import com.nextturn.repository.feedback.TenantFeedbackRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.dashboard.impl.TenantDashboardServiceImpl;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * U55 – Thống kê tỷ lệ hủy lịch và khách vắng mặt theo bộ lọc thời gian / dịch vụ / nhân viên (REQ-DASHBOARD-02).
 * Mã được kiểm thử: com.nextturn.service.dashboard.impl.TenantDashboardServiceImpl#getCancellationAndNoShowAnalytics
 * (kèm DashboardSupport.resolveDateRange, matchesTicketFilters) (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F11 Dashboard, bảng U55.
 */
@DisplayName("U55 - TenantDashboardServiceImpl.getCancellationAndNoShowAnalytics(preset, fromDate, toDate, serviceId, staffId)")
class DashboardCancellationNoShowUtcTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    /** Thứ Năm 10/12/2026 – "hôm nay" của đồng hồ giả lập. */
    private static final LocalDate D = LocalDate.of(2026, 12, 10);

    private TenantQueueTicketRepository ticketRepository;
    private TenantAppointmentRepository appointmentRepository;
    private TenantFeedbackRepository feedbackRepository;
    private TenantService kham;
    private TenantService xetNghiem;
    private TenantStaff bsHong;
    private TenantStaff quay01;

    @BeforeEach
    void setUp() {
        ticketRepository = mock(TenantQueueTicketRepository.class);
        appointmentRepository = mock(TenantAppointmentRepository.class);
        feedbackRepository = mock(TenantFeedbackRepository.class);
        when(ticketRepository.findByWorkDateBetweenWithDetails(any(), any())).thenReturn(List.of());
        when(appointmentRepository.findBySlotWorkDateBetweenWithDetails(any(), any())).thenReturn(List.of());
        TenantContextHolder.setTenantCode("pk-alpha");
        kham = TenantService.builder().id("svc-kham").serviceCode("KTQ").serviceName("Khám tổng quát").standardDuration(15).build();
        xetNghiem = TenantService.builder().id("svc-xn").serviceCode("XN").serviceName("Xét nghiệm máu").standardDuration(10).build();
        bsHong = TenantStaff.builder().id("staff-hong").staffCode("BS-01").fullName("Nguyễn Thị Hồng").build();
        quay01 = TenantStaff.builder().id("staff-quay01").staffCode("NV-01").fullName("Nhân viên Quầy 01").build();
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    private TenantDashboardServiceImpl serviceAt(LocalDate today) {
        Clock clock = Clock.fixed(ZonedDateTime.of(today.atTime(9, 0), ZONE).toInstant(), ZONE);
        return new TenantDashboardServiceImpl(ticketRepository, appointmentRepository, feedbackRepository,
                null, null, null, clock);
    }

    private TenantQueueTicket ticket(TenantService s, TicketStatus st, TicketCustomerType type, int hour) {
        return TenantQueueTicket.builder().id(UUID.randomUUID().toString()).service(s).workDate(D)
                .status(st).customerType(type).issuedAt(D.atTime(hour, 5)).build();
    }

    private TenantAppointment appt(TenantService s, AppointmentStatus st) {
        return TenantAppointment.builder().id(UUID.randomUUID().toString()).service(s).status(st).build();
    }

    private void stub(LocalDate from, LocalDate to, List<TenantQueueTicket> tickets, List<TenantAppointment> appts) {
        when(ticketRepository.findByWorkDateBetweenWithDetails(from, to)).thenReturn(tickets);
        when(appointmentRepository.findBySlotWorkDateBetweenWithDetails(from, to)).thenReturn(appts);
    }

    /** Bộ dữ liệu chuẩn: 10 vé Khám tổng quát (6 COMPLETED, 2 NO_SHOW, 2 WAITING; 7 hẹn trước, 3 vãng lai), 8 lịch hẹn (2 hủy). */
    private void stubStandard(LocalDate from, LocalDate to) {
        List<TenantQueueTicket> t = new ArrayList<>();
        for (int i = 0; i < 6; i++) t.add(ticket(kham, TicketStatus.COMPLETED, i < 4 ? TicketCustomerType.APPOINTMENT : TicketCustomerType.WALK_IN, 8));
        t.add(ticket(kham, TicketStatus.NO_SHOW, TicketCustomerType.APPOINTMENT, 9));
        t.add(ticket(kham, TicketStatus.NO_SHOW, TicketCustomerType.APPOINTMENT, 9));
        t.add(ticket(kham, TicketStatus.WAITING, TicketCustomerType.APPOINTMENT, 10));
        t.add(ticket(kham, TicketStatus.WAITING, TicketCustomerType.WALK_IN, 10));
        List<TenantAppointment> a = new ArrayList<>();
        for (int i = 0; i < 6; i++) a.add(appt(kham, AppointmentStatus.CONFIRMED));
        a.add(appt(kham, AppointmentStatus.CANCELLED));
        a.add(appt(kham, AppointmentStatus.CANCELLED));
        stub(from, to, t, a);
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    @Test
    @DisplayName("UTCID01 [N] Preset TODAY → kỳ 10/12–10/12; tỷ lệ vắng mặt 20%, hủy 25%, hẹn trước 70% / vãng lai 30%")
    void utcid01_presetTodayKy10121012TyLeVangMat() {
        stubStandard(D, D);
        CancellationNoShowAnalyticsResponse r = serviceAt(D).getCancellationAndNoShowAnalytics(DashboardDatePreset.TODAY, null, null, null, null);
        assertEquals(D, r.getFromDate());
        assertEquals(D, r.getToDate());
        assertEquals(10, r.getTotalTickets());
        assertEquals(6, r.getCompletedTickets());
        assertEquals(2, r.getNoShowTickets());
        assertEquals(20.0, r.getNoShowRate());
        assertEquals(8, r.getTotalAppointments());
        assertEquals(2, r.getCancelledAppointments());
        assertEquals(25.0, r.getCancellationRate());
        assertEquals(7, r.getAppointmentTickets());
        assertEquals(3, r.getWalkInTickets());
        assertEquals(70.0, r.getAppointmentShareRate());
        assertEquals(30.0, r.getWalkInShareRate());
        assertEquals(3, r.getHourlyBreakdown().size());
        assertEquals(8, r.getHourlyBreakdown().get(0).getHourSlot());
        assertEquals(2, r.getHourlyBreakdown().get(1).getNoShowTickets());
    }

    @Test
    @DisplayName("UTCID02 [N] Preset LAST_7_DAYS → kỳ 04/12–10/12 (gồm hôm nay)")
    void utcid02_presetLast7DaysKy04121012() {
        stubStandard(D.minusDays(6), D);
        CancellationNoShowAnalyticsResponse r = serviceAt(D).getCancellationAndNoShowAnalytics(DashboardDatePreset.LAST_7_DAYS, null, null, null, null);
        assertEquals(LocalDate.of(2026, 12, 4), r.getFromDate());
        assertEquals(D, r.getToDate());
        assertEquals(10, r.getTotalTickets());
    }

    @Test
    @DisplayName("UTCID03 [N] Preset THIS_MONTH → kỳ 01/12–10/12")
    void utcid03_presetThisMonthKy01121012() {
        stubStandard(LocalDate.of(2026, 12, 1), D);
        CancellationNoShowAnalyticsResponse r = serviceAt(D).getCancellationAndNoShowAnalytics(DashboardDatePreset.THIS_MONTH, null, null, null, null);
        assertEquals(LocalDate.of(2026, 12, 1), r.getFromDate());
        assertEquals(D, r.getToDate());
        assertEquals(20.0, r.getNoShowRate());
    }

    @Test
    @DisplayName("UTCID04 [B] Preset THIS_MONTH đúng ngày mùng 1 → kỳ chỉ gồm 01/12")
    void utcid04_presetThisMonthDungNgayMung1() {
        LocalDate first = LocalDate.of(2026, 12, 1);
        CancellationNoShowAnalyticsResponse r = serviceAt(first).getCancellationAndNoShowAnalytics(DashboardDatePreset.THIS_MONTH, null, null, null, null);
        assertEquals(first, r.getFromDate());
        assertEquals(first, r.getToDate());
        verify(ticketRepository).findByWorkDateBetweenWithDetails(first, first);
    }

    @Test
    @DisplayName("UTCID05 [N] Preset LAST_30_DAYS → kỳ 11/11–10/12")
    void utcid05_presetLast30DaysKy11111012() {
        CancellationNoShowAnalyticsResponse r = serviceAt(D).getCancellationAndNoShowAnalytics(DashboardDatePreset.LAST_30_DAYS, null, null, null, null);
        assertEquals(LocalDate.of(2026, 11, 11), r.getFromDate());
        assertEquals(D, r.getToDate());
        verify(ticketRepository).findByWorkDateBetweenWithDetails(LocalDate.of(2026, 11, 11), D);
    }

    @Test
    @DisplayName("UTCID06 [N] Preset CUSTOM 01/11–30/11 → dùng đúng khoảng ngày tùy chọn")
    void utcid06_presetCustom01113011DungDungKhoang() {
        LocalDate from = LocalDate.of(2026, 11, 1);
        LocalDate to = LocalDate.of(2026, 11, 30);
        stubStandard(from, to);
        CancellationNoShowAnalyticsResponse r = serviceAt(D).getCancellationAndNoShowAnalytics(DashboardDatePreset.CUSTOM, from, to, null, null);
        assertEquals(from, r.getFromDate());
        assertEquals(to, r.getToDate());
        assertEquals(10, r.getTotalTickets());
    }

    @Test
    @DisplayName("UTCID07 [B] Preset CUSTOM fromDate = toDate (khoảng 1 ngày) → hợp lệ")
    void utcid07_presetCustomFromdateTodateKhoang1() {
        LocalDate day = LocalDate.of(2026, 11, 20);
        CancellationNoShowAnalyticsResponse r = serviceAt(D).getCancellationAndNoShowAnalytics(DashboardDatePreset.CUSTOM, day, day, null, null);
        assertEquals(day, r.getFromDate());
        assertEquals(day, r.getToDate());
    }

    @Test
    @DisplayName("UTCID08 [A] Preset CUSTOM chỉ có fromDate → toDate lấy bằng fromDate")
    void utcid08_presetCustomChiCoFromdateTodate() {
        LocalDate day = LocalDate.of(2026, 11, 20);
        CancellationNoShowAnalyticsResponse r = serviceAt(D).getCancellationAndNoShowAnalytics(DashboardDatePreset.CUSTOM, day, null, null, null);
        assertEquals(day, r.getFromDate());
        assertEquals(day, r.getToDate());
    }

    @Test
    @DisplayName("UTCID09 [A] Preset CUSTOM không có ngày nào → mặc định hôm nay")
    void utcid09_presetCustomKhongCoNgayNao() {
        CancellationNoShowAnalyticsResponse r = serviceAt(D).getCancellationAndNoShowAnalytics(DashboardDatePreset.CUSTOM, null, null, null, null);
        assertEquals(D, r.getFromDate());
        assertEquals(D, r.getToDate());
    }

    @Test
    @DisplayName("UTCID10 [A] Preset CUSTOM fromDate 30/11 > toDate 01/11 → DASH_001, không truy vấn dữ liệu")
    void utcid10_presetCustomFromdate3011Todate0111() {
        BaseException ex = assertError(DashboardErrorCode.INVALID_DATE_RANGE, () -> serviceAt(D).getCancellationAndNoShowAnalytics(
                DashboardDatePreset.CUSTOM, LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 1), null, null));
        assertEquals("Khoảng ngày thống kê không hợp lệ (ngày bắt đầu phải nhỏ hơn hoặc bằng ngày kết thúc).", ex.getMessage());
        verifyNoInteractions(ticketRepository, appointmentRepository);
    }

    @Test
    @DisplayName("UTCID11 [N] Không truyền preset và ngày → mặc định TODAY")
    void utcid11_khongTruyenPresetVaNgayMacDinh() {
        stubStandard(D, D);
        CancellationNoShowAnalyticsResponse r = serviceAt(D).getCancellationAndNoShowAnalytics(null, null, null, null, null);
        assertEquals(D, r.getFromDate());
        assertEquals(D, r.getToDate());
        assertEquals(10, r.getTotalTickets());
    }

    @Test
    @DisplayName("UTCID12 [N] Không truyền preset nhưng có fromDate/toDate → hiểu là CUSTOM")
    void utcid12_khongTruyenPresetNhungCoFromdatetodate() {
        LocalDate from = LocalDate.of(2026, 11, 1);
        LocalDate to = LocalDate.of(2026, 11, 7);
        CancellationNoShowAnalyticsResponse r = serviceAt(D).getCancellationAndNoShowAnalytics(null, from, to, null, null);
        assertEquals(from, r.getFromDate());
        assertEquals(to, r.getToDate());
    }

    @Test
    @DisplayName("UTCID13 [A] Không truyền preset, chỉ có toDate → kỳ 1 ngày bằng toDate")
    void utcid13_khongTruyenPresetChiCoTodate() {
        LocalDate to = LocalDate.of(2026, 11, 7);
        CancellationNoShowAnalyticsResponse r = serviceAt(D).getCancellationAndNoShowAnalytics(null, null, to, null, null);
        assertEquals(to, r.getFromDate());
        assertEquals(to, r.getToDate());
    }

    @Test
    @DisplayName("UTCID14 [N] Lọc serviceId \"  svc-xn  \" (có khoảng trắng) → chỉ tính vé và lịch hẹn Xét nghiệm máu")
    void utcid14_locServiceidSvcxnCoKhoangTrang() {
        stub(D, D,
                List.of(ticket(kham, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN, 8),
                        ticket(xetNghiem, TicketStatus.NO_SHOW, TicketCustomerType.APPOINTMENT, 8),
                        ticket(xetNghiem, TicketStatus.COMPLETED, TicketCustomerType.APPOINTMENT, 9)),
                List.of(appt(kham, AppointmentStatus.CANCELLED), appt(xetNghiem, AppointmentStatus.CONFIRMED)));
        CancellationNoShowAnalyticsResponse r = serviceAt(D).getCancellationAndNoShowAnalytics(DashboardDatePreset.TODAY, null, null, "  svc-xn  ", null);
        assertEquals("svc-xn", r.getServiceId());
        assertEquals(2, r.getTotalTickets());
        assertEquals(50.0, r.getNoShowRate());
        assertEquals(1, r.getTotalAppointments());
        assertEquals(0.0, r.getCancellationRate());
        assertEquals(1, r.getServiceBreakdown().size());
        assertEquals("XN", r.getServiceBreakdown().get(0).getServiceCode());
    }

    @Test
    @DisplayName("UTCID15 [N] Lọc staffId → khớp vé do nhân viên phục vụ (provider) hoặc gọi số (counterStaff)")
    void utcid15_locStaffidKhopVeDoNhanVien() {
        TenantQueueTicket byProvider = ticket(kham, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN, 8);
        byProvider.setProvider(bsHong);
        TenantQueueTicket byCounter = ticket(kham, TicketStatus.NO_SHOW, TicketCustomerType.WALK_IN, 8);
        byCounter.setCounterStaff(bsHong);
        TenantQueueTicket other = ticket(kham, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN, 8);
        other.setProvider(quay01);
        TenantQueueTicket unassigned = ticket(kham, TicketStatus.WAITING, TicketCustomerType.WALK_IN, 8);
        stub(D, D, List.of(byProvider, byCounter, other, unassigned), List.of());
        CancellationNoShowAnalyticsResponse r = serviceAt(D).getCancellationAndNoShowAnalytics(DashboardDatePreset.TODAY, null, null, null, "staff-hong");
        assertEquals("staff-hong", r.getStaffId());
        assertEquals(2, r.getTotalTickets());
        assertEquals(1, r.getNoShowTickets());
        assertEquals(50.0, r.getNoShowRate());
    }

    @Test
    @DisplayName("UTCID16 [B] Kỳ không có dữ liệu → tỷ lệ 0%, danh sách theo giờ / dịch vụ rỗng")
    void utcid16_kyKhongCoDuLieuTyLe0() {
        CancellationNoShowAnalyticsResponse r = serviceAt(D).getCancellationAndNoShowAnalytics(DashboardDatePreset.TODAY, null, null, null, null);
        assertEquals(0, r.getTotalTickets());
        assertEquals(0.0, r.getNoShowRate());
        assertEquals(0.0, r.getCancellationRate());
        assertEquals(0.0, r.getAppointmentShareRate());
        assertTrue(r.getHourlyBreakdown().isEmpty());
        assertTrue(r.getServiceBreakdown().isEmpty());
    }

    @Test
    @DisplayName("UTCID17 [N] Bảng theo dịch vụ sắp xếp giảm dần theo số vé, tỷ lệ tính riêng từng dịch vụ")
    void utcid17_bangTheoDichVuSapXepGiamDan() {
        stub(D, D,
                List.of(ticket(kham, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN, 8),
                        ticket(xetNghiem, TicketStatus.NO_SHOW, TicketCustomerType.WALK_IN, 8),
                        ticket(xetNghiem, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN, 8),
                        ticket(xetNghiem, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN, 8),
                        ticket(xetNghiem, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN, 8)),
                List.of(appt(kham, AppointmentStatus.CANCELLED), appt(kham, AppointmentStatus.CONFIRMED)));
        List<ServiceOutcomeBreakdown> rows = serviceAt(D)
                .getCancellationAndNoShowAnalytics(DashboardDatePreset.TODAY, null, null, null, null).getServiceBreakdown();
        assertEquals(2, rows.size());
        assertEquals("svc-xn", rows.get(0).getServiceId());
        assertEquals(4, rows.get(0).getTotalTickets());
        assertEquals(25.0, rows.get(0).getNoShowRate());
        assertEquals("svc-kham", rows.get(1).getServiceId());
        assertEquals(2, rows.get(1).getTotalAppointments());
        assertEquals(50.0, rows.get(1).getCancellationRate());
    }
}
