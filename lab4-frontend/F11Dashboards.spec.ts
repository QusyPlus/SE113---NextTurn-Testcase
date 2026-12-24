/**
 * Lab 4 – Thực thi ca kiểm thử hộp đen F11 (Bảng điều khiển giám sát và phân tích) trên giao diện thật:
 * `/pk-alpha/tenant` (tổng quan), `/pk-alpha/tenant/analytics` (phân tích, xuất báo cáo) – UI-04,
 * REQ-DASHBOARD-01…04 và `/admin`, `/admin/quotas` – UI-05, REQ-DASHBOARD-05, 06.
 * Repo NextTurn frontend, branch main, commit 1c7035c. Backend được giả lập bằng e2e/support của repo.
 * Cách chạy: chép vào <frontend>/e2e/lab4/ rồi
 * `npx playwright test e2e/lab4/F11Dashboards.spec.ts --project=desktop-chromium --workers=1`.
 */
import { expect, type Page, test } from '@playwright/test';

import {
  type E2eServerHandle,
  type MockRouteHandler,
  startE2eServers,
} from '../support/e2e-harness';
import {
  createMockPlatformRoutes,
  createPlatformMockState,
  type MockQuotaWatchboardRow,
  type PlatformMockState,
  resetPlatformMockState,
} from '../support/mock-platform-routes';
import {
  createMockTenantAdminRoutes,
  createTenantAdminMockState,
  resetTenantAdminMockState,
  type TenantAdminMockState,
} from '../support/mock-tenant-admin-routes';

let servers: E2eServerHandle;
let tenant: TenantAdminMockState;
let platform: PlatformMockState;
let override: MockRouteHandler | null = null;
let analyticsQueries: URLSearchParams[] = [];
let overviewDays: Array<string | null> = [];

test.beforeAll(async () => {
  tenant = createTenantAdminMockState();
  platform = createPlatformMockState();
  servers = await startE2eServers({
    extraRouteHandlers: [
      async (ctx) => {
        if (ctx.pathName.startsWith('/api/v1/dashboard/analytics/')) {
          analyticsQueries.push(ctx.requestUrl.searchParams);
        }
        if (ctx.pathName === '/api/v1/central/dashboard/overview') {
          overviewDays.push(ctx.requestUrl.searchParams.get('days'));
        }
        return override ? override(ctx) : false;
      },
      ...createMockTenantAdminRoutes(tenant),
      ...createMockPlatformRoutes(platform),
    ],
  });
});

test.afterAll(async () => {
  await servers?.stop();
});

test.beforeEach(async ({ context }) => {
  servers.resetState();
  resetTenantAdminMockState(tenant);
  resetPlatformMockState(platform);
  override = null;
  analyticsQueries = [];
  overviewDays = [];
  await context.clearCookies();
});

async function loginAdmin(page: Page) {
  await page.goto(`${servers.baseUrl}/auth/callback?code=code-tenant-admin`);
  await page.waitForURL('**/pk-alpha/tenant');
}

async function openAnalytics(page: Page, query = '') {
  await loginAdmin(page);
  await page.goto(`${servers.baseUrl}/pk-alpha/tenant/analytics${query}`);
  await expect(page.getByRole('tab', { name: 'Hủy lịch và vắng mặt' })).toBeVisible();
}

async function loginPlatform(page: Page) {
  await page.goto(`${servers.baseUrl}/auth/callback?code=code-superadmin`);
  await page.waitForURL('**/admin');
}

const kpi = (page: Page, name: string) => page.locator(`[data-kpi="${name}"]`);

const cancellations = (overrides: Record<string, unknown> = {}) => ({
  fromDate: '2026-12-20',
  toDate: '2026-12-20',
  totalTickets: 12,
  completedTickets: 9,
  noShowTickets: 1,
  noShowRate: 8.3,
  totalAppointments: 8,
  cancelledAppointments: 1,
  cancellationRate: 12.5,
  appointmentTickets: 5,
  walkInTickets: 7,
  appointmentShareRate: 41.7,
  walkInShareRate: 58.3,
  hourlyBreakdown: [
    {
      hourSlot: 9,
      totalTickets: 8,
      completedTickets: 6,
      noShowTickets: 1,
      avgWaitMinutes: 11,
    },
    {
      hourSlot: 10,
      totalTickets: 4,
      completedTickets: 3,
      noShowTickets: 0,
      avgWaitMinutes: 7,
    },
  ],
  serviceBreakdown: [],
  ...overrides,
});

const respondCancellations =
  (data: Record<string, unknown>): MockRouteHandler =>
  ({ pathName, response, writeJson }) => {
    if (pathName !== '/api/v1/dashboard/analytics/cancellations-noshows') {
      return false;
    }
    writeJson(response, 200, { success: true, data });
    return true;
  };

function quotaRow(
  tenantCode: string,
  overrides: Partial<MockQuotaWatchboardRow> = {}
): MockQuotaWatchboardRow {
  return {
    tenantId: `t-${tenantCode}`,
    tenantCode,
    tenantName: `Cơ sở ${tenantCode}`,
    status: 'ACTIVE',
    dailyTicketsUsed: 400,
    dailyTicketQuota: 1000,
    ticketUsagePercentage: 40,
    activeStaffCount: 5,
    maxStaffQuota: 50,
    staffUsagePercentage: 10,
    activeServicesCount: 4,
    maxServicesQuota: 20,
    quotaExceeded: false,
    alertLevel: 'NORMAL',
    ...overrides,
  };
}

test.describe('F11 – Giao diện bảng điều khiển (UI-04, UI-05)', () => {
  test('F11-001 Hàng thẻ KPI trong ngày của cơ sở', async ({ page }) => {
    Object.assign(tenant.overview, {
      noShowRate: 4.8,
      avgServeMinutes: 14,
      avgCsatRating: 4.75,
    });
    await loginAdmin(page);

    await expect(page.locator('[data-kpi]')).toHaveCount(5);
    await expect(kpi(page, 'total-tickets')).toContainText('Tổng vé hôm nay');
    await expect(kpi(page, 'total-tickets')).toContainText('12');
    await expect(kpi(page, 'no-show-rate')).toContainText('4,8%');
    await expect(kpi(page, 'avg-serve-minutes')).toContainText('14 phút');
    await expect(kpi(page, 'csat')).toContainText('4,8/5');
    const boxes = await Promise.all(
      ['total-tickets', 'queue-load', 'no-show-rate', 'avg-serve-minutes', 'csat'].map((name) =>
        kpi(page, name).boundingBox()
      )
    );
    expect(new Set(boxes.map((box) => Math.round(box?.y ?? -1))).size).toBe(1);
  });

  test('F11-002 Thẻ tỷ lệ vắng mặt đổi màu xanh / vàng / đỏ theo mức cảnh báo', async ({
    page,
  }) => {
    const colors: string[] = [];
    await loginAdmin(page);
    for (const [rate, severity, text] of [
      [4.8, 'GREEN', '4,8%'],
      [10, 'YELLOW', '10%'],
      [15.1, 'RED', '15,1%'],
    ] as const) {
      Object.assign(tenant.overview, {
        noShowRate: rate,
        noShowSeverity: severity,
      });
      await page.reload();
      await expect(kpi(page, 'no-show-rate')).toContainText(text);
      const badge = page.locator(`[data-no-show-severity="${severity}"]`);
      await expect(badge).toBeVisible();
      colors.push(await badge.evaluate((element) => getComputedStyle(element).color));
    }
    const channels = colors.map((color) => (color.match(/[\d.]+/g) ?? []).map(Number));
    const [green, yellow, red] = channels;
    expect(green[1], `xanh: ${colors[0]}`).toBeGreaterThan(green[0]);
    expect(yellow[0], `vàng: ${colors[1]}`).toBeGreaterThan(yellow[2]);
    expect(yellow[1], `vàng: ${colors[1]}`).toBeGreaterThan(yellow[2]);
    expect(red[0], `đỏ: ${colors[2]}`).toBeGreaterThan(red[1] * 1.5);
    expect(new Set(colors).size).toBe(3);
  });

  test('F11-003 Biểu đồ có chú thích, trục, hộp giá trị và trạng thái chưa có dữ liệu', async ({
    page,
  }) => {
    override = respondCancellations(cancellations());
    await loginAdmin(page);
    await expect(page.getByText(/Dữ liệu cập nhật lúc .*\d{1,2}:\d{2}:\d{2}/)).toBeVisible();

    await page.goto(`${servers.baseUrl}/pk-alpha/tenant/analytics`);
    const bars = page.getByRole('img', {
      name: 'Biểu đồ cột chồng lưu lượng vé theo giờ',
    });
    await expect(bars).toBeVisible();
    await expect(
      page.getByRole('img', {
        name: 'Biểu đồ thời gian chờ trung bình theo giờ',
      })
    ).toBeVisible();
    await expect(page.getByTestId('appointment-share-bar')).toHaveAttribute(
      'aria-label',
      'Lịch hẹn 41,7%, vãng lai 58,3%'
    );
    await expect(page.getByRole('listitem').filter({ hasText: 'Hoàn thành' })).toBeVisible();
    await expect(bars.locator('[data-hour-slot="9"] title')).toHaveText(
      '09:00: 8 vé (6 hoàn thành, 1 vắng mặt, 11 phút chờ)'
    );

    // Trục giá trị: ngoài nhãn giờ (00, 03, …, 21) phải có nhãn mức giá trị (ví dụ 8 vé).
    const labels = await bars.locator('text').allTextContents();
    const hourLabels = ['00', '03', '06', '09', '12', '15', '18', '21'];
    expect(labels).toEqual(expect.arrayContaining(hourLabels));
    expect
      .soft(
        labels.filter((label) => !hourLabels.includes(label)),
        'UI-04: trục giá trị của biểu đồ phải được đánh dấu'
      )
      .not.toHaveLength(0);

    override = respondCancellations(
      cancellations({
        totalTickets: 0,
        completedTickets: 0,
        noShowTickets: 0,
        noShowRate: 0,
        totalAppointments: 0,
        cancelledAppointments: 0,
        cancellationRate: 0,
        appointmentTickets: 0,
        walkInTickets: 0,
        appointmentShareRate: 0,
        walkInShareRate: 0,
        hourlyBreakdown: [],
      })
    );
    await page.getByRole('combobox', { name: 'Khoảng thời gian' }).selectOption('LAST_7_DAYS');
    await expect(bars.locator('rect')).toHaveCount(0);
    await expect(
      page.getByText(/Chưa có dữ liệu/i),
      'UI-04: khoảng thời gian không có dữ liệu phải hiện "Chưa có dữ liệu vận hành trong khoảng thời gian này"'
    ).toBeVisible({ timeout: 3_000 });
  });

  test('F11-004 Bộ lọc thời gian, dịch vụ, nhân sự và xuất báo cáo có thông báo thành công', async ({
    page,
  }) => {
    tenant.services = [
      {
        id: 'svc-1',
        serviceCode: 'SVC-0001',
        serviceName: 'Khám tổng quát',
        standardDuration: 30,
        price: 200000,
        status: 'ACTIVE',
        createdAt: '2026-12-20T08:00:00Z',
        updatedAt: '2026-12-20T08:00:00Z',
      },
    ];
    await openAnalytics(page);
    await page.evaluate(() => {
      (window as unknown as { __sameDocument: boolean }).__sameDocument = true;
    });

    const preset = page.getByRole('combobox', { name: 'Khoảng thời gian' });
    await expect(preset).toHaveValue('TODAY');
    const options = await preset.locator('option').allTextContents();
    expect(options).toEqual(expect.arrayContaining(['Hôm nay', '7 ngày qua', '30 ngày qua']));
    await expect(page.getByRole('combobox', { name: 'Nhân sự' })).toBeVisible();

    await preset.selectOption('LAST_7_DAYS');
    await page.getByRole('combobox', { name: 'Dịch vụ' }).selectOption('svc-1');
    await expect.poll(() => analyticsQueries.at(-1)?.get('serviceId')).toBe('svc-1');
    expect(analyticsQueries.at(-1)?.get('preset')).toBe('LAST_7_DAYS');
    expect(
      await page.evaluate(
        () => (window as unknown as { __sameDocument?: boolean }).__sameDocument === true
      )
    ).toBe(true);

    const download = page.waitForEvent('download');
    await page.getByRole('button', { name: 'Xuất Excel' }).click();
    expect((await download).suggestedFilename()).toMatch(/\.xlsx$/);
    expect(tenant.exportCalls).toHaveLength(1);
    expect(tenant.exportCalls[0]?.query).toContain('preset=LAST_7_DAYS');
    expect(tenant.exportCalls[0]?.query).toContain('serviceId=svc-1');
    await expect(
      page.getByText(/Xuất báo cáo thành công|Đã xuất báo cáo|Đã tải/i),
      'UI-04: xuất xong phải hiện thông báo "Xuất báo cáo thành công."'
    ).toBeVisible({ timeout: 3_000 });
  });

  test('F11-005 Cổng quản trị trung tâm: thẻ KPI, biểu đồ và bảng giám sát hạn ngạch', async ({
    page,
  }) => {
    Object.assign(platform.overview, {
      activeTenants: 8,
      suspendedTenants: 2,
      totalTenants: 11,
    });
    platform.quotaRows = [
      quotaRow('pk-thuong'),
      quotaRow('pk-tran', {
        dailyTicketsUsed: 1000,
        ticketUsagePercentage: 100,
        quotaExceeded: true,
        alertLevel: 'CRITICAL',
      }),
      quotaRow('pk-tiemcan', {
        dailyTicketsUsed: 870,
        ticketUsagePercentage: 87,
        alertLevel: 'WARNING',
      }),
    ];
    await loginPlatform(page);

    const summary = page.getByRole('region', { name: 'Chỉ số tổng quan' });
    await expect(summary).toContainText(/Cơ sở đang hoạt động\s*8/);
    await expect(summary).toContainText(/Vé phát hành hôm nay\s*42/);
    await expect(summary).toContainText(/Tài khoản khách hàng\s*120/);
    await expect(page.locator('[data-legend-status="SUSPENDED"]')).toContainText('2');
    for (const days of ['7 ngày', '30 ngày', '90 ngày']) {
      await expect(page.getByRole('button', { name: days, exact: true })).toBeVisible();
    }
    await expect(page.getByRole('img', { name: 'Biểu đồ lưu lượng vé 7 ngày' })).toBeVisible();

    await page.goto(`${servers.baseUrl}/admin/quotas`);
    const rows = page.locator('[data-quota-row]');
    await expect(rows).toHaveCount(3);
    expect(
      await rows.evaluateAll((items) => items.map((item) => item.getAttribute('data-quota-row')))
    ).toEqual(['pk-tran', 'pk-tiemcan', 'pk-thuong']);
    const barColor = (code: string) =>
      page
        .locator(`[data-quota-row="${code}"] [style*="width"]`)
        .first()
        .evaluate((element) => getComputedStyle(element).backgroundColor);
    const colors = [
      await barColor('pk-tran'),
      await barColor('pk-tiemcan'),
      await barColor('pk-thuong'),
    ];
    expect(new Set(colors).size).toBe(3);

    await page.getByRole('tab', { name: 'Vượt hạn ngạch vé' }).click();
    await expect(rows).toHaveCount(1);
    await expect(rows.first()).toContainText('pk-tran');
    await page.getByRole('tab', { name: 'Cảnh báo nhân sự' }).click();
    await expect(page).toHaveURL(/filter=STAFF_WARNING/);
    await page.getByRole('tab', { name: 'Tất cả' }).click();
    await expect(rows).toHaveCount(3);
  });
});

test.describe('F11 – Ca bổ sung cho giao diện báo cáo', () => {
  test('F11-033 Bảng xếp hạng nhân sự hiển thị giảm dần dù backend trả thứ tự ngược', async ({
    page,
  }) => {
    const staff = (code: string, servedCount: number, rate: number | null) => ({
      staffId: code,
      staffCode: code,
      staffName: `Nhân sự ${code}`,
      servedCount,
      avgServeMinutes: 12,
      overtimeCount: 0,
      totalFeedbackCount: rate === null ? 0 : 10,
      positiveFeedbackCount: rate === null ? 0 : rate / 10,
      positiveFeedbackRate: rate,
    });
    // Thứ tự tăng dần đúng như backend đang trả (DF-DASH-01).
    tenant.staffLeaderboard = [
      staff('STAFF-004', 0, null),
      staff('STAFF-003', 3, 100),
      staff('STAFF-002', 5, 80),
      staff('STAFF-001', 5, 90),
    ];
    await openAnalytics(page, '?tab=performance');

    const rows = page.getByTestId('staff-leaderboard-row');
    await expect(rows).toHaveCount(4);
    expect(
      await rows.evaluateAll((items) => items.map((item) => item.getAttribute('data-staff-code')))
    ).toEqual(['STAFF-001', 'STAFF-002', 'STAFF-003', 'STAFF-004']);
    await expect(rows.first()).toContainText('90%');
    await expect(rows.last()).toContainText('Chưa phục vụ');
  });

  test('F11-034 Khoảng ngày tùy chọn ngược: báo lỗi, không gọi API và khóa nút xuất', async ({
    page,
  }) => {
    await openAnalytics(page);
    await expect.poll(() => analyticsQueries.length).toBeGreaterThan(0);
    await page.getByRole('combobox', { name: 'Khoảng thời gian' }).selectOption('CUSTOM');
    const error = page.getByTestId('custom-date-error');
    await expect(error).toBeVisible();
    const before = analyticsQueries.length;

    await page.getByLabel('Từ ngày').fill('2026-12-20');
    await page.getByLabel('Đến ngày').fill('2026-12-19');
    await expect(error).toContainText('Khoảng ngày không hợp lệ');
    await expect(page.getByRole('button', { name: 'Xuất CSV' })).toBeDisabled();
    await expect(page.getByRole('button', { name: 'Xuất Excel' })).toBeDisabled();
    await page.waitForTimeout(300);
    expect(analyticsQueries).toHaveLength(before);

    // Biên hợp lệ: ngày bắt đầu = ngày kết thúc.
    await page.getByLabel('Đến ngày').fill('2026-12-20');
    await expect(error).toHaveCount(0);
    await expect.poll(() => analyticsQueries.at(-1)?.get('toDate')).toBe('2026-12-20');
    expect(analyticsQueries.at(-1)?.get('fromDate')).toBe('2026-12-20');
    await expect(page.getByRole('button', { name: 'Xuất CSV' })).toBeEnabled();
  });

  test('F11-035 KPI tự cập nhật theo sự kiện từ quầy mà không tải lại trang', async ({ page }) => {
    await loginAdmin(page);
    await servers.sse.waitForTenantDashboardClient();
    await expect(page.locator('[data-no-show-severity="GREEN"]')).toBeVisible();

    servers.sse.emitTenantDashboardEvent('TICKET_NO_SHOW', {
      eventType: 'TICKET_NO_SHOW',
      reason: 'no-show',
      scope: 'TENANT',
      tenantCode: 'pk-alpha',
      occurredAt: '2026-12-20T09:05:00Z',
      tenantOverview: {
        ...tenant.overview,
        totalTickets: 13,
        servingTickets: 1,
        noShowTickets: 2,
        noShowRate: 15.4,
        noShowSeverity: 'RED',
      },
    });
    await expect(kpi(page, 'total-tickets')).toContainText('13');
    await expect(kpi(page, 'no-show-rate')).toContainText('15,4%');
    await expect(page.locator('[data-no-show-severity="RED"]')).toBeVisible();
    await expect(page.getByText(/Sự kiện gần nhất lúc/)).toBeVisible();
  });

  test('F11-036 Tạo tệp Excel lỗi: gợi ý xuất CSV và xuất lại được', async ({ page }) => {
    override = ({ pathName, requestUrl, response, writeJson }) => {
      if (
        pathName !== '/api/v1/dashboard/export' ||
        requestUrl.searchParams.get('format') !== 'XLSX'
      ) {
        return false;
      }
      writeJson(response, 500, {
        success: false,
        errorCode: 'DASH_003',
        message: 'POI failure',
      });
      return true;
    };
    await openAnalytics(page);
    await page.getByRole('button', { name: 'Xuất Excel' }).click();
    const alert = page.getByTestId('export-xlsx-alert');
    await expect(alert).toContainText('Không thể tạo báo cáo định dạng Excel');
    await expect(alert).not.toContainText(/DASH_003|POI/);

    const download = page.waitForEvent('download');
    await alert.getByRole('button', { name: 'Thử xuất CSV' }).click();
    expect((await download).suggestedFilename()).toMatch(/\.csv$/);
    await expect(alert).toHaveCount(0);
    expect(tenant.exportCalls.map((call) => call.format)).toEqual(['CSV']);
  });

  test('F11-037 Không tải được tổng quan: báo lỗi, KPI hiện "—" thay vì số 0', async ({ page }) => {
    override = ({ pathName, response, writeJson }) => {
      if (
        pathName !== '/api/v1/dashboard/overview' &&
        !pathName.startsWith('/api/v1/dashboard/overview/')
      ) {
        return false;
      }
      writeJson(response, 503, {
        success: false,
        errorCode: 'SYS_005',
        message: 'valkey down',
      });
      return true;
    };
    await loginAdmin(page);

    const alert = page.getByRole('main').getByRole('alert').first();
    await expect(alert).toBeVisible();
    await expect(alert).not.toContainText(/SYS_005|valkey/);
    for (const name of ['total-tickets', 'no-show-rate', 'avg-serve-minutes', 'csat']) {
      await expect(kpi(page, name)).toContainText('—');
      await expect(kpi(page, name)).not.toContainText(/\b0\b/);
    }
  });

  test('F11-038 Cảnh báo quầy vượt 150% thời lượng chuẩn 3 lượt liên tiếp có màu vàng', async ({
    page,
  }) => {
    override = ({ pathName, response, writeJson }) => {
      if (pathName !== '/api/v1/dashboard/analytics/service-performance') {
        return false;
      }
      writeJson(response, 200, {
        success: true,
        data: {
          totalCompletedServed: 18,
          overallAvgServeMinutes: 41,
          hourlyServeTrend: [],
          serviceVariances: [],
          staffLeaderboard: [],
          counterOvertimeAlerts: [
            {
              counterKey: 'quay-02',
              counterLabel: 'Quầy 02',
              providerId: 'sp-1',
              providerName: 'Bác sĩ Lan',
              serviceName: 'Khám tổng quát',
              consecutiveOvertimeCount: 3,
              standardDurationMinutes: 30,
              thresholdMinutes: 45,
              lastTicketCode: 'A-007',
              lastActualMinutes: 50,
              severity: 'YELLOW',
            },
          ],
        },
      });
      return true;
    };
    await loginAdmin(page);

    const alert = page.getByRole('article', { name: /Quầy 02/ });
    await expect(alert).toContainText('3 vé');
    await expect(alert).toContainText('45 phút');
    await expect(alert).toContainText('50 phút');
    const badge = alert.locator('[data-overtime-severity="YELLOW"]');
    await expect(badge).toHaveText('Cảnh báo');
    const [red, green, blue] = (
      await badge.evaluate((element) => getComputedStyle(element).backgroundColor)
    )
      .match(/[\d.]+/g)!
      .map(Number);
    expect(red).toBeGreaterThan(blue);
    expect(green).toBeGreaterThan(blue);
  });

  test('F11-039 Biểu đồ nền tảng 7 / 30 / 90 ngày: đủ điểm ngày, giữ lựa chọn khi tải lại', async ({
    page,
  }) => {
    await loginPlatform(page);
    const chart = page.getByRole('img', { name: /Biểu đồ lưu lượng vé/ });
    await expect(chart).toHaveAttribute('data-series-days', '7');

    for (const days of ['30', '90']) {
      await page.getByRole('button', { name: `${days} ngày`, exact: true }).click();
      await expect(chart).toHaveAttribute('data-series-days', days);
      await expect.poll(() => overviewDays.at(-1)).toBe(days);
    }
    await expect(page).toHaveURL(/days=90/);
    await page.reload();
    await expect(chart).toHaveAttribute('data-series-days', '90');

    await page.goto(`${servers.baseUrl}/admin?days=45`);
    await expect(chart).toHaveAttribute('data-series-days', '7');
    expect(overviewDays).not.toContain('45');
  });

  test('F11-040 Phân quyền: nhân viên quầy và quản trị cơ sở không vào được báo cáo cấp trên', async ({
    page,
    context,
  }) => {
    await page.goto(`${servers.baseUrl}/auth/callback?code=code-counter-staff`);
    await page.waitForURL('**/pk-alpha/counter');
    await page.goto(`${servers.baseUrl}/pk-alpha/tenant/analytics`);
    await expect(page.getByRole('main')).toContainText('Truy cập bị từ chối');
    const exported = await page.request.get(
      `${servers.baseUrl}/api/tenant/analytics/export?format=CSV&preset=TODAY`
    );
    expect(exported.status()).toBe(403);
    expect(tenant.exportCalls).toHaveLength(0);

    await context.clearCookies();
    await loginAdmin(page);
    await page.goto(`${servers.baseUrl}/admin`);
    await expect(page.getByRole('main')).toContainText('Truy cập bị từ chối');
    const quotas = await page.request.get(`${servers.baseUrl}/api/admin/quotas`);
    expect(quotas.status()).toBe(403);
    expect(overviewDays).toHaveLength(0);
  });
});
