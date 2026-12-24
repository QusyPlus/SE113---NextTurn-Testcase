package com.nextturn.lab4;

import com.fasterxml.jackson.databind.JsonNode;
import com.nextturn.constant.QueueEndpointConstant;
import com.nextturn.constant.TenantHeaderConstant;
import com.nextturn.constant.ValkeyKeyConstant;
import com.nextturn.dto.queue.CallNextTicketRequest;
import com.nextturn.dto.queue.ServeTicketRequest;
import com.nextturn.dto.queue.TicketTransitionRequest;
import com.nextturn.entity.CentralTenant;
import com.nextturn.entity.CentralTenantQuota;
import com.nextturn.entity.CentralUser;
import com.nextturn.entity.TenantAppointment;
import com.nextturn.entity.TenantFeedback;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
import com.nextturn.entity.TenantTimeSlot;
import com.nextturn.enums.AppointmentStatus;
import com.nextturn.enums.ServiceStatus;
import com.nextturn.enums.TenantStatus;
import com.nextturn.enums.TicketCustomerType;
import com.nextturn.enums.TicketStatus;
import com.nextturn.enums.UserStatus;
import com.nextturn.integration.BaseIntegrationTest;
import com.nextturn.repository.appointment.TenantAppointmentRepository;
import com.nextturn.repository.auth.CentralUserRepository;
import com.nextturn.repository.feedback.TenantFeedbackRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Lab 4 – Thực thi test case hộp đen F11 "Bảng điều khiển giám sát và phân tích" (REQ-DASHBOARD-01 … 06, UI-04, UI-05)
 * ở mức API trên hệ thống thật: Spring Boot đầy đủ + MySQL 8.4 + Valkey 8 (Testcontainers).
 * Mỗi phương thức ứng với một test case F11-xxx trong "01_NextTurn_BlackBoxTest.xlsx" (repo NextTurn, branch main, commit 5a9c615).
 */
@DisplayName("F11 - Bảng điều khiển giám sát và phân tích (system test mức API)")
class F11DashboardSystemTest extends BaseIntegrationTest {

    private static final String TENANT_BASE = "/api/v1/dashboard";
    private static final String CENTRAL_BASE = "/api/v1/central/dashboard";

    @Autowired
    private TenantQueueTicketRepository ticketRepository;

    @Autowired
    private TenantAppointmentRepository appointmentRepository;

    @Autowired
    private TenantFeedbackRepository feedbackRepository;

    @Autowired
    private CentralUserRepository centralUserRepository;

    private int ticketSeq = 0;

    // -------------------------------------------------------------------------
    // Dữ liệu nền & tiện ích
    // -------------------------------------------------------------------------

    private String adminToken(ClinicFixture f) {
        return registerStaffBearerToken("TENANT_ADMIN", f.adminSub(), "admin@" + f.tenantCode() + ".internal", f.tenantCode());
    }

    private String superAdminToken() {
        String raw = "it-sa-jwt-" + UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue(raw)
                .header("alg", "RS256")
                .issuer("http://localhost:8180/realms/nextturn")
                .subject("sa-sub-" + UUID.randomUUID())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .claim("azp", "nextturn-backend")
                .claim("email", "superadmin@nextturn.vn")
                .claim("scope", "openid")
                .claim("resource_access", Map.of("nextturn-backend", Map.of("roles", List.of("SUPERADMIN"))))
                .build();
        when(jwtDecoder.decode(raw)).thenReturn(jwt);
        return "Bearer " + raw;
    }

    private MockHttpServletRequestBuilder tenantGet(ClinicFixture f, String auth, String path) {
        return get(TENANT_BASE + path)
                .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, f.tenantCode())
                .header("Authorization", auth);
    }

    private JsonNode data(MvcResult r) throws Exception {
        return parseJsonData(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private TenantService service(ClinicFixture f) {
        return executeInTenant(f.tenantCode(), () -> serviceRepository.findById(f.serviceId()).orElseThrow());
    }

    private TenantStaff staff(ClinicFixture f, String staffId) {
        return executeInTenant(f.tenantCode(), () -> staffRepository.findById(staffId).orElseThrow());
    }

    private TenantService createService(ClinicFixture f, String code, String name, int std) {
        return executeInTenant(f.tenantCode(), () -> serviceRepository.save(TenantService.builder()
                .id(UUID.randomUUID().toString()).serviceCode(code).serviceName(name).standardDuration(std)
                .price(new BigDecimal("100000.00")).status(ServiceStatus.ACTIVE).isDeleted(false).build()));
    }

    /** Lưu một vé trực tiếp vào schema của tổ chức (dữ liệu nền cho báo cáo). */
    private TenantQueueTicket seedTicket(ClinicFixture f, TenantService svc, LocalDate workDate, TicketStatus status,
                                         TicketCustomerType type, String counter, TenantStaff provider,
                                         Integer serveSeconds, LocalDateTime issuedAt) {
        ticketSeq++;
        LocalDateTime servedAt = serveSeconds != null ? issuedAt.plusMinutes(5) : null;
        TenantQueueTicket t = TenantQueueTicket.builder()
                .id(UUID.randomUUID().toString())
                .ticketCode(String.format("T-%03d", ticketSeq))
                .sequenceNumber(ticketSeq)
                .workDate(workDate)
                .service(svc)
                .customerName("Khách " + ticketSeq)
                .customerPhone(String.format("0909%06d", ticketSeq))
                .customerType(type)
                .status(status)
                .counterLabel(counter)
                .provider(provider)
                .issuedAt(issuedAt)
                .servedAt(servedAt)
                .completedAt(serveSeconds != null ? servedAt.plusSeconds(serveSeconds) : null)
                .actualDuration(serveSeconds)
                .build();
        return executeInTenant(f.tenantCode(), () -> ticketRepository.save(t));
    }

    private TenantQueueTicket seedSimple(ClinicFixture f, TicketStatus status, TicketCustomerType type) {
        return seedTicket(f, service(f), f.workDate(), status, type, null, null,
                status == TicketStatus.COMPLETED ? 600 : null, f.workDate().atTime(7, 30).plusMinutes(ticketSeq));
    }

    private void seedAppointment(ClinicFixture f, TenantService svc, AppointmentStatus status) {
        executeInTenant(f.tenantCode(), () -> {
            TenantTimeSlot slot = timeSlotRepository.findById(f.slotId()).orElseThrow();
            String id = UUID.randomUUID().toString();
            return appointmentRepository.save(TenantAppointment.builder()
                    .id(id).appointmentCode("APT-" + id.substring(0, 8)).service(svc).slot(slot)
                    .customerName("Nguyễn Thị Hồng").customerPhone("0912345678").qrToken("qr-" + id)
                    .status(status).build());
        });
    }

    private void seedFeedback(ClinicFixture f, TenantQueueTicket t, int score, String comment) {
        executeInTenant(f.tenantCode(), () -> feedbackRepository.save(TenantFeedback.builder()
                .id(UUID.randomUUID().toString()).ticket(t).service(t.getService()).provider(t.getProvider())
                .ratingScore(score).comment(comment).feedbackToken("fb-" + UUID.randomUUID()).build()));
    }

    private CentralTenant seedTenant(String code, TenantStatus status, boolean deleted) {
        return centralTenantRepository.save(CentralTenant.builder()
                .id(UUID.randomUUID().toString()).tenantCode(code).tenantName("Cơ sở " + code)
                .adminEmail("admin@" + code + ".vn").phoneNumber("0900" + Math.abs(code.hashCode() % 1000000))
                .status(status).isDeleted(deleted).build());
    }

    private void seedQuota(CentralTenant t, int dailyQuota, int maxStaffs) {
        quotaRepository.save(CentralTenantQuota.builder().id(UUID.randomUUID().toString()).tenantId(t.getId())
                .dailyTicketQuota(dailyQuota).maxStaffs(maxStaffs).maxServices(20).maxAppointments(500).build());
    }

    /** Ghi bản tổng hợp tiêu thụ trong ngày vào central__analytics_tenant_summaries (dữ liệu nền REQ-DASHBOARD-06). */
    private void seedSummary(String tenantId, int activeStaff, int dailyTickets, boolean exceeded) throws Exception {
        try (Connection conn = masterDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     INSERT INTO nextturn_master.central__analytics_tenant_summaries
                     (id, tenant_id, report_date, active_staff_count, active_services_count, daily_tickets_count, is_quota_exceeded)
                     VALUES (?, ?, ?, ?, 3, ?, ?)
                     ON DUPLICATE KEY UPDATE active_staff_count = VALUES(active_staff_count),
                       daily_tickets_count = VALUES(daily_tickets_count), is_quota_exceeded = VALUES(is_quota_exceeded)
                     """)) {
            ps.setString(1, UUID.randomUUID().toString());
            ps.setString(2, tenantId);
            ps.setDate(3, Date.valueOf(LocalDate.now()));
            ps.setInt(4, activeStaff);
            ps.setInt(5, dailyTickets);
            ps.setBoolean(6, exceeded);
            ps.executeUpdate();
        }
    }

    private JsonNode quotaRow(JsonNode data, String tenantCode) {
        for (JsonNode row : data.get("tenants")) {
            if (tenantCode.equals(row.get("tenantCode").asText())) {
                return row;
            }
        }
        throw new AssertionError("Không thấy tổ chức " + tenantCode + " trong danh sách giám sát hạn ngạch");
    }

    // -------------------------------------------------------------------------
    // Kiểm tra dữ liệu nhập (Validation)
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("F11-006 Bộ lọc preset không thuộc danh sách hỗ trợ (YESTERDAY) → 400 SYS_006")
    void f11_006_presetKhongHopLe() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        mockMvc.perform(tenantGet(f, adminToken(f), "/analytics/cancellations-noshows").param("preset", "YESTERDAY"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_006"));
    }

    @Test
    @DisplayName("F11-007 Khoảng ngày tùy chọn có fromDate > toDate → 400 DASH_001")
    void f11_007_fromDateLonHonToDate() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        mockMvc.perform(tenantGet(f, adminToken(f), "/analytics/service-performance")
                        .param("preset", "CUSTOM").param("fromDate", "2026-12-10").param("toDate", "2026-12-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("DASH_001"))
                .andExpect(jsonPath("$.message").value("Khoảng ngày thống kê không hợp lệ (ngày bắt đầu phải nhỏ hơn hoặc bằng ngày kết thúc)."));
    }

    @Test
    @DisplayName("F11-008 fromDate sai định dạng ISO (10/12/2026) → 400 SYS_006")
    void f11_008_fromDateSaiDinhDang() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        mockMvc.perform(tenantGet(f, adminToken(f), "/analytics/feedback-trends")
                        .param("preset", "CUSTOM").param("fromDate", "10/12/2026").param("toDate", "2026-12-10"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_006"));
    }

    @Test
    @DisplayName("F11-009 Khoảng tùy chọn fromDate = toDate (1 ngày) → 200, kỳ báo cáo đúng 1 ngày")
    void f11_009_fromDateBangToDate() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        String day = f.workDate().toString();
        mockMvc.perform(tenantGet(f, adminToken(f), "/analytics/cancellations-noshows")
                        .param("preset", "CUSTOM").param("fromDate", day).param("toDate", day))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fromDate").value(day))
                .andExpect(jsonPath("$.data.toDate").value(day));
    }

    @Test
    @DisplayName("F11-010 Xuất báo cáo với định dạng không hỗ trợ (PDF) → 400 SYS_006")
    void f11_010_xuatDinhDangPdf() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        mockMvc.perform(tenantGet(f, adminToken(f), "/export").param("format", "PDF"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_006"));
    }

    @Test
    @DisplayName("F11-011 Chu kỳ biểu đồ toàn nền tảng days = 14 → 400 DASH_004")
    void f11_011_chuKyDays14() throws Exception {
        mockMvc.perform(get(CENTRAL_BASE + "/overview").param("days", "14").header("Authorization", superAdminToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("DASH_004"))
                .andExpect(jsonPath("$.message").value("Chu kỳ biểu đồ hệ thống chỉ hỗ trợ 7, 30 hoặc 90 ngày."));
    }

    @Test
    @DisplayName("F11-012 Chu kỳ biên days = 7, 30, 90 → 200; days = 91 → 400")
    void f11_012_chuKyBien7_30_90() throws Exception {
        String sa = superAdminToken();
        for (int days : new int[]{7, 30, 90}) {
            mockMvc.perform(get(CENTRAL_BASE + "/overview").param("days", String.valueOf(days)).header("Authorization", sa))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.trafficHistoryDays").value(days));
        }
        mockMvc.perform(get(CENTRAL_BASE + "/overview").param("days", "91").header("Authorization", sa))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("DASH_004"));
    }

    @Test
    @DisplayName("F11-013 Bộ lọc giám sát hạn ngạch không hợp lệ (filter=FULL) → 400 SYS_006")
    void f11_013_boLocHanNgachKhongHopLe() throws Exception {
        mockMvc.perform(get(CENTRAL_BASE + "/quotas").param("filter", "FULL").header("Authorization", superAdminToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_006"));
    }

    @Test
    @DisplayName("F11-014 Không gửi token → 401; nhân viên quầy (COUNTER_STAFF) truy cập Dashboard → 403")
    void f11_014_khongTokenVaCounterStaff() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        mockMvc.perform(get(TENANT_BASE + "/overview").header(TenantHeaderConstant.X_TENANT_CODE_HEADER, f.tenantCode()))
                .andExpect(status().isUnauthorized());
        String counter = registerStaffBearerToken("COUNTER_STAFF", f.counterSub(), "counter@" + f.tenantCode() + ".internal", f.tenantCode());
        mockMvc.perform(tenantGet(f, counter, "/overview"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("F11-015 Quản trị cơ sở (TENANT_ADMIN) gọi API giám sát toàn nền tảng → 403")
    void f11_015_tenantAdminGoiApiNenTang() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        mockMvc.perform(get(CENTRAL_BASE + "/overview").header("Authorization", adminToken(f)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(CENTRAL_BASE + "/quotas").header("Authorization", adminToken(f)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("F11-016 Quản trị pk-alpha gửi X-Tenant-Code của tổ chức khác → 403 ADMIN_002")
    void f11_016_xemDashboardToChucKhac() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        mockMvc.perform(get(TENANT_BASE + "/overview")
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, "bv-tam-duc")
                        .header("Authorization", adminToken(f)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ADMIN_002"));
    }

    // -------------------------------------------------------------------------
    // Chức năng / Thuật toán
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("F11-017 Thẻ KPI trong ngày: 10 vé (6 hẹn trước / 4 vãng lai), 1 NO_SHOW, 4 lịch hẹn (1 hủy), CSAT 4,0")
    void f11_017_theKpiTrongNgay() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        TenantService svc = service(f);
        List<TenantQueueTicket> done = new ArrayList<>();
        for (int i = 0; i < 3; i++) done.add(seedSimple(f, TicketStatus.COMPLETED, TicketCustomerType.APPOINTMENT));
        for (int i = 0; i < 2; i++) done.add(seedSimple(f, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN));
        seedSimple(f, TicketStatus.WAITING, TicketCustomerType.APPOINTMENT);
        seedSimple(f, TicketStatus.WAITING, TicketCustomerType.WALK_IN);
        seedSimple(f, TicketStatus.SERVING, TicketCustomerType.APPOINTMENT);
        seedSimple(f, TicketStatus.CALLING, TicketCustomerType.WALK_IN);
        seedSimple(f, TicketStatus.NO_SHOW, TicketCustomerType.APPOINTMENT);
        seedAppointment(f, svc, AppointmentStatus.CONFIRMED);
        seedAppointment(f, svc, AppointmentStatus.CONFIRMED);
        seedAppointment(f, svc, AppointmentStatus.CHECKED_IN);
        seedAppointment(f, svc, AppointmentStatus.CANCELLED);
        seedFeedback(f, done.get(0), 5, "Rất tốt");
        seedFeedback(f, done.get(1), 4, null);
        seedFeedback(f, done.get(2), 3, null);

        mockMvc.perform(tenantGet(f, adminToken(f), "/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Tải dữ liệu tổng quan vận hành thành công"))
                .andExpect(jsonPath("$.data.totalTickets").value(10))
                .andExpect(jsonPath("$.data.appointmentTickets").value(6))
                .andExpect(jsonPath("$.data.walkInTickets").value(4))
                .andExpect(jsonPath("$.data.completedTickets").value(5))
                .andExpect(jsonPath("$.data.waitingTickets").value(2))
                .andExpect(jsonPath("$.data.servingTickets").value(1))
                .andExpect(jsonPath("$.data.noShowTickets").value(1))
                .andExpect(jsonPath("$.data.noShowRate").value(10.0))
                .andExpect(jsonPath("$.data.noShowSeverity").value("YELLOW"))
                .andExpect(jsonPath("$.data.totalAppointments").value(4))
                .andExpect(jsonPath("$.data.cancelledAppointments").value(1))
                .andExpect(jsonPath("$.data.cancellationRate").value(25.0))
                .andExpect(jsonPath("$.data.avgServeMinutes").value(10))
                .andExpect(jsonPath("$.data.avgCsatRating").value(4.0))
                .andExpect(jsonPath("$.data.totalFeedbacksToday").value(3));

        assertThat(redisTemplate.hasKey(ValkeyKeyConstant.dashboardOverviewKey(f.tenantCode(), f.workDate())))
                .as("Kết quả tổng quan phải được lưu sẵn vào Valkey").isTrue();
    }

    @Test
    @DisplayName("F11-018 Hoàn tất vé tại quầy → thẻ KPI cập nhật ngay (cache Valkey bị làm mới), không chờ hết TTL")
    void f11_018_hoanTatVeCapNhatKpiNgay() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        String admin = adminToken(f);
        TenantQueueTicket waiting = seedTicket(f, service(f), f.workDate(), TicketStatus.WAITING, TicketCustomerType.WALK_IN,
                null, null, null, LocalDateTime.now().minusMinutes(10));

        mockMvc.perform(tenantGet(f, admin, "/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.waitingTickets").value(1))
                .andExpect(jsonPath("$.data.completedTickets").value(0));

        String counter = registerStaffBearerToken("COUNTER_STAFF", f.counterSub(), "counter@" + f.tenantCode() + ".internal", f.tenantCode());
        JsonNode called = queuePost(f, counter, QueueEndpointConstant.QUEUE_BASE + QueueEndpointConstant.CALL_NEXT,
                CallNextTicketRequest.builder().serviceId(f.serviceId()).counterLabel("Quầy 01").build());
        assertThat(called.get("id").asText()).isEqualTo(waiting.getId());
        JsonNode serving = queuePost(f, counter, QueueEndpointConstant.QUEUE_BASE + "/tickets/" + waiting.getId() + "/serve",
                ServeTicketRequest.builder().expectedVersion(called.get("version").asInt()).build());
        queuePost(f, counter, QueueEndpointConstant.QUEUE_BASE + "/tickets/" + waiting.getId() + "/complete",
                TicketTransitionRequest.builder().expectedVersion(serving.get("version").asInt()).build());

        mockMvc.perform(tenantGet(f, admin, "/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.waitingTickets").value(0))
                .andExpect(jsonPath("$.data.completedTickets").value(1));
    }

    private JsonNode queuePost(ClinicFixture f, String auth, String url, Object body) throws Exception {
        MvcResult r = mockMvc.perform(post(url)
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, f.tenantCode())
                        .header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn();
        return data(r);
    }

    @Test
    @DisplayName("F11-019 Tỷ lệ vắng mặt đúng 15% (3/20) → nhãn vàng (YELLOW), không phải đỏ")
    void f11_019_tyLeVangMat15PhanTram() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        for (int i = 0; i < 20; i++) {
            seedSimple(f, i < 3 ? TicketStatus.NO_SHOW : TicketStatus.COMPLETED, TicketCustomerType.WALK_IN);
        }
        mockMvc.perform(tenantGet(f, adminToken(f), "/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.noShowRate").value(15.0))
                .andExpect(jsonPath("$.data.noShowSeverity").value("YELLOW"));
    }

    @Test
    @DisplayName("F11-020 Thống kê hủy / vắng mặt 7 ngày qua, lọc theo dịch vụ: loại vé ngoài kỳ và vé dịch vụ khác")
    void f11_020_thongKeHuyVangMat7NgayLocDichVu() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        TenantService kham = service(f);
        TenantService xn = createService(f, "XN", "Xét nghiệm máu", 10);
        LocalDate today = f.workDate();
        seedTicket(f, kham, today.minusDays(8), TicketStatus.NO_SHOW, TicketCustomerType.WALK_IN, null, null, null, today.minusDays(8).atTime(8, 0));
        seedTicket(f, kham, today.minusDays(6), TicketStatus.NO_SHOW, TicketCustomerType.APPOINTMENT, null, null, null, today.minusDays(6).atTime(8, 0));
        seedTicket(f, kham, today.minusDays(6), TicketStatus.COMPLETED, TicketCustomerType.WALK_IN, null, null, 600, today.minusDays(6).atTime(9, 0));
        seedTicket(f, kham, today, TicketStatus.COMPLETED, TicketCustomerType.APPOINTMENT, null, null, 600, today.atTime(7, 0));
        seedTicket(f, kham, today, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN, null, null, 600, today.atTime(7, 10));
        seedTicket(f, xn, today, TicketStatus.NO_SHOW, TicketCustomerType.WALK_IN, null, null, null, today.atTime(7, 20));
        seedAppointment(f, kham, AppointmentStatus.CANCELLED);
        seedAppointment(f, kham, AppointmentStatus.CONFIRMED);
        seedAppointment(f, xn, AppointmentStatus.CANCELLED);

        mockMvc.perform(tenantGet(f, adminToken(f), "/analytics/cancellations-noshows")
                        .param("preset", "LAST_7_DAYS").param("serviceId", f.serviceId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fromDate").value(today.minusDays(6).toString()))
                .andExpect(jsonPath("$.data.toDate").value(today.toString()))
                .andExpect(jsonPath("$.data.totalTickets").value(4))
                .andExpect(jsonPath("$.data.noShowTickets").value(1))
                .andExpect(jsonPath("$.data.noShowRate").value(25.0))
                .andExpect(jsonPath("$.data.totalAppointments").value(2))
                .andExpect(jsonPath("$.data.cancellationRate").value(50.0))
                .andExpect(jsonPath("$.data.appointmentShareRate").value(50.0))
                .andExpect(jsonPath("$.data.serviceBreakdown.length()").value(1))
                .andExpect(jsonPath("$.data.serviceBreakdown[0].serviceCode").value("SVC-001"));
    }

    @Test
    @DisplayName("F11-021 Thời gian phục vụ trung bình, độ lệch so với T_standard và cảnh báo vàng khi Quầy 01 vượt 150% ba lượt liên tiếp")
    void f11_021_thoiGianPhucVuVaCanhBaoQuay() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        TenantService kham = service(f); // T_standard = 15 phút → ngưỡng 22,5 phút
        TenantStaff bs = staff(f, f.specialistStaffId());
        LocalDate today = f.workDate();
        seedTicket(f, kham, today, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN, "Quầy 02", bs, 600, today.atTime(7, 0));
        seedTicket(f, kham, today, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN, "Quầy 01", bs, 1500, today.atTime(7, 30));
        seedTicket(f, kham, today, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN, "Quầy 01", bs, 1440, today.atTime(8, 0));
        TenantQueueTicket last = seedTicket(f, kham, today, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN, "Quầy 01", bs, 1800, today.atTime(8, 30));

        mockMvc.perform(tenantGet(f, adminToken(f), "/analytics/service-performance").param("preset", "TODAY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCompletedServed").value(4))
                .andExpect(jsonPath("$.data.overallAvgServeMinutes").value(22))
                .andExpect(jsonPath("$.data.serviceVariances[0].standardDurationMinutes").value(15))
                .andExpect(jsonPath("$.data.serviceVariances[0].actualAvgServeMinutes").value(22))
                .andExpect(jsonPath("$.data.serviceVariances[0].varianceMinutes").value(7))
                .andExpect(jsonPath("$.data.serviceVariances[0].overtimeCount").value(3))
                .andExpect(jsonPath("$.data.counterOvertimeAlerts.length()").value(1))
                .andExpect(jsonPath("$.data.counterOvertimeAlerts[0].counterLabel").value("Quầy 01"))
                .andExpect(jsonPath("$.data.counterOvertimeAlerts[0].consecutiveOvertimeCount").value(3))
                .andExpect(jsonPath("$.data.counterOvertimeAlerts[0].thresholdMinutes").value(23))
                .andExpect(jsonPath("$.data.counterOvertimeAlerts[0].lastTicketCode").value(last.getTicketCode()))
                .andExpect(jsonPath("$.data.counterOvertimeAlerts[0].severity").value("YELLOW"));
    }

    @Test
    @DisplayName("F11-022 Bảng xếp hạng hiệu suất nhân sự sắp xếp giảm dần theo số lượt phục vụ thành công")
    void f11_022_bangXepHangNhanSu() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        TenantService kham = service(f);
        LocalDate today = f.workDate();
        TenantStaff specialist = staff(f, f.specialistStaffId());
        TenantStaff counter = staff(f, f.counterStaffId());
        TenantStaff admin = staff(f, f.adminStaffId());
        for (int i = 0; i < 2; i++) seedTicket(f, kham, today, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN, "Quầy 03", admin, 600, today.atTime(6, i));
        for (int i = 0; i < 5; i++) seedTicket(f, kham, today, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN, "Quầy 01", specialist, 600, today.atTime(7, i));
        for (int i = 0; i < 3; i++) seedTicket(f, kham, today, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN, "Quầy 02", counter, 600, today.atTime(8, i));

        JsonNode board = data(mockMvc.perform(tenantGet(f, adminToken(f), "/analytics/service-performance").param("preset", "TODAY"))
                .andExpect(status().isOk()).andReturn()).get("staffLeaderboard");
        List<String> order = new ArrayList<>();
        board.forEach(r -> order.add(r.get("staffCode").asText() + "(" + r.get("servedCount").asLong() + ")"));
        assertThat(order).as("Bảng xếp hạng hiệu suất phải đưa nhân viên phục vụ nhiều lượt nhất lên đầu")
                .containsExactly("STAFF-002(5)", "STAFF-001(3)", "STAFF-ADMIN-001(2)");
    }

    @Test
    @DisplayName("F11-023 Báo cáo đánh giá: phân bổ 1–5 sao, điểm trung bình, CSAT% và xu hướng theo tuần / tháng")
    void f11_023_baoCaoDanhGiaPhanBoSao() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        int[] scores = {5, 5, 4, 3, 1};
        for (int s : scores) {
            seedFeedback(f, seedSimple(f, TicketStatus.COMPLETED, TicketCustomerType.WALK_IN), s, null);
        }
        LocalDate today = LocalDate.now();
        String week = String.format("%d-W%02d", today.get(IsoFields.WEEK_BASED_YEAR), today.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
        String month = String.format("%d-%02d", today.getYear(), today.getMonthValue());
        mockMvc.perform(tenantGet(f, adminToken(f), "/analytics/feedback-trends").param("preset", "LAST_30_DAYS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalFeedbacks").value(5))
                .andExpect(jsonPath("$.data.averageRating").value(3.6))
                .andExpect(jsonPath("$.data.csatPercentage").value(60.0))
                .andExpect(jsonPath("$.data.negativeCount").value(1))
                .andExpect(jsonPath("$.data.ratingDistribution['1']").value(1))
                .andExpect(jsonPath("$.data.ratingDistribution['2']").value(0))
                .andExpect(jsonPath("$.data.ratingDistribution['5']").value(2))
                .andExpect(jsonPath("$.data.weeklyTrends[0].periodLabel").value(week))
                .andExpect(jsonPath("$.data.monthlyTrends[0].periodLabel").value(month))
                .andExpect(jsonPath("$.data.monthlyTrends[0].averageRating").value(3.6));
    }

    @Test
    @DisplayName("F11-024 Xuất báo cáo CSV và XLSX theo bộ lọc hôm nay: tên tệp, MIME, dòng dữ liệu vé + thời gian chờ / phục vụ + đánh giá")
    void f11_024_xuatBaoCaoCsvVaXlsx() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        TenantStaff bs = staff(f, f.specialistStaffId());
        TenantQueueTicket t = seedTicket(f, service(f), f.workDate(), TicketStatus.COMPLETED, TicketCustomerType.WALK_IN,
                "Quầy 01", bs, 720, f.workDate().atTime(8, 0));
        seedFeedback(f, t, 5, "Bác sĩ tận tình");
        seedSimple(f, TicketStatus.NO_SHOW, TicketCustomerType.APPOINTMENT);
        String admin = adminToken(f);
        String base = "nextturn-report-" + f.tenantCode() + "-" + f.workDate() + "_to_" + f.workDate();

        MvcResult csv = mockMvc.perform(tenantGet(f, admin, "/export").param("format", "CSV").param("preset", "TODAY"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + base + ".csv\""))
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "text/csv;charset=UTF-8"))
                .andReturn();
        String body = new String(csv.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(body).startsWith("﻿Work Date,Ticket Code,");
        String[] lines = body.substring(1).split("\r\n");
        assertThat(lines).hasSize(3);
        assertThat(body).contains("," + t.getTicketCode() + ",WALK_IN,").contains(",Quầy 01,BS. Nguyễn Chuyên Viên,")
                .contains(",5,12,false,5,Bác sĩ tận tình").contains(",NO_SHOW,");

        MvcResult xlsx = mockMvc.perform(tenantGet(f, admin, "/export").param("format", "XLSX").param("preset", "TODAY"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + base + ".xlsx\""))
                .andReturn();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx.getResponse().getContentAsByteArray()))) {
            assertThat(wb.getSheet("Operational Report")).isNotNull();
            assertThat(wb.getSheet("Operational Report").getLastRowNum()).isEqualTo(2);
        }
    }

    @Test
    @DisplayName("F11-025 Tệp xuất báo cáo có cột lý do vắng mặt (no-show) theo REQ-DASHBOARD-04")
    void f11_025_tepXuatCoCotLyDoNoShow() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        seedSimple(f, TicketStatus.NO_SHOW, TicketCustomerType.APPOINTMENT);
        MvcResult csv = mockMvc.perform(tenantGet(f, adminToken(f), "/export").param("format", "CSV").param("preset", "TODAY"))
                .andExpect(status().isOk()).andReturn();
        String header = new String(csv.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8).substring(1).split("\r\n")[0];
        assertThat(header.toLowerCase())
                .as("REQ-DASHBOARD-04: tệp xuất phải chứa lý do no-show, nhưng tiêu đề là: " + header)
                .containsAnyOf("reason", "lý do");
    }

    @Test
    @DisplayName("F11-026 Tổng quan toàn nền tảng: đếm tổ chức ACTIVE / SUSPENDED / PENDING_APPROVAL, bỏ tổ chức đã xóa, lưu cache:platform:overview")
    void f11_026_tongQuanToanNenTang() throws Exception {
        seedStandardClinicFixture(DEFAULT_TENANT_CODE); // clinic-alpha ACTIVE
        seedTenant("bv-tam-duc", TenantStatus.ACTIVE, false);
        seedTenant("pk-suspended", TenantStatus.SUSPENDED, false);
        seedTenant("pk-pending", TenantStatus.PENDING_APPROVAL, false);
        seedTenant("pk-deleted", TenantStatus.ACTIVE, true);

        mockMvc.perform(get(CENTRAL_BASE + "/overview").header("Authorization", superAdminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Tải dữ liệu giám sát toàn nền tảng thành công"))
                .andExpect(jsonPath("$.data.activeTenants").value(2))
                .andExpect(jsonPath("$.data.suspendedTenants").value(1))
                .andExpect(jsonPath("$.data.pendingApprovalTenants").value(1))
                .andExpect(jsonPath("$.data.totalTenants").value(4))
                .andExpect(jsonPath("$.data.trafficHistoryDays").value(7));
        assertThat(redisTemplate.hasKey(ValkeyKeyConstant.PLATFORM_OVERVIEW_CACHE_KEY)).isTrue();
    }

    @Test
    @DisplayName("F11-027 TOTAL_ACTIVE_USERS chỉ đếm tài khoản khách hàng đang hoạt động (bỏ BLOCKED / DELETED)")
    void f11_027_totalActiveUsersChiDemTaiKhoanHoatDong() throws Exception {
        centralUserRepository.save(CentralUser.builder().id(UUID.randomUUID().toString()).phoneNumber("0911000001")
                .fullName("Nguyễn Thị Hồng").status(UserStatus.ACTIVE).isDeleted(false).build());
        centralUserRepository.save(CentralUser.builder().id(UUID.randomUUID().toString()).phoneNumber("0911000002")
                .fullName("Trần Văn Khóa").status(UserStatus.BLOCKED).isDeleted(false).build());
        centralUserRepository.save(CentralUser.builder().id(UUID.randomUUID().toString()).phoneNumber("0911000003")
                .fullName("Lê Văn Xóa").status(UserStatus.DELETED).isDeleted(true).build());

        JsonNode d = data(mockMvc.perform(get(CENTRAL_BASE + "/overview").header("Authorization", superAdminToken()))
                .andExpect(status().isOk()).andReturn());
        assertThat(d.get("totalActiveUsers").asLong())
                .as("Chỉ 1 tài khoản ACTIVE nhưng TOTAL_ACTIVE_USERS = " + d.get("totalActiveUsers").asLong())
                .isEqualTo(1L);
    }

    @Test
    @DisplayName("F11-028 Giám sát hạn ngạch: CRITICAL (200/200) ghim đầu, WARNING (170/200, nhân sự 9/10), UNLIMITED (chưa cấu hình hạn ngạch); bộ lọc TICKET_EXCEEDED / STAFF_WARNING")
    void f11_028_giamSatHanNgachMucCanhBao() throws Exception {
        CentralTenant full = seedTenant("pk-full", TenantStatus.ACTIVE, false);
        seedQuota(full, 200, 10);
        seedSummary(full.getId(), 2, 200, false);
        CentralTenant near = seedTenant("pk-near", TenantStatus.ACTIVE, false);
        seedQuota(near, 200, 10);
        seedSummary(near.getId(), 2, 170, false);
        CentralTenant staffy = seedTenant("pk-staff", TenantStatus.ACTIVE, false);
        seedQuota(staffy, 200, 10);
        seedSummary(staffy.getId(), 9, 20, false);
        CentralTenant free = seedTenant("pk-free", TenantStatus.ACTIVE, false); // chưa cấu hình hạn ngạch → không giới hạn
        seedSummary(free.getId(), 30, 900, false);
        String sa = superAdminToken();

        JsonNode all = data(mockMvc.perform(get(CENTRAL_BASE + "/quotas").header("Authorization", sa))
                .andExpect(status().isOk()).andReturn());
        assertThat(all.get("tenants").get(0).get("tenantCode").asText()).isEqualTo("pk-full");
        assertThat(quotaRow(all, "pk-full").get("alertLevel").asText()).isEqualTo("CRITICAL");
        assertThat(quotaRow(all, "pk-full").get("quotaExceeded").asBoolean()).isTrue();
        assertThat(quotaRow(all, "pk-near").get("alertLevel").asText()).isEqualTo("WARNING");
        assertThat(quotaRow(all, "pk-near").get("ticketUsagePercentage").asDouble()).isEqualTo(85.0);
        assertThat(quotaRow(all, "pk-staff").get("alertLevel").asText()).isEqualTo("WARNING");
        assertThat(quotaRow(all, "pk-staff").get("staffUsagePercentage").asDouble()).isEqualTo(90.0);
        assertThat(quotaRow(all, "pk-free").get("alertLevel").asText()).isEqualTo("UNLIMITED");
        assertThat(all.get("criticalCount").asLong()).isEqualTo(1L);
        assertThat(all.get("warningCount").asLong()).isEqualTo(2L);

        mockMvc.perform(get(CENTRAL_BASE + "/quotas").param("filter", "TICKET_EXCEEDED").header("Authorization", sa))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenants.length()").value(1))
                .andExpect(jsonPath("$.data.tenants[0].tenantCode").value("pk-full"));
        mockMvc.perform(get(CENTRAL_BASE + "/quotas").param("filter", "STAFF_WARNING").header("Authorization", sa))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenants.length()").value(1))
                .andExpect(jsonPath("$.data.tenants[0].tenantCode").value("pk-staff"));
    }

    @Test
    @DisplayName("F11-029 Biên hạn ngạch 1999/2000 vé (99,95%) → WARNING, chưa gắn cờ vượt trần")
    void f11_029_bienHanNgach1999Tren2000() throws Exception {
        CentralTenant t = seedTenant("bv-tam-duc", TenantStatus.ACTIVE, false);
        seedQuota(t, 2000, 50);
        seedSummary(t.getId(), 10, 1999, false);
        JsonNode row = quotaRow(data(mockMvc.perform(get(CENTRAL_BASE + "/quotas").header("Authorization", superAdminToken()))
                .andExpect(status().isOk()).andReturn()), "bv-tam-duc");
        assertThat(row.get("quotaExceeded").asBoolean())
                .as("1999/2000 vé chưa chạm trần nhưng quotaExceeded = true (ticketUsagePercentage = "
                        + row.get("ticketUsagePercentage").asDouble() + ")")
                .isFalse();
        assertThat(row.get("alertLevel").asText()).isEqualTo("WARNING");
    }

    @Test
    @DisplayName("F11-030 Cấp stream token SSE (30 giây, dùng một lần): đổi lấy phiên lần đầu → 204, dùng lại → 401")
    void f11_030_capStreamTokenDungMotLan() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        JsonNode tok = data(mockMvc.perform(post(TENANT_BASE + "/overview/stream-token")
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, f.tenantCode())
                        .header("Authorization", adminToken(f)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.expiresInSeconds").value(30))
                .andExpect(jsonPath("$.data.scope").value("TENANT_DASHBOARD"))
                .andReturn());
        String token = tok.get("streamToken").asText();
        assertThat(token).hasSizeGreaterThanOrEqualTo(43);
        assertThat(tok.get("streamUrl").asText()).isEqualTo("/api/v1/dashboard/overview/stream?streamToken=" + token);
        assertThat(redisTemplate.hasKey(ValkeyKeyConstant.sseStreamTokenKey(token))).isTrue();

        String body = "{\"streamToken\":\"" + token + "\"}";
        mockMvc.perform(post(TENANT_BASE + "/overview/stream-session")
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, f.tenantCode())
                        .header("Sec-Fetch-Site", "same-origin")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNoContent())
                .andExpect(header().exists(HttpHeaders.SET_COOKIE));
        assertThat(redisTemplate.hasKey(ValkeyKeyConstant.sseStreamTokenKey(token))).isFalse();
        mockMvc.perform(post(TENANT_BASE + "/overview/stream-session")
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, f.tenantCode())
                        .header("Sec-Fetch-Site", "same-origin")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("F11-031 Giới hạn cấp stream token 10 lần / người dùng / phút → lần thứ 11 bị 429 SYS_010")
    void f11_031_gioiHanCapStreamToken() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        String admin = adminToken(f);
        for (int i = 1; i <= 10; i++) {
            mockMvc.perform(post(TENANT_BASE + "/overview/stream-token")
                            .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, f.tenantCode())
                            .header("Authorization", admin))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(post(TENANT_BASE + "/overview/stream-token")
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, f.tenantCode())
                        .header("Authorization", admin))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("SYS_010"));
    }

    @Test
    @DisplayName("F11-032 Hiệu năng: tải tổng quan cơ sở (200 vé) < 500 ms và tổng quan nền tảng ≤ 400 ms khi chưa có cache")
    void f11_032_hieuNangTaiTongQuan() throws Exception {
        ClinicFixture f = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        for (int i = 0; i < 200; i++) {
            seedSimple(f, i % 10 == 0 ? TicketStatus.NO_SHOW : TicketStatus.COMPLETED, i % 2 == 0 ? TicketCustomerType.APPOINTMENT : TicketCustomerType.WALK_IN);
        }
        String admin = adminToken(f);
        String sa = superAdminToken();
        // Làm nóng một lần rồi xóa cache để đo đúng đường tính toán từ MySQL
        mockMvc.perform(tenantGet(f, admin, "/overview")).andExpect(status().isOk());
        mockMvc.perform(get(CENTRAL_BASE + "/overview").header("Authorization", sa)).andExpect(status().isOk());
        redisTemplate.delete(ValkeyKeyConstant.dashboardOverviewKey(f.tenantCode(), f.workDate()));
        redisTemplate.delete(ValkeyKeyConstant.PLATFORM_OVERVIEW_CACHE_KEY);

        long t0 = System.nanoTime();
        mockMvc.perform(tenantGet(f, admin, "/overview")).andExpect(status().isOk()).andExpect(jsonPath("$.data.totalTickets").value(200));
        long tenantMs = (System.nanoTime() - t0) / 1_000_000;
        long t1 = System.nanoTime();
        mockMvc.perform(get(CENTRAL_BASE + "/overview").header("Authorization", sa)).andExpect(status().isOk());
        long platformMs = (System.nanoTime() - t1) / 1_000_000;

        assertThat(tenantMs).as("Thời gian tải tổng quan cơ sở = " + tenantMs + " ms").isLessThan(500L);
        assertThat(platformMs).as("Thời gian tải tổng quan nền tảng = " + platformMs + " ms").isLessThanOrEqualTo(400L);
    }
}
