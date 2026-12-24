package com.nextturn.lab3;

import com.nextturn.dto.dashboard.TenantQuotaMonitoringResponse;
import com.nextturn.dto.dashboard.TenantQuotaMonitoringResponse.TenantQuotaUsageRow;
import com.nextturn.entity.CentralTenant;
import com.nextturn.entity.CentralTenantQuota;
import com.nextturn.enums.QuotaAlertLevel;
import com.nextturn.enums.QuotaMonitorFilter;
import com.nextturn.enums.TenantStatus;
import com.nextturn.repository.auth.CentralTenantRepository;
import com.nextturn.repository.dashboard.DashboardAnalyticsRepository;
import com.nextturn.repository.dashboard.DashboardAnalyticsRepository.TenantSummarySnapshot;
import com.nextturn.repository.tenant.CentralTenantQuotaRepository;
import com.nextturn.service.dashboard.impl.PlatformDashboardServiceImpl;
import com.nextturn.service.tenant.TenantTelemetryService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U58 – Giám sát tiêu thụ hạn ngạch vé ngày / nhân sự của các tổ chức và phân loại mức cảnh báo
 * (WARNING khi C_ticket ≥ 85% hoặc C_staff ≥ 90%, CRITICAL khi C_ticket ≥ 100%) (REQ-DASHBOARD-06).
 * Mã được kiểm thử: com.nextturn.service.dashboard.impl.PlatformDashboardServiceImpl#getTenantQuotaMonitoring
 * (kèm evaluateAlertLevel, matchesQuotaFilter) (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F11 Dashboard, bảng U58.
 */
@DisplayName("U58 - PlatformDashboardServiceImpl.getTenantQuotaMonitoring(filter)")
class DashboardQuotaMonitoringUtcTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final LocalDate D = LocalDate.of(2026, 12, 10);

    private CentralTenantRepository tenantRepository;
    private CentralTenantQuotaRepository quotaRepository;
    private TenantTelemetryService telemetryService;
    private DashboardAnalyticsRepository analyticsRepository;
    private PlatformDashboardServiceImpl service;

    private final List<CentralTenant> tenants = new ArrayList<>();
    private final List<CentralTenantQuota> quotas = new ArrayList<>();
    private final Map<String, TenantSummarySnapshot> summaries = new HashMap<>();

    @BeforeEach
    void setUp() {
        tenantRepository = mock(CentralTenantRepository.class);
        quotaRepository = mock(CentralTenantQuotaRepository.class);
        telemetryService = mock(TenantTelemetryService.class);
        analyticsRepository = mock(DashboardAnalyticsRepository.class);
        when(tenantRepository.findAll()).thenReturn(tenants);
        when(quotaRepository.findAll()).thenReturn(quotas);
        when(analyticsRepository.findTenantSummariesByDate(D)).thenReturn(summaries);
        Clock clock = Clock.fixed(ZonedDateTime.of(D.atTime(15, 0), ZONE).toInstant(), ZONE);
        service = new PlatformDashboardServiceImpl(tenantRepository, quotaRepository, null, telemetryService,
                analyticsRepository, null, null, clock);
    }

    /** Thêm tổ chức code (ACTIVE) với hạn ngạch vé ngày / nhân sự (null = không cấu hình hạn ngạch) và số liệu tổng hợp trong ngày. */
    private CentralTenant tenant(String code, Integer dailyQuota, Integer maxStaff, long tickets, long staff) {
        CentralTenant t = CentralTenant.builder().id("id-" + code).tenantCode(code).tenantName("Cơ sở " + code)
                .status(TenantStatus.ACTIVE).isDeleted(false).build();
        tenants.add(t);
        if (dailyQuota != null || maxStaff != null) {
            quotas.add(CentralTenantQuota.builder().id("q-" + code).tenantId(t.getId())
                    .dailyTicketQuota(dailyQuota).maxStaffs(maxStaff).maxServices(20).build());
        }
        summaries.put(t.getId(), new TenantSummarySnapshot(staff, 3, tickets, false));
        return t;
    }

    private TenantQuotaUsageRow only(QuotaMonitorFilter filter) {
        TenantQuotaMonitoringResponse r = service.getTenantQuotaMonitoring(filter);
        assertEquals(1, r.getTenants().size());
        return r.getTenants().get(0);
    }

    @Test
    @DisplayName("UTCID01 [N] filter = null, chưa có tổ chức → mặc định ALL, danh sách rỗng")
    void utcid01_filterNullChuaCoToChuc() {
        TenantQuotaMonitoringResponse r = service.getTenantQuotaMonitoring(null);
        assertEquals(QuotaMonitorFilter.ALL, r.getFilter());
        assertEquals(0, r.getTotalTenants());
        assertEquals(0, r.getWarningCount());
        assertEquals(0, r.getCriticalCount());
        assertTrue(r.getTenants().isEmpty());
    }

    @Test
    @DisplayName("UTCID02 [B] 200/200 vé (C_ticket = 100%) → CRITICAL, is_quota_exceeded = TRUE")
    void utcid02_200200VeCticket100Critical() {
        tenant("pk-alpha", 200, 10, 200, 2);
        TenantQuotaMonitoringResponse r = service.getTenantQuotaMonitoring(QuotaMonitorFilter.ALL);
        TenantQuotaUsageRow row = r.getTenants().get(0);
        assertEquals(100.0, row.getTicketUsagePercentage());
        assertTrue(row.isQuotaExceeded());
        assertEquals(QuotaAlertLevel.CRITICAL, row.getAlertLevel());
        assertEquals(1, r.getCriticalCount());
        assertEquals(0, r.getWarningCount());
    }

    @Test
    @DisplayName("UTCID03 [B] 210/200 vé (105%) → CRITICAL")
    void utcid03_210200Ve105Critical() {
        tenant("pk-alpha", 200, 10, 210, 2);
        TenantQuotaUsageRow row = only(QuotaMonitorFilter.ALL);
        assertEquals(105.0, row.getTicketUsagePercentage());
        assertEquals(QuotaAlertLevel.CRITICAL, row.getAlertLevel());
    }

    @Test
    @DisplayName("UTCID04 [B] 170/200 vé (đúng 85%) → WARNING, chưa vượt trần")
    void utcid04_170200VeDung85Warning() {
        tenant("pk-alpha", 200, 10, 170, 2);
        TenantQuotaMonitoringResponse r = service.getTenantQuotaMonitoring(QuotaMonitorFilter.ALL);
        TenantQuotaUsageRow row = r.getTenants().get(0);
        assertEquals(85.0, row.getTicketUsagePercentage());
        assertFalse(row.isQuotaExceeded());
        assertEquals(QuotaAlertLevel.WARNING, row.getAlertLevel());
        assertEquals(1, r.getWarningCount());
    }

    @Test
    @DisplayName("UTCID05 [B] 169/200 vé (84,5%) → NORMAL")
    void utcid05_169200Ve845Normal() {
        tenant("pk-alpha", 200, 10, 169, 2);
        TenantQuotaUsageRow row = only(QuotaMonitorFilter.ALL);
        assertEquals(84.5, row.getTicketUsagePercentage());
        assertEquals(QuotaAlertLevel.NORMAL, row.getAlertLevel());
    }

    @Test
    @DisplayName("UTCID06 [B] 1699/2000 vé (84,95% < 85%) → phải là NORMAL")
    void utcid06_16992000Ve8495Duoi85() {
        tenant("bv-tam-duc", 2000, 50, 1699, 10);
        TenantQuotaUsageRow row = only(QuotaMonitorFilter.ALL);
        assertEquals(QuotaAlertLevel.NORMAL, row.getAlertLevel(),
                "C_ticket thực tế = 84,95% chưa chạm ngưỡng 85% nhưng bị xếp " + row.getAlertLevel()
                        + " (tỷ lệ đã làm tròn " + row.getTicketUsagePercentage() + "% trước khi so ngưỡng)");
    }

    @Test
    @DisplayName("UTCID07 [B] 1999/2000 vé (99,95% < 100%) → WARNING, chưa được đánh dấu vượt trần")
    void utcid07_19992000Ve9995Duoi100() {
        tenant("bv-tam-duc", 2000, 50, 1999, 10);
        TenantQuotaUsageRow row = only(QuotaMonitorFilter.ALL);
        assertFalse(row.isQuotaExceeded(),
                "Mới dùng 1999/2000 vé (99,95%) nhưng is_quota_exceeded = TRUE do tỷ lệ bị làm tròn lên "
                        + row.getTicketUsagePercentage() + "%");
        assertEquals(QuotaAlertLevel.WARNING, row.getAlertLevel());
    }

    @Test
    @DisplayName("UTCID08 [B] Nhân sự 9/10 (C_staff = 90%) → WARNING")
    void utcid08_nhanSu910Cstaff90Warning() {
        tenant("pk-alpha", 200, 10, 20, 9);
        TenantQuotaUsageRow row = only(QuotaMonitorFilter.ALL);
        assertEquals(90.0, row.getStaffUsagePercentage());
        assertEquals(QuotaAlertLevel.WARNING, row.getAlertLevel());
    }

    @Test
    @DisplayName("UTCID09 [B] Nhân sự 89/100 (89%) và vé 10% → NORMAL")
    void utcid09_nhanSu89100Va10Ve() {
        tenant("pk-alpha", 200, 100, 20, 89);
        TenantQuotaUsageRow row = only(QuotaMonitorFilter.ALL);
        assertEquals(89.0, row.getStaffUsagePercentage());
        assertEquals(10.0, row.getTicketUsagePercentage());
        assertEquals(QuotaAlertLevel.NORMAL, row.getAlertLevel());
    }

    @Test
    @DisplayName("UTCID10 [N] Tổ chức chưa cấu hình hạn ngạch → -1 (không giới hạn), mức UNLIMITED, tỷ lệ 0%")
    void utcid10_toChucChuaCauHinhHanNgach() {
        tenant("pk-beta", null, null, 500, 30);
        TenantQuotaUsageRow row = only(QuotaMonitorFilter.ALL);
        assertEquals(-1, row.getDailyTicketQuota());
        assertEquals(-1, row.getMaxStaffQuota());
        assertEquals(0.0, row.getTicketUsagePercentage());
        assertEquals(0.0, row.getStaffUsagePercentage());
        assertEquals(QuotaAlertLevel.UNLIMITED, row.getAlertLevel());
        assertFalse(row.isQuotaExceeded());
    }

    @Test
    @DisplayName("UTCID11 [A] Hạn ngạch vé = -1 và nhân sự = -1 (cấu hình không giới hạn), dùng 5000 vé → UNLIMITED")
    void utcid11_hanNgachVe1VaNhanSu() {
        tenant("pk-beta", -1, -1, 5000, 80);
        TenantQuotaUsageRow row = only(QuotaMonitorFilter.ALL);
        assertEquals(QuotaAlertLevel.UNLIMITED, row.getAlertLevel());
        assertEquals(5000, row.getDailyTicketsUsed());
    }

    @Test
    @DisplayName("UTCID12 [A] Snapshot đã gắn cờ is_quota_exceeded = TRUE dù tỷ lệ hiện tại 50% → CRITICAL")
    void utcid12_snapshotDaGanCoIsquotaexceededTrue() {
        CentralTenant t = tenant("pk-alpha", 200, 10, 100, 2);
        summaries.put(t.getId(), new TenantSummarySnapshot(2, 3, 100, true));
        TenantQuotaUsageRow row = only(QuotaMonitorFilter.ALL);
        assertTrue(row.isQuotaExceeded());
        assertEquals(QuotaAlertLevel.CRITICAL, row.getAlertLevel());
    }

    @Test
    @DisplayName("UTCID13 [N] Chưa có snapshot: tổ chức ACTIVE lấy số liệu trực tiếp (telemetry), tổ chức SUSPENDED tính 0")
    void utcid13_chuaCoSnapshotToChucActiveLay() {
        CentralTenant active = tenant("pk-alpha", 200, 10, 0, 0);
        CentralTenant suspended = tenant("pk-suspended", 200, 10, 0, 0);
        suspended.setStatus(TenantStatus.SUSPENDED);
        summaries.clear();
        when(telemetryService.countTodayTickets("pk-alpha")).thenReturn(180L);
        when(telemetryService.countActiveStaff("pk-alpha")).thenReturn(4L);
        TenantQuotaMonitoringResponse r = service.getTenantQuotaMonitoring(QuotaMonitorFilter.ALL);
        TenantQuotaUsageRow first = r.getTenants().get(0);
        assertEquals(active.getTenantCode(), first.getTenantCode());
        assertEquals(180, first.getDailyTicketsUsed());
        assertEquals(90.0, first.getTicketUsagePercentage());
        assertEquals(40.0, first.getStaffUsagePercentage());
        assertEquals(QuotaAlertLevel.WARNING, first.getAlertLevel());
        TenantQuotaUsageRow second = r.getTenants().get(1);
        assertEquals(0, second.getDailyTicketsUsed());
        assertEquals(QuotaAlertLevel.NORMAL, second.getAlertLevel());
        verify(telemetryService, never()).countTodayTickets("pk-suspended");
    }

    @Test
    @DisplayName("UTCID14 [N] Bộ lọc TICKET_EXCEEDED → chỉ giữ tổ chức chạm trần vé; đếm cảnh báo vẫn tính trên toàn bộ")
    void utcid14_boLocTicketexceededChiGiuTo() {
        tenant("pk-alpha", 200, 10, 200, 2);
        tenant("pk-beta", 200, 10, 175, 2);
        tenant("pk-gamma", 200, 10, 10, 2);
        TenantQuotaMonitoringResponse r = service.getTenantQuotaMonitoring(QuotaMonitorFilter.TICKET_EXCEEDED);
        assertEquals(1, r.getTotalTenants());
        assertEquals("pk-alpha", r.getTenants().get(0).getTenantCode());
        assertEquals(1, r.getCriticalCount());
        assertEquals(1, r.getWarningCount());
    }

    @Test
    @DisplayName("UTCID15 [N] Bộ lọc STAFF_WARNING → chỉ giữ tổ chức có C_staff ≥ 90%")
    void utcid15_boLocStaffwarningChiGiuTo() {
        tenant("pk-alpha", 200, 10, 200, 2);
        tenant("pk-beta", 200, 10, 10, 10);
        tenant("pk-gamma", 200, -1, 10, 50);
        TenantQuotaMonitoringResponse r = service.getTenantQuotaMonitoring(QuotaMonitorFilter.STAFF_WARNING);
        assertEquals(1, r.getTotalTenants());
        assertEquals("pk-beta", r.getTenants().get(0).getTenantCode());
        assertEquals(100.0, r.getTenants().get(0).getStaffUsagePercentage());
    }

    @Test
    @DisplayName("UTCID16 [N] Sắp xếp: tổ chức vượt trần ghim đầu, sau đó giảm dần theo tỷ lệ tiêu thụ cao nhất, rồi theo mã")
    void utcid16_sapXepToChucVuotTranGhim() {
        tenant("pk-c", 200, 10, 20, 9);
        tenant("pk-a", 200, 10, 100, 2);
        tenant("pk-d", 100, 10, 120, 1);
        tenant("pk-b", 200, 10, 20, 9);
        List<String> order = service.getTenantQuotaMonitoring(QuotaMonitorFilter.ALL).getTenants().stream()
                .map(TenantQuotaUsageRow::getTenantCode).toList();
        assertEquals(List.of("pk-d", "pk-b", "pk-c", "pk-a"), order);
    }

    @Test
    @DisplayName("UTCID17 [N] Tổ chức đã xóa mềm (isDeleted = TRUE) không xuất hiện trong danh sách giám sát")
    void utcid17_toChucDaXoaMemIsdeletedTrue() {
        tenant("pk-alpha", 200, 10, 20, 2);
        CentralTenant deleted = tenant("pk-deleted", 200, 10, 200, 2);
        deleted.setIsDeleted(true);
        TenantQuotaMonitoringResponse r = service.getTenantQuotaMonitoring(QuotaMonitorFilter.ALL);
        assertEquals(1, r.getTotalTenants());
        assertEquals("pk-alpha", r.getTenants().get(0).getTenantCode());
        assertEquals(0, r.getCriticalCount());
    }

    @Test
    @DisplayName("UTCID18 [N] Vé không giới hạn (-1) nhưng nhân sự giới hạn 5, đang dùng 2 → NORMAL, C_ticket = 0%")
    void utcid18_veKhongGioiHan1NhungNhan() {
        tenant("pk-alpha", -1, 5, 900, 2);
        TenantQuotaUsageRow row = only(QuotaMonitorFilter.ALL);
        assertEquals(0.0, row.getTicketUsagePercentage());
        assertEquals(40.0, row.getStaffUsagePercentage());
        assertEquals(QuotaAlertLevel.NORMAL, row.getAlertLevel());
        verify(telemetryService, never()).countTodayTickets(anyString());
    }

    @Test
    @DisplayName("UTCID19 [B] Bộ lọc STAFF_WARNING, nền tảng chưa có tổ chức → danh sách rỗng, giữ nguyên bộ lọc")
    void utcid19_boLocStaffwarningNenTangChuaCo() {
        TenantQuotaMonitoringResponse r = service.getTenantQuotaMonitoring(QuotaMonitorFilter.STAFF_WARNING);
        assertEquals(QuotaMonitorFilter.STAFF_WARNING, r.getFilter());
        assertEquals(0, r.getTotalTenants());
        assertTrue(r.getTenants().isEmpty());
    }
}
