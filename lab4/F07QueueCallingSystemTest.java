package com.nextturn.lab4;

import com.fasterxml.jackson.databind.JsonNode;
import com.nextturn.constant.QueueEndpointConstant;
import com.nextturn.constant.TenantHeaderConstant;
import com.nextturn.entity.TenantAppointment;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
import com.nextturn.entity.TenantTimeSlot;
import com.nextturn.enums.AppointmentStatus;
import com.nextturn.enums.TicketCustomerType;
import com.nextturn.enums.TicketStatus;
import com.nextturn.integration.BaseIntegrationTest;
import com.nextturn.repository.appointment.TenantAppointmentRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.queue.TenantQueueCallingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Lab 4 – Thực thi test case hộp đen F07 (Điều phối gọi số tại quầy, REQ-QC-01..04, UI-02) ở mức API
 * trên hệ thống thật: Spring Boot đầy đủ + MySQL 8.4 + Valkey (Testcontainers).
 * Mã được kiểm thử: repo NextTurn, branch main, commit 5a9c615. Mỗi @Test ứng với một ca trong sheet "F07 Gọi số" (Lab 1).
 * Dữ liệu nền: tổ chức pk-alpha, dịch vụ "Khám Nội Tổng Quát" (Tstandard 15 phút), 1 nhân viên quầy STAFF-001,
 * 1 chuyên viên STAFF-002 trực cả ngày; vé được seed trực tiếp vào tenant__queue_tickets với issued_at mong muốn.
 */
@DisplayName("F07 - Điều phối gọi số tại quầy (System Test mức API)")
class F07QueueCallingSystemTest extends BaseIntegrationTest {

    private static final String TENANT = "pk-alpha";

    @Autowired
    private TenantQueueTicketRepository ticketRepository;
    @Autowired
    private TenantAppointmentRepository appointmentRepository;
    @Autowired
    private TenantQueueCallingService queueCallingService;

    private ClinicFixture fx;
    private String counterAuth;

    @BeforeEach
    void seed() {
        fx = seedStandardClinicFixture(TENANT);
        counterAuth = registerStaffBearerToken("COUNTER_STAFF", fx.counterSub(), "counter@" + TENANT + ".internal", TENANT);
    }

    // ------------------------------------------------------------------ helpers

    private TenantQueueTicket seedTicket(String code, int seq, TicketCustomerType type, TicketStatus status,
                                         LocalDateTime issuedAt, String providerId, TenantAppointment appointment) {
        return executeInTenant(TENANT, () -> {
            TenantService svc = serviceRepository.findById(fx.serviceId()).orElseThrow();
            TenantStaff provider = providerId != null ? staffRepository.findById(providerId).orElseThrow() : null;
            LocalDateTime now = LocalDateTime.now();
            return ticketRepository.save(TenantQueueTicket.builder()
                    .id(UUID.randomUUID().toString()).ticketCode(code).sequenceNumber(seq).workDate(fx.workDate())
                    .service(svc).customerType(type).status(status).customerName("Khách " + code)
                    .customerPhone("09123456" + String.format("%02d", seq)).issuedAt(issuedAt).provider(provider)
                    .appointment(appointment)
                    .calledAt(status == TicketStatus.WAITING ? null : now.minusMinutes(1))
                    .servedAt(status == TicketStatus.SERVING ? now.minusMinutes(1) : null)
                    .version(0).build());
        });
    }

    private TenantQueueTicket seedWaiting(String code, int seq, TicketCustomerType type, long waitedMinutes) {
        return seedTicket(code, seq, type, TicketStatus.WAITING,
                LocalDateTime.now().minusMinutes(waitedMinutes).minusSeconds(5), null, null);
    }

    private TenantQueueTicket reload(String id) {
        return executeInTenant(TENANT, () -> ticketRepository.findById(id).orElseThrow());
    }

    private MockHttpServletRequestBuilder postJson(String path, Object body, String auth) throws Exception {
        MockHttpServletRequestBuilder b = post(QueueEndpointConstant.QUEUE_BASE + path)
                .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, TENANT)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body));
        return auth != null ? b.header("Authorization", auth) : b;
    }

    private MvcResult callNext(Map<String, Object> body) throws Exception {
        return mockMvc.perform(postJson(QueueEndpointConstant.CALL_NEXT, body, counterAuth)).andReturn();
    }

    private MvcResult callNext() throws Exception {
        return callNext(Map.of("serviceId", fx.serviceId(), "counterLabel", "Quầy 01"));
    }

    private MvcResult ticketAction(String ticketId, String action, Map<String, Object> body) throws Exception {
        return mockMvc.perform(postJson("/tickets/" + ticketId + "/" + action, body, counterAuth)).andReturn();
    }

    private JsonNode json(MvcResult r) throws Exception {
        return objectMapper.readTree(r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private void assertError(MvcResult r, int status, String errorCode) throws Exception {
        assertThat(r.getResponse().getStatus()).as("HTTP status").isEqualTo(status);
        assertThat(json(r).path("errorCode").asText()).as("errorCode").isEqualTo(errorCode);
    }

    // ------------------------------------------------------------------ Validation

    @Test
    @DisplayName("F07-007 Gọi số thiếu serviceId → 400 SYS_002 \"Mã dịch vụ không được để trống\"")
    void f07_007_goiSoThieuServiceId() throws Exception {
        seedWaiting("A-001", 1, TicketCustomerType.WALK_IN, 5);
        MvcResult r = callNext(Map.of("counterLabel", "Quầy 01"));
        assertError(r, 400, "SYS_002");
        assertThat(json(r).path("message").asText()).isEqualTo("Mã dịch vụ không được để trống");
    }

    @Test
    @DisplayName("F07-008 Gọi số với serviceId không tồn tại → 400 TICKET_010")
    void f07_008_serviceIdKhongTonTai() throws Exception {
        assertError(callNext(Map.of("serviceId", "svc-khong-ton-tai")), 400, "TICKET_010");
    }

    @Test
    @DisplayName("F07-009 Nhãn quầy 51 ký tự (vượt biên 50) → 400 SYS_002")
    void f07_009_nhanQuay51KyTu() throws Exception {
        seedWaiting("A-001", 1, TicketCustomerType.WALK_IN, 5);
        assertError(callNext(Map.of("serviceId", fx.serviceId(), "counterLabel", "Q".repeat(51))), 400, "SYS_002");
    }

    @Test
    @DisplayName("F07-010 Nhãn quầy đúng 50 ký tự (biên) → 200, nhãn được lưu nguyên vẹn")
    void f07_010_nhanQuay50KyTu() throws Exception {
        TenantQueueTicket t = seedWaiting("A-001", 1, TicketCustomerType.WALK_IN, 5);
        MvcResult r = callNext(Map.of("serviceId", fx.serviceId(), "counterLabel", "Q".repeat(50)));
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(reload(t.getId()).getCounterLabel()).isEqualTo("Q".repeat(50));
    }

    @Test
    @DisplayName("F07-011 Tiếp nhận với expectedVersion sai (99) → 409 QUEUE_012")
    void f07_011_expectedVersionSai() throws Exception {
        TenantQueueTicket t = seedWaiting("A-001", 1, TicketCustomerType.WALK_IN, 5);
        callNext();
        MvcResult r = ticketAction(t.getId(), "serve", Map.of("expectedVersion", 99));
        assertError(r, 409, "QUEUE_012");
        assertThat(reload(t.getId()).getStatus()).isEqualTo(TicketStatus.CALLING);
    }

    @Test
    @DisplayName("F07-012 Tiếp nhận vé không tồn tại → 404 TICKET_001")
    void f07_012_veKhongTonTai() throws Exception {
        assertError(ticketAction("tk-khong-ton-tai", "serve", Map.of()), 404, "TICKET_001");
    }

    @Test
    @DisplayName("F07-013 Gọi số với counterStaffId không tồn tại → phải bị từ chối, vé vẫn WAITING")
    void f07_013_counterStaffIdKhongTonTai() throws Exception {
        TenantQueueTicket t = seedWaiting("A-001", 1, TicketCustomerType.WALK_IN, 5);
        MvcResult r = callNext(Map.of("serviceId", fx.serviceId(), "counterStaffId", "staff-khong-ton-tai"));
        assertThat(r.getResponse().getStatus()).as("Mã nhân viên quầy không tồn tại phải bị từ chối (4xx)").isBetween(400, 499);
        assertThat(reload(t.getId()).getStatus()).isEqualTo(TicketStatus.WAITING);
    }

    @Test
    @DisplayName("F07-014 Gọi API gọi số không kèm token → 401")
    void f07_014_khongCoToken() throws Exception {
        MvcResult r = mockMvc.perform(postJson(QueueEndpointConstant.CALL_NEXT, Map.of("serviceId", fx.serviceId()), null)).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    @DisplayName("F07-015 Token vai trò END_USER gọi số → 403")
    void f07_015_vaiTroEndUser() throws Exception {
        seedWaiting("A-001", 1, TicketCustomerType.WALK_IN, 5);
        String userAuth = registerStaffBearerToken("END_USER", "user-sub-01", "khach@gmail.com", TENANT);
        MvcResult r = mockMvc.perform(postJson(QueueEndpointConstant.CALL_NEXT, Map.of("serviceId", fx.serviceId()), userAuth)).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("F07-016 Đánh vắng mặt khi mới gọi (0 lần gọi lại, < 3 phút) → 400 QUEUE_011")
    void f07_016_vangMatQuaSom() throws Exception {
        TenantQueueTicket t = seedWaiting("A-001", 1, TicketCustomerType.WALK_IN, 5);
        callNext();
        assertError(ticketAction(t.getId(), "no-show", Map.of()), 400, "QUEUE_011");
        assertThat(reload(t.getId()).getStatus()).isEqualTo(TicketStatus.CALLING);
    }

    // ------------------------------------------------------------------ Chức năng

    @Test
    @DisplayName("F07-017 Vé hẹn vừa check-in (100 điểm) được gọi trước vé vãng lai chờ 10 phút (50 điểm)")
    void f07_017_uuTienKhachHen() throws Exception {
        seedWaiting("A-001", 1, TicketCustomerType.WALK_IN, 10);
        seedWaiting("A-002", 2, TicketCustomerType.APPOINTMENT, 0);
        MvcResult r = callNext();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(r).path("data").path("ticketCode").asText()).isEqualTo("A-002");
        assertThat(json(r).path("data").path("status").asText()).isEqualTo("CALLING");
    }

    @Test
    @DisplayName("F07-018 Chống bỏ đói: vãng lai chờ 30 phút (150 điểm) được gọi trước khách hẹn vừa đến (100 điểm)")
    void f07_018_chongBoDoi() throws Exception {
        seedWaiting("A-001", 1, TicketCustomerType.APPOINTMENT, 0);
        seedWaiting("A-002", 2, TicketCustomerType.WALK_IN, 30);
        assertThat(json(callNext()).path("data").path("ticketCode").asText()).isEqualTo("A-002");
    }

    @Test
    @DisplayName("F07-019 Hai vé cùng 100 điểm (hẹn 0 phút, vãng lai 20 phút) → FIFO theo issued_at")
    void f07_019_hoaDiemFifo() throws Exception {
        seedWaiting("A-001", 1, TicketCustomerType.APPOINTMENT, 0);
        seedWaiting("A-002", 2, TicketCustomerType.WALK_IN, 20);
        assertThat(json(callNext()).path("data").path("ticketCode").asText()).isEqualTo("A-002");
    }

    @Test
    @DisplayName("F07-020 Hàng đợi trống → 404 QUEUE_008 \"Hàng đợi hiện đang trống...\"")
    void f07_020_hangDoiTrong() throws Exception {
        MvcResult r = callNext();
        assertError(r, 404, "QUEUE_008");
        assertThat(json(r).path("message").asText()).isEqualTo("Hàng đợi hiện đang trống, không có khách chờ gọi số.");
    }

    @Test
    @DisplayName("F07-021 Quầy đang có vé CALLING, gọi tiếp → 409 COUNTER_007")
    void f07_021_quayDangBan() throws Exception {
        seedWaiting("A-001", 1, TicketCustomerType.WALK_IN, 6);
        TenantQueueTicket second = seedWaiting("A-002", 2, TicketCustomerType.WALK_IN, 3);
        assertThat(callNext().getResponse().getStatus()).isEqualTo(200);
        MvcResult r = callNext();
        assertError(r, 409, "COUNTER_007");
        assertThat(json(r).path("message").asText())
                .isEqualTo("Quầy đang có lượt giao dịch chưa hoàn tất. Vui lòng xử lý xong lượt hiện tại trước khi gọi số kế tiếp.");
        assertThat(reload(second.getId()).getStatus()).isEqualTo(TicketStatus.WAITING);
    }

    @Test
    @DisplayName("F07-022 Chuyên viên duy nhất đang phục vụ khách khác → 409 QUEUE_009 nêu tên dịch vụ, không bốc vé")
    void f07_022_chuyenVienBanHet() throws Exception {
        seedTicket("A-001", 1, TicketCustomerType.WALK_IN, TicketStatus.SERVING, LocalDateTime.now().minusMinutes(20),
                fx.specialistStaffId(), null);
        TenantQueueTicket waiting = seedWaiting("A-002", 2, TicketCustomerType.WALK_IN, 5);
        MvcResult r = callNext();
        assertError(r, 409, "QUEUE_009");
        assertThat(json(r).path("message").asText()).contains("Khám Nội Tổng Quát").contains("đang bận");
        assertThat(reload(waiting.getId()).getStatus()).isEqualTo(TicketStatus.WAITING);
    }

    @Test
    @DisplayName("F07-023 Gọi lại: recall_count tăng 1, called_at giữ nguyên")
    void f07_023_goiLai() throws Exception {
        TenantQueueTicket t = seedWaiting("A-001", 1, TicketCustomerType.WALK_IN, 5);
        callNext();
        LocalDateTime calledAt = reload(t.getId()).getCalledAt();
        MvcResult r = ticketAction(t.getId(), "recall", Map.of());
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(r).path("data").path("recallCount").asInt()).isEqualTo(1);
        TenantQueueTicket after = reload(t.getId());
        assertThat(after.getRecallCount()).isEqualTo(1);
        assertThat(after.getCalledAt()).isEqualTo(calledAt);
        assertThat(after.getStatus()).isEqualTo(TicketStatus.CALLING);
    }

    @Test
    @DisplayName("F07-024 Gọi lại lần thứ 6 (vượt tối đa 5 lần theo UI-02) → phải bị từ chối")
    void f07_024_goiLaiQuaNamLan() throws Exception {
        TenantQueueTicket t = seedWaiting("A-001", 1, TicketCustomerType.WALK_IN, 5);
        callNext();
        for (int i = 1; i <= 5; i++) {
            assertThat(ticketAction(t.getId(), "recall", Map.of()).getResponse().getStatus()).isEqualTo(200);
        }
        MvcResult sixth = ticketAction(t.getId(), "recall", Map.of());
        assertThat(sixth.getResponse().getStatus()).as("Lần gọi lại thứ 6 phải bị từ chối (tối đa 5 lần)").isBetween(400, 499);
        assertThat(reload(t.getId()).getRecallCount()).isEqualTo(5);
    }

    @Test
    @DisplayName("F07-025 Tiếp nhận: CALLING → SERVING, gán chuyên viên STAFF-002, served_at, version tăng 1")
    void f07_025_tiepNhanChuyenGiao() throws Exception {
        TenantQueueTicket t = seedWaiting("A-001", 1, TicketCustomerType.WALK_IN, 5);
        int v = json(callNext()).path("data").path("version").asInt();
        MvcResult r = ticketAction(t.getId(), "serve", Map.of("expectedVersion", v));
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        JsonNode d = json(r).path("data");
        assertThat(d.path("status").asText()).isEqualTo("SERVING");
        assertThat(d.path("providerId").asText()).isEqualTo(fx.specialistStaffId());
        assertThat(d.path("version").asInt()).isEqualTo(v + 1);
        assertThat(reload(t.getId()).getServedAt()).isNotNull();
    }

    @Test
    @DisplayName("F07-026 Hoàn tất: SERVING → COMPLETED, ghi completed_at, actual_duration; chuyên viên được giải phóng để gọi số tiếp")
    void f07_026_hoanTat() throws Exception {
        TenantQueueTicket t = seedWaiting("A-001", 1, TicketCustomerType.WALK_IN, 8);
        TenantQueueTicket next = seedWaiting("A-002", 2, TicketCustomerType.WALK_IN, 2);
        int v = json(callNext()).path("data").path("version").asInt();
        v = json(ticketAction(t.getId(), "serve", Map.of("expectedVersion", v))).path("data").path("version").asInt();
        MvcResult r = ticketAction(t.getId(), "complete", Map.of("expectedVersion", v));
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        TenantQueueTicket done = reload(t.getId());
        assertThat(done.getStatus()).isEqualTo(TicketStatus.COMPLETED);
        assertThat(done.getCompletedAt()).isNotNull();
        assertThat(done.getActualDuration()).isNotNull().isGreaterThanOrEqualTo(0);
        assertThat(done.getAutoCompleted()).isFalse();
        MvcResult again = callNext();
        assertThat(again.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(again).path("data").path("ticketCode").asText()).isEqualTo(next.getTicketCode());
    }

    @Test
    @DisplayName("F07-027 Vắng mặt sau 3 lần gọi lại → NO_SHOW; lịch hẹn liên kết cũng chuyển NO_SHOW")
    void f07_027_vangMatDongBoLichHen() throws Exception {
        TenantAppointment appt = executeInTenant(TENANT, () -> {
            TenantService svc = serviceRepository.findById(fx.serviceId()).orElseThrow();
            TenantTimeSlot slot = timeSlotRepository.findById(fx.slotId()).orElseThrow();
            return appointmentRepository.save(TenantAppointment.builder().id(UUID.randomUUID().toString())
                    .appointmentCode("APT-F07-027").service(svc).slot(slot).customerName("Nguyễn Thị Hồng")
                    .customerPhone("0912345678").qrToken(UUID.randomUUID().toString())
                    .status(AppointmentStatus.CHECKED_IN).build());
        });
        TenantQueueTicket t = seedTicket("A-001", 1, TicketCustomerType.APPOINTMENT, TicketStatus.WAITING,
                LocalDateTime.now().minusMinutes(2), null, appt);
        callNext();
        for (int i = 0; i < 3; i++) {
            ticketAction(t.getId(), "recall", Map.of());
        }
        MvcResult r = ticketAction(t.getId(), "no-show", Map.of());
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(r).path("data").path("status").asText()).isEqualTo("NO_SHOW");
        assertThat(reload(t.getId()).getStatus()).isEqualTo(TicketStatus.NO_SHOW);
        AppointmentStatus apptStatus = executeInTenant(TENANT,
                () -> appointmentRepository.findById(appt.getId()).orElseThrow().getStatus());
        assertThat(apptStatus).isEqualTo(AppointmentStatus.NO_SHOW);
    }

    @Test
    @DisplayName("F07-028 Tác vụ nền tự hoàn tất vé SERVING quá 1,5 × 15 phút (23 phút) → COMPLETED, auto_completed = true")
    void f07_028_tuDongHoanTat() throws Exception {
        TenantQueueTicket overdue = seedTicket("A-001", 1, TicketCustomerType.WALK_IN, TicketStatus.SERVING,
                LocalDateTime.now().minusMinutes(40), fx.specialistStaffId(), null);
        executeInTenant(TENANT, () -> {
            TenantQueueTicket t = ticketRepository.findById(overdue.getId()).orElseThrow();
            t.setServedAt(LocalDateTime.now().minusMinutes(23));
            return ticketRepository.save(t);
        });
        int count = executeInTenant(TENANT, () -> queueCallingService.autoCompleteOverdueTickets());
        assertThat(count).isEqualTo(1);
        TenantQueueTicket after = reload(overdue.getId());
        assertThat(after.getStatus()).isEqualTo(TicketStatus.COMPLETED);
        assertThat(after.getAutoCompleted()).isTrue();
        assertThat(after.getCompletedAt()).isNotNull();
    }

    @Test
    @DisplayName("F07-029 Hai nhân viên cùng lúc tiếp nhận một vé (cùng version) → 1 thành công, 1 nhận 409")
    void f07_029_xungDotDongThoi() throws Exception {
        TenantQueueTicket t = seedWaiting("A-001", 1, TicketCustomerType.WALK_IN, 5);
        int v = json(callNext()).path("data").path("version").asInt();
        CountDownLatch gate = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 2; i++) {
                Callable<Integer> task = () -> {
                    gate.await(10, TimeUnit.SECONDS);
                    return ticketAction(t.getId(), "serve", Map.of("expectedVersion", v)).getResponse().getStatus();
                };
                futures.add(pool.submit(task));
            }
            gate.countDown();
            List<Integer> codes = new ArrayList<>();
            for (Future<Integer> f : futures) {
                codes.add(f.get(30, TimeUnit.SECONDS));
            }
            assertThat(codes).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(reload(t.getId()).getStatus()).isEqualTo(TicketStatus.SERVING);
    }

    @Test
    @DisplayName("F07-030 Bảng Kanban: cột Đang chờ sắp theo điểm ưu tiên giảm dần, có tải chuyên viên")
    void f07_030_bangKanban() throws Exception {
        seedWaiting("A-001", 1, TicketCustomerType.WALK_IN, 10);
        seedWaiting("A-002", 2, TicketCustomerType.APPOINTMENT, 1);
        seedWaiting("A-003", 3, TicketCustomerType.WALK_IN, 30);
        MvcResult r = mockMvc.perform(get(QueueEndpointConstant.QUEUE_BASE + QueueEndpointConstant.BOARD)
                .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, TENANT).header("Authorization", counterAuth)
                .param("serviceId", fx.serviceId())).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        JsonNode d = json(r).path("data");
        List<String> order = new ArrayList<>();
        d.path("waitingTickets").forEach(n -> order.add(n.path("ticketCode").asText()));
        assertThat(order).containsExactly("A-003", "A-002", "A-001");
        assertThat(d.path("specialists").size()).isEqualTo(1);
        assertThat(d.path("specialists").get(0).path("available").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("F07-031 Nhân viên pk-alpha gửi X-Tenant-Code của tổ chức khác → 403 ADMIN_002")
    void f07_031_coLapToChuc() throws Exception {
        MvcResult r = mockMvc.perform(post(QueueEndpointConstant.QUEUE_BASE + QueueEndpointConstant.CALL_NEXT)
                .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, "bv-tam-duc").header("Authorization", counterAuth)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("serviceId", fx.serviceId())))).andReturn();
        assertError(r, 403, "ADMIN_002");
    }
}
