package com.nextturn.lab3;

import com.nextturn.dto.queue.LobbyEventResponse;
import com.nextturn.dto.queue.QueueTicketSummaryResponse;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
import com.nextturn.enums.TicketCustomerType;
import com.nextturn.enums.TicketStatus;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.infrastructure.sse.SseReplayMemoryTracker;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.queue.impl.TenantLobbySseBroadcasterImpl;
import com.nextturn.service.queue.impl.TenantTicketStateMachineImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U45 – Phát sự kiện gọi số / cập nhật trạng thái lên màn hình sảnh qua SSE (UI-03, REQ-NOTI-03, REQ-TICKET-03).
 * Mã được kiểm thử: com.nextturn.service.queue.impl.TenantLobbySseBroadcasterImpl#broadcastLobbyEvent
 * (kèm buildAnnouncement, toSummaryCard, rolloverWorkDateIfNeeded) (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F08 Màn hình sảnh, bảng U45.
 */
@DisplayName("U45 - TenantLobbySseBroadcasterImpl.broadcastLobbyEvent(tenantCode, eventType, changedTicket)")
class LobbyBroadcastUtcTest {

    private static final LocalDate D = LocalDate.of(2026, 12, 11);
    private static final Pattern EVENT = Pattern.compile("event:(\\S+)");
    private static final Pattern ID = Pattern.compile("id:(\\S+)");

    /** Đồng hồ có thể tua (múi giờ Việt Nam), bắt đầu 11/12/2026 09:00. */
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

    /** Một khung SSE đã ghi: tên sự kiện, id và payload JSON. */
    private record Frame(String name, String id, Object payload) {
    }

    /** Emitter giả lập màn hình TV: ghi lại các khung, có thể bị đặt "đứt kết nối". */
    private static final class TvEmitter extends SseEmitter {
        final List<Frame> frames = new ArrayList<>();
        volatile boolean broken;

        TvEmitter() {
            super(0L);
        }

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (broken) {
                throw new IOException("Broken pipe");
            }
            StringBuilder text = new StringBuilder();
            Object payload = null;
            for (var part : builder.build()) {
                if (part.getData() instanceof String s) {
                    text.append(s);
                } else {
                    payload = part.getData();
                }
            }
            Matcher n = EVENT.matcher(text);
            Matcher i = ID.matcher(text);
            frames.add(new Frame(n.find() ? n.group(1) : null, i.find() ? i.group(1) : null, payload));
        }

        List<String> names() {
            return frames.stream().map(Frame::name).toList();
        }

        LobbyEventResponse last() {
            return (LobbyEventResponse) frames.get(frames.size() - 1).payload();
        }
    }

    private MutableClock clock;
    private TenantQueueTicketRepository ticketRepository;
    private TenantLobbySseBroadcasterImpl broadcaster;
    private final Deque<TvEmitter> nextEmitters = new ArrayDeque<>();
    private TenantService svc;

    @BeforeEach
    void setUp() {
        clock = new MutableClock();
        ticketRepository = mock(TenantQueueTicketRepository.class);
        broadcaster = new TenantLobbySseBroadcasterImpl(ticketRepository, new TenantTicketStateMachineImpl(null),
                clock, new SseReplayMemoryTracker()) {
            @Override
            protected SseEmitter createEmitter() {
                return nextEmitters.removeFirst();
            }
        };
        svc = TenantService.builder().id("svc-001").serviceCode("KTQ").serviceName("Khám tổng quát").standardDuration(15).build();
        when(ticketRepository.findActiveLobbyTicketsByWorkDate(any())).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    private TvEmitter tv(String tenant, String lastEventId) {
        TvEmitter e = new TvEmitter();
        nextEmitters.add(e);
        broadcaster.subscribe(tenant, lastEventId);
        return e;
    }

    /** Vé A-001 vừa được gọi, có đầy đủ thông tin cá nhân và nhân sự nội bộ. */
    private TenantQueueTicket calledTicket(String label) {
        TenantStaff counter = TenantStaff.builder().id("staff-c01").staffCode("STAFF-001").fullName("Nguyễn Thị Hồng").build();
        TenantStaff spec = TenantStaff.builder().id("spec-A").staffCode("STAFF-002").fullName("BS. Trần Văn An").build();
        return TenantQueueTicket.builder().id("tk-001").ticketCode("A-001").sequenceNumber(1).workDate(D).service(svc)
                .customerName("Phạm Minh Tuấn").customerPhone("0912345678").customerType(TicketCustomerType.WALK_IN)
                .status(TicketStatus.CALLING).counterStaff(counter).provider(spec).counterLabel(label).recallCount(0)
                .issuedAt(LocalDateTime.of(2026, 12, 11, 8, 40)).calledAt(LocalDateTime.of(2026, 12, 11, 9, 0)).version(1).build();
    }

    @Test
    @DisplayName("UTCID01 [N] Chưa có màn hình nào theo dõi tổ chức → bỏ qua, không truy vấn CSDL")
    void utcid01_khongCoNguoiTheoDoi() {
        broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_CALLED", calledTicket("Quầy 01"));
        verify(ticketRepository, never()).findActiveLobbyTicketsByWorkDate(any());
    }

    @Test
    @DisplayName("UTCID02 [N] TICKET_CALLED có nhãn quầy → TV nhận sự kiện kèm lời mời \"Mời quý khách số A-001 đến Quầy 01...\"")
    void utcid02_goiSoCoNhanQuay() {
        TvEmitter e = tv("pk-alpha", null);
        TenantQueueTicket t = calledTicket("Quầy 01");
        when(ticketRepository.findActiveLobbyTicketsByWorkDate(D)).thenReturn(List.of(t));
        broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_CALLED", t);
        assertEquals(List.of("INITIAL_DISPLAY", "TICKET_CALLED"), e.names());
        LobbyEventResponse p = e.last();
        assertEquals("TICKET_CALLED", p.getEventType());
        assertEquals("Mời quý khách số A-001 đến Quầy 01 để làm thủ tục tiếp nhận.", p.getAnnouncementMessage());
        assertEquals("A-001", p.getTicket().getTicketCode());
        assertEquals("Quầy 01", p.getTicket().getCounterLabel());
        assertEquals(1, p.getDisplay().getCallingTickets().size());
        assertEquals("A-001", p.getDisplay().getCallingTickets().get(0).getTicketCode());
        assertNotNull(e.frames.get(1).id(), "Mỗi khung sự kiện phải có id để nối lại bằng Last-Event-ID");
    }

    @Test
    @DisplayName("UTCID03 [N] TICKET_RECALLED không có nhãn quầy → lời mời dùng \"quầy tiếp nhận\"")
    void utcid03_goiLaiKhongCoNhanQuay() {
        TvEmitter e = tv("pk-alpha", null);
        broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_RECALLED", calledTicket(null));
        assertEquals("Mời quý khách số A-001 đến quầy tiếp nhận để làm thủ tục tiếp nhận.", e.last().getAnnouncementMessage());
    }

    @Test
    @DisplayName("UTCID04 [B] Nhãn quầy chỉ gồm khoảng trắng → dùng \"quầy tiếp nhận\"")
    void utcid04_nhanQuayKhoangTrang() {
        TvEmitter e = tv("pk-alpha", null);
        broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_CALLED", calledTicket("   "));
        assertEquals("Mời quý khách số A-001 đến quầy tiếp nhận để làm thủ tục tiếp nhận.", e.last().getAnnouncementMessage());
    }

    @Test
    @DisplayName("UTCID05 [N] TICKET_SERVING / TICKET_NO_SHOW → cập nhật màn hình nhưng không phát lời mời")
    void utcid05_khongPhatLoiMoi() {
        TvEmitter e = tv("pk-alpha", null);
        TenantQueueTicket t = calledTicket("Quầy 01");
        t.setStatus(TicketStatus.SERVING);
        broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_SERVING", t);
        assertNull(e.last().getAnnouncementMessage());
        t.setStatus(TicketStatus.NO_SHOW);
        broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_NO_SHOW", t);
        assertEquals(List.of("INITIAL_DISPLAY", "TICKET_SERVING", "TICKET_NO_SHOW"), e.names());
        assertNull(e.last().getAnnouncementMessage());
    }

    @Test
    @DisplayName("UTCID06 [N] Bảo mật: thẻ vé công khai không chứa tên/SĐT khách, mã nội bộ, tên nhân viên")
    void utcid06_khongLoThongTinCaNhan() {
        TvEmitter e = tv("pk-alpha", null);
        TenantQueueTicket t = calledTicket("Quầy 01");
        when(ticketRepository.findActiveLobbyTicketsByWorkDate(D)).thenReturn(List.of(t));
        broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_CALLED", t);
        List<QueueTicketSummaryResponse> cards = new ArrayList<>(e.last().getDisplay().getCallingTickets());
        cards.add(e.last().getTicket());
        for (QueueTicketSummaryResponse c : cards) {
            assertNull(c.getCustomerName(), "Lộ tên khách trên màn hình sảnh");
            assertNull(c.getCustomerPhone(), "Lộ số điện thoại khách trên màn hình sảnh");
            assertNull(c.getId());
            assertNull(c.getCounterStaffName());
            assertNull(c.getProviderName());
        }
        assertFalse(e.last().getAnnouncementMessage().contains("Nguyễn Thị Hồng"), "Lời mời không được nêu tên nhân viên");
    }

    @Test
    @DisplayName("UTCID07 [N] Một TV mất kết nối → bị loại; TV còn lại vẫn nhận; lần sau chỉ gửi TV còn sống")
    void utcid07_loaiTvMatKetNoi() {
        TvEmitter dead = tv("pk-alpha", null);
        TvEmitter alive = tv("pk-alpha", null);
        dead.broken = true;
        broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_CALLED", calledTicket("Quầy 01"));
        assertEquals(List.of("INITIAL_DISPLAY", "TICKET_CALLED"), alive.names());
        dead.broken = false;
        broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_RECALLED", calledTicket("Quầy 01"));
        assertEquals(List.of("INITIAL_DISPLAY"), dead.names(), "TV đã đứt kết nối không còn trong danh sách nhận");
        assertEquals(List.of("INITIAL_DISPLAY", "TICKET_CALLED", "TICKET_RECALLED"), alive.names());
    }

    @Test
    @DisplayName("UTCID08 [N] Cô lập tổ chức: sự kiện của bv-tam-duc không tới TV của pk-alpha")
    void utcid08_coLapToChuc() {
        TvEmitter alpha = tv("pk-alpha", null);
        TvEmitter tamDuc = tv("bv-tam-duc", null);
        broadcaster.broadcastLobbyEvent("bv-tam-duc", "TICKET_CALLED", calledTicket("Quầy 03"));
        assertEquals(List.of("INITIAL_DISPLAY"), alpha.names());
        assertEquals(List.of("INITIAL_DISPLAY", "TICKET_CALLED"), tamDuc.names());
    }

    @Test
    @DisplayName("UTCID09 [N] Mã tổ chức khác hoa thường/khoảng trắng → vẫn tới đúng TV")
    void utcid09_chuanHoaMaToChuc() {
        TvEmitter e = tv("PK-ALPHA", null);
        broadcaster.broadcastLobbyEvent(" pk-alpha ", "TICKET_CALLED", calledTicket("Quầy 01"));
        assertEquals(List.of("INITIAL_DISPLAY", "TICKET_CALLED"), e.names());
    }

    @Test
    @DisplayName("UTCID10 [N] TV đứt kết nối ngắn (< 10 phút): sự kiện vẫn được lưu, nối lại bằng Last-Event-ID nhận đủ các lượt gọi bị lỡ")
    void utcid10_phatLaiSauKhiNoiLai() {
        TvEmitter first = tv("pk-alpha", null);
        String cursor = first.frames.get(0).id();
        first.broken = true;
        broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_CALLED", calledTicket("Quầy 01"));
        clock.advance(Duration.ofMinutes(2));
        broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_RECALLED", calledTicket("Quầy 01"));
        TvEmitter again = tv("pk-alpha", cursor);
        assertEquals(List.of("TICKET_CALLED", "TICKET_RECALLED"), again.names(),
                "TV nối lại phải nhận lại các thông báo gọi số bị lỡ theo đúng thứ tự");
    }

    @Test
    @DisplayName("UTCID11 [B] TV đứt kết nối quá 10 phút: không còn ai theo dõi → không lưu sự kiện; nối lại nhận ảnh chụp REPLAY_GAP")
    void utcid11_hetCuaSoTheoDoi() {
        TvEmitter first = tv("pk-alpha", null);
        String cursor = first.frames.get(0).id();
        first.broken = true;
        broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_CALLED", calledTicket("Quầy 01"));
        verify(ticketRepository, times(2)).findActiveLobbyTicketsByWorkDate(any());
        clock.advance(Duration.ofMinutes(10).plusSeconds(1));
        broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_RECALLED", calledTicket("Quầy 01"));
        verify(ticketRepository, times(2)).findActiveLobbyTicketsByWorkDate(any());
        TvEmitter again = tv("pk-alpha", cursor);
        assertEquals(List.of("INITIAL_DISPLAY"), again.names());
        assertEquals("REPLAY_GAP", again.last().getReason());
    }

    @Test
    @DisplayName("UTCID12 [N] Ảnh chụp được dựng trong ngữ cảnh tổ chức của sự kiện; ngữ cảnh cũ được khôi phục sau khi phát")
    void utcid12_khoiPhucNguCanh() {
        tv("pk-alpha", null);
        AtomicReference<String> seen = new AtomicReference<>();
        when(ticketRepository.findActiveLobbyTicketsByWorkDate(D)).thenAnswer(inv -> {
            seen.set(TenantContextHolder.getTenantCode());
            return List.of();
        });
        TenantContextHolder.setTenantCode("bv-tam-duc");
        broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_CALLED", calledTicket("Quầy 01"));
        assertEquals("pk-alpha", seen.get());
        assertEquals("bv-tam-duc", TenantContextHolder.getTenantCode());
    }

    @Test
    @DisplayName("UTCID13 [A] Lỗi CSDL khi dựng ảnh chụp → nuốt lỗi (không ném ra luồng gọi số), ngữ cảnh được dọn")
    void utcid13_loiCsdlKhongLanRa() {
        TvEmitter e = tv("pk-alpha", null);
        when(ticketRepository.findActiveLobbyTicketsByWorkDate(D)).thenThrow(new IllegalStateException("DB down"));
        assertDoesNotThrow(() -> broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_CALLED", calledTicket("Quầy 01")));
        assertEquals(List.of("INITIAL_DISPLAY"), e.names());
        assertNull(TenantContextHolder.getTenantCode());
    }

    @Test
    @DisplayName("UTCID14 [B] Vé thay đổi = null → vẫn gửi cập nhật màn hình, ticket và lời mời rỗng")
    void utcid14_veNull() {
        TvEmitter e = tv("pk-alpha", null);
        broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_CALLED", null);
        assertEquals(List.of("INITIAL_DISPLAY", "TICKET_CALLED"), e.names());
        assertNull(e.last().getTicket());
        assertNull(e.last().getAnnouncementMessage());
        assertNotNull(e.last().getDisplay());
    }

    @Test
    @DisplayName("UTCID15 [N] Qua ngày làm việc mới → TV nhận ảnh chụp WORK_DATE_ROLLOVER của ngày mới trước sự kiện")
    void utcid15_quaNgayMoi() {
        TvEmitter e = tv("pk-alpha", null);
        clock.advance(Duration.ofHours(23));
        broadcaster.broadcastLobbyEvent("pk-alpha", "TICKET_CALLED", calledTicket("Quầy 01"));
        assertEquals(List.of("INITIAL_DISPLAY", "INITIAL_DISPLAY", "TICKET_CALLED"), e.names());
        LobbyEventResponse rollover = (LobbyEventResponse) e.frames.get(1).payload();
        assertEquals("WORK_DATE_ROLLOVER", rollover.getReason());
        assertEquals(D.plusDays(1), rollover.getDisplay().getWorkDate());
        verify(ticketRepository, atLeastOnce()).findActiveLobbyTicketsByWorkDate(D.plusDays(1));
    }
}
