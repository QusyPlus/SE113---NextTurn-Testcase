package com.nextturn.lab3;

import com.nextturn.constant.ValkeyKeyConstant;
import com.nextturn.entity.CentralTenant;
import com.nextturn.entity.TenantAppointment;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.enums.NotificationChannel;
import com.nextturn.enums.NotificationDeliveryStatus;
import com.nextturn.enums.TicketStatus;
import com.nextturn.repository.auth.CentralTenantRepository;
import com.nextturn.repository.feedback.TenantFeedbackRepository;
import com.nextturn.repository.notification.TenantNotificationTemplateRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.feedback.TenantFeedbackAnalyticsService;
import com.nextturn.service.feedback.impl.TenantFeedbackServiceImpl;
import com.nextturn.service.notification.EmailService;
import com.nextturn.service.notification.TenantNotificationLogService;
import com.nextturn.service.notification.TenantNotificationTemplateService;
import com.nextturn.service.notification.impl.TenantNotificationTemplateServiceImpl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * U50 – Gửi đường dẫn khảo sát đánh giá kèm feedback_token sau khi lượt phục vụ hoàn tất (REQ-FEEDBACK-01).
 * Mã được kiểm thử: com.nextturn.service.feedback.impl.TenantFeedbackServiceImpl#dispatchFeedbackSurvey (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F10 Đánh giá, bảng U50.
 */
@DisplayName("U50 - TenantFeedbackServiceImpl.dispatchFeedbackSurvey(tenantCode, ticket)")
class FeedbackSurveyDispatchUtcTest {

    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 11, 10, 0);
    private static final String TOKEN = "fb-token-0001";
    private static final String URL = "http://localhost:3000/feedback/" + TOKEN + "?tenantCode=pk-alpha";

    private StringRedisTemplate redis;
    private ValueOperations<String, String> ops;
    private EmailService emailService;
    private TenantNotificationLogService logService;
    private CentralTenantRepository centralTenantRepository;
    private TenantService svc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        emailService = mock(EmailService.class);
        when(emailService.isConfigured()).thenReturn(true);
        logService = mock(TenantNotificationLogService.class);
        centralTenantRepository = mock(CentralTenantRepository.class);
        when(centralTenantRepository.findByTenantCodeIgnoreCaseAndIsDeletedFalse("pk-alpha"))
                .thenReturn(Optional.of(CentralTenant.builder().tenantCode("pk-alpha").tenantName("Phòng khám Alpha").build()));
        svc = TenantService.builder().id("svc-001").serviceName("Khám tổng quát").build();
    }

    private TenantFeedbackServiceImpl build(TenantNotificationTemplateService templateService, TenantNotificationLogService log) {
        return new TenantFeedbackServiceImpl(mock(TenantQueueTicketRepository.class), mock(TenantFeedbackRepository.class),
                mock(TenantFeedbackAnalyticsService.class), templateService, log, emailService, centralTenantRepository,
                redis, null, null, Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE));
    }

    private TenantFeedbackServiceImpl build() {
        return build(new TenantNotificationTemplateServiceImpl(mock(TenantNotificationTemplateRepository.class), null), logService);
    }

    /** Vé A-001 đã COMPLETED, có token; gắn cuộc hẹn có email {@code email} (null = khách vãng lai). */
    private TenantQueueTicket ticket(String email, boolean withAppointment) {
        TenantAppointment apt = withAppointment
                ? TenantAppointment.builder().id("apt-001").appointmentCode("APT-001").customerEmail(email).build()
                : null;
        return TenantQueueTicket.builder().id("ticket-001").ticketCode("A-001").service(svc).appointment(apt)
                .customerName("Nguyễn Thị Hồng").status(TicketStatus.COMPLETED)
                .feedbackToken(TOKEN).feedbackTokenExpiresAt(NOW.plusHours(24)).build();
    }

    private String sentHtml() {
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(emailService).sendHtmlEmailAsync(eq("hong@example.com"), anyString(), html.capture());
        return html.getValue();
    }

    @Test
    @DisplayName("UTCID01 [A] Vé null")
    void utcid01_veNull() {
        build().dispatchFeedbackSurvey("pk-alpha", null);
        verifyNoInteractions(redis, emailService, logService);
    }

    @Test
    @DisplayName("UTCID02 [A] Vé chưa có feedback_token")
    void utcid02_veChuaCoFeedbackToken() {
        TenantQueueTicket t = ticket("hong@example.com", true);
        t.setFeedbackToken(null);
        build().dispatchFeedbackSurvey("pk-alpha", t);
        verifyNoInteractions(redis, emailService, logService);
    }

    @Test
    @DisplayName("UTCID03 [B] feedback_token chỉ gồm khoảng trắng")
    void utcid03_feedbackTokenChiGomKhoangTrang() {
        TenantQueueTicket t = ticket("hong@example.com", true);
        t.setFeedbackToken("  ");
        build().dispatchFeedbackSurvey("pk-alpha", t);
        verifyNoInteractions(redis, emailService, logService);
    }

    @Test
    @DisplayName("UTCID04 [A] Khách vãng lai (không có cuộc hẹn): chỉ lưu định tuyến token, không gửi thư")
    void utcid04_khachVangLaiChiLuuDinhTuyenToken() {
        build().dispatchFeedbackSurvey("pk-alpha", ticket(null, false));
        verify(ops).set(ValkeyKeyConstant.feedbackTokenKey(TOKEN), "pk-alpha:ticket-001", Duration.ofHours(24));
        verifyNoInteractions(emailService, logService);
    }

    @Test
    @DisplayName("UTCID05 [B] Cuộc hẹn có email rỗng: không gửi thư")
    void utcid05_cuocHenCoEmailRong() {
        build().dispatchFeedbackSurvey("pk-alpha", ticket("   ", true));
        verify(ops).set(ValkeyKeyConstant.feedbackTokenKey(TOKEN), "pk-alpha:ticket-001", Duration.ofHours(24));
        verify(emailService, never()).sendHtmlEmailAsync(anyString(), anyString(), anyString());
        verifyNoInteractions(logService);
    }

    @Test
    @DisplayName("UTCID06 [N] Khách đặt hẹn có email: gửi thư khảo sát theo mẫu FEEDBACK_SURVEY")
    void utcid06_khachDatHenCoEmailGuiThuKhaoSat() {
        TenantQueueTicket t = ticket("hong@example.com", true);
        build().dispatchFeedbackSurvey("pk-alpha", t);
        verify(ops).set(ValkeyKeyConstant.feedbackTokenKey(TOKEN), "pk-alpha:ticket-001", Duration.ofHours(24));
        verify(emailService).sendHtmlEmailAsync(eq("hong@example.com"), eq("Đánh giá trải nghiệm dịch vụ Khám tổng quát"), anyString());
        verify(logService).recordDeliveryLog(eq(t.getAppointment()), eq(t), eq("hong@example.com"), eq(NotificationChannel.EMAIL),
                eq("FEEDBACK_SURVEY"),
                eq("Cảm ơn Nguyễn Thị Hồng đã hoàn tất dịch vụ Khám tổng quát. Vui lòng chia sẻ đánh giá cho lượt phục vụ A-001."),
                eq(NotificationDeliveryStatus.SUCCESS), eq(null));
    }

    @Test
    @DisplayName("UTCID07 [N] Thư khảo sát chứa đường dẫn đánh giá kèm token và mã cơ sở")
    void utcid07_thuKhaoSatChuaDuongDanDanhGia() {
        build().dispatchFeedbackSurvey("pk-alpha", ticket("hong@example.com", true));
        String html = sentHtml();
        assertTrue(html.contains(URL), "Thư phải chứa đường dẫn " + URL);
        assertTrue(html.contains("Phòng khám Alpha"));
        assertFalse(html.contains("{{"), "Thư còn biến giữ chỗ chưa được thay");
    }

    @Test
    @DisplayName("UTCID08 [A] Không có dịch vụ mẫu (templateService null): dùng tiêu đề mặc định")
    void utcid08_khongCoDichVuMauDungTieuDeMacDinh() {
        build(null, logService).dispatchFeedbackSurvey("pk-alpha", ticket("hong@example.com", true));
        verify(emailService).sendHtmlEmailAsync(eq("hong@example.com"),
                eq("[Phòng khám Alpha] Đánh giá chất lượng dịch vụ - A-001"), anyString());
        verify(logService).recordDeliveryLog(any(), any(), eq("hong@example.com"), any(), eq("FEEDBACK_SURVEY"),
                eq("Khảo sát đánh giá dịch vụ cho vé A-001"), any(), any());
    }

    @Test
    @DisplayName("UTCID09 [A] Dịch vụ mẫu ném lỗi: vẫn gửi thư với tiêu đề mặc định")
    void utcid09_dichVuMauNemLoiVanGuiThu() {
        TenantNotificationTemplateService broken = mock(TenantNotificationTemplateService.class);
        when(broken.getTemplateOrDefault(anyString())).thenThrow(new RuntimeException("DB down"));
        build(broken, logService).dispatchFeedbackSurvey("pk-alpha", ticket("hong@example.com", true));
        verify(emailService).sendHtmlEmailAsync(eq("hong@example.com"),
                eq("[Phòng khám Alpha] Đánh giá chất lượng dịch vụ - A-001"), anyString());
    }

    @Test
    @DisplayName("UTCID10 [A] SMTP chưa cấu hình: không gọi gửi thư, vẫn ghi nhật ký")
    void utcid10_smtpChuaCauHinhKhongGoiGuiThu() {
        when(emailService.isConfigured()).thenReturn(false);
        build().dispatchFeedbackSurvey("pk-alpha", ticket("hong@example.com", true));
        verify(emailService, never()).sendHtmlEmailAsync(anyString(), anyString(), anyString());
        verify(logService).recordDeliveryLog(any(), any(), eq("hong@example.com"), eq(NotificationChannel.EMAIL),
                eq("FEEDBACK_SURVEY"), anyString(), any(), any());
    }

    @Test
    @DisplayName("UTCID11 [A] Không có dịch vụ nhật ký (logService null): vẫn gửi thư")
    void utcid11_khongCoDichVuNhatKyVanGuiThu() {
        build(new TenantNotificationTemplateServiceImpl(mock(TenantNotificationTemplateRepository.class), null), null)
                .dispatchFeedbackSurvey("pk-alpha", ticket("hong@example.com", true));
        verify(emailService).sendHtmlEmailAsync(eq("hong@example.com"), anyString(), anyString());
    }

    @Test
    @DisplayName("UTCID12 [B] Mã cơ sở viết hoa: khóa định tuyến Valkey lưu chữ thường")
    void utcid12_maCoSoVietHoaKhoaDinhTuyenChuThuong() {
        build().dispatchFeedbackSurvey("PK-Alpha", ticket(null, false));
        verify(ops).set(ValkeyKeyConstant.feedbackTokenKey(TOKEN), "pk-alpha:ticket-001", Duration.ofHours(24));
    }

    @Test
    @DisplayName("UTCID13 [A] Valkey lỗi khi lưu định tuyến token: vẫn gửi thư")
    void utcid13_valkeyLoiVanGuiThu() {
        when(redis.opsForValue()).thenThrow(new RuntimeException("Valkey down"));
        build().dispatchFeedbackSurvey("pk-alpha", ticket("hong@example.com", true));
        verify(emailService).sendHtmlEmailAsync(eq("hong@example.com"), anyString(), anyString());
    }
}
