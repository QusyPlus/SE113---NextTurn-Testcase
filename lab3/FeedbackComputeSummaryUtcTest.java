package com.nextturn.lab3;

import com.nextturn.dto.feedback.FeedbackSummaryResponse;
import com.nextturn.entity.TenantFeedback;
import com.nextturn.service.feedback.impl.TenantFeedbackAnalyticsServiceImpl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * U53 – Tính điểm hài lòng trung bình, CSAT (%) = số đánh giá 4–5 sao / M × 100, phân bổ sao và số đánh giá tiêu cực (REQ-FEEDBACK-03).
 * Mã được kiểm thử: com.nextturn.service.feedback.impl.TenantFeedbackAnalyticsServiceImpl#computeSummary (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F10 Đánh giá, bảng U53.
 */
@DisplayName("U53 - TenantFeedbackAnalyticsServiceImpl.computeSummary(feedbacks)")
class FeedbackComputeSummaryUtcTest {

    private TenantFeedbackAnalyticsServiceImpl analytics;

    @BeforeEach
    void setUp() {
        analytics = new TenantFeedbackAnalyticsServiceImpl(null, null, null);
    }

    private static List<TenantFeedback> fb(Integer... scores) {
        List<TenantFeedback> list = new ArrayList<>();
        Arrays.stream(scores).forEach(s -> list.add(TenantFeedback.builder().ratingScore(s).build()));
        return list;
    }

    private static void assertKpi(FeedbackSummaryResponse s, long total, double avg, double csat, long negative) {
        assertEquals(total, s.getTotalFeedbacks(), "Tổng số đánh giá hợp lệ (M) sai");
        assertEquals(avg, s.getAverageRating(), 1e-9, "Điểm trung bình sai");
        assertEquals(csat, s.getCsatPercentage(), 1e-9, "CSAT (%) sai");
        assertEquals(negative, s.getNegativeCount(), "Số đánh giá tiêu cực (1–2 sao) sai");
    }

    private static Map<Integer, Long> dist(long s1, long s2, long s3, long s4, long s5) {
        return Map.of(1, s1, 2, s2, 3, s3, 4, s4, 5, s5);
    }

    @Test
    @DisplayName("UTCID01 [A] Danh sách null")
    void utcid01_danhSachNull() {
        FeedbackSummaryResponse s = analytics.computeSummary(null);
        assertKpi(s, 0, 0.0, 0.0, 0);
        assertEquals(dist(0, 0, 0, 0, 0), s.getRatingDistribution());
    }

    @Test
    @DisplayName("UTCID02 [B] Danh sách rỗng")
    void utcid02_danhSachRong() {
        FeedbackSummaryResponse s = analytics.computeSummary(List.of());
        assertKpi(s, 0, 0.0, 0.0, 0);
        assertEquals(dist(0, 0, 0, 0, 0), s.getRatingDistribution());
    }

    @Test
    @DisplayName("UTCID03 [N] Một đánh giá 5 sao")
    void utcid03_motDanhGia5Sao() {
        FeedbackSummaryResponse s = analytics.computeSummary(fb(5));
        assertKpi(s, 1, 5.0, 100.0, 0);
        assertEquals(dist(0, 0, 0, 0, 1), s.getRatingDistribution());
    }

    @Test
    @DisplayName("UTCID04 [N] Một đánh giá 1 sao")
    void utcid04_motDanhGia1Sao() {
        FeedbackSummaryResponse s = analytics.computeSummary(fb(1));
        assertKpi(s, 1, 1.0, 0.0, 1);
        assertEquals(dist(1, 0, 0, 0, 0), s.getRatingDistribution());
    }

    @Test
    @DisplayName("UTCID05 [N] Một đánh giá 3 sao (trung lập)")
    void utcid05_motDanhGia3Sao() {
        FeedbackSummaryResponse s = analytics.computeSummary(fb(3));
        assertKpi(s, 1, 3.0, 0.0, 0);
    }

    @Test
    @DisplayName("UTCID06 [B] Một đánh giá 4 sao (biên dưới nhóm hài lòng)")
    void utcid06_motDanhGia4Sao() {
        assertKpi(analytics.computeSummary(fb(4)), 1, 4.0, 100.0, 0);
    }

    @Test
    @DisplayName("UTCID07 [B] Một đánh giá 2 sao (biên trên nhóm tiêu cực)")
    void utcid07_motDanhGia2Sao() {
        assertKpi(analytics.computeSummary(fb(2)), 1, 2.0, 0.0, 1);
    }

    @Test
    @DisplayName("UTCID08 [A] Toàn điểm không hợp lệ [null, 0, 6]: M = 0")
    void utcid08_toanDiemKhongHopLe() {
        FeedbackSummaryResponse s = analytics.computeSummary(fb(null, 0, 6));
        assertKpi(s, 0, 0.0, 0.0, 0);
        assertEquals(dist(0, 0, 0, 0, 0), s.getRatingDistribution());
    }

    @Test
    @DisplayName("UTCID09 [N] Đủ 5 mức sao [5,4,3,2,1]")
    void utcid09_du5MucSao() {
        FeedbackSummaryResponse s = analytics.computeSummary(fb(5, 4, 3, 2, 1));
        assertKpi(s, 5, 3.0, 40.0, 2);
        assertEquals(dist(1, 1, 1, 1, 1), s.getRatingDistribution());
    }

    @Test
    @DisplayName("UTCID10 [B] Làm tròn điểm trung bình xuống: [5,4,4] = 4,333 → 4,3")
    void utcid10_lamTronDiemTrungBinhXuong() {
        assertKpi(analytics.computeSummary(fb(5, 4, 4)), 3, 4.3, 100.0, 0);
    }

    @Test
    @DisplayName("UTCID11 [B] Làm tròn lên: [5,5,1] → trung bình 3,7; CSAT 66,7%")
    void utcid11_lamTronLen() {
        assertKpi(analytics.computeSummary(fb(5, 5, 1)), 3, 3.7, 66.7, 1);
    }

    @Test
    @DisplayName("UTCID12 [B] CSAT 1/3 = 33,3% với [1,2,4]")
    void utcid12_csat1Phan3() {
        assertKpi(analytics.computeSummary(fb(1, 2, 4)), 3, 2.3, 33.3, 2);
    }

    @Test
    @DisplayName("UTCID13 [A] Điểm hợp lệ lẫn không hợp lệ [5, null, 1, 7]: chỉ tính 2 đánh giá")
    void utcid13_diemHopLeLanKhongHopLe() {
        FeedbackSummaryResponse s = analytics.computeSummary(fb(5, null, 1, 7));
        assertKpi(s, 2, 3.0, 50.0, 1);
        assertEquals(dist(1, 0, 0, 0, 1), s.getRatingDistribution());
    }

    @Test
    @DisplayName("UTCID14 [N] 10 đánh giá: 6 năm sao, 2 bốn sao, 1 ba sao, 1 một sao")
    void utcid14_10DanhGia() {
        FeedbackSummaryResponse s = analytics.computeSummary(fb(5, 5, 5, 5, 5, 5, 4, 4, 3, 1));
        assertKpi(s, 10, 4.2, 80.0, 1);
        assertEquals(dist(1, 0, 1, 2, 6), s.getRatingDistribution());
    }
}
