package com.nextturn.lab3;

import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.enums.NotificationChannel;
import com.nextturn.enums.NotificationDeliveryStatus;
import com.nextturn.enums.TicketStatus;
import com.nextturn.repository.notification.TenantNotificationTemplateRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.notification.TenantNotificationLogService;
import com.nextturn.service.notification.impl.TenantNotificationTemplateServiceImpl;
import com.nextturn.service.notification.impl.TenantQueueAlertServiceImpl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * U48 – Cảnh báo khách sắp đến lượt gọi số (ngưỡng ≤ 2 người phía trước hoặc chờ dự kiến &lt; 5 phút) (REQ-NOTI-02).
 * Mã được kiểm thử: com.nextturn.service.notification.impl.TenantQueueAlertServiceImpl#processWaitingTurnAlerts (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F09 Thông báo, bảng U48.
 */
@DisplayName("U48 - TenantQueueAlertServiceImpl.processWaitingTurnAlerts(serviceId, workDate)")
class NotificationQueueAlertUtcTest {

    private static final LocalDate D = LocalDate.of(2026, 12, 11);

    private TenantQueueTicketRepository ticketRepository;
    private TenantNotificationLogService logService;
    private TenantQueueAlertServiceImpl alertService;

    @BeforeEach
    void setUp() {
        ticketRepository = mock(TenantQueueTicketRepository.class);
        logService = mock(TenantNotificationLogService.class);
        TenantNotificationTemplateServiceImpl templateService =
                new TenantNotificationTemplateServiceImpl(mock(TenantNotificationTemplateRepository.class), null);
        alertService = new TenantQueueAlertServiceImpl(ticketRepository, templateService, logService);
        when(ticketRepository.save(any(TenantQueueTicket.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private static TenantService service(Integer duration) {
        return TenantService.builder().id("svc-001").serviceName("Khám tổng quát").standardDuration(duration).build();
    }

    /** Hàng đợi WAITING gồm n vé A-001..A-00n, xếp theo thứ tự phục vụ. */
    private List<TenantQueueTicket> queue(int n, TenantService svc) {
        List<TenantQueueTicket> list = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            list.add(TenantQueueTicket.builder().id("t-" + i).ticketCode(String.format("A-%03d", i)).sequenceNumber(i)
                    .workDate(D).service(svc).customerName("Khách " + i).customerPhone("09000000" + String.format("%02d", i))
                    .status(TicketStatus.WAITING).approachingAlertSent(false).build());
        }
        when(ticketRepository.findWaitingByServiceAndWorkDateWithService("svc-001", D)).thenReturn(list);
        return list;
    }

    private static List<Boolean> flags(List<TenantQueueTicket> list) {
        return list.stream().map(TenantQueueTicket::getApproachingAlertSent).toList();
    }

    @Test
    @DisplayName("UTCID01 [A] serviceId null")
    void utcid01_serviceidNull() {
        assertEquals(0, alertService.processWaitingTurnAlerts(null, D));
        verifyNoInteractions(ticketRepository, logService);
    }

    @Test
    @DisplayName("UTCID02 [A] workDate null")
    void utcid02_workdateNull() {
        assertEquals(0, alertService.processWaitingTurnAlerts("svc-001", null));
        verifyNoInteractions(ticketRepository, logService);
    }

    @Test
    @DisplayName("UTCID03 [A] Không có vé WAITING (danh sách rỗng)")
    void utcid03_khongCoVeWaiting() {
        when(ticketRepository.findWaitingByServiceAndWorkDateWithService("svc-001", D)).thenReturn(List.of());
        assertEquals(0, alertService.processWaitingTurnAlerts("svc-001", D));
        verifyNoInteractions(logService);
    }

    @Test
    @DisplayName("UTCID04 [A] Kho dữ liệu trả về null")
    void utcid04_khoDuLieuTraVeNull() {
        when(ticketRepository.findWaitingByServiceAndWorkDateWithService("svc-001", D)).thenReturn(null);
        assertEquals(0, alertService.processWaitingTurnAlerts("svc-001", D));
        verifyNoInteractions(logService);
    }

    @Test
    @DisplayName("UTCID05 [N] Một vé đứng đầu hàng: cảnh báo, bật cờ, ghi nhật ký PUSH")
    void utcid05_motVeDungDauHangCanhBao() {
        List<TenantQueueTicket> q = queue(1, service(15));
        assertEquals(1, alertService.processWaitingTurnAlerts("svc-001", D));
        assertTrue(q.get(0).getApproachingAlertSent());
        verify(ticketRepository).save(q.get(0));
        verify(logService).recordDeliveryLog(isNull(), eq(q.get(0)), eq("0900000001"), eq(NotificationChannel.PUSH),
                eq("APPROACHING_TURN_ALERT"), anyString(), eq(NotificationDeliveryStatus.SUCCESS), isNull());
    }

    @Test
    @DisplayName("UTCID06 [N] 4 vé, mỗi lượt 15 phút: cảnh báo 3 vé đầu (0, 1, 2 người phía trước)")
    void utcid06_4VeCanhBao3VeDau() {
        List<TenantQueueTicket> q = queue(4, service(15));
        assertEquals(3, alertService.processWaitingTurnAlerts("svc-001", D));
        assertEquals(List.of(true, true, true, false), flags(q));
        verify(ticketRepository, times(3)).save(any(TenantQueueTicket.class));
    }

    @Test
    @DisplayName("UTCID07 [B] Nội dung cảnh báo vé thứ 3 ghi \"còn 2 người phía trước\"")
    void utcid07_noiDungCanhBaoVeThu3() {
        List<TenantQueueTicket> q = queue(3, service(15));
        alertService.processWaitingTurnAlerts("svc-001", D);
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(logService).recordDeliveryLog(isNull(), eq(q.get(2)), anyString(), any(), anyString(), msg.capture(), any(), isNull());
        assertEquals("Số vé A-003 của Quý khách sắp đến lượt phục vụ (hiện còn 2 người phía trước). "
                + "Xin vui lòng di chuyển đến gần khu vực sảnh phục vụ.", msg.getValue());
    }

    @Test
    @DisplayName("UTCID08 [B] Mỗi lượt 1 phút: thời gian chờ 4 phút (< 5) vẫn cảnh báo, 5 phút thì không")
    void utcid08_moiLuot1PhutBienThoiGianCho() {
        List<TenantQueueTicket> q = queue(6, service(1));
        assertEquals(5, alertService.processWaitingTurnAlerts("svc-001", D));
        assertEquals(List.of(true, true, true, true, true, false), flags(q));
    }

    @Test
    @DisplayName("UTCID09 [A] Vé đầu đã được cảnh báo trước đó: không gửi lại")
    void utcid09_veDauDaDuocCanhBao() {
        List<TenantQueueTicket> q = queue(3, service(15));
        q.get(0).setApproachingAlertSent(true);
        assertEquals(2, alertService.processWaitingTurnAlerts("svc-001", D));
        verify(ticketRepository, never()).save(q.get(0));
        verify(logService, never()).recordDeliveryLog(any(), eq(q.get(0)), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("UTCID10 [A] Mọi vé đều đã được cảnh báo")
    void utcid10_moiVeDeuDaDuocCanhBao() {
        List<TenantQueueTicket> q = queue(2, service(15));
        q.forEach(t -> t.setApproachingAlertSent(true));
        assertEquals(0, alertService.processWaitingTurnAlerts("svc-001", D));
        verify(ticketRepository, never()).save(any());
        verifyNoInteractions(logService);
    }

    @Test
    @DisplayName("UTCID11 [A] Vé không gắn dịch vụ: dùng thời lượng mặc định 15 phút")
    void utcid11_veKhongGanDichVu() {
        List<TenantQueueTicket> q = queue(4, null);
        assertEquals(3, alertService.processWaitingTurnAlerts("svc-001", D));
        assertEquals(List.of(true, true, true, false), flags(q));
    }

    @Test
    @DisplayName("UTCID12 [B] standardDuration = 0: dùng mặc định 15 phút")
    void utcid12_standardduration0DungMacDinh() {
        List<TenantQueueTicket> q = queue(4, service(0));
        assertEquals(3, alertService.processWaitingTurnAlerts("svc-001", D));
        assertFalse(q.get(3).getApproachingAlertSent(), "Thời lượng 0 phút không được coi là chờ dưới 5 phút");
    }

    @Test
    @DisplayName("UTCID13 [A] standardDuration null: dùng mặc định 15 phút")
    void utcid13_standarddurationNullDungMacDinh() {
        List<TenantQueueTicket> q = queue(4, service(null));
        assertEquals(3, alertService.processWaitingTurnAlerts("svc-001", D));
        assertFalse(q.get(3).getApproachingAlertSent());
    }

    @Test
    @DisplayName("UTCID14 [A] Khách không để lại số điện thoại: người nhận là mã vé")
    void utcid14_khachKhongDeLaiSoDienThoai() {
        List<TenantQueueTicket> q = queue(1, service(15));
        q.get(0).setCustomerPhone(null);
        alertService.processWaitingTurnAlerts("svc-001", D);
        verify(logService).recordDeliveryLog(isNull(), eq(q.get(0)), eq("A-001"), eq(NotificationChannel.PUSH),
                eq("APPROACHING_TURN_ALERT"), anyString(), eq(NotificationDeliveryStatus.SUCCESS), isNull());
    }

    @Test
    @DisplayName("UTCID15 [N] Gọi lần 2 sau khi đã cảnh báo: chỉ cảnh báo vé mới vào ngưỡng")
    void utcid15_goiLan2ChiCanhBaoVeMoiVaoNguong() {
        List<TenantQueueTicket> q = queue(4, service(15));
        alertService.processWaitingTurnAlerts("svc-001", D);
        // Vé A-001 được gọi: hàng đợi còn A-002..A-004, A-004 nay chỉ còn 2 người phía trước
        List<TenantQueueTicket> remaining = new ArrayList<>(q.subList(1, 4));
        when(ticketRepository.findWaitingByServiceAndWorkDateWithService("svc-001", D)).thenReturn(remaining);
        assertEquals(1, alertService.processWaitingTurnAlerts("svc-001", D));
        assertTrue(q.get(3).getApproachingAlertSent());
        verify(logService, times(4)).recordDeliveryLog(any(), any(), any(), any(), any(), any(), any(), any());
    }
}
