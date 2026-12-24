package com.nextturn.lab3;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.nextturn.constant.ValkeyKeyConstant;
import com.nextturn.dto.dashboard.TenantDashboardOverviewResponse;
import com.nextturn.entity.TenantAppointment;
import com.nextturn.entity.TenantFeedback;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.enums.AppointmentStatus;
import com.nextturn.enums.TicketCustomerType;
import com.nextturn.enums.TicketStatus;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.tenant.TenantErrorCode;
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
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

/**
 * U54 – Tổng hợp thẻ chỉ số KPI vận hành trong ngày của cơ sở (cache Valkey, tỷ lệ vắng mặt / hủy, mức cảnh báo màu) (REQ-DASHBOARD-01).
 * Mã được kiểm thử: com.nextturn.service.dashboard.impl.TenantDashboardServiceImpl#getOverview (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F11 Dashboard, bảng U54.
 */
@DisplayName("U54 - TenantDashboardServiceImpl.getOverview()")
class DashboardOverviewUtcTest {

    private static final String TENANT = "pk-alpha";
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final LocalDate D = LocalDate.of(2026, 12, 10);
    private static final String KEY = ValkeyKeyConstant.dashboardOverviewKey(TENANT, D);

    private TenantQueueTicketRepository ticketRepository;
    private TenantAppointmentRepository appointmentRepository;
    private TenantFeedbackRepository feedbackRepository;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> ops;
    private TenantDashboardServiceImpl service;
    private TenantService svc;
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ticketRepository = mock(TenantQueueTicketRepository.class);
        appointmentRepository = mock(TenantAppointmentRepository.class);
        feedbackRepository = mock(TenantFeedbackRepository.class);
        redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        Clock clock = Clock.fixed(ZonedDateTime.of(D.atTime(9, 0), ZONE).toInstant(), ZONE);
        service = new TenantDashboardServiceImpl(ticketRepository, appointmentRepository, feedbackRepository,
                null, redis, null, clock);
        TenantContextHolder.setTenantCode(TENANT);
        svc = TenantService.builder().id("svc-kham").serviceCode("KTQ").serviceName("Khám tổng quát").standardDuration(15).build();
        stubDay(List.of(), List.of(), List.of());
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    private void stubDay(List<TenantQueueTicket> tickets, List<TenantAppointment> appts, List<TenantFeedback> fbs) {
        when(ticketRepository.findByWorkDateBetweenWithDetails(D, D)).thenReturn(tickets);
        when(appointmentRepository.findBySlotWorkDateBetweenWithDetails(D, D)).thenReturn(appts);
        when(feedbackRepository.findAllForSummary(any(), any(), any(), any(), any(), any())).thenReturn(fbs);
    }

    private TenantQueueTicket ticket(TicketStatus status, TicketCustomerType type) {
        return TenantQueueTicket.builder().id(UUID.randomUUID().toString()).service(svc).workDate(D)
                .status(status).customerType(type).issuedAt(D.atTime(8, 0)).build();
    }

    private TenantQueueTicket completed(Integer actualSeconds) {
        TenantQueueTicket t = ticket(TicketStatus.COMPLETED, TicketCustomerType.WALK_IN);
        t.setActualDuration(actualSeconds);
        return t;
    }

    /** n vé, trong đó noShow vé NO_SHOW, còn lại COMPLETED (không có dữ liệu thời gian). */
    private List<TenantQueueTicket> tickets(int n, int noShow) {
        List<TenantQueueTicket> list = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            list.add(ticket(i < noShow ? TicketStatus.NO_SHOW : TicketStatus.COMPLETED, TicketCustomerType.WALK_IN));
        }
        return list;
    }

    private TenantAppointment appt(AppointmentStatus status) {
        return TenantAppointment.builder().id(UUID.randomUUID().toString()).service(svc).status(status).build();
    }

    private TenantFeedback fb(Integer score) {
        return TenantFeedback.builder().id(UUID.randomUUID().toString()).service(svc).ratingScore(score)
                .createdAt(D.atTime(10, 0)).build();
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    @Test
    @DisplayName("UTCID01 [N] Cache Valkey còn hiệu lực → trả ngay dữ liệu tính sẵn, không truy vấn MySQL")
    void utcid01_cacheConHieuLucTraNgayDuLieuTinhSan() throws Exception {
        TenantDashboardOverviewResponse cached = TenantDashboardOverviewResponse.builder()
                .workDate(D).generatedAt(D.atTime(8, 59)).totalTickets(42).completedTickets(30)
                .noShowRate(4.8).noShowSeverity("GREEN").build();
        when(ops.get(KEY)).thenReturn(mapper.writeValueAsString(cached));

        TenantDashboardOverviewResponse r = service.getOverview();

        assertEquals(42, r.getTotalTickets());
        assertEquals(30, r.getCompletedTickets());
        assertEquals("GREEN", r.getNoShowSeverity());
        verifyNoInteractions(ticketRepository, appointmentRepository, feedbackRepository);
        verify(ops, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    @DisplayName("UTCID02 [A] Thiếu tenant context → TenantException TENANT_008")
    void utcid02_thieuTenantContextTenant008() {
        TenantContextHolder.clear();
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING, () -> service.getOverview());
        verifyNoInteractions(ticketRepository, appointmentRepository, feedbackRepository);
    }

    @Test
    @DisplayName("UTCID03 [B] Ngày chưa phát sinh dữ liệu → mọi chỉ số bằng 0, mức GREEN, ghi cache TTL 60 giây")
    void utcid03_ngayChuaPhatSinhDuLieuMoiChiSoBang0() {
        TenantDashboardOverviewResponse r = service.getOverview();

        assertEquals(D, r.getWorkDate());
        assertEquals(0, r.getTotalTickets());
        assertEquals(0, r.getCompletedTickets());
        assertEquals(0.0, r.getNoShowRate());
        assertEquals(0.0, r.getCancellationRate());
        assertEquals(0, r.getAvgServeMinutes());
        assertEquals(0.0, r.getAvgCsatRating());
        assertEquals("GREEN", r.getNoShowSeverity());
        verify(ops).set(eq(KEY), anyString(), eq(Duration.ofSeconds(60)));
    }

    @Test
    @DisplayName("UTCID04 [N] Ngày có 10 vé (6 hẹn trước, 4 vãng lai), 1 NO_SHOW, 4 lịch hẹn (1 hủy), 3 đánh giá")
    void utcid04_ngayCo10Ve6HenTruoc4VangLai() {
        List<TenantQueueTicket> list = new ArrayList<>();
        list.add(completed(600));
        list.add(completed(900));
        list.add(ticket(TicketStatus.COMPLETED, TicketCustomerType.WALK_IN));
        list.add(ticket(TicketStatus.COMPLETED, TicketCustomerType.APPOINTMENT));
        list.add(ticket(TicketStatus.COMPLETED, TicketCustomerType.APPOINTMENT));
        list.add(ticket(TicketStatus.WAITING, TicketCustomerType.APPOINTMENT));
        list.add(ticket(TicketStatus.WAITING, TicketCustomerType.APPOINTMENT));
        list.add(ticket(TicketStatus.SERVING, TicketCustomerType.APPOINTMENT));
        list.add(ticket(TicketStatus.CALLING, TicketCustomerType.WALK_IN));
        list.add(ticket(TicketStatus.NO_SHOW, TicketCustomerType.APPOINTMENT));
        stubDay(list,
                List.of(appt(AppointmentStatus.CONFIRMED), appt(AppointmentStatus.CHECKED_IN), appt(AppointmentStatus.CONFIRMED), appt(AppointmentStatus.CANCELLED)),
                List.of(fb(4), fb(5), fb(3)));

        TenantDashboardOverviewResponse r = service.getOverview();

        assertEquals(10, r.getTotalTickets());
        assertEquals(6, r.getAppointmentTickets());
        assertEquals(4, r.getWalkInTickets());
        assertEquals(5, r.getCompletedTickets());
        assertEquals(2, r.getWaitingTickets());
        assertEquals(1, r.getServingTickets());
        assertEquals(1, r.getNoShowTickets());
        assertEquals(10.0, r.getNoShowRate());
        assertEquals("YELLOW", r.getNoShowSeverity());
        assertEquals(4, r.getTotalAppointments());
        assertEquals(1, r.getCancelledAppointments());
        assertEquals(25.0, r.getCancellationRate());
        assertEquals(13, r.getAvgServeMinutes(), "Trung bình (10 + 15)/2 = 12,5 phút phải làm tròn thành 13");
        assertEquals(4.0, r.getAvgCsatRating());
        assertEquals(3, r.getTotalFeedbacksToday());
    }

    @Test
    @DisplayName("UTCID05 [B] Tỷ lệ vắng mặt đúng 5,0% (1/20) → mức YELLOW")
    void utcid05_tyLeVangMatDung50120MucYellow() {
        stubDay(tickets(20, 1), List.of(), List.of());
        TenantDashboardOverviewResponse r = service.getOverview();
        assertEquals(5.0, r.getNoShowRate());
        assertEquals("YELLOW", r.getNoShowSeverity());
    }

    @Test
    @DisplayName("UTCID06 [B] Tỷ lệ vắng mặt 4,8% (1/21) có đánh giá → mức GREEN")
    void utcid06_tyLeVangMat481210CoDanhGia() {
        stubDay(tickets(21, 1), List.of(), List.of(fb(5)));
        TenantDashboardOverviewResponse r = service.getOverview();
        assertEquals(4.8, r.getNoShowRate());
        assertEquals("GREEN", r.getNoShowSeverity());
        assertEquals(5.0, r.getAvgCsatRating());
    }

    @Test
    @DisplayName("UTCID07 [B] Tỷ lệ vắng mặt đúng 15,0% (3/20) → vẫn YELLOW (đỏ chỉ khi trên 15%)")
    void utcid07_tyLeVangMatDung1503VanYellow() {
        stubDay(tickets(20, 3), List.of(), List.of());
        TenantDashboardOverviewResponse r = service.getOverview();
        assertEquals(15.0, r.getNoShowRate());
        assertEquals("YELLOW", r.getNoShowSeverity());
    }

    @Test
    @DisplayName("UTCID08 [B] Tỷ lệ vắng mặt 15,1% (151/1000) có đánh giá → mức RED")
    void utcid08_tyLeVangMat1511511000MucRed() {
        stubDay(tickets(1000, 151), List.of(), List.of(fb(2)));
        TenantDashboardOverviewResponse r = service.getOverview();
        assertEquals(15.1, r.getNoShowRate());
        assertEquals("RED", r.getNoShowSeverity());
    }

    @Test
    @DisplayName("UTCID09 [A] Đánh giá thiếu điểm (null) bị bỏ qua khi tính CSAT trung bình")
    void utcid09_danhGiaThieuDiemNullBiBoQua() {
        stubDay(List.of(), List.of(), List.of(fb(5), fb(null), fb(3)));
        TenantDashboardOverviewResponse r = service.getOverview();
        assertEquals(4.0, r.getAvgCsatRating());
        assertEquals(3, r.getTotalFeedbacksToday());
    }

    @Test
    @DisplayName("UTCID10 [A] Thời gian phục vụ chỉ tính vé COMPLETED có dữ liệu thời gian (servedAt → completedAt)")
    void utcid10_thoiGianPhucVuChiTinhVeCompleted() {
        TenantQueueTicket timed = ticket(TicketStatus.COMPLETED, TicketCustomerType.WALK_IN);
        timed.setServedAt(D.atTime(8, 10));
        timed.setCompletedAt(D.atTime(8, 20));
        TenantQueueTicket noTiming = ticket(TicketStatus.COMPLETED, TicketCustomerType.WALK_IN);
        TenantQueueTicket serving = ticket(TicketStatus.SERVING, TicketCustomerType.WALK_IN);
        serving.setActualDuration(3600);
        stubDay(List.of(timed, noTiming, serving), List.of(), List.of());

        TenantDashboardOverviewResponse r = service.getOverview();

        assertEquals(10, r.getAvgServeMinutes(), "Vé thiếu dữ liệu thời gian hoặc chưa hoàn tất không được kéo lệch trung bình");
    }

    @Test
    @DisplayName("UTCID11 [B] Trung bình 90 giây (60 s và 120 s) → làm tròn thành 2 phút")
    void utcid11_trungBinh90Giay60SVa120S() {
        stubDay(List.of(completed(60), completed(120)), List.of(), List.of());
        assertEquals(2, service.getOverview().getAvgServeMinutes());
    }

    @Test
    @DisplayName("UTCID12 [B] Chưa có vé nhưng 2/2 lịch hẹn bị hủy → tỷ lệ hủy 100%, tỷ lệ vắng mặt 0% (không chia cho 0)")
    void utcid12_chuaCoVeNhung22LichHenBiHuy() {
        stubDay(List.of(), List.of(appt(AppointmentStatus.CANCELLED), appt(AppointmentStatus.CANCELLED)), List.of());
        TenantDashboardOverviewResponse r = service.getOverview();
        assertEquals(100.0, r.getCancellationRate());
        assertEquals(0.0, r.getNoShowRate());
        assertEquals("GREEN", r.getNoShowSeverity());
    }

    @Test
    @DisplayName("UTCID13 [A] Valkey lỗi khi đọc cache → vẫn tính trực tiếp từ MySQL")
    void utcid13_valkeyLoiKhiDocCacheVanTinhTrucTiep() {
        when(ops.get(KEY)).thenThrow(new RuntimeException("Valkey down"));
        stubDay(tickets(4, 1), List.of(), List.of());
        TenantDashboardOverviewResponse r = service.getOverview();
        assertEquals(4, r.getTotalTickets());
        assertEquals(25.0, r.getNoShowRate());
        assertEquals("RED", r.getNoShowSeverity());
    }

    @Test
    @DisplayName("UTCID14 [A] Valkey lỗi khi ghi cache → không ném lỗi, vẫn trả kết quả")
    void utcid14_valkeyLoiKhiGhiCacheKhongNemLoi() {
        doThrow(new RuntimeException("Valkey down")).when(ops).set(eq(KEY), anyString(), any(Duration.class));
        stubDay(tickets(2, 0), List.of(), List.of());
        TenantDashboardOverviewResponse r = assertDoesNotThrow(() -> service.getOverview());
        assertEquals(2, r.getTotalTickets());
        assertEquals(2, r.getCompletedTickets());
    }

    @Test
    @DisplayName("UTCID15 [N] Lịch hẹn NO_SHOW không bị tính là đã hủy (3 lịch: 1 CANCELLED, 1 NO_SHOW, 1 CONFIRMED)")
    void utcid15_lichHenNoShowKhongBiTinhLaDaHuy() {
        stubDay(List.of(), List.of(appt(AppointmentStatus.CANCELLED), appt(AppointmentStatus.NO_SHOW), appt(AppointmentStatus.CONFIRMED)),
                List.of(fb(4)));
        TenantDashboardOverviewResponse r = service.getOverview();
        assertEquals(3, r.getTotalAppointments());
        assertEquals(1, r.getCancelledAppointments());
        assertEquals(33.3, r.getCancellationRate());
    }
}
