package com.nextturn.lab4;

import com.fasterxml.jackson.databind.JsonNode;
import com.nextturn.constant.CheckInEndpointConstant;
import com.nextturn.constant.TenantHeaderConstant;
import com.nextturn.dto.checkin.AppointmentCheckInRequest;
import com.nextturn.dto.checkin.CreateReceptionPointRequest;
import com.nextturn.dto.checkin.WalkInCheckInRequest;
import com.nextturn.entity.TenantAppointment;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantShift;
import com.nextturn.entity.TenantStaff;
import com.nextturn.entity.TenantTimeSlot;
import com.nextturn.enums.AppointmentStatus;
import com.nextturn.enums.ReceptionQrMode;
import com.nextturn.enums.ServiceStatus;
import com.nextturn.enums.ShiftStatus;
import com.nextturn.enums.TimeSlotStatus;
import com.nextturn.integration.BaseIntegrationTest;
import com.nextturn.repository.appointment.TenantAppointmentRepository;
import com.nextturn.repository.checkin.TenantReceptionPointRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Lab 4 – Thực thi test case hộp đen F06 Tiếp nhận tại sảnh / check-in (REQ-CHECK-IN-01 … 03) ở mức API
 * trên hệ thống thật (Spring Boot + MySQL 8.4 + Valkey 8 qua Testcontainers).
 * Mỗi phương thức ứng với một test case trong "01_NextTurn_BlackBoxTest.xlsx", sheet F06.
 * Dữ liệu nền: cơ sở clinic-alpha, dịch vụ SVC-001 "Khám Nội Tổng Quát" (15 phút), ca trực 00:00–23:59:59 hôm nay,
 * quản trị viên cơ sở (TENANT_ADMIN) và nhân viên quầy (COUNTER_STAFF).
 */
@DisplayName("F06 - Tiếp nhận tại sảnh / check-in (System Test)")
class F06CheckInSystemTest extends BaseIntegrationTest {

    @Autowired
    private TenantAppointmentRepository appointmentRepository;

    @Autowired
    private TenantReceptionPointRepository receptionPointRepository;

    @Autowired
    private TenantQueueTicketRepository ticketRepository;

    private ClinicFixture fx;
    private String adminAuth;

    @BeforeEach
    void seed() {
        fx = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        adminAuth = registerStaffBearerToken("TENANT_ADMIN", fx.adminSub(), "admin@" + fx.tenantCode() + ".internal", fx.tenantCode());
    }

    // ------------------------------------------------------------------ helpers

    private static void assumeDaytime() {
        LocalTime now = LocalTime.now();
        assumeTrue(now.isAfter(LocalTime.of(0, 40)) && now.isBefore(LocalTime.of(23, 0)),
                "Bỏ qua khi chạy sát nửa đêm (giờ hẹn tương đối có thể sang ngày khác)");
    }

    /** Tạo cuộc hẹn trực tiếp trong DB, giờ bắt đầu = start, trả về qrToken. */
    private String seedAppointment(String slotId, LocalDate date, LocalTime start, AppointmentStatus st) {
        return executeInTenant(fx.tenantCode(), () -> {
            TenantService s = serviceRepository.findById(fx.serviceId()).orElseThrow();
            TenantTimeSlot slot = slotId != null ? timeSlotRepository.findById(slotId).orElseThrow()
                    : timeSlotRepository.save(TenantTimeSlot.builder().id(UUID.randomUUID().toString()).service(s)
                    .workDate(date).slotStart(start).slotEnd(start.plusMinutes(15)).capacityPerSlot(1).bookedCount(1)
                    .status(TimeSlotStatus.BOOKED).build());
            String qr = "QR-" + UUID.randomUUID();
            appointmentRepository.save(TenantAppointment.builder().id(UUID.randomUUID().toString())
                    .appointmentCode("APT-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase())
                    .service(s).slot(slot).customerName("Nguyễn Thị Hồng").customerPhone("0912345678")
                    .customerEmail("hong@example.com").qrToken(qr).status(st).build());
            return qr;
        });
    }

    private TenantAppointment appointmentByQr(String qr) {
        return executeInTenant(fx.tenantCode(), () -> appointmentRepository.findByQrToken(qr).orElseThrow());
    }

    private ResultActions checkInAppointment(AppointmentCheckInRequest req) throws Exception {
        return mockMvc.perform(post(CheckInEndpointConstant.PUBLIC_CHECKIN_BASE + CheckInEndpointConstant.APPOINTMENT_CHECKIN)
                .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)));
    }

    private ResultActions walkIn(String serviceId, String phone, String receptionToken) throws Exception {
        WalkInCheckInRequest req = WalkInCheckInRequest.builder().serviceId(serviceId).customerPhone(phone)
                .customerName("Trần Văn Vãng Lai").receptionQrToken(receptionToken).build();
        return mockMvc.perform(post(CheckInEndpointConstant.PUBLIC_CHECKIN_BASE + CheckInEndpointConstant.WALKIN_CHECKIN)
                .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)));
    }

    private ResultActions createPointRaw(Object body, String auth) throws Exception {
        return mockMvc.perform(post(CheckInEndpointConstant.ADMIN_RECEPTION_BASE)
                .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                .header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private CreateReceptionPointRequest pointReq(String code, ReceptionQrMode mode, String serviceId, Integer rotation) {
        return CreateReceptionPointRequest.builder().pointCode(code).pointName("Quầy tiếp đón sảnh chính")
                .locationLabel("Tầng 1").serviceId(serviceId).qrMode(mode).rotationSeconds(rotation).build();
    }

    private String createPoint(String code, ReceptionQrMode mode, String serviceId, Integer rotation) throws Exception {
        MvcResult r = createPointRaw(pointReq(code, mode, serviceId, rotation), adminAuth)
                .andExpect(status().isCreated()).andReturn();
        return parseJsonData(r.getResponse().getContentAsString()).get("id").asText();
    }

    private JsonNode getQr(String pointId) throws Exception {
        MvcResult r = mockMvc.perform(get(CheckInEndpointConstant.ADMIN_RECEPTION_BASE + "/" + pointId + "/qr")
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                        .header("Authorization", adminAuth))
                .andExpect(status().isOk()).andReturn();
        return parseJsonData(r.getResponse().getContentAsString());
    }

    private ResultActions resolve(String token) throws Exception {
        return mockMvc.perform(get(CheckInEndpointConstant.PUBLIC_CHECKIN_BASE + CheckInEndpointConstant.RESOLVE_QR)
                .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                .param("token", token));
    }

    private static String forgeDynamicToken(String tenant, String pointId, long bucket, String secret) throws Exception {
        String payload = tenant + "|" + pointId + "|" + bucket;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        return "NTRD." + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + "." + sig;
    }

    private String secretOf(String pointId) {
        return executeInTenant(fx.tenantCode(), () -> receptionPointRepository.findById(pointId).orElseThrow().getQrSecret());
    }

    private String createService2() {
        return executeInTenant(fx.tenantCode(), () -> serviceRepository.save(TenantService.builder()
                .id(UUID.randomUUID().toString()).serviceCode("SVC-002").serviceName("Xét nghiệm máu").standardDuration(15)
                .price(new BigDecimal("100000.00")).status(ServiceStatus.ACTIVE).isDeleted(false).build()).getId());
    }

    // ------------------------------------------------------------------ Validation

    @Test
    @DisplayName("F06-006 Đăng ký vãng lai không nhập SĐT")
    void f06_006_vangLaiKhongNhapSdt() throws Exception {
        walkIn(fx.serviceId(), "", null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_002"));
    }

    @Test
    @DisplayName("F06-007 Đăng ký vãng lai với SĐT 9 chữ số")
    void f06_007_vangLaiSdt9ChuSo() throws Exception {
        walkIn(fx.serviceId(), "091234567", null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_002"));
    }

    @Test
    @DisplayName("F06-008 Check-in lịch hẹn không gửi mã QR cuộc hẹn lẫn mã cuộc hẹn")
    void f06_008_checkInKhongCoMaCuocHen() throws Exception {
        MvcResult r = checkInAppointment(AppointmentCheckInRequest.builder().build()).andReturn();
        assertThat(r.getResponse().getStatus()).isBetween(400, 404);
        JsonNode body = objectMapper.readTree(r.getResponse().getContentAsString());
        assertThat(body.path("errorCode").asText())
                .as("Thiếu mã cuộc hẹn phải báo lỗi về cuộc hẹn/dữ liệu nhập, không phải lỗi dịch vụ của luồng vãng lai (thông báo: %s)",
                        body.path("message").asText())
                .isIn("SYS_002", "APPT_001");
    }

    @Test
    @DisplayName("F06-009 Check-in với mã cuộc hẹn không tồn tại")
    void f06_009_maCuocHenKhongTonTai() throws Exception {
        checkInAppointment(AppointmentCheckInRequest.builder().appointmentId("APT-KHONGTONTAI").build())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("APPT_001"));
    }

    @Test
    @DisplayName("F06-010 Tạo điểm tiếp đón với mã điểm để trống")
    void f06_010_maDiemTrong() throws Exception {
        createPointRaw(pointReq("", ReceptionQrMode.DYNAMIC, null, 60), adminAuth)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("SYS_002"));
    }

    @Test
    @DisplayName("F06-011 Tạo điểm tiếp đón với mã điểm chứa khoảng trắng/ký tự đặc biệt")
    void f06_011_maDiemKyTuDacBiet() throws Exception {
        createPointRaw(pointReq("REC 01!", ReceptionQrMode.DYNAMIC, null, 60), adminAuth)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("SYS_002"));
    }

    @Test
    @DisplayName("F06-012 Tạo điểm tiếp đón với mã điểm 31 ký tự")
    void f06_012_maDiem31KyTu() throws Exception {
        createPointRaw(pointReq("R".repeat(31), ReceptionQrMode.DYNAMIC, null, 60), adminAuth)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("SYS_002"));
    }

    @Test
    @DisplayName("F06-013 Tạo điểm tiếp đón với mã điểm đúng 30 ký tự")
    void f06_013_maDiem30KyTu() throws Exception {
        createPointRaw(pointReq("r".repeat(30), ReceptionQrMode.DYNAMIC, null, 60), adminAuth)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.pointCode").value("R".repeat(30)));
    }

    @Test
    @DisplayName("F06-014 Tạo điểm tiếp đón với chu kỳ xoay mã 14 giây")
    void f06_014_chuKyXoay14Giay() throws Exception {
        createPointRaw(pointReq("REC-01", ReceptionQrMode.DYNAMIC, null, 14), adminAuth)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("SYS_002"));
    }

    @Test
    @DisplayName("F06-015 Tạo điểm tiếp đón với chu kỳ xoay mã 15 giây (biên dưới)")
    void f06_015_chuKyXoay15Giay() throws Exception {
        createPointRaw(pointReq("REC-01", ReceptionQrMode.DYNAMIC, null, 15), adminAuth)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.rotationSeconds").value(15));
    }

    @Test
    @DisplayName("F06-016 Tạo điểm tiếp đón trùng mã điểm đã có (khác hoa thường)")
    void f06_016_trungMaDiem() throws Exception {
        createPoint("REC-01", ReceptionQrMode.DYNAMIC, null, 60);
        createPointRaw(pointReq("rec-01", ReceptionQrMode.STATIC, null, 60), adminAuth)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("CHECKIN_002"));
    }

    @Test
    @DisplayName("F06-017 Quét mã QR giả mạo (sai chữ ký)")
    void f06_017_maQrGiaMao() throws Exception {
        String pointId = createPoint("REC-01", ReceptionQrMode.DYNAMIC, fx.serviceId(), 60);
        long bucket = Instant.now().getEpochSecond() / 60;
        resolve(forgeDynamicToken(fx.tenantCode(), pointId, bucket, "khoa-bi-mat-gia"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("CHECKIN_004"));
    }

    // ------------------------------------------------------------------ Chức năng

    @Test
    @DisplayName("F06-018 Check-in lịch hẹn hợp lệ trong cửa sổ thời gian")
    void f06_018_checkInLichHenHopLe() throws Exception {
        String qr = seedAppointment(fx.slotId(), null, null, AppointmentStatus.CONFIRMED);
        checkInAppointment(AppointmentCheckInRequest.builder().qrToken(qr).build())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.ticketCode").value("A-001"))
                .andExpect(jsonPath("$.data.customerType").value("APPOINTMENT"))
                .andExpect(jsonPath("$.data.status").value("WAITING"))
                .andExpect(jsonPath("$.data.customerName").value("Nguyễn Thị Hồng"));
        assertThat(appointmentByQr(qr).getStatus()).isEqualTo(AppointmentStatus.CHECKED_IN);
    }

    @Test
    @DisplayName("F06-019 Check-in lặp lại cùng lịch hẹn trả về vé cũ")
    void f06_019_checkInLapLai() throws Exception {
        String qr = seedAppointment(fx.slotId(), null, null, AppointmentStatus.CONFIRMED);
        MvcResult first = checkInAppointment(AppointmentCheckInRequest.builder().qrToken(qr).build())
                .andExpect(status().isCreated()).andReturn();
        String id = parseJsonData(first.getResponse().getContentAsString()).get("id").asText();
        checkInAppointment(AppointmentCheckInRequest.builder().qrToken(qr).build())
                .andExpect(status().is2xxSuccessful())
                .andExpect(jsonPath("$.data.id").value(id))
                .andExpect(jsonPath("$.data.ticketCode").value("A-001"));
        executeInTenant(fx.tenantCode(), () -> {
            assertThat(ticketRepository.count()).isEqualTo(1);
            return null;
        });
    }

    @Test
    @DisplayName("F06-020 Check-in quá sớm (trước giờ hẹn hơn 15 phút)")
    void f06_020_checkInQuaSom() throws Exception {
        assumeDaytime();
        LocalTime start = LocalTime.now().truncatedTo(ChronoUnit.MINUTES).plusMinutes(30);
        String qr = seedAppointment(null, LocalDate.now(), start, AppointmentStatus.CONFIRMED);
        checkInAppointment(AppointmentCheckInRequest.builder().qrToken(qr).build())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("TICKET_012"))
                .andExpect(jsonPath("$.message").value("Bạn đến quá sớm so với giờ hẹn (" + start
                        + "). Vui lòng quét mã lại trong khoảng thời gian từ " + start.minusMinutes(15) + " để được xếp hàng."));
        assertThat(appointmentByQr(qr).getStatus()).isEqualTo(AppointmentStatus.CONFIRMED);
    }

    @Test
    @DisplayName("F06-021 Check-in quá muộn (sau giờ hẹn hơn 10 phút)")
    void f06_021_checkInQuaMuon() throws Exception {
        assumeDaytime();
        LocalTime start = LocalTime.now().truncatedTo(ChronoUnit.MINUTES).minusMinutes(20);
        String qr = seedAppointment(null, LocalDate.now(), start, AppointmentStatus.CONFIRMED);
        checkInAppointment(AppointmentCheckInRequest.builder().qrToken(qr).build())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("TICKET_013"))
                .andExpect(jsonPath("$.message").value(
                        "Lịch hẹn của bạn đã quá hạn tiếp nhận. Vui lòng đăng ký lượt mới theo diện khách vãng lai tại màn hình tiếp đón."));
        assertThat(appointmentByQr(qr).getStatus()).isEqualTo(AppointmentStatus.NO_SHOW);
        executeInTenant(fx.tenantCode(), () -> {
            assertThat(ticketRepository.count()).isZero();
            return null;
        });
    }

    @Test
    @DisplayName("F06-022 Check-in lịch hẹn của ngày mai")
    void f06_022_checkInLichHenNgayMai() throws Exception {
        String qr = seedAppointment(null, LocalDate.now().plusDays(1), LocalTime.of(9, 0), AppointmentStatus.CONFIRMED);
        checkInAppointment(AppointmentCheckInRequest.builder().qrToken(qr).build())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("TICKET_014"));
    }

    @Test
    @DisplayName("F06-023 Khách vãng lai quét QR tĩnh tại sảnh và đăng ký lấy số")
    void f06_023_vangLaiQuetQrTinhDangKy() throws Exception {
        String pointId = createPoint("REC-01", ReceptionQrMode.STATIC, fx.serviceId(), 60);
        String token = getQr(pointId).get("qrToken").asText();
        walkIn(null, "0987654321", token).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.ticketCode").value("A-001"))
                .andExpect(jsonPath("$.data.customerType").value("WALK_IN"))
                .andExpect(jsonPath("$.data.status").value("WAITING"))
                .andExpect(jsonPath("$.data.serviceId").value(fx.serviceId()))
                .andExpect(jsonPath("$.data.receptionPointId").value(pointId))
                .andExpect(jsonPath("$.data.queuePosition").isNumber());
    }

    @Test
    @DisplayName("F06-024 Đăng ký vãng lai khi không có ca trực nào đang mở")
    void f06_024_vangLaiNgoaiCaTruc() throws Exception {
        assumeDaytime();
        executeInTenant(fx.tenantCode(), () -> {
            shiftRepository.deleteAll();
            TenantStaff spec = staffRepository.findById(fx.specialistStaffId()).orElseThrow();
            TenantService s = serviceRepository.findById(fx.serviceId()).orElseThrow();
            return shiftRepository.save(TenantShift.builder().id(UUID.randomUUID().toString()).staff(spec).service(s)
                    .workDate(LocalDate.now()).shiftStart(LocalTime.of(0, 0)).shiftEnd(LocalTime.of(0, 30))
                    .status(ShiftStatus.SCHEDULED).build());
        });
        walkIn(fx.serviceId(), "0987654321", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("TICKET_011"));
    }

    @Test
    @DisplayName("F06-025 Đăng ký vãng lai khi dịch vụ đã hết năng lực phục vụ của ca")
    void f06_025_vangLaiHetNangLucCa() throws Exception {
        executeInTenant(fx.tenantCode(), () -> {
            TenantService s = serviceRepository.findById(fx.serviceId()).orElseThrow();
            s.setStandardDuration(1440); // ca 00:00–23:59:59 → năng lực tối đa 1 lượt
            return serviceRepository.save(s);
        });
        walkIn(fx.serviceId(), "0987654321", null).andExpect(status().isCreated());
        walkIn(fx.serviceId(), "0987654322", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("TICKET_011"))
                .andExpect(jsonPath("$.message").value("Dịch vụ này hiện đã ngưng phát số tiếp nhận trực tiếp cho ca làm việc hôm nay. "
                        + "Quý khách vui lòng đặt lịch hẹn trước vào các ngày tiếp theo trên hệ thống."));
    }

    @Test
    @DisplayName("F06-026 Đăng ký vãng lai chọn dịch vụ khác dịch vụ gắn với điểm tiếp đón")
    void f06_026_vangLaiSaiDichVuDiemTiepDon() throws Exception {
        String svc2 = createService2();
        String pointId = createPoint("REC-01", ReceptionQrMode.STATIC, fx.serviceId(), 60);
        String token = getQr(pointId).get("qrToken").asText();
        walkIn(svc2, "0987654321", token).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("CHECKIN_006"));
    }

    @Test
    @DisplayName("F06-027 Quản trị viên tạo điểm tiếp đón QR động và lấy mã QR hiện hành")
    void f06_027_taoDiemTiepDonQrDong() throws Exception {
        createPointRaw(pointReq("rec-main-01", ReceptionQrMode.DYNAMIC, fx.serviceId(), 60), adminAuth)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.pointCode").value("REC-MAIN-01"))
                .andExpect(jsonPath("$.data.qrMode").value("DYNAMIC"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        String pointId = executeInTenant(fx.tenantCode(), () -> receptionPointRepository.findAll().get(0).getId());
        JsonNode qr = getQr(pointId);
        assertThat(qr.get("qrToken").asText()).startsWith("NTRD.");
        assertThat(qr.get("rotationSeconds").asInt()).isEqualTo(60);
        assertThat(qr.get("remainingSeconds").asLong()).isBetween(1L, 60L);
        assertThat(Instant.parse(qr.get("expiresAt").asText()).getEpochSecond()
                - Instant.parse(qr.get("issuedAt").asText()).getEpochSecond()).isEqualTo(60L);
        assertThat(qr.get("checkInUrl").asText()).contains("tenantCode=" + fx.tenantCode()).contains("serviceId=" + fx.serviceId());
    }

    @Test
    @DisplayName("F06-028 Khách quét mã QR điểm tiếp đón: hiển thị cơ sở, điểm và dịch vụ khả dụng")
    void f06_028_quetQrHienThiThongTinDiem() throws Exception {
        String pointId = createPoint("REC-01", ReceptionQrMode.DYNAMIC, null, 60);
        String token = getQr(pointId).get("qrToken").asText();
        resolve(token).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantCode").value(fx.tenantCode()))
                .andExpect(jsonPath("$.data.tenantName").value("Phòng khám Đa khoa " + fx.tenantCode()))
                .andExpect(jsonPath("$.data.pointCode").value("REC-01"))
                .andExpect(jsonPath("$.data.availableServices[0].id").value(fx.serviceId()))
                .andExpect(jsonPath("$.data.supportsAppointmentCheckIn").value(true))
                .andExpect(jsonPath("$.data.supportsWalkIn").value(true));
    }

    @Test
    @DisplayName("F06-029 Quét lại mã QR động đã cũ (chụp từ 2 phút trước)")
    void f06_029_quetQrDongDaCu() throws Exception {
        String pointId = createPoint("REC-01", ReceptionQrMode.DYNAMIC, fx.serviceId(), 60);
        long oldBucket = Instant.now().getEpochSecond() / 60 - 2;
        resolve(forgeDynamicToken(fx.tenantCode(), pointId, oldBucket, secretOf(pointId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("CHECKIN_005"));
    }

    @Test
    @DisplayName("F06-030 Khách quét QR động hợp lệ rồi gửi đăng ký vãng lai vài giây sau khi màn hình đổi mã")
    void f06_030_quetQrDongRoiGuiSauKhiDoiMa() throws Exception {
        String pointId = createPoint("REC-01", ReceptionQrMode.DYNAMIC, fx.serviceId(), 15);
        JsonNode qr = getQr(pointId);
        for (int i = 0; i < 3 && qr.get("remainingSeconds").asLong() > 3; i++) {
            Thread.sleep((qr.get("remainingSeconds").asLong() - 2) * 1000L);
            qr = getQr(pointId);
        }
        long remaining = qr.get("remainingSeconds").asLong();
        String token = qr.get("qrToken").asText();
        // 1. Khách quét mã: hệ thống chấp nhận mã và mở trang tiếp nhận
        resolve(token).andExpect(status().isOk());
        // 2. Khách nhập SĐT trong khoảng ~4 giây; trong lúc đó màn hình sảnh tự đổi mã mới
        Thread.sleep((remaining + 1) * 1000L);
        // 3. Khách bấm "Lấy số"
        MvcResult r = walkIn(null, "0987654321", token).andReturn();
        assertThat(r.getResponse().getStatus())
                .as("Mã QR vừa quét hợp lệ ~%d giây trước bị từ chối khi lấy số: %s", remaining + 1,
                        r.getResponse().getContentAsString())
                .isEqualTo(201);
        assertThat(parseJsonData(r.getResponse().getContentAsString()).get("customerType").asText()).isEqualTo("WALK_IN");
    }

    @Test
    @DisplayName("F06-031 Quét mã QR của điểm tiếp đón đã tạm ngưng")
    void f06_031_quetQrDiemTamNgung() throws Exception {
        String pointId = createPoint("REC-01", ReceptionQrMode.STATIC, fx.serviceId(), 60);
        String token = getQr(pointId).get("qrToken").asText();
        mockMvc.perform(patch(CheckInEndpointConstant.ADMIN_RECEPTION_BASE + "/" + pointId + "/status")
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                        .header("Authorization", adminAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "INACTIVE"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INACTIVE"));
        resolve(token).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("CHECKIN_003"));
    }

    @Test
    @DisplayName("F06-032 Cấp lại mã QR tĩnh: mã cũ đã in bị vô hiệu, mã mới dùng được")
    void f06_032_capLaiQrTinh() throws Exception {
        String pointId = createPoint("REC-01", ReceptionQrMode.STATIC, fx.serviceId(), 60);
        String oldToken = getQr(pointId).get("qrToken").asText();
        MvcResult r = mockMvc.perform(post(CheckInEndpointConstant.ADMIN_RECEPTION_BASE + "/" + pointId + "/rotate-static-qr")
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                        .header("Authorization", adminAuth))
                .andExpect(status().isOk()).andReturn();
        String newToken = parseJsonData(r.getResponse().getContentAsString()).get("qrToken").asText();
        assertThat(newToken).isNotEqualTo(oldToken).startsWith("NTRS.");
        resolve(oldToken).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("CHECKIN_004"));
        resolve(newToken).andExpect(status().isOk()).andExpect(jsonPath("$.data.receptionPointId").value(pointId));
    }

    @Test
    @DisplayName("F06-033 Nhân viên quầy (không phải quản trị viên) tạo điểm tiếp đón")
    void f06_033_nhanVienQuayTaoDiemTiepDon() throws Exception {
        String counterAuth = registerStaffBearerToken("COUNTER_STAFF", fx.counterSub(),
                "counter@" + fx.tenantCode() + ".internal", fx.tenantCode());
        createPointRaw(pointReq("REC-01", ReceptionQrMode.DYNAMIC, null, 60), counterAuth)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("SYS_009"));
        executeInTenant(fx.tenantCode(), () -> {
            assertThat(receptionPointRepository.count()).isZero();
            return null;
        });
    }
}
