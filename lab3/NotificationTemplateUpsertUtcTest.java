package com.nextturn.lab3;

import com.nextturn.dto.notification.NotificationTemplateResponse;
import com.nextturn.dto.notification.UpsertNotificationTemplateRequest;
import com.nextturn.entity.TenantNotificationTemplate;
import com.nextturn.enums.NotificationChannel;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.notification.NotificationErrorCode;
import com.nextturn.exception.tenant.TenantErrorCode;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.repository.notification.TenantNotificationTemplateRepository;
import com.nextturn.service.notification.impl.TenantNotificationTemplateServiceImpl;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * U49 – Tùy biến (tạo mới / cập nhật) mẫu bản tin thông báo của cơ sở (REQ-NOTI-04).
 * Mã được kiểm thử: com.nextturn.service.notification.impl.TenantNotificationTemplateServiceImpl#upsertTemplate (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F09 Thông báo, bảng U49.
 */
@DisplayName("U49 - TenantNotificationTemplateServiceImpl.upsertTemplate(templateCode, request)")
class NotificationTemplateUpsertUtcTest {

    private static final String BODY = "Xin chào {customer_name}, lịch hẹn {service_name} lúc {appointment_time}.";

    private TenantNotificationTemplateRepository templateRepository;
    private TenantNotificationTemplateServiceImpl templateService;

    @BeforeEach
    void setUp() {
        templateRepository = mock(TenantNotificationTemplateRepository.class);
        when(templateRepository.save(any(TenantNotificationTemplate.class))).thenAnswer(inv -> inv.getArgument(0));
        templateService = new TenantNotificationTemplateServiceImpl(templateRepository, null);
        TenantContextHolder.setTenantCode("pk-alpha");
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    private static UpsertNotificationTemplateRequest req(String name, NotificationChannel channel, String subject, String body, Boolean active) {
        UpsertNotificationTemplateRequest r = UpsertNotificationTemplateRequest.builder()
                .templateName(name).channel(channel).subjectTemplate(subject).bodyTemplate(body).build();
        r.setIsActive(active);
        return r;
    }

    private static UpsertNotificationTemplateRequest validReq() {
        return req("Nhắc lịch 24h", NotificationChannel.EMAIL, "Nhắc lịch {service_name}", BODY, true);
    }

    private TenantNotificationTemplate savedEntity() {
        ArgumentCaptor<TenantNotificationTemplate> c = ArgumentCaptor.forClass(TenantNotificationTemplate.class);
        verify(templateRepository).save(c.capture());
        return c.getValue();
    }

    private static void assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
    }

    @Test
    @DisplayName("UTCID01 [N] Tạo mẫu tùy biến mới cho APT_REMINDER_24H")
    void utcid01_taoMauTuyBienMoi() {
        NotificationTemplateResponse r = templateService.upsertTemplate("APT_REMINDER_24H", validReq());
        TenantNotificationTemplate e = savedEntity();
        assertNotNull(e.getId());
        assertEquals("APT_REMINDER_24H", e.getTemplateCode());
        assertEquals("Nhắc lịch 24h", e.getTemplateName());
        assertEquals(NotificationChannel.EMAIL, e.getChannel());
        assertEquals("Nhắc lịch {service_name}", e.getSubjectTemplate());
        assertEquals(BODY, e.getBodyTemplate());
        assertTrue(e.getIsActive());
        assertTrue(r.getCustomized());
        assertEquals("APT_REMINDER_24H", r.getTemplateCode());
    }

    @Test
    @DisplayName("UTCID02 [N] Cập nhật mẫu đã tùy biến: giữ nguyên id, ghi đè nội dung")
    void utcid02_capNhatMauDaTuyBien() {
        TenantNotificationTemplate existing = TenantNotificationTemplate.builder().id("tpl-001").templateCode("APT_REMINDER_24H")
                .templateName("Cũ").channel(NotificationChannel.EMAIL).subjectTemplate("Cũ").bodyTemplate("Cũ").isActive(true).build();
        when(templateRepository.findByTemplateCodeIgnoreCase("APT_REMINDER_24H")).thenReturn(Optional.of(existing));
        templateService.upsertTemplate("APT_REMINDER_24H", req("Nhắc lịch mới", NotificationChannel.SMS, "Mới", "Nội dung mới", true));
        TenantNotificationTemplate e = savedEntity();
        assertSame(existing, e);
        assertEquals("tpl-001", e.getId());
        assertEquals("Nhắc lịch mới", e.getTemplateName());
        assertEquals(NotificationChannel.SMS, e.getChannel());
        assertEquals("Nội dung mới", e.getBodyTemplate());
    }

    @Test
    @DisplayName("UTCID03 [B] Mã mẫu chữ thường có khoảng trắng được chuẩn hóa")
    void utcid03_maMauChuThuongDuocChuanHoa() {
        templateService.upsertTemplate("  apt_reminder_1h ", validReq());
        verify(templateRepository).findByTemplateCodeIgnoreCase("APT_REMINDER_1H");
        assertEquals("APT_REMINDER_1H", savedEntity().getTemplateCode());
    }

    @Test
    @DisplayName("UTCID04 [A] Mã mẫu null")
    void utcid04_maMauNull() {
        assertError(NotificationErrorCode.NOTIFICATION_TEMPLATE_INVALID, () -> templateService.upsertTemplate(null, validReq()));
        verify(templateRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID05 [B] Mã mẫu chuỗi rỗng")
    void utcid05_maMauChuoiRong() {
        assertError(NotificationErrorCode.NOTIFICATION_TEMPLATE_INVALID, () -> templateService.upsertTemplate("", validReq()));
        verify(templateRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID06 [B] Mã mẫu chỉ gồm khoảng trắng")
    void utcid06_maMauChiGomKhoangTrang() {
        assertError(NotificationErrorCode.NOTIFICATION_TEMPLATE_INVALID, () -> templateService.upsertTemplate("   ", validReq()));
        verify(templateRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID07 [A] Mã mẫu không thuộc 6 loại bản tin chuẩn (KHUYEN_MAI)")
    void utcid07_maMauKhongThuocLoaiChuan() {
        assertError(NotificationErrorCode.NOTIFICATION_TEMPLATE_INVALID,
                () -> templateService.upsertTemplate("KHUYEN_MAI", validReq()));
        verify(templateRepository, never()).save(any());
    }

    @Test
    @DisplayName("UTCID08 [A] Không có tiêu đề (subject null): lưu null")
    void utcid08_khongCoTieuDeLuuNull() {
        templateService.upsertTemplate("APPROACHING_TURN_ALERT", req("Sắp đến lượt", NotificationChannel.PUSH, null, "Vé {ticket_code}", true));
        assertNull(savedEntity().getSubjectTemplate());
    }

    @Test
    @DisplayName("UTCID09 [N] Tên, tiêu đề, nội dung được cắt khoảng trắng đầu/cuối")
    void utcid09_tenTieuDeNoiDungDuocCatKhoangTrang() {
        templateService.upsertTemplate("TICKET_CALLED_ALERT",
                req("  Mời vào quầy  ", NotificationChannel.PUSH, "  Mời vào quầy  ", "  Mời vé {ticket_code}  ", true));
        TenantNotificationTemplate e = savedEntity();
        assertEquals("Mời vào quầy", e.getTemplateName());
        assertEquals("Mời vào quầy", e.getSubjectTemplate());
        assertEquals("Mời vé {ticket_code}", e.getBodyTemplate());
    }

    @Test
    @DisplayName("UTCID10 [A] isActive null: mặc định bật")
    void utcid10_isactiveNullMacDinhBat() {
        templateService.upsertTemplate("FEEDBACK_SURVEY", req("Khảo sát", NotificationChannel.EMAIL, "KS", "Nội dung", null));
        assertTrue(savedEntity().getIsActive());
    }

    @Test
    @DisplayName("UTCID11 [N] isActive = false: lưu trạng thái tắt")
    void utcid11_isactiveFalseLuuTrangThaiTat() {
        NotificationTemplateResponse r = templateService.upsertTemplate("FEEDBACK_SURVEY",
                req("Khảo sát", NotificationChannel.EMAIL, "KS", "Nội dung", false));
        assertFalse(savedEntity().getIsActive());
        assertFalse(r.getIsActive());
    }

    @Test
    @DisplayName("UTCID12 [N] Nội dung giữ nguyên các biến giữ chỗ động")
    void utcid12_noiDungGiuNguyenBienGiuCho() {
        String body = "{customer_name} - {service_name} - {appointment_time} - {ticket_code} - {counter_staff_name}";
        templateService.upsertTemplate("APT_CONFIRMATION", req("Xác nhận", NotificationChannel.EMAIL, "XN", body, true));
        assertEquals(body, savedEntity().getBodyTemplate());
    }

    @Test
    @DisplayName("UTCID13 [A] Thiếu ngữ cảnh tổ chức (tenant)")
    void utcid13_thieuNguCanhToChuc() {
        TenantContextHolder.clear();
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING, () -> templateService.upsertTemplate("APT_REMINDER_24H", validReq()));
        verifyNoInteractions(templateRepository);
    }

    @Test
    @DisplayName("UTCID14 [A] Mã mẫu dài 51 ký tự (vượt cột template_code 50)")
    void utcid14_maMauDai51KyTu() {
        String longCode = "APT_REMINDER_24H_" + "X".repeat(34);
        assertEquals(51, longCode.length());
        assertError(NotificationErrorCode.NOTIFICATION_TEMPLATE_INVALID, () -> templateService.upsertTemplate(longCode, validReq()));
        verify(templateRepository, never()).findByTemplateCodeIgnoreCase(anyString());
    }
}
