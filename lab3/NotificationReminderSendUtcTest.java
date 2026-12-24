package com.nextturn.lab3;

import com.nextturn.dto.notification.ReminderDispatchSummaryResponse;
import com.nextturn.entity.CentralTenant;
import com.nextturn.entity.TenantAppointment;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantTimeSlot;
import com.nextturn.enums.AppointmentStatus;
import com.nextturn.enums.NotificationChannel;
import com.nextturn.enums.NotificationDeliveryStatus;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.repository.appointment.TenantAppointmentRepository;
import com.nextturn.repository.auth.CentralTenantRepository;
import com.nextturn.repository.notification.TenantNotificationTemplateRepository;
import com.nextturn.service.notification.EmailService;
import com.nextturn.service.notification.TenantNotificationLogService;
import com.nextturn.service.notification.impl.TenantAppointmentReminderServiceImpl;
import com.nextturn.service.notification.impl.TenantNotificationTemplateServiceImpl;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U47 – Dựng nội dung theo mẫu và gửi một bản tin nhắc lịch, thử lại tối đa 3 lần (REQ-NOTI-01, REQ-NOTI-04).
 * Mã được kiểm thử: com.nextturn.service.notification.impl.TenantAppointmentReminderServiceImpl#sendMilestoneReminder
 * (hàm private, thực thi qua dispatchUpcomingReminders với đúng 1 cuộc hẹn) (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F09 Thông báo, bảng U47.
 */
@DisplayName("U47 - TenantAppointmentReminderServiceImpl.sendMilestoneReminder(apt, tenantName, isOneHour)")
class NotificationReminderSendUtcTest {

    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 11, 8, 0);
    private static final String SUBJECT_1H = "[Nhắc lịch hẹn sắp tới] Vui lòng đến trước giờ hẹn 15 phút";
    private static final String SUBJECT_24H = "[Nhắc lịch hẹn 24h] Lịch khám Khám tổng quát vào ngày mai";

    private TenantAppointmentRepository appointmentRepository;
    private TenantNotificationLogService logService;
    private EmailService emailService;
    private CentralTenantRepository centralTenantRepository;
    private TenantNotificationTemplateServiceImpl templateService;
    private Clock clock;
    private TenantAppointmentReminderServiceImpl reminderService;
    private TenantService svc;

    @BeforeEach
    void setUp() {
        appointmentRepository = mock(TenantAppointmentRepository.class);
        logService = mock(TenantNotificationLogService.class);
        emailService = mock(EmailService.class);
        when(emailService.isConfigured()).thenReturn(true);
        centralTenantRepository = mock(CentralTenantRepository.class);
        when(centralTenantRepository.findByTenantCodeIgnoreCaseAndIsDeletedFalse("pk-alpha"))
                .thenReturn(Optional.of(CentralTenant.builder().tenantCode("pk-alpha").tenantName("Phòng khám Alpha").build()));
        templateService = new TenantNotificationTemplateServiceImpl(mock(TenantNotificationTemplateRepository.class), null);
        clock = Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE);
        reminderService = build(emailService);
        svc = TenantService.builder().id("svc-001").serviceName("Khám tổng quát").standardDuration(15).build();
        TenantContextHolder.setTenantCode("pk-alpha");
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    private TenantAppointmentReminderServiceImpl build(EmailService email) {
        return new TenantAppointmentReminderServiceImpl(appointmentRepository, templateService, logService,
                email, centralTenantRepository, null, clock);
    }

    /** Cuộc hẹn APT-001 bắt đầu sau {@code minutesUntil} phút; 30 → mốc 1 giờ, 600 → mốc 24 giờ. */
    private TenantAppointment candidate(long minutesUntil, String email) {
        LocalDateTime start = NOW.plusMinutes(minutesUntil);
        TenantTimeSlot slot = TenantTimeSlot.builder().id("slot-001").service(svc)
                .workDate(start.toLocalDate()).slotStart(start.toLocalTime()).slotEnd(start.toLocalTime().plusMinutes(15)).build();
        TenantAppointment a = TenantAppointment.builder().id("apt-001").appointmentCode("APT-001").service(svc).slot(slot)
                .customerName("Nguyễn Thị Hồng").customerPhone("0901234567").customerEmail(email)
                .qrToken("qr-token-001").status(AppointmentStatus.CONFIRMED).reminder24hSent(false).reminder1hSent(false).build();
        when(appointmentRepository.findConfirmedAppointmentsPendingReminder()).thenReturn(List.of(a));
        return a;
    }

    private String captureHtml() throws Exception {
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(emailService).sendHtmlEmail(anyString(), anyString(), html.capture());
        return html.getValue();
    }

    private String captureLogPayload() {
        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(logService).recordDeliveryLog(any(), any(), any(), any(), any(), payload.capture(), any(), any());
        return payload.getValue();
    }

    @Test
    @DisplayName("UTCID01 [N] Mốc 1 giờ, gửi email thành công ngay lần đầu")
    void utcid01_moc1GioGuiEmailThanhCongLanDau() throws Exception {
        TenantAppointment a = candidate(30, "hong@example.com");
        ReminderDispatchSummaryResponse r = reminderService.dispatchUpcomingReminders();
        assertEquals(1, r.getReminders1hSent());
        verify(emailService, times(1)).sendHtmlEmail(eq("hong@example.com"), eq(SUBJECT_1H), anyString());
        verify(logService).recordDeliveryLog(eq(a), isNull(), eq("hong@example.com"), eq(NotificationChannel.EMAIL),
                eq("APT_REMINDER_1H"), anyString(), eq(NotificationDeliveryStatus.SUCCESS), isNull());
    }

    @Test
    @DisplayName("UTCID02 [N] Mốc 24 giờ, gửi email thành công")
    void utcid02_moc24GioGuiEmailThanhCong() throws Exception {
        TenantAppointment a = candidate(600, "hong@example.com");
        ReminderDispatchSummaryResponse r = reminderService.dispatchUpcomingReminders();
        assertEquals(1, r.getReminders24hSent());
        verify(emailService).sendHtmlEmail(eq("hong@example.com"), eq(SUBJECT_24H), anyString());
        verify(logService).recordDeliveryLog(eq(a), isNull(), eq("hong@example.com"), eq(NotificationChannel.EMAIL),
                eq("APT_REMINDER_24H"), anyString(), eq(NotificationDeliveryStatus.SUCCESS), isNull());
    }

    @Test
    @DisplayName("UTCID03 [N] Nội dung tóm tắt thay đủ biến {customer_name}, {service_name}, {appointment_time}")
    void utcid03_noiDungTomTatThayDuBien() {
        candidate(600, "hong@example.com");
        reminderService.dispatchUpcomingReminders();
        String payload = captureLogPayload();
        assertEquals("Xin chào Nguyễn Thị Hồng, bạn có lịch hẹn dịch vụ Khám tổng quát vào lúc 2026-12-11 18:00. "
                + "Vui lòng chuẩn bị giấy tờ cần thiết.", payload);
    }

    @Test
    @DisplayName("UTCID04 [N] Email mốc 1 giờ chứa mã QR check-in và tên cơ sở, không còn biến chưa thay")
    void utcid04_emailMoc1GioChuaMaQrVaTenCoSo() throws Exception {
        candidate(30, "hong@example.com");
        reminderService.dispatchUpcomingReminders();
        String html = captureHtml();
        assertTrue(html.contains("qr-token-001"), "Email nhắc mốc 1 giờ phải kèm mã QR check-in");
        assertTrue(html.contains("Phòng khám Alpha"));
        assertTrue(html.contains("Nguyễn Thị Hồng"));
        assertTrue(html.contains("APT-001"));
        assertFalse(html.contains("{{"), "Email còn biến giữ chỗ chưa được thay");
    }

    @Test
    @DisplayName("UTCID05 [A] Khách không có email (null): ghi nhật ký kênh PUSH theo số điện thoại")
    void utcid05_khachKhongCoEmailGhiNhatKyPush() throws Exception {
        TenantAppointment a = candidate(30, null);
        ReminderDispatchSummaryResponse r = reminderService.dispatchUpcomingReminders();
        assertEquals(1, r.getReminders1hSent());
        verify(emailService, never()).sendHtmlEmail(anyString(), anyString(), anyString());
        verify(logService).recordDeliveryLog(eq(a), isNull(), eq("0901234567"), eq(NotificationChannel.PUSH),
                eq("APT_REMINDER_1H"), anyString(), eq(NotificationDeliveryStatus.SUCCESS), isNull());
    }

    @Test
    @DisplayName("UTCID06 [B] Email chỉ gồm khoảng trắng: xử lý như không có email")
    void utcid06_emailChiGomKhoangTrang() throws Exception {
        TenantAppointment a = candidate(600, "   ");
        reminderService.dispatchUpcomingReminders();
        verify(emailService, never()).sendHtmlEmail(anyString(), anyString(), anyString());
        verify(logService).recordDeliveryLog(eq(a), isNull(), eq("0901234567"), eq(NotificationChannel.PUSH),
                eq("APT_REMINDER_24H"), anyString(), eq(NotificationDeliveryStatus.SUCCESS), isNull());
    }

    @Test
    @DisplayName("UTCID07 [A] SMTP chưa cấu hình: dùng nhánh ghi log console, không gọi gửi thư")
    void utcid07_smtpChuaCauHinhGhiLogConsole() throws Exception {
        when(emailService.isConfigured()).thenReturn(false);
        TenantAppointment a = candidate(30, "hong@example.com");
        ReminderDispatchSummaryResponse r = reminderService.dispatchUpcomingReminders();
        assertEquals(1, r.getReminders1hSent());
        verify(emailService, never()).sendHtmlEmail(anyString(), anyString(), anyString());
        verify(logService).recordDeliveryLog(eq(a), isNull(), eq("hong@example.com"), eq(NotificationChannel.EMAIL),
                eq("APT_REMINDER_1H"), anyString(), eq(NotificationDeliveryStatus.SUCCESS), isNull());
    }

    @Test
    @DisplayName("UTCID08 [A] Không có bean EmailService (null)")
    void utcid08_khongCoBeanEmailService() {
        reminderService = build(null);
        candidate(30, "hong@example.com");
        ReminderDispatchSummaryResponse r = reminderService.dispatchUpcomingReminders();
        assertEquals(1, r.getReminders1hSent());
        assertEquals(0, r.getFailedCount());
    }

    @Test
    @DisplayName("UTCID09 [A] Lỗi lần 1, thành công lần 2")
    void utcid09_loiLan1ThanhCongLan2() throws Exception {
        TenantAppointment a = candidate(30, "hong@example.com");
        doThrow(new RuntimeException("Gateway timeout")).doNothing()
                .when(emailService).sendHtmlEmail(anyString(), anyString(), anyString());
        ReminderDispatchSummaryResponse r = reminderService.dispatchUpcomingReminders();
        assertEquals(1, r.getReminders1hSent());
        verify(emailService, times(2)).sendHtmlEmail(anyString(), anyString(), anyString());
        verify(logService, times(1)).recordDeliveryLog(eq(a), isNull(), eq("hong@example.com"), eq(NotificationChannel.EMAIL),
                eq("APT_REMINDER_1H"), anyString(), eq(NotificationDeliveryStatus.SUCCESS), isNull());
    }

    @Test
    @DisplayName("UTCID10 [B] Lỗi 2 lần, thành công ở lần thử thứ 3 (biên số lần thử)")
    void utcid10_loi2LanThanhCongLan3() throws Exception {
        candidate(30, "hong@example.com");
        doThrow(new RuntimeException("Gateway timeout")).doThrow(new RuntimeException("Gateway timeout")).doNothing()
                .when(emailService).sendHtmlEmail(anyString(), anyString(), anyString());
        ReminderDispatchSummaryResponse r = reminderService.dispatchUpcomingReminders();
        assertEquals(1, r.getReminders1hSent());
        assertEquals(0, r.getFailedCount());
        verify(emailService, times(3)).sendHtmlEmail(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("UTCID11 [A] Lỗi cả 3 lần: ghi nhật ký FAILED kèm lý do")
    void utcid11_loiCa3LanGhiNhatKyFailed() throws Exception {
        TenantAppointment a = candidate(30, "hong@example.com");
        doThrow(new RuntimeException("SMTP down")).when(emailService).sendHtmlEmail(anyString(), anyString(), anyString());
        ReminderDispatchSummaryResponse r = reminderService.dispatchUpcomingReminders();
        assertEquals(1, r.getFailedCount());
        verify(emailService, times(3)).sendHtmlEmail(anyString(), anyString(), anyString());
        verify(logService).recordDeliveryLog(eq(a), isNull(), eq("hong@example.com"), eq(NotificationChannel.EMAIL),
                eq("APT_REMINDER_1H"), anyString(), eq(NotificationDeliveryStatus.FAILED), eq("Failed after 3 retries: SMTP down"));
        verify(logService, never()).recordDeliveryLog(any(), any(), any(), any(), any(), any(), eq(NotificationDeliveryStatus.SUCCESS), any());
    }

    @Test
    @DisplayName("UTCID12 [A] Tên khách null: biến được thay bằng chuỗi rỗng")
    void utcid12_tenKhachNullBienThayBangChuoiRong() {
        TenantAppointment a = candidate(600, "hong@example.com");
        a.setCustomerName(null);
        reminderService.dispatchUpcomingReminders();
        String payload = captureLogPayload();
        assertFalse(payload.contains("{customer_name}"));
        assertTrue(payload.startsWith("Xin chào , bạn có lịch hẹn"));
    }

    @Test
    @DisplayName("UTCID13 [B] Email có khoảng trắng đầu/cuối vẫn được gửi qua kênh EMAIL")
    void utcid13_emailCoKhoangTrangVanDuocGui() throws Exception {
        TenantAppointment a = candidate(30, "  hong@example.com ");
        reminderService.dispatchUpcomingReminders();
        verify(emailService).sendHtmlEmail(argThat(s -> s.trim().equals("hong@example.com")), eq(SUBJECT_1H), anyString());
        verify(logService).recordDeliveryLog(eq(a), isNull(), argThat(s -> s.trim().equals("hong@example.com")), eq(NotificationChannel.EMAIL),
                eq("APT_REMINDER_1H"), anyString(), eq(NotificationDeliveryStatus.SUCCESS), isNull());
    }
}
