package com.nextturn.lab3;

import com.nextturn.infrastructure.sse.SseEventReplayBuffer;
import com.nextturn.infrastructure.sse.SseEventReplayBuffer.BufferedEvent;
import com.nextturn.infrastructure.sse.SseEventReplayBuffer.ReplayPlan;
import com.nextturn.infrastructure.sse.SseReplayMemoryTracker;
import com.nextturn.infrastructure.sse.SseResetReason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * U43 – Lập kế hoạch nối lại luồng SSE theo Last-Event-ID: phát lại liên tục hoặc gửi ảnh chụp đặt lại
 * (COLD_START / REPLAY_GAP / SERVER_RESTART / CHANNEL_EVICTED) cho màn hình sảnh (UI-03, REQ-TICKET-03).
 * Mã được kiểm thử: com.nextturn.infrastructure.sse.SseEventReplayBuffer#planSubscription (kèm ChannelBuffer.planReplay, parseCursor)
 * (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F08 Màn hình sảnh, bảng U43.
 */
@DisplayName("U43 - SseEventReplayBuffer.planSubscription(channelKey, rawCursor)")
class LobbyReplayPlanUtcTest {

    private static final String CH = "pk-alpha:2026-12-11";

    /** Đồng hồ có thể tua để mô phỏng TTL 10 phút của kênh sảnh. */
    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-11T02:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Asia/Ho_Chi_Minh");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private MutableClock clock;
    private SseEventReplayBuffer<String> buffer;
    private String boot;

    @BeforeEach
    void setUp() {
        clock = new MutableClock();
        buffer = new SseEventReplayBuffer<>(100, Duration.ofMinutes(10), clock, new SseReplayMemoryTracker());
        boot = buffer.getBootId();
    }

    private BufferedEvent<String> rec(String channel, String payload) {
        clock.advance(Duration.ofSeconds(1));
        return buffer.record(channel, "TICKET_CALLED", payload);
    }

    private static List<String> payloads(ReplayPlan<String> plan) {
        return plan.events().stream().map(BufferedEvent::payload).toList();
    }

    private void assertReset(SseResetReason expected, ReplayPlan<String> plan) {
        assertFalse(plan.contiguous(), "Kế hoạch phải là đặt lại (gửi ảnh chụp mới), không phát lại liên tục");
        assertEquals(expected, plan.resetReason());
        assertTrue(plan.events().isEmpty());
    }

    @Test
    @DisplayName("UTCID01 [N] Không có Last-Event-ID (kết nối lần đầu) → COLD_START")
    void utcid01_khongCoCursor() {
        assertReset(SseResetReason.COLD_START, buffer.planSubscription(CH, null));
    }

    @Test
    @DisplayName("UTCID02 [B] Last-Event-ID chỉ gồm khoảng trắng → COLD_START")
    void utcid02_cursorKhoangTrang() {
        assertReset(SseResetReason.COLD_START, buffer.planSubscription(CH, "   "));
    }

    @Test
    @DisplayName("UTCID03 [A] Last-Event-ID sai định dạng \"abc\" (không có dấu phân cách) → REPLAY_GAP")
    void utcid03_cursorSaiDinhDang() {
        rec(CH, "A-001");
        assertReset(SseResetReason.REPLAY_GAP, buffer.planSubscription(CH, "abc"));
    }

    @Test
    @DisplayName("UTCID04 [A] Phần số thứ tự không phải số \"<boot>.xyz\" → REPLAY_GAP")
    void utcid04_soThuTuKhongPhaiSo() {
        rec(CH, "A-001");
        assertReset(SseResetReason.REPLAY_GAP, buffer.planSubscription(CH, boot + ".xyz"));
    }

    @Test
    @DisplayName("UTCID05 [B] Dấu phân cách ở cuối \"<boot>.\" → REPLAY_GAP")
    void utcid05_dauPhanCachOCuoi() {
        rec(CH, "A-001");
        assertReset(SseResetReason.REPLAY_GAP, buffer.planSubscription(CH, boot + "."));
    }

    @Test
    @DisplayName("UTCID06 [A] Cursor của lần khởi động máy chủ khác → SERVER_RESTART")
    void utcid06_khacBootId() {
        rec(CH, "A-001");
        String otherBoot = "zz" + boot.substring(2);
        assertReset(SseResetReason.SERVER_RESTART, buffer.planSubscription(CH, otherBoot + ".1"));
    }

    @Test
    @DisplayName("UTCID07 [A] Cùng boot nhưng kênh chưa từng tồn tại → CHANNEL_EVICTED")
    void utcid07_kenhKhongTonTai() {
        rec("bv-tam-duc:2026-12-11", "B-001");
        assertReset(SseResetReason.CHANNEL_EVICTED, buffer.planSubscription(CH, boot + ".1"));
    }

    @Test
    @DisplayName("UTCID08 [N] Mất kết nối sau sự kiện 1 → phát lại liên tục sự kiện 2, 3 theo thứ tự")
    void utcid08_phatLaiLienTuc() {
        BufferedEvent<String> e1 = rec(CH, "A-001");
        rec(CH, "A-002");
        rec(CH, "A-003");
        ReplayPlan<String> plan = buffer.planSubscription(CH, e1.eventId());
        assertTrue(plan.contiguous());
        assertNull(plan.resetReason());
        assertEquals(List.of("A-002", "A-003"), payloads(plan));
    }

    @Test
    @DisplayName("UTCID09 [B] Cursor là sự kiện mới nhất → phát lại liên tục, danh sách rỗng")
    void utcid09_cursorMoiNhat() {
        rec(CH, "A-001");
        BufferedEvent<String> last = rec(CH, "A-002");
        ReplayPlan<String> plan = buffer.planSubscription(CH, last.eventId());
        assertTrue(plan.contiguous());
        assertTrue(plan.events().isEmpty());
    }

    @Test
    @DisplayName("UTCID10 [B] Số thứ tự lớn hơn số đã cấp (<boot>.99) → REPLAY_GAP")
    void utcid10_soThuTuVuotQua() {
        rec(CH, "A-001");
        assertReset(SseResetReason.REPLAY_GAP, buffer.planSubscription(CH, boot + ".99"));
    }

    @Test
    @DisplayName("UTCID11 [N] Định dạng cũ \"<boot>-1\" vẫn được chấp nhận → phát lại liên tục")
    void utcid11_dinhDangCu() {
        rec(CH, "A-001");
        rec(CH, "A-002");
        ReplayPlan<String> plan = buffer.planSubscription(CH, boot + "-1");
        assertTrue(plan.contiguous());
        assertEquals(List.of("A-002"), payloads(plan));
    }

    @Test
    @DisplayName("UTCID12 [B] Bộ đệm 3 sự kiện, đã ghi 5: cursor 1 (đã bị đẩy ra) → REPLAY_GAP; cursor 2 → phát lại 3, 4, 5")
    void utcid12_vuotSucChuaBoDem() {
        buffer = new SseEventReplayBuffer<>(3, Duration.ofMinutes(10), clock, new SseReplayMemoryTracker());
        boot = buffer.getBootId();
        BufferedEvent<String> e1 = rec(CH, "A-001");
        BufferedEvent<String> e2 = rec(CH, "A-002");
        rec(CH, "A-003");
        rec(CH, "A-004");
        rec(CH, "A-005");
        assertReset(SseResetReason.REPLAY_GAP, buffer.planSubscription(CH, e1.eventId()));
        ReplayPlan<String> plan = buffer.planSubscription(CH, e2.eventId());
        assertTrue(plan.contiguous(), "Khách đã nhận sự kiện 2 thì các sự kiện 3..5 vẫn còn đủ trong bộ đệm");
        assertEquals(List.of("A-003", "A-004", "A-005"), payloads(plan));
    }

    @Test
    @DisplayName("UTCID13 [A] Kênh không hoạt động quá 10 phút (TTL) → kênh bị dọn, REPLAY_GAP")
    void utcid13_hetTtl() {
        BufferedEvent<String> e1 = rec(CH, "A-001");
        clock.advance(Duration.ofMinutes(10).plusSeconds(1));
        assertReset(SseResetReason.REPLAY_GAP, buffer.planSubscription(CH, e1.eventId()));
    }

    @Test
    @DisplayName("UTCID14 [N] Cursor của khung ảnh chụp (allocateSnapshot) hợp lệ → phát lại sự kiện sau ảnh chụp")
    void utcid14_cursorAnhChup() {
        BufferedEvent<String> snap = buffer.allocateSnapshot(CH);
        rec(CH, "A-001");
        ReplayPlan<String> plan = buffer.planSubscription(CH, snap.eventId());
        assertTrue(plan.contiguous());
        assertEquals(List.of("A-001"), payloads(plan));
    }

    @Test
    @DisplayName("UTCID15 [A] Kênh bị loại do vượt ngân sách bộ nhớ toàn cục → CHANNEL_EVICTED")
    void utcid15_kenhBiLoaiDoBoNho() {
        buffer = new SseEventReplayBuffer<>(100, Duration.ofMinutes(10), clock, new SseReplayMemoryTracker(1024L));
        boot = buffer.getBootId();
        BufferedEvent<String> e1 = rec(CH, "x".repeat(100));
        rec("bv-tam-duc:2026-12-11", "y".repeat(100));
        assertFalse(buffer.hasChannel(CH), "Kênh cũ nhất phải bị loại khi vượt 1024 byte");
        assertReset(SseResetReason.CHANNEL_EVICTED, buffer.planSubscription(CH, e1.eventId()));
    }

    @Test
    @DisplayName("UTCID16 [B] Cursor <boot>.0 (chưa từng được cấp) → REPLAY_GAP")
    void utcid16_cursorSoKhong() {
        rec(CH, "A-001");
        assertReset(SseResetReason.REPLAY_GAP, buffer.planSubscription(CH, boot + ".0"));
    }

    @Test
    @DisplayName("UTCID17 [B] Cursor số âm <boot>.-1 → REPLAY_GAP")
    void utcid17_cursorSoAm() {
        rec(CH, "A-001");
        assertReset(SseResetReason.REPLAY_GAP, buffer.planSubscription(CH, boot + ".-1"));
    }

    @Test
    @DisplayName("UTCID18 [N] Khóa kênh không phân biệt hoa thường, cursor có khoảng trắng → vẫn phát lại liên tục")
    void utcid18_khoaKenhKhongPhanBietHoaThuong() {
        BufferedEvent<String> e1 = buffer.record("PK-Alpha:2026-12-11", "TICKET_CALLED", "A-001");
        rec(CH, "A-002");
        ReplayPlan<String> plan = buffer.planSubscription(" pk-alpha:2026-12-11 ", "  " + e1.eventId() + "  ");
        assertTrue(plan.contiguous());
        assertEquals(List.of("A-002"), payloads(plan));
    }
}
