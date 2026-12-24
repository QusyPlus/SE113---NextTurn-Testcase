package com.nextturn.lab4;

import com.fasterxml.jackson.databind.JsonNode;
import com.nextturn.constant.TenantHeaderConstant;
import com.nextturn.entity.CentralTenant;
import com.nextturn.entity.TenantAppointment;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantSettings;
import com.nextturn.entity.TenantTimeSlot;
import com.nextturn.enums.AppointmentStatus;
import com.nextturn.enums.ServiceStatus;
import com.nextturn.enums.TenantStatus;
import com.nextturn.enums.TimeSlotStatus;
import com.nextturn.integration.BaseIntegrationTest;
import com.nextturn.repository.appointment.TenantAppointmentRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Lab 4 – Thực thi test case hộp đen F04 "Đặt lịch hẹn trực tuyến" (REQ-APT-01 … REQ-APT-05) ở mức API
 * trên hệ thống thật: Spring Boot đầy đủ + MySQL 8.4 + Valkey 8.0 (Testcontainers).
 * Mã được kiểm thử: repo NextTurn, branch main, commit 5a9c615.
 * Mỗi phương thức ứng với một test case trong "01_NextTurn_BlackBoxTest.xlsx", sheet F04.
 * Dữ liệu nền: cơ sở "clinic-alpha" (ACTIVE), dịch vụ "Khám Nội Tổng Quát"; chính sách đặt hẹn
 * min_lead_time_hours = 2, max_advance_booking_days = 30, cancellation_deadline_hours = 2; ngày D = hôm nay + 3.
 */
@DisplayName("F04 - Đặt lịch hẹn trực tuyến (System Test, mức API)")
class F04AppointmentSystemTest extends BaseIntegrationTest {

    private static final String PUBLIC = "/api/v1/public/appointments";
    private static final String TENANT_API = "/api/v1/appointments";
    private static final String CUSTOMER_API = "/api/v1/customer/appointments";
    private static final String MSG_SLOT_TAKEN = "Khung giờ này vừa được người khác chọn giữ chỗ. Vui lòng chọn khung giờ khác.";
    private static final String MSG_NO_SLOTS = "Dịch vụ trong ngày đã chọn hiện không còn khung giờ trống khả dụng. Quý khách vui lòng chọn ngày khác trong lịch mở hẹn.";
    private static final String MSG_HOLD_EXPIRED = "Phiên giữ chỗ của bạn đã hết hạn (quá 10 phút). Vui lòng chọn lại khung giờ để tiếp tục.";

    @Autowired
    private TenantAppointmentRepository appointmentRepository;

    private ClinicFixture fx;
    private String tenant;
    private LocalDate d;

    @BeforeEach
    void seedClinic() {
        fx = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        tenant = fx.tenantCode();
        d = LocalDate.now().plusDays(3);
        executeInTenant(tenant, () -> {
            TenantSettings s = settingsRepository.findAll().get(0);
            s.setMinLeadTimeHours(2);
            s.setMaxAdvanceBookingDays(30);
            s.setCancellationDeadlineHours(2);
            return settingsRepository.save(s);
        });
    }

    // ------------------------------------------------------------------ helpers

    private TenantTimeSlot slot(String serviceId, LocalDateTime start, int capacity, int booked, TimeSlotStatus status,
                                String token, LocalDateTime expiresAt) {
        return executeInTenant(tenant, () -> timeSlotRepository.save(TenantTimeSlot.builder()
                .id(UUID.randomUUID().toString())
                .service(serviceRepository.findById(serviceId).orElseThrow())
                .workDate(start.toLocalDate()).slotStart(start.toLocalTime()).slotEnd(start.toLocalTime().plusMinutes(15))
                .capacityPerSlot(capacity).bookedCount(booked).status(status)
                .holdingToken(token).holdingExpiresAt(expiresAt).build()));
    }

    private TenantTimeSlot slot(LocalDateTime start, int capacity) {
        return slot(fx.serviceId(), start, capacity, 0, TimeSlotStatus.AVAILABLE, null, null);
    }

    private TenantTimeSlot reload(String slotId) {
        return executeInTenant(tenant, () -> timeSlotRepository.findById(slotId).orElseThrow());
    }

    private TenantAppointment appointment(String id) {
        return executeInTenant(tenant, () -> appointmentRepository.findByIdWithDetails(id).orElseThrow());
    }

    private long appointmentCount() {
        return executeInTenant(tenant, () -> appointmentRepository.count());
    }

    private String createService(String code, String name) {
        return executeInTenant(tenant, () -> serviceRepository.save(TenantService.builder()
                .id(UUID.randomUUID().toString()).serviceCode(code).serviceName(name).standardDuration(15)
                .price(new BigDecimal("100000.00")).status(ServiceStatus.ACTIVE).isDeleted(false).build()).getId());
    }

    private MvcResult call(MockHttpServletRequestBuilder rb) throws Exception {
        return mockMvc.perform(rb.header(TenantHeaderConstant.X_TENANT_CODE_HEADER, tenant)).andReturn();
    }

    private MvcResult call(MockHttpServletRequestBuilder rb, Object body) throws Exception {
        return call(rb.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)));
    }

    private static int status(MvcResult r) {
        return r.getResponse().getStatus();
    }

    private JsonNode json(MvcResult r) throws Exception {
        return objectMapper.readTree(r.getResponse().getContentAsString());
    }

    private void assertError(MvcResult r, int http, String errorCode) throws Exception {
        assertThat(status(r)).as("HTTP status – body: %s", r.getResponse().getContentAsString()).isEqualTo(http);
        assertThat(json(r).path("errorCode").asText()).isEqualTo(errorCode);
    }

    private String hold(String slotId) throws Exception {
        MvcResult r = call(post(PUBLIC + "/slots/" + slotId + "/hold"), Map.of("holdingMinutes", 10));
        assertThat(status(r)).as("Giữ chỗ slot %s: %s", slotId, r.getResponse().getContentAsString()).isEqualTo(200);
        return json(r).path("data").path("holdingToken").asText();
    }

    private static Map<String, Object> body(String slotId, String token, String name, String phone, String email, String notes) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (slotId != null) m.put("slotId", slotId);
        if (token != null) m.put("holdingToken", token);
        if (name != null) m.put("customerName", name);
        if (phone != null) m.put("customerPhone", phone);
        if (email != null) m.put("customerEmail", email);
        if (notes != null) m.put("notes", notes);
        return m;
    }

    private MvcResult create(Map<String, Object> body) throws Exception {
        return call(post(PUBLIC), body);
    }

    /** Giữ chỗ rồi đặt hẹn công khai; trả về data của cuộc hẹn đã tạo (HTTP 201). */
    private JsonNode book(String slotId, String name, String phone) throws Exception {
        MvcResult r = create(body(slotId, hold(slotId), name, phone, "khach@example.com", null));
        assertThat(status(r)).as("Đặt hẹn: %s", r.getResponse().getContentAsString()).isEqualTo(201);
        return json(r).path("data");
    }

    private static Map<String, Object> cancelBody(String phone, String reason) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (phone != null) m.put("customerPhone", phone);
        if (reason != null) m.put("cancellationReason", reason);
        return m;
    }

    private static Map<String, Object> rescheduleBody(String phone, String newSlotId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("customerPhone", phone);
        m.put("newSlotId", newSlotId);
        return m;
    }

    private MvcResult slots(String serviceId, String date) throws Exception {
        MockHttpServletRequestBuilder rb = get(PUBLIC + "/slots");
        if (serviceId != null) rb.param("serviceId", serviceId);
        if (date != null) rb.param("appointmentDate", date);
        return call(rb);
    }

    private String endUser(String sub) {
        return registerStaffBearerToken("END_USER", sub, sub + "@gmail.com", tenant);
    }

    // ------------------------------------------------------------------ Validation

    @Test
    @DisplayName("F04-007 Họ tên khách hàng để trống bị từ chối")
    void f04_007_hoTenDeTrong() throws Exception {
        TenantTimeSlot s = slot(d.atTime(9, 0), 1);
        String token = hold(s.getId());
        assertError(create(body(s.getId(), token, "", "0901234567", null, null)), 400, "SYS_002");
        assertError(create(body(s.getId(), token, null, "0901234567", null, null)), 400, "SYS_002");
        assertThat(appointmentCount()).isZero();
        assertThat(reload(s.getId()).getStatus()).isEqualTo(TimeSlotStatus.HOLDING);
    }

    @Test
    @DisplayName("F04-008 Họ tên tại biên độ dài 1 / 2 / 100 / 101 ký tự")
    void f04_008_hoTenBienDoDai() throws Exception {
        TenantTimeSlot s = slot(d.atTime(9, 0), 3);
        String token = hold(s.getId());
        assertError(create(body(s.getId(), token, "A", "0901000001", null, null)), 400, "SYS_002");
        assertError(create(body(s.getId(), token, "A".repeat(101), "0901000001", null, null)), 400, "SYS_002");
        MvcResult ok2 = create(body(s.getId(), token, "An", "0901000001", null, null));
        assertThat(status(ok2)).as(ok2.getResponse().getContentAsString()).isEqualTo(201);
        String name100 = "Nguyễn " + "B".repeat(93);
        assertThat(name100).hasSize(100);
        MvcResult ok100 = create(body(s.getId(), hold(s.getId()), name100, "0901000002", null, null));
        assertThat(status(ok100)).as(ok100.getResponse().getContentAsString()).isEqualTo(201);
        assertThat(json(ok100).path("data").path("customerName").asText()).isEqualTo(name100);
    }

    @Test
    @DisplayName("F04-009 Họ tên chỉ có 1 ký tự thực kèm khoảng trắng bị từ chối")
    void f04_009_hoTenMotKyTuKemKhoangTrang() throws Exception {
        TenantTimeSlot s = slot(d.atTime(9, 0), 1);
        String token = hold(s.getId());
        MvcResult r = create(body(s.getId(), token, " A", "0901234567", null, null));
        assertThat(status(r))
                .as("Họ tên \" A\" (1 ký tự sau khi bỏ khoảng trắng) được chấp nhận, lưu thành \"%s\": %s",
                        json(r).path("data").path("customerName").asText(), r.getResponse().getContentAsString())
                .isEqualTo(400);
        assertThat(appointmentCount()).isZero();
    }

    @Test
    @DisplayName("F04-010 Số điện thoại không đúng 10 chữ số bị từ chối")
    void f04_010_soDienThoaiSaiDinhDang() throws Exception {
        TenantTimeSlot s = slot(d.atTime(9, 0), 1);
        String token = hold(s.getId());
        for (String phone : List.of("090123456", "09012345678", "09012345ab", "")) {
            MvcResult r = create(body(s.getId(), token, "Nguyễn Thị Hồng", phone, null, null));
            assertThat(status(r)).as("SĐT \"%s\"", phone).isEqualTo(400);
            assertThat(json(r).path("errorCode").asText()).isEqualTo("SYS_002");
            assertThat(json(r).path("data").has("customerPhone")).isTrue();
        }
        assertThat(appointmentCount()).isZero();
    }

    @Test
    @DisplayName("F04-011 Email sai định dạng bị từ chối, email để trống được chấp nhận")
    void f04_011_emailDinhDang() throws Exception {
        TenantTimeSlot s = slot(d.atTime(9, 0), 1);
        String token = hold(s.getId());
        for (String email : List.of("hong@example", "hong.example.com", "hong@@example.com")) {
            MvcResult r = create(body(s.getId(), token, "Nguyễn Thị Hồng", "0901234567", email, null));
            assertThat(status(r)).as("Email \"%s\"", email).isEqualTo(400);
            assertThat(json(r).path("data").has("customerEmail")).isTrue();
        }
        MvcResult ok = create(body(s.getId(), token, "Nguyễn Thị Hồng", "0901234567", "", null));
        assertThat(status(ok)).as(ok.getResponse().getContentAsString()).isEqualTo(201);
        assertThat(json(ok).path("data").has("customerEmail")).isFalse();
    }

    @Test
    @DisplayName("F04-012 Ghi chú tại biên 255 / 256 ký tự")
    void f04_012_ghiChuBien() throws Exception {
        TenantTimeSlot s = slot(d.atTime(9, 0), 1);
        String token = hold(s.getId());
        assertError(create(body(s.getId(), token, "Nguyễn Thị Hồng", "0901234567", null, "x".repeat(256))), 400, "SYS_002");
        MvcResult ok = create(body(s.getId(), token, "Nguyễn Thị Hồng", "0901234567", null, "x".repeat(255)));
        assertThat(status(ok)).as(ok.getResponse().getContentAsString()).isEqualTo(201);
        assertThat(json(ok).path("data").path("notes").asText()).hasSize(255);
    }

    @Test
    @DisplayName("F04-013 Thiếu mã khung giờ hoặc mã phiên giữ chỗ bị từ chối")
    void f04_013_thieuSlotIdHoacToken() throws Exception {
        TenantTimeSlot s = slot(d.atTime(9, 0), 1);
        String token = hold(s.getId());
        assertError(create(body(s.getId(), null, "Nguyễn Thị Hồng", "0901234567", null, null)), 400, "SYS_002");
        assertError(create(body(null, token, "Nguyễn Thị Hồng", "0901234567", null, null)), 400, "SYS_002");
        assertThat(appointmentCount()).isZero();
    }

    @Test
    @DisplayName("F04-014 Tra cứu khung giờ thiếu mã dịch vụ hoặc ngày sai định dạng")
    void f04_014_traCuuThieuThamSo() throws Exception {
        assertError(slots(null, d.toString()), 400, "SYS_006");
        assertError(slots(fx.serviceId(), null), 400, "SYS_006");
        assertError(slots(fx.serviceId(), "2026-13-45"), 400, "SYS_006");
    }

    @Test
    @DisplayName("F04-015 Ngày tra cứu tại biên cửa sổ mở lịch (hôm qua / hôm nay + 30 / hôm nay + 31)")
    void f04_015_ngayNgoaiCuaSoMoLich() throws Exception {
        TenantTimeSlot last = slot(LocalDate.now().plusDays(30).atTime(9, 0), 1);
        slot(LocalDate.now().plusDays(31).atTime(9, 0), 1);
        assertError(slots(fx.serviceId(), LocalDate.now().minusDays(1).toString()), 400, "APPT_003");
        assertError(slots(fx.serviceId(), LocalDate.now().plusDays(31).toString()), 400, "APPT_003");
        MvcResult ok = slots(fx.serviceId(), LocalDate.now().plusDays(30).toString());
        assertThat(status(ok)).as(ok.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(json(ok).path("data").get(0).path("id").asText()).isEqualTo(last.getId());
    }

    @Test
    @DisplayName("F04-016 Hủy lịch không nhập lý do hoặc lý do quá 500 ký tự bị từ chối")
    void f04_016_lyDoHuyKhongHopLe() throws Exception {
        TenantTimeSlot s = slot(d.atTime(9, 0), 1);
        String id = book(s.getId(), "Nguyễn Thị Hồng", "0901234567").path("id").asText();
        assertError(call(post(PUBLIC + "/" + id + "/cancel"), cancelBody("0901234567", "")), 400, "SYS_002");
        assertError(call(post(PUBLIC + "/" + id + "/cancel"), cancelBody("0901234567", null)), 400, "SYS_002");
        assertError(call(post(PUBLIC + "/" + id + "/cancel"), cancelBody("0901234567", "x".repeat(501))), 400, "SYS_002");
        assertThat(appointment(id).getStatus()).isEqualTo(AppointmentStatus.CONFIRMED);
    }

    // ------------------------------------------------------------------ Chức năng

    @Test
    @DisplayName("F04-017 Tra cứu khung giờ trống chỉ trả về khung giờ AVAILABLE, theo thứ tự giờ")
    void f04_017_traCuuKhungGioTrong() throws Exception {
        TenantTimeSlot a = slot(d.atTime(9, 30), 1);
        slot(fx.serviceId(), d.atTime(9, 15), 1, 1, TimeSlotStatus.BOOKED, null, null);
        TenantTimeSlot c = slot(d.atTime(9, 0), 2);
        MvcResult r = slots(fx.serviceId(), d.toString());
        assertThat(status(r)).isEqualTo(200);
        JsonNode data = json(r).path("data");
        assertThat(data).hasSize(2);
        assertThat(data.get(0).path("id").asText()).isEqualTo(c.getId());
        assertThat(data.get(1).path("id").asText()).isEqualTo(a.getId());
        assertThat(data.get(0).path("status").asText()).isEqualTo("AVAILABLE");
    }

    @Test
    @DisplayName("F04-018 Ngày không còn khung giờ trống → thông báo APPT_009")
    void f04_018_khongConKhungGioTrong() throws Exception {
        slot(fx.serviceId(), d.atTime(9, 0), 1, 1, TimeSlotStatus.BOOKED, null, null);
        MvcResult r = slots(fx.serviceId(), d.toString());
        assertError(r, 404, "APPT_009");
        assertThat(json(r).path("message").asText()).isEqualTo(MSG_NO_SLOTS);
        assertError(slots(fx.serviceId(), d.plusDays(1).toString()), 404, "APPT_009");
    }

    @Test
    @DisplayName("F04-019 Nhiều khách giữ chỗ đồng thời cùng một khung giờ → chỉ 1 người thành công")
    void f04_019_giuChoDongThoi() throws Exception {
        TenantTimeSlot s = slot(d.atTime(9, 0), 1);
        int n = 5;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < n; i++) {
                Callable<MvcResult> task = () -> {
                    start.await();
                    return call(post(PUBLIC + "/slots/" + s.getId() + "/hold"), Map.of("holdingMinutes", 10));
                };
                futures.add(pool.submit(task));
            }
            start.countDown();
            int ok = 0;
            int conflict = 0;
            for (Future<MvcResult> f : futures) {
                MvcResult r = f.get(60, TimeUnit.SECONDS);
                if (status(r) == 200) {
                    ok++;
                } else {
                    assertError(r, 409, "APPT_002");
                    assertThat(json(r).path("message").asText()).isEqualTo(MSG_SLOT_TAKEN);
                    conflict++;
                }
            }
            assertThat(ok).isEqualTo(1);
            assertThat(conflict).isEqualTo(n - 1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(reload(s.getId()).getStatus()).isEqualTo(TimeSlotStatus.HOLDING);
    }

    @Test
    @DisplayName("F04-020 Đặt hẹn thành công: CONFIRMED, mã APT-YYYYMMDD-XXXX tăng dần, mã QR, slot BOOKED khi đủ sức chứa")
    void f04_020_datHenThanhCong() throws Exception {
        TenantTimeSlot s = slot(d.atTime(9, 0), 2);
        String prefix = "APT-" + d.format(DateTimeFormatter.BASIC_ISO_DATE) + "-";
        String token = hold(s.getId());
        MvcResult r1 = create(body(s.getId(), token, "Nguyễn Thị Hồng", "0901234567", "Hong@Example.com", "Khám định kỳ"));
        assertThat(status(r1)).as(r1.getResponse().getContentAsString()).isEqualTo(201);
        JsonNode a1 = json(r1).path("data");
        assertThat(json(r1).path("message").asText()).isEqualTo("Đặt lịch hẹn thành công");
        assertThat(a1.path("status").asText()).isEqualTo("CONFIRMED");
        assertThat(a1.path("appointmentCode").asText()).isEqualTo(prefix + "0001");
        assertThat(a1.path("qrToken").asText()).startsWith("NTQR-CLINIC-ALPHA-" + prefix + "0001-");
        assertThat(a1.path("customerEmail").asText()).isEqualTo("hong@example.com");
        assertThat(a1.path("canModify").asBoolean()).isTrue();
        TenantTimeSlot after1 = reload(s.getId());
        assertThat(after1.getBookedCount()).isEqualTo(1);
        assertThat(after1.getStatus()).isEqualTo(TimeSlotStatus.AVAILABLE);
        assertThat(after1.getHoldingToken()).isNull();

        JsonNode a2 = book(s.getId(), "Trần Văn Nam", "0907654321");
        assertThat(a2.path("appointmentCode").asText()).isEqualTo(prefix + "0002");
        TenantTimeSlot after2 = reload(s.getId());
        assertThat(after2.getBookedCount()).isEqualTo(2);
        assertThat(after2.getStatus()).isEqualTo(TimeSlotStatus.BOOKED);
        assertThat(appointment(a1.path("id").asText()).getStatus()).isEqualTo(AppointmentStatus.CONFIRMED);
    }

    @Test
    @DisplayName("F04-021 Xác nhận với phiên giữ chỗ đã hết hạn hoặc sai mã phiên bị từ chối")
    void f04_021_phienGiuChoKhongHopLe() throws Exception {
        TenantTimeSlot expired = slot(fx.serviceId(), d.atTime(9, 0), 1, 0, TimeSlotStatus.HOLDING,
                "tok-het-han", LocalDateTime.now().minusMinutes(1));
        MvcResult r = create(body(expired.getId(), "tok-het-han", "Nguyễn Thị Hồng", "0901234567", null, null));
        assertError(r, 400, "APPT_010");
        assertThat(json(r).path("message").asText()).isEqualTo(MSG_HOLD_EXPIRED);

        TenantTimeSlot s = slot(d.atTime(10, 0), 1);
        hold(s.getId());
        assertError(create(body(s.getId(), "tok-gia-mao", "Nguyễn Thị Hồng", "0901234567", null, null)), 400, "APPT_011");
        assertThat(appointmentCount()).isZero();
        assertThat(reload(s.getId()).getBookedCount()).isZero();
    }

    @Test
    @DisplayName("F04-022 Xác nhận khung giờ vi phạm thời gian đặt trước tối thiểu → HTTP 400 APPT_012")
    void f04_022_viPhamThoiGianDatTruoc() throws Exception {
        // Khung giờ dữ liệu nền bắt đầu sau khoảng 3 phút (< 2 giờ).
        String token = hold(fx.slotId());
        MvcResult r = create(body(fx.slotId(), token, "Nguyễn Thị Hồng", "0901234567", null, null));
        assertError(r, 400, "APPT_012");
        assertThat(json(r).path("message").asText())
                .isEqualTo("Khung giờ này đã quá thời hạn đặt trước tối thiểu (2 giờ) theo quy định của cơ sở. Vui lòng chọn khung giờ khác.");
        assertThat(appointmentCount()).isZero();
        MvcResult list = slots(fx.serviceId(), fx.workDate().toString());
        if (status(list) == 200) {
            for (JsonNode n : json(list).path("data")) {
                assertThat(n.path("id").asText()).as("Khung giờ < 2 giờ vẫn hiển thị").isNotEqualTo(fx.slotId());
            }
        }
    }

    @Test
    @DisplayName("F04-023 Cùng số điện thoại đặt hai lần vào một khung giờ → HTTP 409 APPT_008")
    void f04_023_trungSoDienThoaiCungKhungGio() throws Exception {
        TenantTimeSlot s = slot(d.atTime(9, 0), 2);
        book(s.getId(), "Nguyễn Thị Hồng", "0901234567");
        assertError(create(body(s.getId(), hold(s.getId()), "Nguyễn Thị Hồng", "0901234567", null, null)), 409, "APPT_008");
        assertThat(appointmentCount()).isEqualTo(1);
        assertThat(reload(s.getId()).getBookedCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("F04-024 Tra cứu lịch hẹn bằng mã cuộc hẹn và số điện thoại")
    void f04_024_traCuuLichHen() throws Exception {
        TenantTimeSlot s = slot(d.atTime(9, 0), 1);
        String code = book(s.getId(), "Nguyễn Thị Hồng", "0901234567").path("appointmentCode").asText();
        MvcResult ok = call(get(PUBLIC + "/lookup").param("appointmentCode", code).param("customerPhone", "0901234567"));
        assertThat(status(ok)).isEqualTo(200);
        JsonNode data = json(ok).path("data");
        assertThat(data.path("appointmentCode").asText()).isEqualTo(code);
        assertThat(data.path("serviceName").asText()).isEqualTo("Khám Nội Tổng Quát");
        assertThat(data.path("workDate").asText()).isEqualTo(d.toString());
        assertThat(data.path("status").asText()).isEqualTo("CONFIRMED");
        assertThat(data.path("canModify").asBoolean()).isTrue();
        assertError(call(get(PUBLIC + "/lookup").param("appointmentCode", code).param("customerPhone", "0909999999")), 404, "APPT_001");
        assertError(call(get(PUBLIC + "/lookup").param("appointmentCode", "APT-20000101-9999").param("customerPhone", "0901234567")), 404, "APPT_001");
    }

    @Test
    @DisplayName("F04-025 Hủy lịch trước hạn chót: CANCELLED, slot được giải phóng; hủy lần hai bị từ chối")
    void f04_025_huyLichTruocHanChot() throws Exception {
        TenantTimeSlot s = slot(d.atTime(9, 0), 1);
        String id = book(s.getId(), "Nguyễn Thị Hồng", "0901234567").path("id").asText();
        assertThat(reload(s.getId()).getStatus()).isEqualTo(TimeSlotStatus.BOOKED);
        MvcResult r = call(post(PUBLIC + "/" + id + "/cancel"), cancelBody("0901234567", "Bận công tác đột xuất"));
        assertThat(status(r)).as(r.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(json(r).path("data").path("status").asText()).isEqualTo("CANCELLED");
        assertThat(json(r).path("data").path("cancellationReason").asText()).isEqualTo("Bận công tác đột xuất");
        TenantTimeSlot after = reload(s.getId());
        assertThat(after.getBookedCount()).isZero();
        assertThat(after.getStatus()).isEqualTo(TimeSlotStatus.AVAILABLE);
        MvcResult list = slots(fx.serviceId(), d.toString());
        assertThat(status(list)).isEqualTo(200);
        assertThat(json(list).path("data").get(0).path("id").asText()).isEqualTo(s.getId());
        assertError(call(post(PUBLIC + "/" + id + "/cancel"), cancelBody("0901234567", "Hủy lại")), 400, "APPT_013");
        assertError(call(post(PUBLIC + "/" + id + "/cancel"), cancelBody("0909999999", "Kẻ lạ hủy")), 404, "APPT_001");
    }

    @Test
    @DisplayName("F04-026 Khách hủy khi còn dưới cancellation_deadline_hours bị từ chối; quản trị viên vẫn hủy được")
    void f04_026_huyQuaHanChot() throws Exception {
        LocalDateTime inOneHour = LocalDateTime.now().plusHours(1).withNano(0);
        TenantTimeSlot s = slot(fx.serviceId(), inOneHour, 1, 1, TimeSlotStatus.BOOKED, null, null);
        String id = UUID.randomUUID().toString();
        executeInTenant(tenant, () -> appointmentRepository.save(TenantAppointment.builder().id(id)
                .appointmentCode("APT-" + inOneHour.toLocalDate().format(DateTimeFormatter.BASIC_ISO_DATE) + "-0001")
                .service(serviceRepository.findById(fx.serviceId()).orElseThrow()).slot(timeSlotRepository.findById(s.getId()).orElseThrow())
                .customerName("Nguyễn Thị Hồng").customerPhone("0901234567").qrToken("NTQR-" + UUID.randomUUID())
                .status(AppointmentStatus.CONFIRMED).build()));
        MvcResult r = call(post(PUBLIC + "/" + id + "/cancel"), cancelBody("0901234567", "Bận"));
        assertError(r, 400, "APPT_007");
        assertThat(json(r).path("message").asText()).isEqualTo(
                "Cuộc hẹn đã vượt quá thời hạn cho phép tự hủy/đổi lịch trực tuyến (tối thiểu trước 2 giờ). Quý khách vui lòng liên hệ trực tiếp tổng đài của cơ sở để được hỗ trợ điều phối.");
        assertThat(appointment(id).getStatus()).isEqualTo(AppointmentStatus.CONFIRMED);

        String admin = registerStaffBearerToken("TENANT_ADMIN", fx.adminSub(), "admin@" + tenant + ".internal", tenant);
        MvcResult byAdmin = call(post(TENANT_API + "/" + id + "/cancel").header("Authorization", admin), cancelBody(null, "Khách gọi tổng đài xin hủy"));
        assertThat(status(byAdmin)).as(byAdmin.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(appointment(id).getStatus()).isEqualTo(AppointmentStatus.CANCELLED);
        assertThat(reload(s.getId()).getStatus()).isEqualTo(TimeSlotStatus.AVAILABLE);
    }

    @Test
    @DisplayName("F04-027 Đổi khung giờ: slot cũ được giải phóng, slot mới bị chiếm trong cùng giao dịch")
    void f04_027_doiKhungGio() throws Exception {
        TenantTimeSlot a = slot(d.atTime(9, 0), 1);
        TenantTimeSlot b = slot(d.plusDays(1).atTime(10, 0), 1);
        JsonNode apt = book(a.getId(), "Nguyễn Thị Hồng", "0901234567");
        MvcResult r = call(put(PUBLIC + "/" + apt.path("id").asText() + "/reschedule"), rescheduleBody("0901234567", b.getId()));
        assertThat(status(r)).as(r.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(json(r).path("data").path("slotId").asText()).isEqualTo(b.getId());
        assertThat(json(r).path("data").path("workDate").asText()).isEqualTo(d.plusDays(1).toString());
        assertThat(json(r).path("data").path("appointmentCode").asText()).isEqualTo(apt.path("appointmentCode").asText());
        assertThat(reload(a.getId()).getBookedCount()).isZero();
        assertThat(reload(a.getId()).getStatus()).isEqualTo(TimeSlotStatus.AVAILABLE);
        assertThat(reload(b.getId()).getBookedCount()).isEqualTo(1);
        assertThat(reload(b.getId()).getStatus()).isEqualTo(TimeSlotStatus.BOOKED);
        MvcResult list = slots(fx.serviceId(), d.toString());
        assertThat(json(list).path("data").get(0).path("id").asText()).isEqualTo(a.getId());
        // Slot mới đã kín → đổi tiếp vào một slot BOOKED bị từ chối
        TenantTimeSlot full = slot(fx.serviceId(), d.atTime(11, 0), 1, 1, TimeSlotStatus.BOOKED, null, null);
        assertError(call(put(PUBLIC + "/" + apt.path("id").asText() + "/reschedule"), rescheduleBody("0901234567", full.getId())), 409, "APPT_002");
    }

    @Test
    @DisplayName("F04-028 Đổi khung giờ sang khung giờ của dịch vụ khác bị từ chối")
    void f04_028_doiSangKhungGioDichVuKhac() throws Exception {
        String otherService = createService("XN-01", "Xét nghiệm máu");
        TenantTimeSlot a = slot(d.atTime(9, 0), 1);
        TenantTimeSlot x = slot(otherService, d.atTime(11, 0), 1, 0, TimeSlotStatus.AVAILABLE, null, null);
        String id = book(a.getId(), "Nguyễn Thị Hồng", "0901234567").path("id").asText();
        MvcResult r = call(put(PUBLIC + "/" + id + "/reschedule"), rescheduleBody("0901234567", x.getId()));
        TenantAppointment after = appointment(id);
        assertThat(status(r))
                .as("Đổi sang khung giờ của dịch vụ \"Xét nghiệm máu\" được chấp nhận; dịch vụ của cuộc hẹn thành \"%s\": %s",
                        after.getService().getServiceName(), r.getResponse().getContentAsString())
                .isBetween(400, 499);
        assertThat(after.getService().getId()).isEqualTo(fx.serviceId());
        assertThat(reload(a.getId()).getBookedCount()).isEqualTo(1);
        assertThat(reload(x.getId()).getBookedCount()).isZero();
    }

    @Test
    @DisplayName("F04-029 Đổi khung giờ vào khung giờ mà số điện thoại đã có lịch hẹn → HTTP 409 APPT_008")
    void f04_029_doiVaoKhungGioDaCoLichCungSdt() throws Exception {
        TenantTimeSlot a = slot(d.atTime(9, 0), 2);
        TenantTimeSlot b = slot(d.atTime(10, 0), 2);
        String first = book(a.getId(), "Nguyễn Thị Hồng", "0901234567").path("id").asText();
        book(b.getId(), "Nguyễn Thị Hồng", "0901234567");
        MvcResult r = call(put(PUBLIC + "/" + first + "/reschedule"), rescheduleBody("0901234567", b.getId()));
        assertThat(status(r))
                .as("Đổi lịch vào khung giờ đã có lịch hẹn CONFIRMED cùng SĐT được chấp nhận (bookedCount slot mới = %d): %s",
                        reload(b.getId()).getBookedCount(), r.getResponse().getContentAsString())
                .isEqualTo(409);
        assertThat(json(r).path("errorCode").asText()).isEqualTo("APPT_008");
        assertThat(reload(b.getId()).getBookedCount()).isEqualTo(1);
        assertThat(appointment(first).getSlot().getId()).isEqualTo(a.getId());
    }

    @Test
    @DisplayName("F04-030 \"Lịch hẹn của tôi\" chỉ trả về lịch của người dùng đăng nhập; không xem được lịch người khác")
    void f04_030_lichHenCuaToiVaPhanQuyen() throws Exception {
        TenantTimeSlot s1 = slot(d.atTime(9, 0), 3);
        TenantTimeSlot s2 = slot(d.atTime(10, 0), 1);
        String user1 = endUser("user-001");
        String user2 = endUser("user-002");
        List<String> mine = new ArrayList<>();
        for (Object[] p : new Object[][]{{s1, "0901000001"}, {s2, "0901000001"}}) {
            TenantTimeSlot s = (TenantTimeSlot) p[0];
            MvcResult r = call(post(TENANT_API).header("Authorization", user1),
                    body(s.getId(), hold(s.getId()), "Nguyễn Thị Hồng", (String) p[1], null, null));
            assertThat(status(r)).as(r.getResponse().getContentAsString()).isEqualTo(201);
            mine.add(json(r).path("data").path("id").asText());
        }
        MvcResult other = call(post(TENANT_API).header("Authorization", user2),
                body(s1.getId(), hold(s1.getId()), "Trần Văn Nam", "0907654321", null, null));
        assertThat(status(other)).isEqualTo(201);
        String otherId = json(other).path("data").path("id").asText();

        MvcResult my = call(get(CUSTOMER_API + "/my").header("Authorization", user1));
        assertThat(status(my)).as(my.getResponse().getContentAsString()).isEqualTo(200);
        List<String> ids = new ArrayList<>();
        for (JsonNode n : json(my).path("data")) {
            ids.add(n.path("id").asText());
            assertThat(n.path("tenantName").asText()).isEqualTo("Phòng khám Đa khoa " + tenant);
            assertThat(n.path("status").asText()).isEqualTo("CONFIRMED");
            assertThat(n.path("serviceName").asText()).isEqualTo("Khám Nội Tổng Quát");
        }
        assertThat(ids).containsExactlyInAnyOrderElementsOf(mine);

        assertThat(status(call(get(TENANT_API).header("Authorization", user1)))).isEqualTo(403);
        assertError(call(get(TENANT_API + "/" + otherId).header("Authorization", user1)), 403, "APPT_015");
        MvcResult own = call(get(TENANT_API + "/" + mine.get(0)).header("Authorization", user1));
        assertThat(status(own)).isEqualTo(200);
        String admin = registerStaffBearerToken("TENANT_ADMIN", fx.adminSub(), "admin@" + tenant + ".internal", tenant);
        MvcResult all = call(get(TENANT_API).header("Authorization", admin));
        assertThat(status(all)).isEqualTo(200);
        assertThat(json(all).path("data")).hasSize(3);
    }

    @Test
    @DisplayName("F04-031 Cơ sở đang tạm ngưng (SUSPENDED) không tiếp nhận đặt lịch hẹn công khai")
    void f04_031_coSoTamNgungKhongNhanDatLich() throws Exception {
        TenantTimeSlot s = slot(fx.serviceId(), d.atTime(9, 0), 1, 0, TimeSlotStatus.HOLDING, "tok-001", LocalDateTime.now().plusMinutes(8));
        CentralTenant t = centralTenantRepository.findById(fx.tenantId()).orElseThrow();
        t.setStatus(TenantStatus.SUSPENDED);
        centralTenantRepository.save(t);
        MvcResult r = create(body(s.getId(), "tok-001", "Nguyễn Thị Hồng", "0901234567", null, null));
        assertThat(status(r))
                .as("Cơ sở SUSPENDED vẫn tiếp nhận đặt lịch hẹn: %s", r.getResponse().getContentAsString())
                .isBetween(400, 499);
        assertThat(appointmentCount()).isZero();
    }

    @Test
    @DisplayName("F04-032 Tra cứu lưới khung giờ trống phản hồi dưới 1 giây")
    void f04_032_hieuNangTraCuuKhungGio() throws Exception {
        for (int i = 0; i < 32; i++) {
            slot(d.atTime(8, 0).plusMinutes(15L * i), 2);
        }
        slots(fx.serviceId(), d.toString()); // khởi động (warm-up), không tính
        long worst = 0;
        for (int i = 0; i < 10; i++) {
            if (i % 2 == 0) {
                flushValkey(); // lượt chẵn đo khi cache Valkey trống (truy vấn MySQL), lượt lẻ đo khi trúng cache
            }
            long t0 = System.nanoTime();
            MvcResult r = slots(fx.serviceId(), d.toString());
            long ms = (System.nanoTime() - t0) / 1_000_000;
            assertThat(status(r)).isEqualTo(200);
            assertThat(json(r).path("data")).hasSize(32);
            worst = Math.max(worst, ms);
        }
        assertThat(worst).as("Thời gian phản hồi lớn nhất (ms)").isLessThan(1000);
    }
}
