package com.nextturn.lab3;

import com.nextturn.dto.notification.ReminderDispatchSummaryResponse;
import com.nextturn.entity.CentralTenant;
import com.nextturn.entity.TenantAppointment;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantTimeSlot;
import com.nextturn.enums.AppointmentStatus;
import com.nextturn.enums.NotificationChannel;
import com.nextturn.enums.NotificationDeliveryStatus;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.tenant.TenantErrorCode;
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

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * U46 – Quét và gửi thông báo nhắc lịch hẹn theo mốc 24 giờ / 1 giờ (REQ-NOTI-01).
 * Mã được kiểm thử: com.nextturn.service.notification.impl.TenantAppointmentReminderServiceImpl#dispatchUpcomingReminders (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F09 Thông báo, bảng U46.
 */
@DisplayName("U46 - TenantAppointmentReminderServiceImpl.dispatchUpcomingReminders()")
class NotificationReminderDispatchUtcTest {

    private static final ZoneId ZONE = ZoneId.systemDefault();
    /** Giờ hệ thống cố định: 08:00 ngày 11/12/2026. */
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 11, 8, 0);

    private TenantAppointmentRepository appointmentRepository;
    private TenantNotificationLogService logService;
    private EmailService emailService;
    private TenantAppointmentReminderServiceImpl reminderService;
    private TenantService svc;

    @BeforeEach
    void setUp() {
        appointmentRepository = mock(TenantAppointmentRepository.class);
        logService = mock(TenantNotificationLogService.class);
        emailService = mock(EmailService.class);
        when(emailService.isConfigured()).thenReturn(true);
        CentralTenantRepository centralTenantRepository = mock(CentralTenantRepository.class);
        when(centralTenantRepository.findByTenantCodeIgnoreCaseAndIsDeletedFalse("pk-alpha"))
                .thenReturn(Optional.of(CentralTenant.builder().tenantCode("pk-alpha").tenantName("Phòng khám Alpha").build()));
        // Dùng dịch vụ mẫu thật (mẫu mặc định theo SRS), kho mẫu tùy biến rỗng
        TenantNotificationTemplateServiceImpl templateService =
                new TenantNotificationTemplateServiceImpl(mock(TenantNotificationTemplateRepository.class), null);
        Clock clock = Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE);
        reminderService = new TenantAppointmentReminderServiceImpl(appointmentRepository, templateService, logService,
                emailService, centralTenantRepository, null, clock);
        svc = TenantService.builder().id("svc-001").serviceName("Khám tổng quát").standardDuration(15).build();
        TenantContextHolder.setTenantCode("pk-alpha");
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    /** Cuộc hẹn bắt đầu sau {@code minutesUntil} phút so với NOW. */
    private TenantAppointment apt(String code, long minutesUntil, AppointmentStatus status, boolean sent24h, boolean sent1h) {
        LocalDateTime start = NOW.plusMinutes(minutesUntil);
        TenantTimeSlot slot = TenantTimeSlot.builder().id("slot-" + code).service(svc)
                .workDate(start.toLocalDate()).slotStart(start.toLocalTime()).slotEnd(start.toLocalTime().plusMinutes(15)).build();
        return TenantAppointment.builder().id("apt-" + code).appointmentCode(code).service(svc).slot(slot)
                .customerName("Nguyễn Thị Hồng").customerPhone("0901234567").customerEmail("hong@example.com")
                .qrToken("qr-" + code).status(status).reminder24hSent(sent24h).reminder1hSent(sent1h).build();
    }

    private TenantAppointment apt(long minutesUntil) {
        return apt("APT-001", minutesUntil, AppointmentStatus.CONFIRMED, false, false);
    }

    private void candidates(TenantAppointment... list) {
        when(appointmentRepository.findConfirmedAppointmentsPendingReminder()).thenReturn(List.of(list));
    }

    private static void assertSummary(ReminderDispatchSummaryResponse r, int sent24h, int sent1h, int failed) {
        assertEquals(sent24h, r.getReminders24hSent(), "Số nhắc 24h sai");
        assertEquals(sent1h, r.getReminders1hSent(), "Số nhắc 1h sai");
        assertEquals(failed, r.getFailedCount(), "Số lần gửi thất bại sai");
    }

    @Test
    @DisplayName("UTCID01 [N] Không có cuộc hẹn chờ nhắc")
    void utcid01_khongCoCuocHenChoNhac() throws Exception {
        candidates();
        assertSummary(reminderService.dispatchUpcomingReminders(), 0, 0, 0);
        verify(emailService, never()).sendHtmlEmail(anyString(), anyString(), anyString());
        verifyNoInteractions(logService);
    }

    @Test
    @DisplayName("UTCID02 [A] Cuộc hẹn CANCELLED lọt vào danh sách bị bỏ qua")
    void utcid02_cuocHenCancelledBiBoQua() throws Exception {
        TenantAppointment a = apt("APT-001", 30, AppointmentStatus.CANCELLED, false, false);
        candidates(a);
        assertSummary(reminderService.dispatchUpcomingReminders(), 0, 0, 0);
        verify(emailService, never()).sendHtmlEmail(anyString(), anyString(), anyString());
        verify(appointmentRepository, never()).save(any());
        assertFalse(a.getReminder1hSent(), "Cuộc hẹn đã hủy không được đánh dấu đã nhắc");
    }

    @Test
    @DisplayName("UTCID03 [A] Cuộc hẹn không gắn khung giờ (slot null)")
    void utcid03_cuocHenKhongGanKhungGio() throws Exception {
        TenantAppointment a = apt(30);
        a.setSlot(null);
        candidates(a);
        assertSummary(reminderService.dispatchUpcomingReminders(), 0, 0, 0);
        verify(emailService, never()).sendHtmlEmail(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("UTCID04 [A] Khung giờ thiếu giờ bắt đầu (slotStart null)")
    void utcid04_khungGioThieuGioBatDau() throws Exception {
        TenantAppointment a = apt(30);
        a.getSlot().setSlotStart(null);
        candidates(a);
        assertSummary(reminderService.dispatchUpcomingReminders(), 0, 0, 0);
        verify(emailService, never()).sendHtmlEmail(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("UTCID05 [B] Cuộc hẹn bắt đầu đúng thời điểm quét (còn 0 phút)")
    void utcid05_cuocHenBatDauDungThoiDiemQuet() throws Exception {
        candidates(apt(0));
        assertSummary(reminderService.dispatchUpcomingReminders(), 0, 0, 0);
        verify(emailService, never()).sendHtmlEmail(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("UTCID06 [A] Cuộc hẹn đã qua 30 phút")
    void utcid06_cuocHenDaQua30Phut() throws Exception {
        candidates(apt(-30));
        assertSummary(reminderService.dispatchUpcomingReminders(), 0, 0, 0);
        verify(emailService, never()).sendHtmlEmail(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("UTCID07 [B] Còn 1441 phút (ngoài cửa sổ 24 giờ)")
    void utcid07_con1441PhutNgoaiCuaSo24Gio() throws Exception {
        TenantAppointment a = apt(1441);
        candidates(a);
        assertSummary(reminderService.dispatchUpcomingReminders(), 0, 0, 0);
        verify(emailService, never()).sendHtmlEmail(anyString(), anyString(), anyString());
        assertFalse(a.getReminder24hSent());
    }

    @Test
    @DisplayName("UTCID08 [B] Còn đúng 1440 phút (biên mốc 24 giờ)")
    void utcid08_conDung1440PhutBienMoc24Gio() throws Exception {
        TenantAppointment a = apt(1440);
        candidates(a);
        assertSummary(reminderService.dispatchUpcomingReminders(), 1, 0, 0);
        assertTrue(a.getReminder24hSent());
        assertFalse(a.getReminder1hSent());
        verify(appointmentRepository).save(a);
        verify(emailService).sendHtmlEmail(eq("hong@example.com"), eq("[Nhắc lịch hẹn 24h] Lịch khám Khám tổng quát vào ngày mai"), anyString());
    }

    @Test
    @DisplayName("UTCID09 [N] Còn 30 phút: gửi nhắc mốc 1 giờ")
    void utcid09_con30PhutGuiNhacMoc1Gio() throws Exception {
        TenantAppointment a = apt(30);
        candidates(a);
        assertSummary(reminderService.dispatchUpcomingReminders(), 0, 1, 0);
        assertTrue(a.getReminder1hSent());
        verify(appointmentRepository).save(a);
        verify(emailService).sendHtmlEmail(eq("hong@example.com"), eq("[Nhắc lịch hẹn sắp tới] Vui lòng đến trước giờ hẹn 15 phút"), anyString());
        verify(logService).recordDeliveryLog(eq(a), isNull(), eq("hong@example.com"), eq(NotificationChannel.EMAIL),
                eq("APT_REMINDER_1H"), anyString(), eq(NotificationDeliveryStatus.SUCCESS), isNull());
    }

    @Test
    @DisplayName("UTCID10 [B] Còn đúng 60 phút (biên trên mốc 1 giờ)")
    void utcid10_conDung60PhutBienTrenMoc1Gio() throws Exception {
        TenantAppointment a = apt(60);
        candidates(a);
        assertSummary(reminderService.dispatchUpcomingReminders(), 0, 1, 0);
        assertTrue(a.getReminder1hSent());
    }

    @Test
    @DisplayName("UTCID11 [B] Còn 61 phút: thuộc mốc 24 giờ")
    void utcid11_con61PhutThuocMoc24Gio() throws Exception {
        TenantAppointment a = apt(61);
        candidates(a);
        assertSummary(reminderService.dispatchUpcomingReminders(), 1, 0, 0);
        assertTrue(a.getReminder24hSent());
        assertFalse(a.getReminder1hSent());
    }

    @Test
    @DisplayName("UTCID12 [B] Còn 1 phút (biên dưới mốc 1 giờ)")
    void utcid12_con1PhutBienDuoiMoc1Gio() throws Exception {
        TenantAppointment a = apt(1);
        candidates(a);
        assertSummary(reminderService.dispatchUpcomingReminders(), 0, 1, 0);
        assertTrue(a.getReminder1hSent());
    }

    @Test
    @DisplayName("UTCID13 [A] Mốc 1 giờ: gửi email lỗi cả 3 lần")
    void utcid13_moc1GioGuiEmailLoiCa3Lan() throws Exception {
        TenantAppointment a = apt(30);
        candidates(a);
        doThrow(new RuntimeException("SMTP timeout")).when(emailService).sendHtmlEmail(anyString(), anyString(), anyString());
        assertSummary(reminderService.dispatchUpcomingReminders(), 0, 0, 1);
        assertFalse(a.getReminder1hSent(), "Gửi thất bại thì không được đánh dấu reminder1hSent");
        verify(appointmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID14 [A] Mốc 24 giờ: gửi email lỗi cả 3 lần")
    void utcid14_moc24GioGuiEmailLoiCa3Lan() throws Exception {
        TenantAppointment a = apt(600);
        candidates(a);
        doThrow(new RuntimeException("SMTP timeout")).when(emailService).sendHtmlEmail(anyString(), anyString(), anyString());
        assertSummary(reminderService.dispatchUpcomingReminders(), 0, 0, 1);
        assertFalse(a.getReminder24hSent(), "Gửi thất bại thì không được đánh dấu reminder24hSent");
        verify(appointmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID15 [A] Mốc 24 giờ đã gửi trước đó: không gửi lại")
    void utcid15_moc24GioDaGuiKhongGuiLai() throws Exception {
        candidates(apt("APT-001", 600, AppointmentStatus.CONFIRMED, true, false));
        assertSummary(reminderService.dispatchUpcomingReminders(), 0, 0, 0);
        verify(emailService, never()).sendHtmlEmail(anyString(), anyString(), anyString());
        verify(appointmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID16 [A] Mốc 1 giờ đã gửi trước đó: không gửi lại")
    void utcid16_moc1GioDaGuiKhongGuiLai() throws Exception {
        candidates(apt("APT-001", 30, AppointmentStatus.CONFIRMED, true, true));
        assertSummary(reminderService.dispatchUpcomingReminders(), 0, 0, 0);
        verify(emailService, never()).sendHtmlEmail(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("UTCID17 [N] Đặt muộn (còn 45 phút, chưa nhắc 24h): chỉ gửi mốc 1 giờ")
    void utcid17_datMuonChiGuiMoc1Gio() throws Exception {
        TenantAppointment a = apt(45);
        candidates(a);
        assertSummary(reminderService.dispatchUpcomingReminders(), 0, 1, 0);
        assertTrue(a.getReminder1hSent());
        assertFalse(a.getReminder24hSent());
        verify(emailService, times(1)).sendHtmlEmail(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("UTCID18 [N] Danh sách hỗn hợp 4 cuộc hẹn")
    void utcid18_danhSachHonHop4CuocHen() throws Exception {
        TenantAppointment a1 = apt("APT-001", 30, AppointmentStatus.CONFIRMED, true, false);
        TenantAppointment a2 = apt("APT-002", 600, AppointmentStatus.CONFIRMED, false, false);
        TenantAppointment a3 = apt("APT-003", 2000, AppointmentStatus.CONFIRMED, false, false);
        TenantAppointment a4 = apt("APT-004", 120, AppointmentStatus.CONFIRMED, true, false);
        candidates(a1, a2, a3, a4);
        assertSummary(reminderService.dispatchUpcomingReminders(), 1, 1, 0);
        assertTrue(a1.getReminder1hSent());
        assertTrue(a2.getReminder24hSent());
        assertFalse(a3.getReminder24hSent());
        verify(emailService, times(2)).sendHtmlEmail(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("UTCID19 [A] Thiếu ngữ cảnh tổ chức (tenant)")
    void utcid19_thieuNguCanhToChuc() {
        TenantContextHolder.clear();
        BaseException ex = assertThrows(BaseException.class, () -> reminderService.dispatchUpcomingReminders());
        assertEquals(TenantErrorCode.TENANT_CONTEXT_MISSING.code(), ex.getCode());
        verifyNoInteractions(appointmentRepository);
    }
}
