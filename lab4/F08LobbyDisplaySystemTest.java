package com.nextturn.lab4;

import com.fasterxml.jackson.databind.JsonNode;
import com.nextturn.constant.QueueEndpointConstant;
import com.nextturn.constant.TenantHeaderConstant;
import com.nextturn.constant.TicketEndpointConstant;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
import com.nextturn.enums.TicketCustomerType;
import com.nextturn.enums.TicketStatus;
import com.nextturn.integration.BaseIntegrationTest;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.queue.TenantLobbySseBroadcaster;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Lab 4 – Thực thi test case hộp đen F08 (Màn hình hiển thị sảnh công cộng, UI-03, REQ-TICKET-03, REQ-NOTI-03)
 * ở mức API trên hệ thống thật (Spring Boot + MySQL 8.4 + Valkey qua Testcontainers).
 * Luồng SSE được kiểm bằng MockMvc: mở endpoint stream (async), đọc các khung "event:/id:/data:" đã ghi vào response
 * và chờ (poll) khung sự kiện mong đợi sau khi nhân viên quầy thao tác.
 * Mã được kiểm thử: repo NextTurn, branch main, commit 5a9c615. Mỗi @Test ứng với một ca trong sheet "F08 Màn hình sảnh" (Lab 1).
 */
@DisplayName("F08 - Màn hình hiển thị sảnh công cộng (System Test mức API)")
class F08LobbyDisplaySystemTest extends BaseIntegrationTest {

    private static final String TENANT = "pk-alpha";
    private static final String OTHER_TENANT = "bv-tam-duc";
    private static final String LOBBY = QueueEndpointConstant.PUBLIC_QUEUE_BASE + QueueEndpointConstant.LOBBY_DISPLAY;
    private static final String LOBBY_STREAM = QueueEndpointConstant.PUBLIC_QUEUE_BASE + QueueEndpointConstant.LOBBY_DISPLAY_STREAM;

    @Autowired
    private TenantQueueTicketRepository ticketRepository;
    @Autowired
    private TenantLobbySseBroadcaster lobbySseBroadcaster;

    private ClinicFixture fx;
    private String counterAuth;

    /** Một khung SSE đã nhận. */
    private record Frame(String event, String id, String retry, JsonNode data, String comment) {
    }

    @BeforeEach
    void seed() {
        fx = seedStandardClinicFixture(TENANT);
        counterAuth = registerStaffBearerToken("COUNTER_STAFF", fx.counterSub(), "counter@" + TENANT + ".internal", TENANT);
    }

    // ------------------------------------------------------------------ helpers

    private TenantQueueTicket seedTicket(String code, int seq, TicketCustomerType type, TicketStatus status,
                                         long waitedMinutes, String providerId, String counterLabel) {
        return executeInTenant(TENANT, () -> {
            TenantService svc = serviceRepository.findById(fx.serviceId()).orElseThrow();
            TenantStaff provider = providerId != null ? staffRepository.findById(providerId).orElseThrow() : null;
            LocalDateTime now = LocalDateTime.now();
            return ticketRepository.save(TenantQueueTicket.builder()
                    .id(UUID.randomUUID().toString()).ticketCode(code).sequenceNumber(seq).workDate(fx.workDate())
                    .service(svc).customerType(type).status(status).customerName("Phạm Minh Tuấn " + seq)
                    .customerPhone("09876543" + String.format("%02d", seq)).counterLabel(counterLabel)
                    .issuedAt(now.minusMinutes(waitedMinutes).minusSeconds(5)).provider(provider)
                    .calledAt(status == TicketStatus.WAITING ? null : now.minusMinutes(1))
                    .servedAt(status == TicketStatus.SERVING ? now.minusMinutes(1) : null)
                    .completedAt(status == TicketStatus.COMPLETED ? now : null)
                    .version(0).build());
        });
    }

    private TenantQueueTicket seedWaiting(String code, int seq, long waitedMinutes) {
        return seedTicket(code, seq, TicketCustomerType.WALK_IN, TicketStatus.WAITING, waitedMinutes, null, null);
    }

    private MvcResult openStream(String url, String tenant, String lastEventIdHeader, String lastEventIdQuery) throws Exception {
        MockHttpServletRequestBuilder b = get(url).accept(MediaType.TEXT_EVENT_STREAM)
                .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, tenant);
        if (lastEventIdHeader != null) {
            b.header("Last-Event-ID", lastEventIdHeader);
        }
        if (lastEventIdQuery != null) {
            b.param("lastEventId", lastEventIdQuery);
        }
        MvcResult r = mockMvc.perform(b).andReturn();
        assertThat(r.getRequest().isAsyncStarted()).as("Endpoint stream phải mở kết nối SSE (async)").isTrue();
        return r;
    }

    private MvcResult openLobby(String lastEventIdHeader, String lastEventIdQuery) throws Exception {
        return openStream(LOBBY_STREAM, TENANT, lastEventIdHeader, lastEventIdQuery);
    }

    private List<Frame> frames(MvcResult r) throws Exception {
        String raw = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<Frame> out = new ArrayList<>();
        for (String block : raw.split("\n\n")) {
            if (block.isBlank()) {
                continue;
            }
            String event = null, id = null, retry = null, comment = null;
            StringBuilder data = new StringBuilder();
            for (String line : block.split("\n")) {
                if (line.startsWith("event:")) {
                    event = line.substring(6).trim();
                } else if (line.startsWith("id:")) {
                    id = line.substring(3).trim();
                } else if (line.startsWith("retry:")) {
                    retry = line.substring(6).trim();
                } else if (line.startsWith("data:")) {
                    data.append(line.substring(5));
                } else if (line.startsWith(":")) {
                    comment = line.substring(1).trim();
                }
            }
            out.add(new Frame(event, id, retry, data.length() > 0 ? objectMapper.readTree(data.toString()) : null, comment));
        }
        return out;
    }

    private List<String> eventNames(MvcResult r) throws Exception {
        return frames(r).stream().map(Frame::event).filter(e -> e != null).toList();
    }

    /** Chờ tối đa 5 giây cho tới khi luồng nhận khung có tên {@code event}; trả về khung đó. */
    private Frame awaitEvent(MvcResult r, String event) throws Exception {
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            for (Frame f : frames(r)) {
                if (event.equals(f.event())) {
                    return f;
                }
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Không nhận được sự kiện SSE " + event + " trong 5 giây. Đã nhận: " + eventNames(r));
    }

    private MvcResult counterPost(String path, Object body) throws Exception {
        return mockMvc.perform(post(QueueEndpointConstant.QUEUE_BASE + path)
                .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, TENANT).header("Authorization", counterAuth)
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body))).andReturn();
    }

    private void callNext() throws Exception {
        MvcResult r = counterPost(QueueEndpointConstant.CALL_NEXT, Map.of("serviceId", fx.serviceId(), "counterLabel", "Quầy 01"));
        assertThat(r.getResponse().getStatus()).as("Gọi số phải thành công").isEqualTo(200);
    }

    private JsonNode getDisplay(String headerTenant, String paramTenant) throws Exception {
        MockHttpServletRequestBuilder b = get(LOBBY);
        if (headerTenant != null) {
            b.header(TenantHeaderConstant.X_TENANT_CODE_HEADER, headerTenant);
        }
        if (paramTenant != null) {
            b.param("tenantCode", paramTenant);
        }
        MvcResult r = mockMvc.perform(b).andReturn();
        JsonNode root = objectMapper.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
        ((com.fasterxml.jackson.databind.node.ObjectNode) root).put("_httpStatus", r.getResponse().getStatus());
        return root;
    }

    // ------------------------------------------------------------------ Validation

    @Test
    @DisplayName("F08-007 Lấy màn hình sảnh không có mã tổ chức (header và tham số) → 400 TENANT_008")
    void f08_007_thieuMaToChuc() throws Exception {
        JsonNode r = getDisplay(null, null);
        assertThat(r.path("_httpStatus").asInt()).isEqualTo(400);
        assertThat(r.path("errorCode").asText()).isEqualTo("TENANT_008");
    }

    @Test
    @DisplayName("F08-008 Truyền mã tổ chức qua tham số ?tenantCode=pk-alpha (không header) → 200")
    void f08_008_maToChucQuaThamSo() throws Exception {
        JsonNode r = getDisplay(null, TENANT);
        assertThat(r.path("_httpStatus").asInt()).isEqualTo(200);
        assertThat(r.path("data").path("tenantCode").asText()).isEqualTo(TENANT);
    }

    @Test
    @DisplayName("F08-009 Last-Event-ID sai định dạng \"abc\" → vẫn kết nối, khung đầu INITIAL_DISPLAY lý do REPLAY_GAP")
    void f08_009_lastEventIdSaiDinhDang() throws Exception {
        MvcResult s = openLobby("abc", null);
        Frame first = frames(s).get(0);
        assertThat(first.event()).isEqualTo("INITIAL_DISPLAY");
        assertThat(first.data().path("reason").asText()).isEqualTo("REPLAY_GAP");
    }

    @Test
    @DisplayName("F08-010 Last-Event-ID của lần khởi động máy chủ khác \"deadbeef.5\" → INITIAL_DISPLAY lý do SERVER_RESTART")
    void f08_010_lastEventIdKhacBoot() throws Exception {
        MvcResult s = openLobby("deadbeef.5", null);
        Frame first = frames(s).get(0);
        assertThat(first.event()).isEqualTo("INITIAL_DISPLAY");
        assertThat(first.data().path("reason").asText()).isEqualTo("SERVER_RESTART");
    }

    @Test
    @DisplayName("F08-011 Nối lại bằng tham số ?lastEventId (không header) → phát lại sự kiện bị lỡ, không gửi lại ảnh chụp")
    void f08_011_lastEventIdQuaThamSo() throws Exception {
        seedWaiting("A-001", 1, 5);
        MvcResult first = openLobby(null, null);
        String cursor = frames(first).get(0).id();
        callNext();
        awaitEvent(first, "TICKET_CALLED");
        MvcResult again = openLobby(null, cursor);
        assertThat(eventNames(again)).containsExactly("TICKET_CALLED");
    }

    @Test
    @DisplayName("F08-012 Header Last-Event-ID hợp lệ và tham số lastEventId rác → ưu tiên header, phát lại liên tục")
    void f08_012_uuTienHeader() throws Exception {
        seedWaiting("A-001", 1, 5);
        MvcResult first = openLobby(null, null);
        String cursor = frames(first).get(0).id();
        callNext();
        awaitEvent(first, "TICKET_CALLED");
        MvcResult again = openLobby(cursor, "abc");
        assertThat(eventNames(again)).containsExactly("TICKET_CALLED");
    }

    @Test
    @DisplayName("F08-014 Mở luồng vé điện tử với mã vé không tồn tại → 404")
    void f08_014_luongVeKhongTonTai() throws Exception {
        MvcResult r = mockMvc.perform(get(TicketEndpointConstant.PUBLIC_TICKETS_BASE + "/A-999/stream")
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, TENANT)).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(404);
    }

    // ------------------------------------------------------------------ Chức năng

    @Test
    @DisplayName("F08-015 Màn hình sảnh: vé đang gọi kèm số quầy, vé đang phục vụ; vé đã hoàn tất không hiển thị")
    void f08_015_noiDungManHinhSanh() throws Exception {
        seedTicket("A-001", 1, TicketCustomerType.WALK_IN, TicketStatus.CALLING, 10, null, "Quầy 01");
        seedTicket("A-002", 2, TicketCustomerType.APPOINTMENT, TicketStatus.SERVING, 20, fx.specialistStaffId(), "Quầy 02");
        seedTicket("A-003", 3, TicketCustomerType.WALK_IN, TicketStatus.COMPLETED, 40, null, "Quầy 01");
        JsonNode d = getDisplay(TENANT, null).path("data");
        assertThat(d.path("callingTickets").size()).isEqualTo(1);
        assertThat(d.path("callingTickets").get(0).path("ticketCode").asText()).isEqualTo("A-001");
        assertThat(d.path("callingTickets").get(0).path("counterLabel").asText()).isEqualTo("Quầy 01");
        assertThat(d.path("servingTickets").size()).isEqualTo(1);
        assertThat(d.path("servingTickets").get(0).path("ticketCode").asText()).isEqualTo("A-002");
        assertThat(d.toString()).doesNotContain("A-003");
    }

    @Test
    @DisplayName("F08-016 Màn hình sảnh có danh sách mã vé đang chờ (cột trái UI-03)")
    void f08_016_danhSachVeDangCho() throws Exception {
        seedTicket("A-001", 1, TicketCustomerType.WALK_IN, TicketStatus.CALLING, 10, null, "Quầy 01");
        seedWaiting("A-002", 2, 8);
        seedWaiting("A-003", 3, 4);
        JsonNode d = getDisplay(TENANT, null).path("data");
        assertThat(d.toString()).as("Dữ liệu màn hình sảnh phải có danh sách vé WAITING (A-002, A-003) cho cột trái UI-03")
                .contains("A-002").contains("A-003");
    }

    @Test
    @DisplayName("F08-017 Bảo mật: dữ liệu màn hình sảnh không lộ tên/SĐT khách, mã nội bộ, tên nhân viên")
    void f08_017_khongLoThongTinCaNhan() throws Exception {
        seedTicket("A-001", 1, TicketCustomerType.WALK_IN, TicketStatus.CALLING, 10, null, "Quầy 01");
        seedTicket("A-002", 2, TicketCustomerType.WALK_IN, TicketStatus.SERVING, 20, fx.specialistStaffId(), "Quầy 02");
        String body = getDisplay(TENANT, null).path("data").toString();
        assertThat(body).doesNotContain("Phạm Minh Tuấn").doesNotContain("0987654301").doesNotContain("0987654302")
                .doesNotContain("BS. Nguyễn Chuyên Viên").doesNotContain(fx.specialistStaffId());
    }

    @Test
    @DisplayName("F08-018 Kết nối luồng sảnh lần đầu → khung INITIAL_DISPLAY lý do COLD_START, có id và retry 3000 ms")
    void f08_018_ketNoiLanDau() throws Exception {
        seedTicket("A-001", 1, TicketCustomerType.WALK_IN, TicketStatus.CALLING, 10, null, "Quầy 01");
        MvcResult s = openLobby(null, null);
        assertThat(s.getResponse().getContentType()).startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
        Frame first = frames(s).get(0);
        assertThat(first.event()).isEqualTo("INITIAL_DISPLAY");
        assertThat(first.data().path("reason").asText()).isEqualTo("COLD_START");
        assertThat(first.id()).isNotBlank();
        assertThat(first.retry()).isEqualTo("3000");
        assertThat(first.data().path("display").path("callingTickets").get(0).path("ticketCode").asText()).isEqualTo("A-001");
    }

    @Test
    @DisplayName("F08-019 Nhân viên bấm gọi số → TV nhận TICKET_CALLED kèm lời mời \"Mời quý khách số A-001 đến Quầy 01 ...\"")
    void f08_019_tvNhanSuKienGoiSo() throws Exception {
        seedWaiting("A-001", 1, 5);
        MvcResult s = openLobby(null, null);
        callNext();
        Frame f = awaitEvent(s, "TICKET_CALLED");
        assertThat(f.data().path("announcementMessage").asText())
                .isEqualTo("Mời quý khách số A-001 đến Quầy 01 để làm thủ tục tiếp nhận.");
        assertThat(f.data().path("ticket").path("ticketCode").asText()).isEqualTo("A-001");
        assertThat(f.data().path("display").path("callingTickets").get(0).path("ticketCode").asText()).isEqualTo("A-001");
    }

    @Test
    @DisplayName("F08-020 Nhân viên bấm gọi lại → TV nhận TICKET_RECALLED kèm lời mời lặp lại")
    void f08_020_tvNhanSuKienGoiLai() throws Exception {
        TenantQueueTicket t = seedWaiting("A-001", 1, 5);
        MvcResult s = openLobby(null, null);
        callNext();
        awaitEvent(s, "TICKET_CALLED");
        assertThat(counterPost("/tickets/" + t.getId() + "/recall", Map.of()).getResponse().getStatus()).isEqualTo(200);
        Frame f = awaitEvent(s, "TICKET_RECALLED");
        assertThat(f.data().path("announcementMessage").asText())
                .isEqualTo("Mời quý khách số A-001 đến Quầy 01 để làm thủ tục tiếp nhận.");
        assertThat(f.data().path("ticket").path("recallCount").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("F08-021 Khách vắng mặt → TV nhận TICKET_NO_SHOW, số vé bị xóa khỏi khu vực đang gọi")
    void f08_021_vangMatXoaKhoiSanh() throws Exception {
        TenantQueueTicket t = seedWaiting("A-001", 1, 5);
        MvcResult s = openLobby(null, null);
        callNext();
        for (int i = 0; i < 3; i++) {
            counterPost("/tickets/" + t.getId() + "/recall", Map.of());
        }
        assertThat(counterPost("/tickets/" + t.getId() + "/no-show", Map.of()).getResponse().getStatus()).isEqualTo(200);
        Frame f = awaitEvent(s, "TICKET_NO_SHOW");
        assertThat(f.data().path("display").path("callingTickets").size()).isZero();
        assertThat(f.data().path("announcementMessage").isNull() || f.data().path("announcementMessage").isMissingNode()).isTrue();
    }

    @Test
    @DisplayName("F08-022 TV mất kết nối ngắn rồi nối lại bằng Last-Event-ID → nhận đủ TICKET_CALLED, TICKET_RECALLED theo thứ tự")
    void f08_022_noiLaiNhanSuKienBiLo() throws Exception {
        TenantQueueTicket t = seedWaiting("A-001", 1, 5);
        MvcResult first = openLobby(null, null);
        String cursor = frames(first).get(0).id();
        callNext();
        awaitEvent(first, "TICKET_CALLED");
        counterPost("/tickets/" + t.getId() + "/recall", Map.of());
        awaitEvent(first, "TICKET_RECALLED");
        MvcResult again = openLobby(cursor, null);
        assertThat(eventNames(again)).containsExactly("TICKET_CALLED", "TICKET_RECALLED");
    }

    @Test
    @DisplayName("F08-023 Cô lập tổ chức: TV của bv-tam-duc không nhận sự kiện gọi số của pk-alpha")
    void f08_023_coLapToChuc() throws Exception {
        ensureTenantSchemaProvisioned(OTHER_TENANT);
        seedWaiting("A-001", 1, 5);
        MvcResult other = openStream(LOBBY_STREAM, OTHER_TENANT, null, null);
        MvcResult mine = openLobby(null, null);
        callNext();
        awaitEvent(mine, "TICKET_CALLED");
        Thread.sleep(300);
        assertThat(eventNames(other)).containsExactly("INITIAL_DISPLAY");
    }

    @Test
    @DisplayName("F08-024 Vé điện tử: khi vé phía trước được gọi, số người chờ phía trước giảm 1 qua SSE (REQ-TICKET-03)")
    void f08_024_veDienTuGiamNguoiPhiaTruoc() throws Exception {
        seedWaiting("A-001", 1, 10);
        seedWaiting("A-002", 2, 5);
        MvcResult s = openStream(TicketEndpointConstant.PUBLIC_TICKETS_BASE + "/A-002/stream", TENANT, null, null);
        Frame snap = frames(s).get(0);
        assertThat(snap.event()).isEqualTo("INITIAL_SNAPSHOT");
        assertThat(snap.data().path("peopleAheadCount").asLong()).isEqualTo(1L);
        callNext();
        Frame f = awaitEvent(s, "TICKET_CALLED");
        assertThat(f.data().path("ticketCode").asText()).isEqualTo("A-002");
        assertThat(f.data().path("peopleAheadCount").asLong()).isEqualTo(0L);
        assertThat(f.data().path("status").asText()).isEqualTo("WAITING");
    }

    @Test
    @DisplayName("F08-025 Vé điện tử được gọi → sự kiện ưu tiên cao, rung, nhãn quầy và lời mời đúng mẫu SRS (REQ-NOTI-03)")
    void f08_025_veDienTuDuocGoi() throws Exception {
        seedWaiting("A-001", 1, 5);
        MvcResult s = openStream(TicketEndpointConstant.PUBLIC_TICKETS_BASE + "/A-001/stream", TENANT, null, null);
        callNext();
        Frame f = awaitEvent(s, "TICKET_CALLED");
        JsonNode d = f.data();
        assertThat(d.path("status").asText()).isEqualTo("CALLING");
        assertThat(d.path("highPriorityCall").asBoolean()).isTrue();
        assertThat(d.path("vibrateAlert").asBoolean()).isTrue();
        assertThat(d.path("counterLabel").asText()).isEqualTo("Quầy 01");
        String msg = d.path("alertMessage").asText();
        assertThat(msg).contains("A-001").contains("Quầy 01");
        assertThat(msg.startsWith("Kính mời Quý khách mang số vé") || msg.startsWith("Mời quý khách số"))
                .as("Lời mời trên vé điện tử phải theo mẫu REQ-NOTI-03/REQ-QC-01, thực tế: \"%s\"", msg).isTrue();
    }

    @Test
    @DisplayName("F08-027 Heartbeat: TV đang kết nối nhận khung chú thích \":heartbeat\" giữ kết nối")
    void f08_027_heartbeat() throws Exception {
        MvcResult s = openLobby(null, null);
        int sent = lobbySseBroadcaster.sendHeartbeats();
        assertThat(sent).isGreaterThanOrEqualTo(1);
        assertThat(frames(s).stream().anyMatch(f -> "heartbeat".equals(f.comment()))).isTrue();
    }
}
