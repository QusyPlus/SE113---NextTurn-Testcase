package com.nextturn.lab4;

import com.fasterxml.jackson.databind.JsonNode;
import com.nextturn.constant.NotificationEndpointConstant;
import com.nextturn.constant.QueueEndpointConstant;
import com.nextturn.constant.TenantHeaderConstant;
import com.nextturn.dto.queue.CallNextTicketRequest;
import com.nextturn.entity.TenantAppointment;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantTimeSlot;
import com.nextturn.enums.AppointmentStatus;
import com.nextturn.enums.TicketCustomerType;
import com.nextturn.enums.TicketStatus;
import com.nextturn.enums.TimeSlotStatus;
import com.nextturn.integration.BaseIntegrationTest;
import com.nextturn.repository.appointment.TenantAppointmentRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;

import jakarta.mail.BodyPart;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mail.MailSendException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Lab 4 – Thực thi test case hộp đen F09 – Hệ thống thông báo và nhắc lịch (REQ-NOTI-01 … REQ-NOTI-04)
 * ở mức API trên hệ thống thật (Spring Boot + MySQL 8.4 + Valkey qua Testcontainers).
 * SMTP được bật bằng cấu hình giả (spring.mail.host) và JavaMailSender được mock để kiểm tra thư gửi đi.
 * Mỗi phương thức ứng với một test case trong "01_NextTurn_BlackBoxTest.xlsx", sheet F09.
 */
@TestPropertySource(properties = {
        "spring.mail.host=smtp.nextturn.test",
        "spring.mail.username=no-reply@nextturn.test"
})
@DisplayName("F09 – Hệ thống thông báo và nhắc lịch (kiểm thử hệ thống)")
class F09NotificationSystemTest extends BaseIntegrationTest {

    private static final String TEMPLATES = NotificationEndpointConstant.NOTIFICATION_BASE + NotificationEndpointConstant.TEMPLATES;
    private static final String LOGS = NotificationEndpointConstant.NOTIFICATION_BASE + NotificationEndpointConstant.LOGS;
    private static final String RUN_REMINDERS = NotificationEndpointConstant.NOTIFICATION_BASE + NotificationEndpointConstant.TRIGGER_REMINDERS;

    @Autowired
    private TenantAppointmentRepository appointmentRepository;

    @Autowired
    private TenantQueueTicketRepository ticketRepository;

    private ClinicFixture fx;
    private String adminAuth;
    private String counterAuth;

    @BeforeEach
    void seed() {
        fx = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
        adminAuth = registerStaffBearerToken("TENANT_ADMIN", fx.adminSub(), "admin@" + fx.tenantCode() + ".internal", fx.tenantCode());
        counterAuth = registerStaffBearerToken("COUNTER_STAFF", fx.counterSub(), "counter@" + fx.tenantCode() + ".internal", fx.tenantCode());
        when(javaMailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage((Session) null));
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions putTemplate(String code, Map<String, Object> body, String auth) throws Exception {
        return mockMvc.perform(put(TEMPLATES + "/" + code)
                .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                .header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private static Map<String, Object> template(String name, String channel, String subject, String body) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("templateName", name);
        m.put("channel", channel);
        m.put("subjectTemplate", subject);
        m.put("bodyTemplate", body);
        return m;
    }

    private static Map<String, Object> validTemplate() {
        return template("Nhắc lịch hẹn 24h", "EMAIL", "Nhắc lịch {service_name}", "Xin chào {customer_name}, hẹn lúc {appointment_time}.");
    }

    private JsonNode runReminders() throws Exception {
        MvcResult r = mockMvc.perform(post(RUN_REMINDERS)
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                        .header("Authorization", adminAuth))
                .andExpect(status().isOk())
                .andReturn();
        return parseJsonData(r.getResponse().getContentAsString());
    }

    private JsonNode searchLogs(String query) throws Exception {
        MvcResult r = mockMvc.perform(get(LOGS + (query.isEmpty() ? "" : "?" + query))
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                        .header("Authorization", adminAuth))
                .andExpect(status().isOk())
                .andReturn();
        return parseJsonData(r.getResponse().getContentAsString()).path("content");
    }

    /** Tạo khung giờ + cuộc hẹn bắt đầu sau {@code minutesFromNow} phút. */
    private String seedAppointment(String code, long minutesFromNow, AppointmentStatus status, String email, String phone) {
        return executeInTenant(fx.tenantCode(), () -> {
            TenantService svc = serviceRepository.findById(fx.serviceId()).orElseThrow();
            LocalDateTime start = LocalDateTime.now().plusMinutes(minutesFromNow).truncatedTo(ChronoUnit.SECONDS);
            LocalTime end = start.toLocalTime().isBefore(LocalTime.of(23, 44)) ? start.toLocalTime().plusMinutes(15) : LocalTime.of(23, 59, 59);
            TenantTimeSlot slot = timeSlotRepository.save(TenantTimeSlot.builder().id(UUID.randomUUID().toString())
                    .service(svc).workDate(start.toLocalDate()).slotStart(start.toLocalTime()).slotEnd(end)
                    .capacityPerSlot(1).bookedCount(1).status(TimeSlotStatus.BOOKED).build());
            TenantAppointment a = appointmentRepository.save(TenantAppointment.builder().id(UUID.randomUUID().toString())
                    .appointmentCode(code).service(svc).slot(slot).customerName("Nguyễn Thị Hồng")
                    .customerPhone(phone).customerEmail(email).qrToken("qr-" + code + "-" + UUID.randomUUID())
                    .status(status).build());
            return a.getId();
        });
    }

    private TenantAppointment appointment(String id) {
        return executeInTenant(fx.tenantCode(), () -> appointmentRepository.findById(id).orElseThrow());
    }

    /** Tạo {@code n} vé WAITING (khách vãng lai) A-001..A-00n cho dịch vụ của fixture, A-001 lấy số sớm nhất. */
    private List<String> seedWaitingTickets(int n) {
        return executeInTenant(fx.tenantCode(), () -> {
            TenantService svc = serviceRepository.findById(fx.serviceId()).orElseThrow();
            List<String> ids = new ArrayList<>();
            LocalDateTime base = LocalDateTime.now().minusMinutes(30);
            for (int i = 1; i <= n; i++) {
                TenantQueueTicket t = ticketRepository.save(TenantQueueTicket.builder().id(UUID.randomUUID().toString())
                        .ticketCode(String.format("A-%03d", i)).sequenceNumber(i).workDate(fx.workDate()).service(svc)
                        .customerName("Khách " + i).customerPhone(String.format("09123450%02d", i))
                        .customerType(TicketCustomerType.WALK_IN).status(TicketStatus.WAITING)
                        .issuedAt(base.plusMinutes(i)).build());
                ids.add(t.getId());
            }
            return ids;
        });
    }

    private JsonNode callNext(String counterLabel) throws Exception {
        CallNextTicketRequest req = CallNextTicketRequest.builder().serviceId(fx.serviceId()).counterLabel(counterLabel).build();
        MvcResult res = mockMvc.perform(post(QueueEndpointConstant.QUEUE_BASE + QueueEndpointConstant.CALL_NEXT)
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                        .header("Authorization", counterAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andReturn();
        return parseJsonData(res.getResponse().getContentAsString());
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

    private int logCount(String query) {
        try {
            return searchLogs(query).size();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private List<MimeMessage> sentMessages() {
        ArgumentCaptor<MimeMessage> c = ArgumentCaptor.forClass(MimeMessage.class);
        verify(javaMailSender, atLeast(0)).send(c.capture());
        return c.getAllValues();
    }

    private static String bodyOf(Part part) throws Exception {
        Object content = part.getContent();
        if (content instanceof String s) {
            return s;
        }
        if (content instanceof Multipart mp) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < mp.getCount(); i++) {
                BodyPart bp = mp.getBodyPart(i);
                sb.append(bodyOf(bp));
            }
            return sb.toString();
        }
        return "";
    }

    // ------------------------------------------------------------------ Kiểm tra dữ liệu nhập (Validation)

    @Test
    @DisplayName("F09-006 Tên mẫu để trống")
    void f09_006_tenMauDeTrong() throws Exception {
        Map<String, Object> body = validTemplate();
        body.put("templateName", "");
        putTemplate("APT_REMINDER_24H", body, adminAuth)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_002"));
    }

    @Test
    @DisplayName("F09-007 Tên mẫu dài 150 / 151 ký tự")
    void f09_007_tenMauDai150Va151KyTu() throws Exception {
        Map<String, Object> body = validTemplate();
        body.put("templateName", "N".repeat(150));
        putTemplate("APT_REMINDER_24H", body, adminAuth)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.templateName").value("N".repeat(150)));
        body.put("templateName", "N".repeat(151));
        putTemplate("APT_REMINDER_24H", body, adminAuth)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_002"));
    }

    @Test
    @DisplayName("F09-008 Nội dung mẫu để trống hoặc chỉ có khoảng trắng")
    void f09_008_noiDungMauDeTrong() throws Exception {
        Map<String, Object> body = validTemplate();
        body.put("bodyTemplate", "");
        putTemplate("APT_REMINDER_24H", body, adminAuth).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_002"));
        body.put("bodyTemplate", "     ");
        putTemplate("APT_REMINDER_24H", body, adminAuth).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_002"));
    }

    @Test
    @DisplayName("F09-009 Kênh gửi bỏ trống hoặc không hợp lệ (FAX)")
    void f09_009_kenhGuiBoTrongHoacKhongHopLe() throws Exception {
        Map<String, Object> body = validTemplate();
        body.remove("channel");
        putTemplate("APT_REMINDER_24H", body, adminAuth).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_002"));
        body.put("channel", "FAX");
        putTemplate("APT_REMINDER_24H", body, adminAuth).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_002"));
    }

    @Test
    @DisplayName("F09-010 Tiêu đề mẫu dài 255 / 256 ký tự")
    void f09_010_tieuDeMauDai255Va256KyTu() throws Exception {
        Map<String, Object> body = validTemplate();
        body.put("subjectTemplate", "T".repeat(255));
        putTemplate("APT_REMINDER_24H", body, adminAuth).andExpect(status().isOk());
        body.put("subjectTemplate", "T".repeat(256));
        putTemplate("APT_REMINDER_24H", body, adminAuth).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_002"));
    }

    @Test
    @DisplayName("F09-011 Mã mẫu không thuộc danh mục bản tin (KHUYEN_MAI)")
    void f09_011_maMauKhongThuocDanhMuc() throws Exception {
        putTemplate("KHUYEN_MAI", validTemplate(), adminAuth)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("NOTIF_006"));
    }

    @Test
    @DisplayName("F09-012 Mã mẫu dài 51 ký tự")
    void f09_012_maMauDai51KyTu() throws Exception {
        String code = "APT_REMINDER_24H_" + "X".repeat(34);
        assertThat(code).hasSize(51);
        putTemplate(code, validTemplate(), adminAuth)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("NOTIF_006"));
    }

    @Test
    @DisplayName("F09-013 Lọc nhật ký với kênh không hợp lệ (FAX)")
    void f09_013_locNhatKyVoiKenhKhongHopLe() throws Exception {
        mockMvc.perform(get(LOGS + "?channel=FAX")
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                        .header("Authorization", adminAuth))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_006"));
    }

    @Test
    @DisplayName("F09-014 Nhân viên quầy truy cập API cấu hình thông báo")
    void f09_014_nhanVienQuayTruyCapApiCauHinh() throws Exception {
        mockMvc.perform(get(TEMPLATES)
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                        .header("Authorization", counterAuth))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("SYS_009"));
        putTemplate("APT_REMINDER_24H", validTemplate(), counterAuth).andExpect(status().isForbidden());
        mockMvc.perform(post(RUN_REMINDERS)
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                        .header("Authorization", counterAuth))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("F09-015 Gọi API nhật ký thông báo không kèm bearer token")
    void f09_015_goiApiKhongKemBearerToken() throws Exception {
        mockMvc.perform(get(LOGS).header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("SYS_008"));
    }

    // ------------------------------------------------------------------ Chức năng

    @Test
    @DisplayName("F09-016 Danh sách mẫu mặc định gồm 6 loại bản tin")
    void f09_016_danhSachMauMacDinh() throws Exception {
        mockMvc.perform(get(TEMPLATES)
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                        .header("Authorization", adminAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(6))
                .andExpect(jsonPath("$.data[*].templateCode").value(org.hamcrest.Matchers.containsInAnyOrder(
                        "APT_CONFIRMATION", "APT_REMINDER_24H", "APT_REMINDER_1H",
                        "APPROACHING_TURN_ALERT", "TICKET_CALLED_ALERT", "FEEDBACK_SURVEY")))
                .andExpect(jsonPath("$.data[?(@.templateCode=='TICKET_CALLED_ALERT')].bodyTemplate")
                        .value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.containsString("{ticket_code}"))))
                .andExpect(jsonPath("$.data[*].customized").value(org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is(false))));
    }

    @Test
    @DisplayName("F09-017 Tùy biến mẫu nhắc lịch 24h (mã chữ thường được chuẩn hóa)")
    void f09_017_tuyBienMauNhacLich24h() throws Exception {
        putTemplate("apt_reminder_24h", validTemplate(), adminAuth)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.templateCode").value("APT_REMINDER_24H"))
                .andExpect(jsonPath("$.data.customized").value(true))
                .andExpect(jsonPath("$.data.isActive").value(true));
        mockMvc.perform(get(TEMPLATES)
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                        .header("Authorization", adminAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(6))
                .andExpect(jsonPath("$.data[?(@.templateCode=='APT_REMINDER_24H')].customized").value(org.hamcrest.Matchers.contains(true)))
                .andExpect(jsonPath("$.data[?(@.templateCode=='APT_REMINDER_24H')].subjectTemplate")
                        .value(org.hamcrest.Matchers.contains("Nhắc lịch {service_name}")));
    }

    @Test
    @DisplayName("F09-018 Gửi nhắc lịch mốc 24 giờ cho cuộc hẹn sau 23 giờ")
    void f09_018_guiNhacLichMoc24Gio() throws Exception {
        String id = seedAppointment("APT-24H", 23 * 60, AppointmentStatus.CONFIRMED, "hong@example.com", "0912345678");
        JsonNode summary = runReminders();
        assertThat(summary.get("reminders24hSent").asInt()).isEqualTo(1);
        assertThat(summary.get("reminders1hSent").asInt()).isZero();
        assertThat(summary.get("failedCount").asInt()).isZero();

        List<MimeMessage> mails = sentMessages();
        assertThat(mails).hasSize(1);
        assertThat(mails.get(0).getAllRecipients()[0].toString()).isEqualTo("hong@example.com");
        assertThat(mails.get(0).getSubject()).isEqualTo("[Nhắc lịch hẹn 24h] Lịch khám Khám Nội Tổng Quát vào ngày mai");
        assertThat(bodyOf(mails.get(0))).contains("Nguyễn Thị Hồng").contains("APT-24H");

        assertThat(appointment(id).getReminder24hSent()).isTrue();
        assertThat(appointment(id).getReminder1hSent()).isFalse();
        JsonNode logs = searchLogs("templateCode=APT_REMINDER_24H");
        assertThat(logs).hasSize(1);
        assertThat(logs.get(0).get("channel").asText()).isEqualTo("EMAIL");
        assertThat(logs.get(0).get("status").asText()).isEqualTo("SUCCESS");
        assertThat(logs.get(0).get("recipientContact").asText()).isEqualTo("hong@example.com");
        assertThat(logs.get(0).get("appointmentCode").asText()).isEqualTo("APT-24H");
        assertThat(logs.get(0).get("sentAt").isNull()).isFalse();
    }

    @Test
    @DisplayName("F09-019 Gửi nhắc lịch mốc 1 giờ kèm mã QR check-in")
    void f09_019_guiNhacLichMoc1GioKemMaQr() throws Exception {
        String id = seedAppointment("APT-1H", 30, AppointmentStatus.CONFIRMED, "hong@example.com", "0912345678");
        JsonNode summary = runReminders();
        assertThat(summary.get("reminders1hSent").asInt()).isEqualTo(1);
        List<MimeMessage> mails = sentMessages();
        assertThat(mails).hasSize(1);
        assertThat(mails.get(0).getSubject()).isEqualTo("[Nhắc lịch hẹn sắp tới] Vui lòng đến trước giờ hẹn 15 phút");
        TenantAppointment a = appointment(id);
        assertThat(bodyOf(mails.get(0))).contains(a.getQrToken());
        assertThat(a.getReminder1hSent()).isTrue();
        assertThat(searchLogs("templateCode=APT_REMINDER_1H&status=SUCCESS")).hasSize(1);
    }

    @Test
    @DisplayName("F09-020 Quét nhắc lịch lặp lại không gửi trùng")
    void f09_020_quetNhacLichLapLaiKhongGuiTrung() throws Exception {
        seedAppointment("APT-24H", 23 * 60, AppointmentStatus.CONFIRMED, "hong@example.com", "0912345678");
        assertThat(runReminders().get("reminders24hSent").asInt()).isEqualTo(1);
        JsonNode second = runReminders();
        assertThat(second.get("reminders24hSent").asInt()).isZero();
        assertThat(second.get("reminders1hSent").asInt()).isZero();
        verify(javaMailSender, times(1)).send(any(MimeMessage.class));
        assertThat(searchLogs("templateCode=APT_REMINDER_24H")).hasSize(1);
    }

    @Test
    @DisplayName("F09-021 Cuộc hẹn đã hủy không được nhắc lịch")
    void f09_021_cuocHenDaHuyKhongDuocNhac() throws Exception {
        String id = seedAppointment("APT-CXL", 30, AppointmentStatus.CANCELLED, "hong@example.com", "0912345678");
        JsonNode summary = runReminders();
        assertThat(summary.get("reminders1hSent").asInt()).isZero();
        assertThat(summary.get("reminders24hSent").asInt()).isZero();
        verify(javaMailSender, never()).send(any(MimeMessage.class));
        assertThat(appointment(id).getReminder1hSent()).isFalse();
        assertThat(searchLogs("")).isEmpty();
    }

    @Test
    @DisplayName("F09-022 Cuộc hẹn sau 25 giờ chưa đến mốc nhắc")
    void f09_022_cuocHenSau25GioChuaDenMoc() throws Exception {
        String id = seedAppointment("APT-25H", 25 * 60, AppointmentStatus.CONFIRMED, "hong@example.com", "0912345678");
        JsonNode summary = runReminders();
        assertThat(summary.get("reminders24hSent").asInt()).isZero();
        verify(javaMailSender, never()).send(any(MimeMessage.class));
        assertThat(appointment(id).getReminder24hSent()).isFalse();
    }

    @Test
    @DisplayName("F09-023 SMTP lỗi: thử lại 3 lần rồi ghi nhật ký thất bại")
    void f09_023_smtpLoiThuLai3Lan() throws Exception {
        doThrow(new MailSendException("SMTP timeout")).when(javaMailSender).send(any(MimeMessage.class));
        String id = seedAppointment("APT-ERR", 30, AppointmentStatus.CONFIRMED, "hong@example.com", "0912345678");
        JsonNode summary = runReminders();
        assertThat(summary.get("failedCount").asInt()).isEqualTo(1);
        assertThat(summary.get("reminders1hSent").asInt()).isZero();
        verify(javaMailSender, times(3)).send(any(MimeMessage.class));
        assertThat(appointment(id).getReminder1hSent()).isFalse();
        JsonNode logs = searchLogs("templateCode=APT_REMINDER_1H");
        assertThat(logs).hasSize(1);
        assertThat(logs.get(0).get("status").asText()).isEqualTo("FAILED");
        assertThat(logs.get(0).get("errorMessage").asText()).contains("Failed after 3 retries");
    }

    @Test
    @DisplayName("F09-024 Mẫu tùy biến được dùng khi gửi nhắc lịch")
    void f09_024_mauTuyBienDuocDungKhiGuiNhacLich() throws Exception {
        putTemplate("APT_REMINDER_24H", template("Nhắc lịch 24h", "EMAIL",
                "[{tenant_name}] Nhắc lịch {service_name}", "Kính gửi {customer_name}: hẹn {service_name} lúc {appointment_time}."), adminAuth)
                .andExpect(status().isOk());
        seedAppointment("APT-TPL", 23 * 60, AppointmentStatus.CONFIRMED, "hong@example.com", "0912345678");
        runReminders();
        List<MimeMessage> mails = sentMessages();
        assertThat(mails).hasSize(1);
        assertThat(mails.get(0).getSubject()).isEqualTo("[Phòng khám Đa khoa clinic-alpha] Nhắc lịch Khám Nội Tổng Quát");
        JsonNode logs = searchLogs("templateCode=APT_REMINDER_24H");
        assertThat(logs.get(0).get("messagePayload").asText()).startsWith("Kính gửi Nguyễn Thị Hồng: hẹn Khám Nội Tổng Quát lúc ");
    }

    @Test
    @DisplayName("F09-025 Mẫu tùy biến đã tắt (isActive = false) không được dùng")
    void f09_025_mauTuyBienDaTatKhongDuocDung() throws Exception {
        Map<String, Object> body = template("Mẫu thử đã tắt", "EMAIL", "MẪU ĐÃ TẮT", "NỘI DUNG MẪU ĐÃ TẮT");
        body.put("isActive", false);
        putTemplate("APT_REMINDER_24H", body, adminAuth)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isActive").value(false));
        seedAppointment("APT-OFF", 23 * 60, AppointmentStatus.CONFIRMED, "hong@example.com", "0912345678");
        runReminders();
        for (MimeMessage m : sentMessages()) {
            assertThat(m.getSubject()).as("Thư nhắc lịch vẫn dùng mẫu đã tắt").isNotEqualTo("MẪU ĐÃ TẮT");
        }
        for (JsonNode l : searchLogs("templateCode=APT_REMINDER_24H")) {
            assertThat(l.get("messagePayload").asText()).as("Nhật ký cho thấy nội dung lấy từ mẫu đã tắt")
                    .isNotEqualTo("NỘI DUNG MẪU ĐÃ TẮT");
        }
    }

    @Test
    @DisplayName("F09-026 Cảnh báo sắp đến lượt cho vé còn ≤ 2 người phía trước")
    void f09_026_canhBaoSapDenLuot() throws Exception {
        List<String> ids = seedWaitingTickets(5);
        JsonNode called = callNext("Quầy 02");
        assertThat(called.get("ticketCode").asText()).isEqualTo("A-001");
        waitUntil(() -> logCount("templateCode=APPROACHING_TURN_ALERT") >= 3, "chưa đủ 3 cảnh báo sắp đến lượt");
        Thread.sleep(500);
        JsonNode logs = searchLogs("templateCode=APPROACHING_TURN_ALERT&size=50");
        List<String> codes = new ArrayList<>();
        logs.forEach(l -> codes.add(l.get("ticketCode").asText()));
        assertThat(codes).containsExactlyInAnyOrder("A-002", "A-003", "A-004");
        logs.forEach(l -> assertThat(l.get("channel").asText()).isEqualTo("PUSH"));
        JsonNode a004 = searchLogs("templateCode=APPROACHING_TURN_ALERT&ticketCode=A-004").get(0);
        assertThat(a004.get("messagePayload").asText()).contains("A-004").contains("hiện còn 2 người phía trước");
        executeInTenant(fx.tenantCode(), () -> {
            assertThat(ticketRepository.findById(ids.get(3)).orElseThrow().getApproachingAlertSent()).isTrue();
            assertThat(ticketRepository.findById(ids.get(4)).orElseThrow().getApproachingAlertSent()).isFalse();
            return null;
        });
    }

    @Test
    @DisplayName("F09-027 Thông báo mời vào quầy khi vé chuyển sang CALLING")
    void f09_027_thongBaoMoiVaoQuay() throws Exception {
        seedWaitingTickets(1);
        callNext("Quầy 02");
        waitUntil(() -> logCount("templateCode=TICKET_CALLED_ALERT") >= 1, "chưa có thông báo mời vào quầy");
        JsonNode log = searchLogs("templateCode=TICKET_CALLED_ALERT").get(0);
        assertThat(log.get("ticketCode").asText()).isEqualTo("A-001");
        assertThat(log.get("channel").asText()).isEqualTo("PUSH");
        assertThat(log.get("recipientContact").asText()).isEqualTo("0912345001");
        assertThat(log.get("messagePayload").asText())
                .isEqualTo("Kính mời Quý khách mang số vé A-001 đến ngay Quầy 02 để gặp nhân viên Nhân viên Quầy 01 tiếp nhận.");
    }

    @Test
    @DisplayName("F09-028 Tra cứu nhật ký theo số điện thoại và mã vé")
    void f09_028_traCuuNhatKyTheoSoDienThoaiVaMaVe() throws Exception {
        seedWaitingTickets(4);
        callNext("Quầy 02");
        waitUntil(() -> logCount("templateCode=APPROACHING_TURN_ALERT") >= 3, "chưa đủ cảnh báo");
        JsonNode byPhone = searchLogs("recipient=0912345003");
        assertThat(byPhone).hasSize(1);
        assertThat(byPhone.get(0).get("ticketCode").asText()).isEqualTo("A-003");
        JsonNode byTicket = searchLogs("ticketCode=A-001");
        assertThat(byTicket).hasSize(1);
        assertThat(byTicket.get(0).get("templateCode").asText()).isEqualTo("TICKET_CALLED_ALERT");
        assertThat(searchLogs("recipient=0999999999")).isEmpty();
    }

    @Test
    @DisplayName("F09-029 Lọc nhật ký theo trạng thái FAILED và mã mẫu")
    void f09_029_locNhatKyTheoTrangThaiVaMaMau() throws Exception {
        seedAppointment("APT-OK", 23 * 60, AppointmentStatus.CONFIRMED, "ok@example.com", "0912345678");
        seedAppointment("APT-NOMAIL", 40, AppointmentStatus.CONFIRMED, null, "0912345679");
        runReminders();
        doThrow(new MailSendException("SMTP timeout")).when(javaMailSender).send(any(MimeMessage.class));
        seedAppointment("APT-FAIL", 30, AppointmentStatus.CONFIRMED, "fail@example.com", "0912345680");
        runReminders();
        assertThat(searchLogs("")).hasSize(3);
        JsonNode failed = searchLogs("status=FAILED");
        assertThat(failed).hasSize(1);
        assertThat(failed.get(0).get("recipientContact").asText()).isEqualTo("fail@example.com");
        assertThat(searchLogs("status=SUCCESS&templateCode=APT_REMINDER_1H")).hasSize(1);
        assertThat(searchLogs("channel=PUSH").get(0).get("recipientContact").asText()).isEqualTo("0912345679");
        assertThat(mockingDetails(javaMailSender).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("send")).count()).isEqualTo(4);
    }
}
