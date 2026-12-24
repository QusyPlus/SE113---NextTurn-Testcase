package com.nextturn.lab3;

import com.nextturn.constant.ValkeyKeyConstant;
import com.nextturn.dto.feedback.FeedbackResponse;
import com.nextturn.dto.feedback.SubmitFeedbackRequest;
import com.nextturn.entity.TenantFeedback;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
import com.nextturn.enums.TicketStatus;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.feedback.FeedbackErrorCode;
import com.nextturn.exception.tenant.TenantErrorCode;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.repository.feedback.TenantFeedbackRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.dashboard.DashboardAnalyticsSyncService;
import com.nextturn.service.feedback.TenantFeedbackAnalyticsService;
import com.nextturn.service.feedback.impl.TenantFeedbackServiceImpl;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * U51 – Ghi nhận điểm hài lòng (1–5 sao), tiêu chí nhanh và nhận xét theo feedback_token một lần, hạn 24 giờ (REQ-FEEDBACK-01, REQ-FEEDBACK-02).
 * Mã được kiểm thử: com.nextturn.service.feedback.impl.TenantFeedbackServiceImpl#submitFeedback
 * (gồm requireNonBlankToken, resolvePendingCompletedTicket, sanitizeComment) (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F10 Đánh giá, bảng U51.
 */
@DisplayName("U51 - TenantFeedbackServiceImpl.submitFeedback(feedbackToken, request)")
class FeedbackSubmitUtcTest {

    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 11, 10, 0);
    private static final String TOKEN = "fb-token-0001";

    private TenantQueueTicketRepository ticketRepository;
    private TenantFeedbackRepository feedbackRepository;
    private TenantFeedbackAnalyticsService analyticsService;
    private DashboardAnalyticsSyncService dashboardSync;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> ops;
    private TenantFeedbackServiceImpl feedbackService;
    private TenantService svc;
    private TenantStaff provider;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ticketRepository = mock(TenantQueueTicketRepository.class);
        feedbackRepository = mock(TenantFeedbackRepository.class);
        analyticsService = mock(TenantFeedbackAnalyticsService.class);
        dashboardSync = mock(DashboardAnalyticsSyncService.class);
        redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(feedbackRepository.saveAndFlush(any(TenantFeedback.class))).thenAnswer(inv -> inv.getArgument(0));
        feedbackService = build(analyticsService);
        feedbackService.setDashboardAnalyticsSyncService(dashboardSync);
        svc = TenantService.builder().id("svc-001").serviceName("Khám tổng quát").build();
        provider = TenantStaff.builder().id("staff-002").fullName("BS. Nguyễn Chuyên Viên").build();
        TenantContextHolder.setTenantCode("pk-alpha");
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    private TenantFeedbackServiceImpl build(TenantFeedbackAnalyticsService analytics) {
        return new TenantFeedbackServiceImpl(ticketRepository, feedbackRepository, analytics, null, null, null, null,
                redis, null, null, Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE));
    }

    /** Vé A-001 tra được theo TOKEN với trạng thái và hạn token cho trước. */
    private TenantQueueTicket ticket(TicketStatus status, LocalDateTime expiresAt) {
        TenantQueueTicket t = TenantQueueTicket.builder().id("ticket-001").ticketCode("A-001").service(svc).provider(provider)
                .customerName("Nguyễn Thị Hồng").customerPhone("0901234567").status(status)
                .feedbackToken(TOKEN).feedbackTokenExpiresAt(expiresAt).completedAt(NOW.minusHours(1)).build();
        when(ticketRepository.findByFeedbackTokenWithDetails(TOKEN)).thenReturn(Optional.of(t));
        return t;
    }

    private TenantQueueTicket validTicket() {
        return ticket(TicketStatus.COMPLETED, NOW.plusHours(23));
    }

    private static SubmitFeedbackRequest req(Integer score, String comment) {
        return SubmitFeedbackRequest.builder().ratingScore(score).comment(comment).build();
    }

    private TenantFeedback saved() {
        ArgumentCaptor<TenantFeedback> c = ArgumentCaptor.forClass(TenantFeedback.class);
        verify(feedbackRepository).saveAndFlush(c.capture());
        return c.getValue();
    }

    private void assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        if (expected instanceof FeedbackErrorCode) {
            // Thông điệp hiển thị cho khách phải đúng như SRS (ví dụ "Phiên đánh giá ... đã hết hạn.")
            assertEquals(expected.message(), ex.getMessage());
        }
    }

    @Test
    @DisplayName("UTCID01 [N] Đánh giá 5 sao kèm tiêu chí và nhận xét hợp lệ")
    void utcid01_danhGia5SaoKemTieuChiVaNhanXet() {
        TenantQueueTicket t = validTicket();
        Map<String, Object> criteria = new LinkedHashMap<>();
        criteria.put("Thái độ phục vụ", 5);
        criteria.put("Thời gian chờ", 4);
        SubmitFeedbackRequest r = req(5, "Nhân viên tư vấn nhiệt tình.");
        r.setCriteriaRatings(criteria);
        FeedbackResponse resp = feedbackService.submitFeedback(TOKEN, r);
        TenantFeedback e = saved();
        assertSame(t, e.getTicket());
        assertSame(svc, e.getService());
        assertSame(provider, e.getProvider());
        assertEquals(5, e.getRatingScore());
        assertEquals("Nhân viên tư vấn nhiệt tình.", e.getComment());
        assertEquals(TOKEN, e.getFeedbackToken());
        assertTrue(e.getCriteriaRatings().contains("Thái độ phục vụ"));
        assertEquals("A-001", resp.getTicketCode());
        assertEquals(5, resp.getRatingScore());
        assertFalse(resp.getNegativeFlag());
        assertEquals(4, resp.getCriteriaRatings().get("Thời gian chờ"));
        verify(analyticsService).recordFeedbackMetrics("pk-alpha", e);
        verify(dashboardSync).onFeedbackSubmitted("pk-alpha", e);
    }

    @Test
    @DisplayName("UTCID02 [B] ratingScore = 1 (biên dưới hợp lệ), đánh dấu tiêu cực; không có đồng bộ Dashboard")
    void utcid02_ratingscore1BienDuoiHopLe() {
        feedbackService.setDashboardAnalyticsSyncService(null);
        validTicket();
        FeedbackResponse resp = feedbackService.submitFeedback(TOKEN, req(1, null));
        assertEquals(1, saved().getRatingScore());
        verify(analyticsService).recordFeedbackMetrics(eq("pk-alpha"), any(TenantFeedback.class));
        verifyNoInteractions(dashboardSync);
        assertTrue(resp.getNegativeFlag());
        assertNull(resp.getComment());
    }

    @Test
    @DisplayName("UTCID03 [B] ratingScore = 0")
    void utcid03_ratingscore0() {
        validTicket();
        assertError(FeedbackErrorCode.FEEDBACK_INVALID_INPUT, () -> feedbackService.submitFeedback(TOKEN, req(0, null)));
        verify(feedbackRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("UTCID04 [B] ratingScore = 6")
    void utcid04_ratingscore6() {
        validTicket();
        assertError(FeedbackErrorCode.FEEDBACK_INVALID_INPUT, () -> feedbackService.submitFeedback(TOKEN, req(6, null)));
        verify(feedbackRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("UTCID05 [A] ratingScore null (bỏ trống số sao)")
    void utcid05_ratingscoreNull() {
        assertError(FeedbackErrorCode.FEEDBACK_INVALID_INPUT, () -> feedbackService.submitFeedback(TOKEN, req(null, "Tốt")));
        verifyNoInteractions(feedbackRepository, ticketRepository);
    }

    @Test
    @DisplayName("UTCID06 [A] Request null")
    void utcid06_requestNull() {
        assertError(FeedbackErrorCode.FEEDBACK_INVALID_INPUT, () -> feedbackService.submitFeedback(TOKEN, null));
        verifyNoInteractions(feedbackRepository, ticketRepository);
    }

    @Test
    @DisplayName("UTCID07 [B] Token chuỗi rỗng")
    void utcid07_tokenChuoiRong() {
        assertError(FeedbackErrorCode.FEEDBACK_TOKEN_INVALID, () -> feedbackService.submitFeedback("", req(5, null)));
        verifyNoInteractions(feedbackRepository, ticketRepository);
    }

    @Test
    @DisplayName("UTCID08 [A] Token null")
    void utcid08_tokenNull() {
        assertError(FeedbackErrorCode.FEEDBACK_TOKEN_INVALID, () -> feedbackService.submitFeedback(null, req(5, null)));
        verifyNoInteractions(feedbackRepository, ticketRepository);
    }

    @Test
    @DisplayName("UTCID09 [A] Token đã dùng để gửi đánh giá trước đó")
    void utcid09_tokenDaDungDeGuiDanhGia() {
        validTicket();
        when(feedbackRepository.existsByFeedbackToken(TOKEN)).thenReturn(true);
        assertError(FeedbackErrorCode.FEEDBACK_ALREADY_SUBMITTED, () -> feedbackService.submitFeedback(TOKEN, req(5, null)));
        verify(feedbackRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("UTCID10 [A] Token không tồn tại")
    void utcid10_tokenKhongTonTai() {
        when(ticketRepository.findByFeedbackTokenWithDetails("khong-ton-tai")).thenReturn(Optional.empty());
        assertError(FeedbackErrorCode.FEEDBACK_TOKEN_INVALID, () -> feedbackService.submitFeedback("khong-ton-tai", req(5, null)));
        verify(feedbackRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("UTCID11 [A] Vé đã có đánh giá (mỗi vé chỉ 1 lần)")
    void utcid11_veDaCoDanhGia() {
        validTicket();
        when(feedbackRepository.existsByTicketId("ticket-001")).thenReturn(true);
        assertError(FeedbackErrorCode.FEEDBACK_ALREADY_SUBMITTED, () -> feedbackService.submitFeedback(TOKEN, req(4, null)));
        verify(feedbackRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("UTCID12 [A] Vé chưa hoàn tất (SERVING)")
    void utcid12_veChuaHoanTat() {
        ticket(TicketStatus.SERVING, NOW.plusHours(23));
        assertError(FeedbackErrorCode.FEEDBACK_TICKET_NOT_COMPLETED, () -> feedbackService.submitFeedback(TOKEN, req(4, null)));
        verify(feedbackRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("UTCID13 [B] Token hết hạn 1 giây trước")
    void utcid13_tokenHetHan1GiayTruoc() {
        ticket(TicketStatus.COMPLETED, NOW.minusSeconds(1));
        assertError(FeedbackErrorCode.FEEDBACK_TOKEN_EXPIRED, () -> feedbackService.submitFeedback(TOKEN, req(4, null)));
        verify(feedbackRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("UTCID14 [B] Token hết hạn đúng thời điểm gửi (vẫn hợp lệ)")
    void utcid14_tokenHetHanDungThoiDiemGui() {
        ticket(TicketStatus.COMPLETED, NOW);
        feedbackService.submitFeedback(TOKEN, req(4, null));
        assertEquals(4, saved().getRatingScore());
    }

    @Test
    @DisplayName("UTCID15 [A] Vé không có hạn token (expiresAt null)")
    void utcid15_veKhongCoHanToken() {
        ticket(TicketStatus.COMPLETED, null);
        assertError(FeedbackErrorCode.FEEDBACK_TOKEN_EXPIRED, () -> feedbackService.submitFeedback(TOKEN, req(4, null)));
    }

    @Test
    @DisplayName("UTCID16 [A] Hai yêu cầu đồng thời: bản ghi thứ hai vi phạm ràng buộc duy nhất")
    void utcid16_haiYeuCauDongThoiViPhamRangBuoc() {
        validTicket();
        when(feedbackRepository.saveAndFlush(any(TenantFeedback.class)))
                .thenThrow(new DataIntegrityViolationException("uk_tenant__feedbacks_ticket"));
        assertError(FeedbackErrorCode.FEEDBACK_ALREADY_SUBMITTED, () -> feedbackService.submitFeedback(TOKEN, req(5, null)));
        verifyNoInteractions(analyticsService, dashboardSync);
    }

    @Test
    @DisplayName("UTCID17 [N] Nhận xét chứa thẻ <script> và thẻ HTML: lọc bỏ")
    void utcid17_nhanXetChuaTheScriptVaHtml() {
        validTicket();
        feedbackService.submitFeedback(TOKEN, req(4, "<b>Rất tốt</b><script>alert('x')</script>"));
        assertEquals("Rất tốt", saved().getComment());
    }

    @Test
    @DisplayName("UTCID18 [B] Nhận xét đúng 500 ký tự được giữ nguyên")
    void utcid18_nhanXetDung500KyTu() {
        validTicket();
        String c = "a".repeat(500);
        feedbackService.submitFeedback(TOKEN, req(4, c));
        assertEquals(c, saved().getComment());
    }

    @Test
    @DisplayName("UTCID19 [A] Nhận xét chỉ gồm thẻ HTML rỗng: lưu null")
    void utcid19_nhanXetChiGomTheHtmlRong() {
        validTicket();
        feedbackService.submitFeedback(TOKEN, req(3, "<p>  </p>"));
        assertNull(saved().getComment());
    }

    @Test
    @DisplayName("UTCID20 [N] Token có khoảng trắng đầu/cuối được cắt trước khi tra cứu")
    void utcid20_tokenCoKhoangTrangDuocCat() {
        validTicket();
        feedbackService.submitFeedback("  " + TOKEN + "  ", req(5, null));
        verify(feedbackRepository).existsByFeedbackToken(TOKEN);
        assertEquals(TOKEN, saved().getFeedbackToken());
    }

    @Test
    @DisplayName("UTCID21 [N] Không có header tổ chức: xác định tổ chức từ định tuyến token trên Valkey")
    void utcid21_khongCoHeaderXacDinhToChucTuValkey() {
        TenantContextHolder.clear();
        when(ops.get(ValkeyKeyConstant.feedbackTokenKey(TOKEN))).thenReturn("pk-alpha:ticket-001");
        validTicket();
        feedbackService.submitFeedback(TOKEN, req(5, null));
        assertEquals("pk-alpha", TenantContextHolder.getTenantCode());
        verify(analyticsService).recordFeedbackMetrics(eq("pk-alpha"), any(TenantFeedback.class));
    }

    @Test
    @DisplayName("UTCID22 [A] Không có header tổ chức và không có định tuyến token")
    void utcid22_khongCoHeaderVaKhongCoDinhTuyen() {
        TenantContextHolder.clear();
        when(ops.get(anyString())).thenReturn(null);
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING, () -> feedbackService.submitFeedback(TOKEN, req(5, null)));
        verifyNoInteractions(feedbackRepository);
    }

    @Test
    @DisplayName("UTCID23 [A] Tiêu chí có khóa rỗng / giá trị null / khóa chứa thẻ HTML")
    void utcid23_tieuChiCoKhoaRongGiaTriNullKhoaChuaThe() {
        validTicket();
        Map<String, Object> criteria = new LinkedHashMap<>();
        criteria.put("  ", 5);
        criteria.put("Thời gian chờ", null);
        criteria.put("<i>Không gian cơ sở</i>", 4);
        SubmitFeedbackRequest r = req(4, null);
        r.setCriteriaRatings(criteria);
        FeedbackResponse resp = feedbackService.submitFeedback(TOKEN, r);
        assertEquals(Map.of("Không gian cơ sở", 4), resp.getCriteriaRatings());
    }

    @Test
    @DisplayName("UTCID24 [A] Không có dịch vụ thống kê (analyticsService null): vẫn lưu đánh giá")
    void utcid24_khongCoDichVuThongKeVanLuu() {
        feedbackService = build(null);
        feedbackService.setDashboardAnalyticsSyncService(dashboardSync);
        validTicket();
        FeedbackResponse resp = feedbackService.submitFeedback(TOKEN, req(5, null));
        assertEquals(5, resp.getRatingScore());
        verify(dashboardSync).onFeedbackSubmitted(eq("pk-alpha"), any(TenantFeedback.class));
    }

    @Test
    @DisplayName("UTCID25 [A] Nhận xét chứa thuộc tính sự kiện lồng nhau (oonerror=nerror=) và javascript: lồng nhau")
    void utcid25_nhanXetChuaThuocTinhSuKienLongNhau() {
        validTicket();
        feedbackService.submitFeedback(TOKEN, req(1, "Tệ <img src=x oonerror=nerror=alert(1)// jajavascript:vascript:alert(2)"));
        String c = saved().getComment();
        assertFalse(Pattern.compile("(?i)on\\w+\\s*=").matcher(c).find(),
                "Nhận xét sau khi lọc vẫn còn thuộc tính sự kiện: " + c);
        assertFalse(c.toLowerCase().contains("javascript:"), "Nhận xét sau khi lọc vẫn còn 'javascript:': " + c);
    }
}
