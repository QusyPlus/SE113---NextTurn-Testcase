package com.nextturn.lab3;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nextturn.constant.ValkeyKeyConstant;
import com.nextturn.dto.feedback.FeedbackSummaryResponse;
import com.nextturn.entity.TenantFeedback;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.tenant.TenantErrorCode;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.repository.feedback.TenantFeedbackRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.feedback.impl.TenantFeedbackAnalyticsServiceImpl;
import com.nextturn.service.feedback.impl.TenantFeedbackServiceImpl;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * U52 – Tổng hợp chỉ số hài lòng (điểm trung bình, CSAT, phân bổ sao) theo bộ lọc, có bộ nhớ đệm Valkey (REQ-FEEDBACK-03, REQ-FEEDBACK-04).
 * Mã được kiểm thử: com.nextturn.service.feedback.impl.TenantFeedbackServiceImpl#getFeedbackSummary (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F10 Đánh giá, bảng U52.
 */
@DisplayName("U52 - TenantFeedbackServiceImpl.getFeedbackSummary(ratingScore, negativeOnly, serviceId, providerId, fromDate, toDate)")
class FeedbackSummaryUtcTest {

    private static final String CSAT_KEY = ValkeyKeyConstant.feedbackCsatKey("pk-alpha");
    private static final LocalDate D1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate D2 = LocalDate.of(2026, 12, 10);

    private TenantFeedbackRepository feedbackRepository;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> ops;
    private TenantFeedbackServiceImpl feedbackService;
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        feedbackRepository = mock(TenantFeedbackRepository.class);
        redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        // Dịch vụ thống kê thật (tính CSAT + đọc/ghi Valkey), không cần DataSource
        TenantFeedbackAnalyticsServiceImpl analytics = new TenantFeedbackAnalyticsServiceImpl(null, redis, mapper);
        feedbackService = new TenantFeedbackServiceImpl(mock(TenantQueueTicketRepository.class), feedbackRepository, analytics,
                null, null, null, null, redis, mapper, null, null);
        TenantContextHolder.setTenantCode("pk-alpha");
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    private static List<TenantFeedback> feedbacks(Integer... scores) {
        return Arrays.stream(scores).map(s -> TenantFeedback.builder().ratingScore(s).build()).toList();
    }

    private void repoReturns(Integer... scores) {
        when(feedbackRepository.findAllForSummary(any(), any(), any(), any(), any(), any())).thenReturn(feedbacks(scores));
    }

    private static void assertKpi(FeedbackSummaryResponse s, long total, double avg, double csat, long negative) {
        assertEquals(total, s.getTotalFeedbacks(), "Tổng số đánh giá sai");
        assertEquals(avg, s.getAverageRating(), 1e-9, "Điểm trung bình sai");
        assertEquals(csat, s.getCsatPercentage(), 1e-9, "CSAT sai");
        assertEquals(negative, s.getNegativeCount(), "Số đánh giá tiêu cực sai");
    }

    @Test
    @DisplayName("UTCID01 [N] Không lọc, Valkey đã có bản tổng hợp: trả về bản đệm")
    void utcid01_khongLocValkeyDaCoBanTongHop() throws Exception {
        FeedbackSummaryResponse cached = FeedbackSummaryResponse.builder().totalFeedbacks(10).averageRating(4.2)
                .csatPercentage(80.0).negativeCount(1).ratingDistribution(Map.of(1, 1L, 2, 0L, 3, 1L, 4, 4L, 5, 4L)).build();
        when(ops.get(CSAT_KEY)).thenReturn(mapper.writeValueAsString(cached));
        FeedbackSummaryResponse s = feedbackService.getFeedbackSummary(null, null, null, null, null, null);
        assertKpi(s, 10, 4.2, 80.0, 1);
        verifyNoInteractions(feedbackRepository);
    }

    @Test
    @DisplayName("UTCID02 [N] Không lọc, chưa có bản đệm: tính từ CSDL [5,4,3,2,1] và lưu Valkey 15 phút")
    void utcid02_khongLocChuaCoBanDemTinhTuCsdl() throws Exception {
        repoReturns(5, 4, 3, 2, 1);
        FeedbackSummaryResponse s = feedbackService.getFeedbackSummary(null, null, null, null, null, null);
        assertKpi(s, 5, 3.0, 40.0, 2);
        verify(feedbackRepository).findAllForSummary(null, null, null, null, null, null);
        verify(ops).set(eq(CSAT_KEY), anyString(), eq(Duration.ofMinutes(15)));
    }

    @Test
    @DisplayName("UTCID03 [N] Lọc theo khoảng ngày: từ 00:00 ngày đầu đến hết ngày cuối, không dùng bộ đệm")
    void utcid03_locTheoKhoangNgay() {
        repoReturns(5, 4);
        FeedbackSummaryResponse s = feedbackService.getFeedbackSummary(null, null, null, null, D1, D2);
        assertKpi(s, 2, 4.5, 100.0, 0);
        verify(feedbackRepository).findAllForSummary(null, null, null, null, D1.atStartOfDay(), D2.atTime(LocalTime.MAX));
        verify(ops, never()).get(anyString());
        verify(ops, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    @DisplayName("UTCID04 [B] Chỉ có fromDate")
    void utcid04_chiCoFromdate() {
        repoReturns(3);
        feedbackService.getFeedbackSummary(null, null, null, null, D1, null);
        verify(feedbackRepository).findAllForSummary(null, null, null, null, LocalDateTime.of(2026, 12, 1, 0, 0), null);
        verify(ops, never()).get(anyString());
    }

    @Test
    @DisplayName("UTCID05 [B] Chỉ có toDate")
    void utcid05_chiCoTodate() {
        repoReturns(3);
        feedbackService.getFeedbackSummary(null, null, null, null, null, D2);
        verify(feedbackRepository).findAllForSummary(null, null, null, null, null, D2.atTime(LocalTime.MAX));
        verify(ops, never()).get(anyString());
    }

    @Test
    @DisplayName("UTCID06 [B] fromDate = toDate (một ngày)")
    void utcid06_fromdateBangTodate() {
        repoReturns(4);
        feedbackService.getFeedbackSummary(null, null, null, null, D2, D2);
        verify(feedbackRepository).findAllForSummary(null, null, null, null,
                LocalDateTime.of(2026, 12, 10, 0, 0), LocalDateTime.of(2026, 12, 10, 23, 59, 59, 999_999_999));
    }

    @Test
    @DisplayName("UTCID07 [N] Lọc ratingScore = 1: không dùng bộ đệm")
    void utcid07_locRatingscore1() {
        repoReturns(1, 1);
        FeedbackSummaryResponse s = feedbackService.getFeedbackSummary(1, null, null, null, null, null);
        assertKpi(s, 2, 1.0, 0.0, 2);
        verify(feedbackRepository).findAllForSummary(1, null, null, null, null, null);
        verify(ops, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    @DisplayName("UTCID08 [N] Chỉ lấy đánh giá tiêu cực (negativeOnly = true)")
    void utcid08_chiLayDanhGiaTieuCuc() {
        repoReturns(1, 2);
        FeedbackSummaryResponse s = feedbackService.getFeedbackSummary(null, true, null, null, null, null);
        assertKpi(s, 2, 1.5, 0.0, 2);
        verify(ops, never()).get(anyString());
    }

    @Test
    @DisplayName("UTCID09 [A] negativeOnly = false, không lọc gì khác: coi như không lọc, dùng bộ đệm")
    void utcid09_negativeonlyFalseCoiNhuKhongLoc() {
        repoReturns(5);
        feedbackService.getFeedbackSummary(null, false, null, null, null, null);
        verify(ops).get(CSAT_KEY);
        verify(ops).set(eq(CSAT_KEY), anyString(), eq(Duration.ofMinutes(15)));
    }

    @Test
    @DisplayName("UTCID10 [A] serviceId chỉ gồm khoảng trắng: bỏ qua bộ lọc")
    void utcid10_serviceidChiGomKhoangTrang() {
        repoReturns(5);
        feedbackService.getFeedbackSummary(null, null, "   ", "", null, null);
        verify(feedbackRepository).findAllForSummary(null, null, null, null, null, null);
        verify(ops).get(CSAT_KEY);
    }

    @Test
    @DisplayName("UTCID11 [N] Lọc theo dịch vụ và nhân viên (có khoảng trắng): cắt trước khi truy vấn")
    void utcid11_locTheoDichVuVaNhanVien() {
        repoReturns(4, 5);
        feedbackService.getFeedbackSummary(null, null, " svc-001 ", " staff-002 ", null, null);
        verify(feedbackRepository).findAllForSummary(isNull(), isNull(), eq("svc-001"), eq("staff-002"), isNull(), isNull());
        verify(ops, never()).get(anyString());
    }

    @Test
    @DisplayName("UTCID12 [A] Thiếu ngữ cảnh tổ chức (tenant)")
    void utcid12_thieuNguCanhToChuc() {
        TenantContextHolder.clear();
        BaseException ex = assertThrows(BaseException.class,
                () -> feedbackService.getFeedbackSummary(null, null, null, null, null, null));
        assertEquals(TenantErrorCode.TENANT_CONTEXT_MISSING.code(), ex.getCode());
        verifyNoInteractions(feedbackRepository);
    }

    @Test
    @DisplayName("UTCID13 [A] Valkey lỗi khi đọc bộ đệm: tính lại từ CSDL")
    void utcid13_valkeyLoiKhiDocBoDem() {
        when(ops.get(CSAT_KEY)).thenThrow(new RuntimeException("Valkey down"));
        repoReturns(5, 5, 1);
        FeedbackSummaryResponse s = feedbackService.getFeedbackSummary(null, null, null, null, null, null);
        assertKpi(s, 3, 3.7, 66.7, 1);
    }

    @Test
    @DisplayName("UTCID14 [A] Chưa có đánh giá nào: các chỉ số bằng 0")
    void utcid14_chuaCoDanhGiaNao() {
        repoReturns();
        FeedbackSummaryResponse s = feedbackService.getFeedbackSummary(null, null, null, null, null, null);
        assertKpi(s, 0, 0.0, 0.0, 0);
        assertEquals(Map.of(1, 0L, 2, 0L, 3, 0L, 4, 0L, 5, 0L), s.getRatingDistribution());
    }
}
