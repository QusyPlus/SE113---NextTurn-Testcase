package com.nextturn.lab3;

import com.nextturn.dto.dashboard.ServicePerformanceAnalyticsResponse;
import com.nextturn.dto.dashboard.ServicePerformanceAnalyticsResponse.CounterOvertimeAlert;
import com.nextturn.dto.dashboard.ServicePerformanceAnalyticsResponse.ServiceVarianceRow;
import com.nextturn.dto.dashboard.ServicePerformanceAnalyticsResponse.StaffLeaderboardRow;
import com.nextturn.entity.TenantFeedback;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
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
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * U56 – Thống kê thời gian phục vụ trung bình, độ lệch so với T_standard, bảng xếp hạng nhân sự và
 * cảnh báo quầy vượt 150% định mức 3 lượt liên tiếp (REQ-DASHBOARD-03).
 * Mã được kiểm thử: com.nextturn.service.dashboard.impl.TenantDashboardServiceImpl#getServicePerformanceAnalytics
 * (kèm detectThreeConsecutiveOvertimeAlerts, buildStaffLeaderboard) (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F11 Dashboard, bảng U56.
 */
@DisplayName("U56 - TenantDashboardServiceImpl.getServicePerformanceAnalytics(preset, fromDate, toDate, serviceId, staffId)")
class DashboardServicePerformanceUtcTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final LocalDate D = LocalDate.of(2026, 12, 10);

    private TenantQueueTicketRepository ticketRepository;
    private TenantAppointmentRepository appointmentRepository;
    private TenantFeedbackRepository feedbackRepository;
    private TenantDashboardServiceImpl service;
    /** Khám tổng quát: T_standard = 10 phút → ngưỡng 150% = 15 phút = 900 giây. */
    private TenantService kham;
    private TenantStaff bsHong;
    private TenantStaff bsNam;
    private TenantStaff bsLan;
    private int seq;

    @BeforeEach
    void setUp() {
        ticketRepository = mock(TenantQueueTicketRepository.class);
        appointmentRepository = mock(TenantAppointmentRepository.class);
        feedbackRepository = mock(TenantFeedbackRepository.class);
        when(ticketRepository.findByWorkDateBetweenWithDetails(any(), any())).thenReturn(List.of());
        when(feedbackRepository.findAllForSummary(any(), any(), any(), any(), any(), any())).thenReturn(List.of());
        Clock clock = Clock.fixed(ZonedDateTime.of(D.atTime(17, 0), ZONE).toInstant(), ZONE);
        service = new TenantDashboardServiceImpl(ticketRepository, appointmentRepository, feedbackRepository,
                null, null, null, clock);
        TenantContextHolder.setTenantCode("pk-alpha");
        kham = TenantService.builder().id("svc-kham").serviceCode("KTQ").serviceName("Khám tổng quát").standardDuration(10).build();
        bsHong = TenantStaff.builder().id("staff-hong").staffCode("BS-01").fullName("Nguyễn Thị Hồng").build();
        bsNam = TenantStaff.builder().id("staff-nam").staffCode("BS-02").fullName("Trần Văn Nam").build();
        bsLan = TenantStaff.builder().id("staff-lan").staffCode("BS-03").fullName("Lê Thị Lan").build();
        seq = 0;
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    /** Vé COMPLETED tại quầy counter, do provider phục vụ trong serveSeconds giây, hoàn tất lúc 8h + seq phút. */
    private TenantQueueTicket done(TenantService s, String counter, TenantStaff provider, int serveSeconds) {
        seq++;
        LocalDateTime served = D.atTime(8, 0).plusMinutes(seq * 30L);
        return TenantQueueTicket.builder().id(UUID.randomUUID().toString()).ticketCode(String.format("A-%03d", seq))
                .service(s).workDate(D).status(TicketStatus.COMPLETED).customerType(TicketCustomerType.WALK_IN)
                .counterLabel(counter).provider(provider).issuedAt(served.minusMinutes(5))
                .servedAt(served).completedAt(served.plusSeconds(serveSeconds)).actualDuration(serveSeconds).build();
    }

    private TenantFeedback fb(TenantStaff provider, int score) {
        return TenantFeedback.builder().id(UUID.randomUUID().toString()).service(kham).provider(provider)
                .ratingScore(score).createdAt(D.atTime(12, 0)).build();
    }

    private void stub(List<TenantQueueTicket> tickets) {
        when(ticketRepository.findByWorkDateBetweenWithDetails(D, D)).thenReturn(tickets);
    }

    private ServicePerformanceAnalyticsResponse today() {
        return service.getServicePerformanceAnalytics(DashboardDatePreset.TODAY, null, null, null, null);
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    @Test
    @DisplayName("UTCID01 [A] Khoảng ngày CUSTOM 10/12 → 01/12 (đảo ngược) → DASH_001")
    void utcid01_khoangNgayCustom1012Den0112Dao() {
        assertError(DashboardErrorCode.INVALID_DATE_RANGE, () -> service.getServicePerformanceAnalytics(
                DashboardDatePreset.CUSTOM, D, LocalDate.of(2026, 12, 1), null, null));
        verifyNoInteractions(ticketRepository, feedbackRepository);
    }

    @Test
    @DisplayName("UTCID02 [B] Chưa có vé hoàn tất → tổng 0, trung bình 0, không có cảnh báo")
    void utcid02_chuaCoVeHoanTatTong0Trung() {
        ServicePerformanceAnalyticsResponse r = today();
        assertEquals(0, r.getTotalCompletedServed());
        assertEquals(0, r.getOverallAvgServeMinutes());
        assertTrue(r.getServiceVariances().isEmpty());
        assertTrue(r.getStaffLeaderboard().isEmpty());
        assertTrue(r.getCounterOvertimeAlerts().isEmpty());
    }

    @Test
    @DisplayName("UTCID03 [N] Quầy 01 phục vụ 8, 10, 12 phút → trung bình 10 phút, lệch 0 so với chuẩn, không cảnh báo")
    void utcid03_quay01PhucVu81012Phut() {
        stub(List.of(done(kham, "Quầy 01", bsHong, 480), done(kham, "Quầy 01", bsHong, 600), done(kham, "Quầy 01", bsHong, 720)));
        ServicePerformanceAnalyticsResponse r = today();
        assertEquals(3, r.getTotalCompletedServed());
        assertEquals(10, r.getOverallAvgServeMinutes());
        ServiceVarianceRow v = r.getServiceVariances().get(0);
        assertEquals(10, v.getStandardDurationMinutes());
        assertEquals(10, v.getActualAvgServeMinutes());
        assertEquals(0, v.getVarianceMinutes());
        assertEquals(0, v.getOvertimeCount());
        assertTrue(r.getCounterOvertimeAlerts().isEmpty());
    }

    @Test
    @DisplayName("UTCID04 [N] Quầy 01 có 3 lượt liên tiếp gần nhất 16, 17, 20 phút (> 15 phút) → cảnh báo vàng")
    void utcid04_quay01Co3LuotLienTiepGan() {
        stub(List.of(done(kham, "Quầy 01", bsHong, 960), done(kham, "Quầy 01", bsHong, 1020), done(kham, "Quầy 01", bsHong, 1200)));
        List<CounterOvertimeAlert> alerts = today().getCounterOvertimeAlerts();
        assertEquals(1, alerts.size());
        CounterOvertimeAlert a = alerts.get(0);
        assertEquals("counter:Quầy 01", a.getCounterKey());
        assertEquals("Quầy 01", a.getCounterLabel());
        assertEquals(3, a.getConsecutiveOvertimeCount());
        assertEquals(10, a.getStandardDurationMinutes());
        assertEquals(15, a.getThresholdMinutes());
        assertEquals("A-003", a.getLastTicketCode());
        assertEquals(20, a.getLastActualMinutes());
        assertEquals("YELLOW", a.getSeverity());
        assertEquals("staff-hong", a.getProviderId());
    }

    @Test
    @DisplayName("UTCID05 [B] 3 lượt liên tiếp đúng 15 phút (= 150% T_standard) → chưa vượt, không cảnh báo")
    void utcid05_3LuotLienTiepDung15Phut() {
        stub(List.of(done(kham, "Quầy 01", bsHong, 900), done(kham, "Quầy 01", bsHong, 900), done(kham, "Quầy 01", bsHong, 900)));
        assertTrue(today().getCounterOvertimeAlerts().isEmpty());
    }

    @Test
    @DisplayName("UTCID06 [B] 3 lượt liên tiếp 15 phút 1 giây → vượt ngưỡng, có cảnh báo")
    void utcid06_3LuotLienTiep15Phut1Giay() {
        stub(List.of(done(kham, "Quầy 01", bsHong, 901), done(kham, "Quầy 01", bsHong, 901), done(kham, "Quầy 01", bsHong, 901)));
        List<CounterOvertimeAlert> alerts = today().getCounterOvertimeAlerts();
        assertEquals(1, alerts.size());
        assertEquals(3, alerts.get(0).getConsecutiveOvertimeCount());
    }

    @Test
    @DisplayName("UTCID07 [B] Chỉ 2 lượt vượt ngưỡng liên tiếp → không cảnh báo")
    void utcid07_chi2LuotVuotNguongLienTiep() {
        stub(List.of(done(kham, "Quầy 01", bsHong, 1200), done(kham, "Quầy 01", bsHong, 1200)));
        assertTrue(today().getCounterOvertimeAlerts().isEmpty());
    }

    @Test
    @DisplayName("UTCID08 [A] 3 lượt vượt cũ nhưng lượt mới nhất đúng định mức → chuỗi bị ngắt, không cảnh báo")
    void utcid08_3LuotVuotCuNhungLuotMoi() {
        stub(List.of(done(kham, "Quầy 01", bsHong, 1200), done(kham, "Quầy 01", bsHong, 1200),
                done(kham, "Quầy 01", bsHong, 1200), done(kham, "Quầy 01", bsHong, 600)));
        assertTrue(today().getCounterOvertimeAlerts().isEmpty());
    }

    @Test
    @DisplayName("UTCID09 [N] Hai quầy: Quầy 01 có 4 lượt vượt liên tiếp, Quầy 02 bình thường → 1 cảnh báo cho Quầy 01")
    void utcid09_haiQuayQuay01Co4LuotVuot() {
        List<TenantQueueTicket> list = new ArrayList<>();
        for (int i = 0; i < 4; i++) list.add(done(kham, "Quầy 01", bsHong, 1000));
        for (int i = 0; i < 3; i++) list.add(done(kham, "Quầy 02", bsNam, 500));
        stub(list);
        List<CounterOvertimeAlert> alerts = today().getCounterOvertimeAlerts();
        assertEquals(1, alerts.size());
        assertEquals("Quầy 01", alerts.get(0).getCounterLabel());
        assertEquals(4, alerts.get(0).getConsecutiveOvertimeCount());
    }

    @Test
    @DisplayName("UTCID10 [A] Vé hoàn tất thiếu cả servedAt lẫn actualDuration → bỏ qua khi xét cảnh báo")
    void utcid10_veHoanTatThieuCaServedatLan() {
        List<TenantQueueTicket> list = new ArrayList<>();
        for (int i = 0; i < 2; i++) list.add(done(kham, "Quầy 01", bsHong, 1200));
        TenantQueueTicket noTiming = done(kham, "Quầy 01", bsHong, 1200);
        noTiming.setServedAt(null);
        noTiming.setActualDuration(null);
        list.add(noTiming);
        stub(list);
        assertTrue(today().getCounterOvertimeAlerts().isEmpty());
    }

    @Test
    @DisplayName("UTCID11 [A] Vé không có nhãn quầy → nhóm theo nhân viên phục vụ; vé không quầy, không nhân viên → bỏ qua")
    void utcid11_veKhongCoNhanQuayNhomTheo() {
        List<TenantQueueTicket> list = new ArrayList<>();
        for (int i = 0; i < 3; i++) list.add(done(kham, null, bsLan, 1200));
        for (int i = 0; i < 3; i++) list.add(done(kham, "  ", null, 1200));
        stub(list);
        List<CounterOvertimeAlert> alerts = today().getCounterOvertimeAlerts();
        assertEquals(1, alerts.size());
        assertEquals("provider:staff-lan", alerts.get(0).getCounterKey());
        assertEquals("Lê Thị Lan", alerts.get(0).getProviderName());
    }

    @Test
    @DisplayName("UTCID12 [N] Bảng xếp hạng nhân sự: Hồng 5 lượt, Lan 3 lượt, Nam 2 lượt → thứ tự Hồng, Lan, Nam")
    void utcid12_bangXepHangNhanSuHong5Luot() {
        List<TenantQueueTicket> list = new ArrayList<>();
        for (int i = 0; i < 2; i++) list.add(done(kham, "Quầy 02", bsNam, 600));
        for (int i = 0; i < 5; i++) list.add(done(kham, "Quầy 01", bsHong, 600));
        for (int i = 0; i < 3; i++) list.add(done(kham, "Quầy 03", bsLan, 600));
        stub(list);
        List<StaffLeaderboardRow> rows = today().getStaffLeaderboard();
        assertEquals(3, rows.size());
        assertEquals(List.of("staff-hong", "staff-lan", "staff-nam"),
                rows.stream().map(StaffLeaderboardRow::getStaffId).toList(),
                "Bảng xếp hạng hiệu suất phải xếp nhân viên phục vụ nhiều lượt nhất lên đầu, nhưng thứ tự thực tế là "
                        + rows.stream().map(x -> x.getStaffName() + "(" + x.getServedCount() + ")").toList());
    }

    @Test
    @DisplayName("UTCID13 [B] Hai nhân viên cùng số lượt → người có tỷ lệ đánh giá tích cực cao hơn đứng trước")
    void utcid13_haiNhanVienCungSoLuotNguoi() {
        stub(List.of(done(kham, "Quầy 01", bsHong, 600), done(kham, "Quầy 01", bsHong, 600),
                done(kham, "Quầy 02", bsNam, 600), done(kham, "Quầy 02", bsNam, 600)));
        when(feedbackRepository.findAllForSummary(any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(fb(bsHong, 2), fb(bsHong, 5), fb(bsNam, 5), fb(bsNam, 4)));
        List<StaffLeaderboardRow> rows = today().getStaffLeaderboard();
        assertEquals("staff-nam", rows.get(0).getStaffId());
        assertEquals(100.0, rows.get(0).getPositiveFeedbackRate());
        assertEquals("staff-hong", rows.get(1).getStaffId());
        assertEquals(50.0, rows.get(1).getPositiveFeedbackRate());
    }

    @Test
    @DisplayName("UTCID14 [N] Tỷ lệ đánh giá tích cực (≥ 4 sao): 5, 4, 2 sao → 66,7%; trung bình phục vụ và số lượt vượt chuẩn")
    void utcid14_tyLeDanhGiaTichCuc4Sao() {
        stub(List.of(done(kham, "Quầy 01", bsHong, 600), done(kham, "Quầy 01", bsHong, 1200)));
        when(feedbackRepository.findAllForSummary(any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(fb(bsHong, 5), fb(bsHong, 4), fb(bsHong, 2)));
        StaffLeaderboardRow row = today().getStaffLeaderboard().get(0);
        assertEquals(2, row.getServedCount());
        assertEquals(15, row.getAvgServeMinutes());
        assertEquals(1, row.getOvertimeCount());
        assertEquals(3, row.getTotalFeedbackCount());
        assertEquals(2, row.getPositiveFeedbackCount());
        assertEquals(66.7, row.getPositiveFeedbackRate());
    }

    @Test
    @DisplayName("UTCID15 [A] Dịch vụ chưa cấu hình T_standard (null) → dùng mặc định 15 phút")
    void utcid15_dichVuChuaCauHinhTstandardNull() {
        TenantService noStd = TenantService.builder().id("svc-tv").serviceCode("TV").serviceName("Tư vấn").standardDuration(null).build();
        stub(List.of(done(noStd, "Quầy 05", bsLan, 1200), done(noStd, "Quầy 05", bsLan, 1500)));
        ServiceVarianceRow v = today().getServiceVariances().get(0);
        assertEquals(15, v.getStandardDurationMinutes());
        assertEquals(23, v.getActualAvgServeMinutes());
        assertEquals(8, v.getVarianceMinutes());
        assertEquals(1, v.getOvertimeCount());
        assertEquals(50.0, v.getOvertimeRate());
    }

    @Test
    @DisplayName("UTCID16 [N] Lọc staffId = staff-hong → chỉ tính vé của Hồng, truy vấn đánh giá theo providerId")
    void utcid16_locStaffidStaffhongChiTinhVe() {
        stub(List.of(done(kham, "Quầy 01", bsHong, 600), done(kham, "Quầy 02", bsNam, 1200)));
        ServicePerformanceAnalyticsResponse r = service.getServicePerformanceAnalytics(DashboardDatePreset.TODAY, null, null, null, "staff-hong");
        assertEquals("staff-hong", r.getStaffId());
        assertEquals(1, r.getTotalCompletedServed());
        assertEquals(10, r.getOverallAvgServeMinutes());
        verify(feedbackRepository).findAllForSummary(isNull(), isNull(), isNull(), eq("staff-hong"),
                eq(D.atStartOfDay()), eq(D.atTime(java.time.LocalTime.MAX)));
    }

    @Test
    @DisplayName("UTCID17 [N] Lượt cũ nhất đúng định mức, 3 lượt mới nhất đều 20 phút → chuỗi dừng ở lượt thường, vẫn cảnh báo 3 lượt")
    void utcid17_luotCuNhatDungDinhMuc3Luot() {
        stub(List.of(done(kham, "Quầy 01", bsHong, 600), done(kham, "Quầy 01", bsHong, 1200),
                done(kham, "Quầy 01", bsHong, 1200), done(kham, "Quầy 01", bsHong, 1200)));
        List<CounterOvertimeAlert> alerts = today().getCounterOvertimeAlerts();
        assertEquals(1, alerts.size());
        assertEquals(3, alerts.get(0).getConsecutiveOvertimeCount());
        assertEquals("A-004", alerts.get(0).getLastTicketCode());
    }
}
