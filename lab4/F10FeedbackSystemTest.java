package com.nextturn.lab4;

import com.fasterxml.jackson.databind.JsonNode;
import com.nextturn.constant.FeedbackEndpointConstant;
import com.nextturn.constant.QueueEndpointConstant;
import com.nextturn.constant.TenantHeaderConstant;
import com.nextturn.constant.ValkeyKeyConstant;
import com.nextturn.dto.queue.CallNextTicketRequest;
import com.nextturn.dto.queue.ServeTicketRequest;
import com.nextturn.dto.queue.TicketTransitionRequest;
import com.nextturn.entity.TenantAppointment;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
import com.nextturn.entity.TenantTimeSlot;
import com.nextturn.enums.AppointmentStatus;
import com.nextturn.enums.TicketCustomerType;
import com.nextturn.enums.TicketStatus;
import com.nextturn.enums.TimeSlotStatus;
import com.nextturn.integration.BaseIntegrationTest;
import com.nextturn.repository.appointment.TenantAppointmentRepository;
import com.nextturn.repository.feedback.TenantFeedbackRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.tenant.impl.TenantDatabaseProvisioningServiceImpl;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Lab 4 – Thực thi test case hộp đen F10 – Khảo sát và đánh giá dịch vụ (REQ-FEEDBACK-01 … REQ-FEEDBACK-04)
 * ở mức API trên hệ thống thật (Spring Boot + MySQL 8.4 + Valkey qua Testcontainers).
 * Mỗi phương thức ứng với một test case trong "01_NextTurn_BlackBoxTest.xlsx", sheet F10.
 */
@TestPropertySource(properties = {
        "spring.mail.host=smtp.nextturn.test",
        "spring.mail.username=no-reply@nextturn.test"
})
@DisplayName("F10 – Khảo sát và đánh giá dịch vụ (kiểm thử hệ thống)")
class F10FeedbackSystemTest extends BaseIntegrationTest {

    private static final String PUBLIC = FeedbackEndpointConstant.PUBLIC_FEEDBACK_BASE;
    private static final String ADMIN = FeedbackEndpointConstant.TENANT_FEEDBACK_BASE;

    @Autowired
    private TenantQueueTicketRepository ticketRepository;

    @Autowired
    private TenantAppointmentRepository appointmentRepository;

    @Autowired
    private TenantFeedbackRepository feedbackRepository;

    private ClinicFixture fx;
    private String adminAuth;
    private String counterAuth;
    private int seq;

    @BeforeEach
    void seed() {
        fx = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        adminAuth = registerStaffBearerToken("TENANT_ADMIN", fx.adminSub(), "admin@" + fx.tenantCode() + ".internal", fx.tenantCode());
        counterAuth = registerStaffBearerToken("COUNTER_STAFF", fx.counterSub(), "counter@" + fx.tenantCode() + ".internal", fx.tenantCode());
        when(javaMailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage((Session) null));
        seq = 0;
    }

    // ------------------------------------------------------------------ helpers

    /** Vé đã phục vụ xong (hoặc ở trạng thái {@code status}) có feedback_token hết hạn tại {@code expiresAt}. */
    private String seedTicket(String token, LocalDateTime expiresAt, TicketStatus status) {
        int n = ++seq;
        return executeInTenant(fx.tenantCode(), () -> {
            TenantService svc = serviceRepository.findById(fx.serviceId()).orElseThrow();
            TenantStaff provider = staffRepository.findById(fx.specialistStaffId()).orElseThrow();
            LocalDateTime now = LocalDateTime.now();
            TenantQueueTicket t = ticketRepository.save(TenantQueueTicket.builder().id(UUID.randomUUID().toString())
                    .ticketCode(String.format("A-%03d", n)).sequenceNumber(n).workDate(fx.workDate()).service(svc).provider(provider)
                    .customerName("Nguyễn Thị Hồng").customerPhone("0912345678").customerType(TicketCustomerType.WALK_IN)
                    .status(status).issuedAt(now.minusMinutes(40)).calledAt(now.minusMinutes(30)).servedAt(now.minusMinutes(25))
                    .completedAt(status == TicketStatus.COMPLETED ? now.minusMinutes(5) : null)
                    .feedbackToken(token).feedbackTokenExpiresAt(expiresAt).build());
            return t.getId();
        });
    }

    private String seedCompleted(String token) {
        return seedTicket(token, LocalDateTime.now().plusHours(23), TicketStatus.COMPLETED);
    }

    private static Map<String, Object> rating(Object score, String comment) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ratingScore", score);
        if (comment != null) {
            m.put("comment", comment);
        }
        return m;
    }

    private ResultActions submit(String token, Object body) throws Exception {
        return mockMvc.perform(post(PUBLIC + "/" + token)
                .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body instanceof String s ? s : objectMapper.writeValueAsString(body)));
    }

    private ResultActions openForm(String token) throws Exception {
        return mockMvc.perform(get(PUBLIC + "/" + token).header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode()));
    }

    private ResultActions admin(MockHttpServletRequestBuilder req, String auth) throws Exception {
        return mockMvc.perform(req.header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode()).header("Authorization", auth));
    }

    /** Gửi lần lượt các đánh giá (mỗi đánh giá một vé riêng), trả về id các bản ghi feedback. */
    private List<String> submitScores(int... scores) throws Exception {
        List<String> ids = new ArrayList<>();
        for (int s : scores) {
            String token = "tok-" + UUID.randomUUID();
            seedCompleted(token);
            MvcResult r = submit(token, rating(s, null)).andExpect(status().isCreated()).andReturn();
            ids.add(parseJsonData(r.getResponse().getContentAsString()).get("id").asText());
        }
        return ids;
    }

    private JsonNode summary(String query) throws Exception {
        MvcResult r = admin(get(ADMIN + FeedbackEndpointConstant.FEEDBACK_SUMMARY + (query.isEmpty() ? "" : "?" + query)), adminAuth)
                .andExpect(status().isOk()).andReturn();
        return parseJsonData(r.getResponse().getContentAsString());
    }

    private JsonNode search(String query) throws Exception {
        MvcResult r = admin(get(ADMIN + (query.isEmpty() ? "" : "?" + query)), adminAuth).andExpect(status().isOk()).andReturn();
        return parseJsonData(r.getResponse().getContentAsString());
    }

    /** Tổng số phần tử của trang kết quả (hỗ trợ cả dạng PageImpl và PagedModel). */
    private static long total(JsonNode page) {
        return page.has("totalElements") ? page.get("totalElements").asLong() : page.path("page").path("totalElements").asLong();
    }

    private String schema() {
        return "`" + TenantDatabaseProvisioningServiceImpl.resolveSchemaName(fx.tenantCode()) + "`";
    }

    private void setFeedbackCreatedAt(String feedbackId, LocalDateTime at) throws Exception {
        try (Connection c = masterDataSource.getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE " + schema() + ".tenant__feedbacks SET created_at = ? WHERE id = ?")) {
            ps.setTimestamp(1, Timestamp.valueOf(at));
            ps.setString(2, feedbackId);
            assertThat(ps.executeUpdate()).isEqualTo(1);
        }
    }

    private long sumColumn(String table, String column, String whereCol, String whereVal) throws Exception {
        try (Connection c = masterDataSource.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT COALESCE(SUM(" + column + "), 0) FROM " + schema() + "." + table
                     + " WHERE " + whereCol + " = ?")) {
            ps.setString(1, whereVal);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static void waitUntil(BooleanSupplier condition, String message) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Hết thời gian chờ: " + message);
    }

    private JsonNode queuePost(String path, Object body) throws Exception {
        MvcResult res = mockMvc.perform(post(QueueEndpointConstant.QUEUE_BASE + path)
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                        .header("Authorization", counterAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn();
        return parseJsonData(res.getResponse().getContentAsString());
    }

    // ------------------------------------------------------------------ Kiểm tra dữ liệu nhập (Validation)

    @Test
    @DisplayName("F10-005 Bỏ trống số sao đánh giá")
    void f10_005_boTrongSoSao() throws Exception {
        seedCompleted("tok-005");
        submit("tok-005", rating(null, "Tốt")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_002"));
        assertThat(feedbackCount()).isZero();
    }

    @Test
    @DisplayName("F10-006 Số sao ngoài miền giá trị (0 và 6)")
    void f10_006_soSaoNgoaiMienGiaTri() throws Exception {
        seedCompleted("tok-006");
        submit("tok-006", rating(0, null)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("SYS_002"));
        submit("tok-006", rating(6, null)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("SYS_002"));
        assertThat(feedbackCount()).isZero();
    }

    @Test
    @DisplayName("F10-007 Số sao tại biên hợp lệ (1 và 5)")
    void f10_007_soSaoTaiBienHopLe() throws Exception {
        seedCompleted("tok-007a");
        seedCompleted("tok-007b");
        submit("tok-007a", rating(1, null)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.ratingScore").value(1)).andExpect(jsonPath("$.data.negativeFlag").value(true));
        submit("tok-007b", rating(5, null)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.ratingScore").value(5)).andExpect(jsonPath("$.data.negativeFlag").value(false));
    }

    @Test
    @DisplayName("F10-008 Số sao không phải số nguyên (4.5)")
    void f10_008_soSaoKhongPhaiSoNguyen() throws Exception {
        seedCompleted("tok-008");
        submit("tok-008", "{\"ratingScore\": 4.5}").andExpect(status().isBadRequest());
        assertThat(feedbackCount()).as("Điểm 4.5 không được lưu thành bản ghi đánh giá").isZero();
    }

    @Test
    @DisplayName("F10-009 Nhận xét dài 500 / 501 ký tự")
    void f10_009_nhanXetDai500Va501KyTu() throws Exception {
        seedCompleted("tok-009a");
        seedCompleted("tok-009b");
        submit("tok-009a", rating(4, "x".repeat(501))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_002"));
        submit("tok-009b", rating(4, "x".repeat(500))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.comment").value("x".repeat(500)));
    }

    @Test
    @DisplayName("F10-010 Nhận xét chứa thẻ <script> và thẻ HTML")
    void f10_010_nhanXetChuaTheScriptVaHtml() throws Exception {
        seedCompleted("tok-010");
        submit("tok-010", rating(4, "<b>Phục vụ tốt</b><script>alert('xss')</script><a href=\"javascript:alert(1)\">link</a>"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.comment").value("Phục vụ tốtlink"));
    }

    @Test
    @DisplayName("F10-011 Nhận xét chứa thuộc tính sự kiện lồng nhau (oonerror=nerror=)")
    void f10_011_nhanXetChuaThuocTinhSuKienLongNhau() throws Exception {
        seedCompleted("tok-011");
        MvcResult r = submit("tok-011", rating(1, "Tệ <img src=x oonerror=nerror=alert(document.cookie)//"))
                .andExpect(status().isCreated()).andReturn();
        String stored = parseJsonData(r.getResponse().getContentAsString()).get("comment").asText();
        assertThat(stored).as("Nhận xét lưu vào CSDL vẫn còn thuộc tính sự kiện").doesNotContainPattern("(?i)on\\w+\\s*=");
    }

    @Test
    @DisplayName("F10-012 Mã đánh giá (token) không tồn tại")
    void f10_012_maDanhGiaKhongTonTai() throws Exception {
        openForm("khong-ton-tai").andExpect(status().isNotFound()).andExpect(jsonPath("$.errorCode").value("FEEDBACK_001"));
        submit("khong-ton-tai", rating(5, null)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("FEEDBACK_001"))
                .andExpect(jsonPath("$.message").value("Liên kết đánh giá không tồn tại hoặc không hợp lệ."));
    }

    @Test
    @DisplayName("F10-013 Tra cứu đánh giá với ratingScore không phải số")
    void f10_013_traCuuVoiRatingscoreKhongPhaiSo() throws Exception {
        admin(get(ADMIN + "?ratingScore=abc"), adminAuth).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_006"));
        admin(get(ADMIN + "?fromDate=2026-13-01"), adminAuth).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_006"));
    }

    @Test
    @DisplayName("F10-014 Nhân viên quầy truy cập API quản lý đánh giá")
    void f10_014_nhanVienQuayTruyCapApiQuanLyDanhGia() throws Exception {
        admin(get(ADMIN), counterAuth).andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("SYS_009"));
        admin(get(ADMIN + FeedbackEndpointConstant.FEEDBACK_SUMMARY), counterAuth).andExpect(status().isForbidden());
        mockMvc.perform(get(ADMIN).header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode()))
                .andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ Chức năng

    @Test
    @DisplayName("F10-015 Hoàn tất vé: sinh feedback_token hạn 24 giờ và gửi email khảo sát")
    void f10_015_hoanTatVeSinhTokenVaGuiEmailKhaoSat() throws Exception {
        String ticketId = executeInTenant(fx.tenantCode(), () -> {
            TenantService svc = serviceRepository.findById(fx.serviceId()).orElseThrow();
            TenantTimeSlot slot = timeSlotRepository.findById(fx.slotId()).orElseThrow();
            slot.setStatus(TimeSlotStatus.BOOKED);
            slot.setBookedCount(1);
            timeSlotRepository.save(slot);
            TenantAppointment apt = appointmentRepository.save(TenantAppointment.builder().id(UUID.randomUUID().toString())
                    .appointmentCode("APT-FB-001").service(svc).slot(slot).customerName("Nguyễn Thị Hồng")
                    .customerPhone("0912345678").customerEmail("hong@example.com").qrToken("qr-fb-001")
                    .status(AppointmentStatus.CHECKED_IN).build());
            return ticketRepository.save(TenantQueueTicket.builder().id(UUID.randomUUID().toString()).ticketCode("B-001")
                    .sequenceNumber(1).workDate(fx.workDate()).service(svc).appointment(apt).customerName("Nguyễn Thị Hồng")
                    .customerPhone("0912345678").customerType(TicketCustomerType.APPOINTMENT).status(TicketStatus.WAITING)
                    .issuedAt(LocalDateTime.now().minusMinutes(5)).build()).getId();
        });
        JsonNode called = queuePost(QueueEndpointConstant.CALL_NEXT,
                CallNextTicketRequest.builder().serviceId(fx.serviceId()).counterLabel("Quầy 02").build());
        JsonNode serving = queuePost("/tickets/" + ticketId + "/serve",
                ServeTicketRequest.builder().expectedVersion(called.get("version").asInt()).build());
        JsonNode done = queuePost("/tickets/" + ticketId + "/complete",
                TicketTransitionRequest.builder().expectedVersion(serving.get("version").asInt()).build());
        assertThat(done.get("status").asText()).isEqualTo("COMPLETED");

        TenantQueueTicket t = executeInTenant(fx.tenantCode(), () -> ticketRepository.findById(ticketId).orElseThrow());
        assertThat(t.getFeedbackToken()).isNotBlank();
        assertThat(Duration.between(t.getCompletedAt(), t.getFeedbackTokenExpiresAt()).toHours()).isEqualTo(24);

        waitUntil(() -> mockingDetails(javaMailSender).getInvocations().stream()
                .anyMatch(i -> i.getMethod().getName().equals("send")), "chưa gửi email khảo sát");
        ArgumentCaptor<MimeMessage> mail = ArgumentCaptor.forClass(MimeMessage.class);
        verify(javaMailSender, atLeast(1)).send(mail.capture());
        assertThat(mail.getValue().getAllRecipients()[0].toString()).isEqualTo("hong@example.com");
        assertThat(mail.getValue().getSubject()).isEqualTo("Đánh giá trải nghiệm dịch vụ Khám Nội Tổng Quát");
        assertThat(redisTemplate.opsForValue().get(ValkeyKeyConstant.feedbackTokenKey(t.getFeedbackToken())))
                .isEqualTo(fx.tenantCode() + ":" + ticketId);
        waitUntil(() -> logCount("FEEDBACK_SURVEY") == 1, "chưa ghi nhật ký FEEDBACK_SURVEY");
    }

    private long logCount(String templateCode) {
        try (Connection c = masterDataSource.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM " + schema() + ".tenant__notification_logs WHERE template_code = ?")) {
            ps.setString(1, templateCode);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private long feedbackCount() {
        return executeInTenant(fx.tenantCode(), () -> feedbackRepository.count());
    }

    @Test
    @DisplayName("F10-016 Mở biểu mẫu đánh giá bằng token hợp lệ")
    void f10_016_moBieuMauDanhGiaBangTokenHopLe() throws Exception {
        String ticketId = seedCompleted("tok-016");
        openForm("tok-016").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ticketId").value(ticketId))
                .andExpect(jsonPath("$.data.ticketCode").value("A-001"))
                .andExpect(jsonPath("$.data.serviceName").value("Khám Nội Tổng Quát"))
                .andExpect(jsonPath("$.data.providerName").value("BS. Nguyễn Chuyên Viên"))
                .andExpect(jsonPath("$.data.expiresAt").isNotEmpty())
                .andExpect(jsonPath("$.data.availableCriteriaTags.length()").value(3))
                .andExpect(jsonPath("$.data.availableCriteriaTags[0]").value("Thái độ phục vụ"));
    }

    @Test
    @DisplayName("F10-017 Gửi đánh giá hợp lệ kèm tiêu chí và nhận xét")
    void f10_017_guiDanhGiaHopLe() throws Exception {
        String ticketId = seedCompleted("tok-017");
        Map<String, Object> body = rating(5, "Nhân viên tư vấn nhiệt tình, nhanh chóng.");
        body.put("criteriaRatings", Map.of("Thái độ phục vụ", 5, "Thời gian chờ", 4, "Không gian cơ sở", 5));
        submit("tok-017", body).andExpect(status().isCreated())
                .andExpect(jsonPath("$.message").value("Cảm ơn Quý khách đã gửi đánh giá chất lượng dịch vụ!"))
                .andExpect(jsonPath("$.data.ticketId").value(ticketId))
                .andExpect(jsonPath("$.data.serviceId").value(fx.serviceId()))
                .andExpect(jsonPath("$.data.providerId").value(fx.specialistStaffId()))
                .andExpect(jsonPath("$.data.criteriaRatings['Thời gian chờ']").value(4));
        executeInTenant(fx.tenantCode(), () -> {
            var fb = feedbackRepository.findByFeedbackToken("tok-017").orElseThrow();
            assertThat(fb.getRatingScore()).isEqualTo(5);
            assertThat(fb.getComment()).isEqualTo("Nhân viên tư vấn nhiệt tình, nhanh chóng.");
            assertThat(fb.getCreatedAt()).isNotNull();
            return null;
        });
    }

    @Test
    @DisplayName("F10-018 Gửi lại / mở lại đường dẫn đã đánh giá")
    void f10_018_guiLaiMoLaiDuongDanDaDanhGia() throws Exception {
        seedCompleted("tok-018");
        submit("tok-018", rating(4, null)).andExpect(status().isCreated());
        submit("tok-018", rating(2, null)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("FEEDBACK_003"))
                .andExpect(jsonPath("$.message").value("Bạn đã hoàn thành đánh giá cho lượt phục vụ này. Xin chân thành cảm ơn!"));
        openForm("tok-018").andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("FEEDBACK_003"));
        assertThat(feedbackCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("F10-019 Đường dẫn đánh giá đã quá 24 giờ")
    void f10_019_duongDanDanhGiaDaQua24Gio() throws Exception {
        seedTicket("tok-019", LocalDateTime.now().minusMinutes(1), TicketStatus.COMPLETED);
        openForm("tok-019").andExpect(status().isGone()).andExpect(jsonPath("$.errorCode").value("FEEDBACK_002"));
        submit("tok-019", rating(5, null)).andExpect(status().isGone())
                .andExpect(jsonPath("$.errorCode").value("FEEDBACK_002"))
                .andExpect(jsonPath("$.message").value("Phiên đánh giá cho lượt phục vụ này đã hết hạn."));
        assertThat(feedbackCount()).isZero();
    }

    @Test
    @DisplayName("F10-020 Đường dẫn còn hạn 1 phút vẫn gửi được")
    void f10_020_duongDanConHan1PhutVanGuiDuoc() throws Exception {
        seedTicket("tok-020", LocalDateTime.now().plusMinutes(1), TicketStatus.COMPLETED);
        submit("tok-020", rating(3, null)).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("F10-021 Vé chưa hoàn tất không được đánh giá")
    void f10_021_veChuaHoanTatKhongDuocDanhGia() throws Exception {
        seedTicket("tok-021", LocalDateTime.now().plusHours(23), TicketStatus.SERVING);
        submit("tok-021", rating(5, null)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("FEEDBACK_005"));
    }

    @Test
    @DisplayName("F10-022 Mở đường dẫn không kèm mã cơ sở: tự xác định cơ sở qua Valkey")
    void f10_022_moDuongDanKhongKemMaCoSo() throws Exception {
        String ticketId = seedCompleted("tok-022");
        redisTemplate.opsForValue().set(ValkeyKeyConstant.feedbackTokenKey("tok-022"), fx.tenantCode() + ":" + ticketId);
        mockMvc.perform(get(PUBLIC + "/tok-022")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ticketId").value(ticketId));
        mockMvc.perform(post(PUBLIC + "/tok-022").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(rating(5, null))))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("F10-023 Tổng hợp chỉ số hài lòng (điểm trung bình, CSAT, phân bổ sao)")
    void f10_023_tongHopChiSoHaiLong() throws Exception {
        submitScores(5, 4, 3, 2, 1, 5);
        JsonNode s = summary("");
        assertThat(s.get("totalFeedbacks").asLong()).isEqualTo(6);
        assertThat(s.get("averageRating").asDouble()).isEqualTo(3.3);
        assertThat(s.get("csatPercentage").asDouble()).isEqualTo(50.0);
        assertThat(s.get("negativeCount").asLong()).isEqualTo(2);
        assertThat(s.get("ratingDistribution").get("5").asLong()).isEqualTo(2);
        assertThat(s.get("ratingDistribution").get("3").asLong()).isEqualTo(1);
    }

    @Test
    @DisplayName("F10-024 Bộ đệm tổng hợp được làm mới khi có đánh giá mới")
    void f10_024_boDemTongHopDuocLamMoi() throws Exception {
        submitScores(5, 5);
        assertThat(summary("").get("totalFeedbacks").asLong()).isEqualTo(2);
        assertThat(redisTemplate.hasKey(ValkeyKeyConstant.feedbackCsatKey(fx.tenantCode()))).isTrue();
        submitScores(1);
        JsonNode s = summary("");
        assertThat(s.get("totalFeedbacks").asLong()).isEqualTo(3);
        assertThat(s.get("csatPercentage").asDouble()).isEqualTo(66.7);
    }

    @Test
    @DisplayName("F10-025 Lọc đánh giá tiêu cực, theo số sao và theo dịch vụ")
    void f10_025_locDanhGiaTieuCucTheoSoSaoVaDichVu() throws Exception {
        submitScores(5, 4, 2, 1, 1);
        JsonNode neg = search("negativeOnly=true");
        assertThat(total(neg)).isEqualTo(3);
        neg.get("content").forEach(f -> assertThat(f.get("negativeFlag").asBoolean()).isTrue());
        assertThat(total(search("ratingScore=1"))).isEqualTo(2);
        assertThat(total(search("serviceId=" + fx.serviceId()))).isEqualTo(5);
        assertThat(total(search("serviceId=khong-ton-tai"))).isZero();
        assertThat(search("providerId=" + fx.specialistStaffId() + "&size=2").get("content").size()).isEqualTo(2);
        JsonNode s = summary("negativeOnly=true");
        assertThat(s.get("totalFeedbacks").asLong()).isEqualTo(3);
        assertThat(s.get("averageRating").asDouble()).isEqualTo(1.3);
    }

    @Test
    @DisplayName("F10-026 Lọc theo khoảng ngày: biên 00:00 và 23:59:59")
    void f10_026_locTheoKhoangNgayBien() throws Exception {
        List<String> ids = submitScores(5, 4, 1, 2);
        LocalDate d = LocalDate.of(2026, 12, 1);
        setFeedbackCreatedAt(ids.get(0), d.atStartOfDay());                    // 01/12 00:00:00 – thuộc khoảng
        setFeedbackCreatedAt(ids.get(1), d.atTime(23, 59, 59));                // 01/12 23:59:59 – thuộc khoảng
        setFeedbackCreatedAt(ids.get(2), d.plusDays(1).atStartOfDay());        // 02/12 00:00:00 – ngoài khoảng
        setFeedbackCreatedAt(ids.get(3), d.minusDays(1).atTime(23, 59, 59));   // 30/11 23:59:59 – ngoài khoảng
        JsonNode page = search("fromDate=2026-12-01&toDate=2026-12-01");
        List<String> createdAts = new ArrayList<>();
        page.get("content").forEach(f -> createdAts.add(f.get("createdAt").asText()));
        assertThat(total(page)).as("Chỉ 2 đánh giá trong ngày 01/12, nhận được createdAt = " + createdAts).isEqualTo(2);
        JsonNode s = summary("fromDate=2026-12-01&toDate=2026-12-01");
        assertThat(s.get("totalFeedbacks").asLong()).isEqualTo(2);
        assertThat(s.get("averageRating").asDouble()).isEqualTo(4.5);
    }

    @Test
    @DisplayName("F10-027 Đồng bộ bảng tổng hợp theo ngày của dịch vụ và nhân viên")
    void f10_027_dongBoBangTongHopTheoNgay() throws Exception {
        submitScores(5, 4, 1);
        assertThat(sumColumn("tenant__analytics_daily_services", "feedback_count", "service_id", fx.serviceId())).isEqualTo(3);
        assertThat(sumColumn("tenant__analytics_daily_services", "rating_5_count", "service_id", fx.serviceId())).isEqualTo(1);
        assertThat(sumColumn("tenant__analytics_daily_services", "rating_1_count", "service_id", fx.serviceId())).isEqualTo(1);
        assertThat(sumColumn("tenant__analytics_daily_staffs", "total_feedback_count", "staff_id", fx.specialistStaffId())).isEqualTo(3);
        assertThat(sumColumn("tenant__analytics_daily_staffs", "positive_feedback_count", "staff_id", fx.specialistStaffId())).isEqualTo(2);
    }

    @Test
    @DisplayName("F10-028 Hai yêu cầu gửi đánh giá đồng thời cùng một token")
    void f10_028_haiYeuCauDongThoiCungToken() throws Exception {
        seedCompleted("tok-028");
        String body = objectMapper.writeValueAsString(rating(5, null));
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return mockMvc.perform(post(PUBLIC + "/tok-028")
                                    .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                                    .contentType(MediaType.APPLICATION_JSON).content(body))
                            .andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> codes = new ArrayList<>();
            for (Future<Integer> f : futures) {
                codes.add(f.get(30, TimeUnit.SECONDS));
            }
            assertThat(codes).containsExactlyInAnyOrder(201, 409);
        }
        assertThat(feedbackCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("F10-029 Hiệu năng tổng hợp CSAT trên 200 đánh giá")
    void f10_029_hieuNangTongHopCsat200DanhGia() throws Exception {
        executeInTenant(fx.tenantCode(), () -> {
            TenantService svc = serviceRepository.findById(fx.serviceId()).orElseThrow();
            List<TenantQueueTicket> tickets = new ArrayList<>();
            for (int i = 1; i <= 200; i++) {
                tickets.add(TenantQueueTicket.builder().id(UUID.randomUUID().toString()).ticketCode(String.format("P-%03d", i))
                        .sequenceNumber(i).workDate(fx.workDate()).service(svc).customerType(TicketCustomerType.WALK_IN)
                        .status(TicketStatus.COMPLETED).issuedAt(LocalDateTime.now().minusHours(2)).build());
            }
            List<TenantQueueTicket> saved = ticketRepository.saveAll(tickets);
            List<com.nextturn.entity.TenantFeedback> fbs = new ArrayList<>();
            for (int i = 0; i < saved.size(); i++) {
                fbs.add(com.nextturn.entity.TenantFeedback.builder().id(UUID.randomUUID().toString()).ticket(saved.get(i))
                        .service(svc).ratingScore(i % 5 + 1).feedbackToken("perf-" + i).build());
            }
            feedbackRepository.saveAll(fbs);
            return null;
        });
        long t0 = System.nanoTime();
        JsonNode s = summary("fromDate=2000-01-01");
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        assertThat(s.get("totalFeedbacks").asLong()).isEqualTo(200);
        assertThat(s.get("averageRating").asDouble()).isEqualTo(3.0);
        assertThat(ms).as("Thời gian tổng hợp (ms)").isLessThan(2000);
        long t1 = System.nanoTime();
        JsonNode page = search("size=20");
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t1)).isLessThan(2000);
        assertThat(total(page)).isEqualTo(200);
    }
}
