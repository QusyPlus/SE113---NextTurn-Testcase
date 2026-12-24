/**
 * Lab 4 – Thực thi ca kiểm thử hộp đen F09 (Thông báo và nhắc lịch) trên giao diện thật:
 * `/pk-alpha/tenant/notifications` (REQ-NOTI-01, REQ-NOTI-04) và vé điện tử `/pk-alpha/tickets/<mã>`
 * (REQ-NOTI-02, REQ-NOTI-03).
 * Repo NextTurn frontend, branch main, commit 1c7035c. Backend được giả lập bằng e2e/support của repo;
 * các route PUT mẫu, lọc nhật ký và quét nhắc lịch được bổ sung ngay trong file này.
 * Cách chạy: chép vào <frontend>/e2e/lab4/ rồi
 * `npx playwright test e2e/lab4/F09Notifications.spec.ts --project=desktop-chromium --workers=1`.
 */
import { expect, type Page, test } from '@playwright/test';

import {
  type E2eServerHandle,
  type MockPublicTicketRecord,
  type MockRouteHandler,
  startE2eServers,
} from '../support/e2e-harness';
import {
  createMockTenantAdminRoutes,
  createTenantAdminMockState,
  type MockNotificationLog,
  type MockNotificationTemplate,
  resetTenantAdminMockState,
  type TenantAdminMockState,
} from '../support/mock-tenant-admin-routes';

let servers: E2eServerHandle;
let tenant: TenantAdminMockState;
let logQueries: URLSearchParams[] = [];
let templatePuts: Array<{ code: string; body: Record<string, unknown> }> = [];
let reminderRuns = 0;
let failLogs = false;
let failReminder = false;

const SIX_TEMPLATES: Array<[string, string, 'EMAIL' | 'PUSH', boolean]> = [
  ['APT_CONFIRMATION', 'Xác nhận đặt lịch', 'EMAIL', false],
  ['APT_REMINDER_24H', 'Nhắc lịch trước 24 giờ', 'EMAIL', true],
  ['APT_REMINDER_1H', 'Nhắc lịch trước 1 giờ', 'EMAIL', false],
  ['APPROACHING_TURN_ALERT', 'Cảnh báo sắp đến lượt', 'PUSH', false],
  ['TICKET_CALLED_ALERT', 'Mời vào quầy', 'PUSH', false],
  ['FEEDBACK_SURVEY', 'Khảo sát đánh giá', 'EMAIL', false],
];

const templates = (): MockNotificationTemplate[] =>
  SIX_TEMPLATES.map(([templateCode, templateName, channel, customized]) => ({
    id: customized ? `tpl-${templateCode}` : null,
    templateCode,
    templateName,
    channel,
    subjectTemplate: channel === 'EMAIL' ? 'Thông báo {{service_name}}' : null,
    bodyTemplate: 'Xin chào {{customer_name}}.',
    isActive: true,
    customized,
    updatedAt: null,
  }));

function log(id: number, overrides: Partial<MockNotificationLog> = {}): MockNotificationLog {
  return {
    id: `log-${id}`,
    appointmentId: null,
    appointmentCode: null,
    ticketId: `tkt-${id}`,
    ticketCode: `A-${String(id).padStart(3, '0')}`,
    recipientContact: `09012345${String(id).padStart(2, '0')}`,
    channel: 'PUSH',
    templateCode: 'TICKET_CALLED_ALERT',
    messagePayload: `Mời khách A-${id} đến Quầy 02`,
    status: 'SUCCESS',
    errorMessage: null,
    sentAt: '2026-12-20T09:00:00Z',
    ...overrides,
  };
}

/** Route backend mà harness của repo chưa có (theo openapi.yml của backend). */
const notificationRoutes: MockRouteHandler = async (ctx) => {
  const { request, response, requestUrl, pathName, readJsonBody, writeJson } = ctx;

  if (request.method === 'GET' && pathName === '/api/v1/notifications/logs') {
    if (failLogs) {
      writeJson(response, 500, {
        success: false,
        errorCode: 'SYS_005',
        message: 'db down',
      });
      return true;
    }
    const params = requestUrl.searchParams;
    logQueries.push(params);
    const rows = tenant.notificationLogs.filter(
      (row) =>
        (!params.get('recipient') ||
          row.recipientContact.includes(params.get('recipient') ?? '')) &&
        (!params.get('ticketCode') || row.ticketCode === params.get('ticketCode')) &&
        (!params.get('channel') || row.channel === params.get('channel')) &&
        (!params.get('status') || row.status === params.get('status'))
    );
    const page = Number(params.get('page') ?? '0');
    const size = Number(params.get('size') ?? '20');
    writeJson(response, 200, {
      success: true,
      data: {
        content: rows.slice(page * size, (page + 1) * size),
        number: page,
        size,
        totalElements: rows.length,
        totalPages: Math.max(1, Math.ceil(rows.length / size)),
      },
    });
    return true;
  }

  const putMatch = /^\/api\/v1\/notifications\/templates\/([^/]+)$/.exec(pathName);
  if (request.method === 'PUT' && putMatch) {
    const code = decodeURIComponent(putMatch[1]);
    const body = await readJsonBody(request);
    templatePuts.push({ code, body });
    const target = tenant.templates.find((item) => item.templateCode === code);
    if (!target) {
      writeJson(response, 404, {
        success: false,
        errorCode: 'NOTIF_005',
        message: 'missing',
      });
      return true;
    }
    Object.assign(target, body, {
      customized: true,
      updatedAt: '2026-12-20T09:00:00',
    });
    writeJson(response, 200, { success: true, data: target });
    return true;
  }

  if (request.method === 'POST' && pathName === '/api/v1/notifications/reminders/run') {
    reminderRuns += 1;
    if (failReminder) {
      writeJson(response, 500, {
        success: false,
        errorCode: 'SYS_005',
        message: 'smtp down',
      });
      return true;
    }
    tenant.notificationLogs.unshift(
      log(90, {
        channel: 'EMAIL',
        templateCode: 'APT_REMINDER_24H',
        ticketCode: null,
      })
    );
    writeJson(response, 200, {
      success: true,
      data: { reminders24hSent: 3, reminders1hSent: 2, failedCount: 1 },
    });
    return true;
  }
  return false;
};

test.beforeAll(async () => {
  tenant = createTenantAdminMockState();
  servers = await startE2eServers({
    extraRouteHandlers: [notificationRoutes, ...createMockTenantAdminRoutes(tenant)],
  });
});

test.afterAll(async () => {
  await servers?.stop();
});

test.beforeEach(async ({ context }) => {
  servers.resetState();
  resetTenantAdminMockState(tenant);
  tenant.templates = templates();
  logQueries = [];
  templatePuts = [];
  reminderRuns = 0;
  failLogs = false;
  failReminder = false;
  await context.clearCookies();
});

async function openNotifications(page: Page) {
  await page.goto(`${servers.baseUrl}/auth/callback?code=code-tenant-admin`);
  await page.waitForURL('**/pk-alpha/tenant');
  await page.getByRole('link', { name: /^Thông báo/ }).click();
  await page.waitForURL('**/pk-alpha/tenant/notifications');
  await expect(page.getByTestId('template-list')).toBeVisible();
}

const editor = (page: Page) => page.getByTestId('template-editor');
const saveButton = (page: Page) => page.getByRole('button', { name: 'Lưu mẫu thông báo' });
const rows = (page: Page) => page.getByTestId('notification-log-row');

async function selectTemplate(page: Page, code: string) {
  await page.getByTestId(`template-option-${code}`).click();
  await expect(editor(page)).toContainText(code);
}

function publicTicket(overrides: Partial<MockPublicTicketRecord> = {}): MockPublicTicketRecord {
  return {
    ticketCode: 'A-004',
    sequenceNumber: 4,
    workDate: new Date().toISOString().slice(0, 10),
    serviceId: 'svc-1',
    serviceCode: 'SVC-0001',
    serviceName: 'Khám tổng quát',
    serviceStandardDuration: 30,
    appointmentCode: null,
    receptionPointId: 'rp-main',
    receptionPointName: 'Quầy tiếp đón chính',
    counterLabel: null,
    recallCount: 0,
    version: 1,
    autoCompleted: false,
    actualDuration: null,
    customerType: 'WALK_IN',
    status: 'WAITING',
    currentServingNumber: 'A-000',
    queuePosition: 4,
    peopleAheadCount: 3,
    estimatedWaitMinutes: 45,
    approachingTurnAlert: false,
    feedbackToken: null,
    feedbackExpiresAt: null,
    issuedAt: new Date().toISOString(),
    calledAt: null,
    servedAt: null,
    completedAt: null,
    ...overrides,
  };
}

/** Ghi lại lệnh rung và phát âm thanh mà trang gọi tới. */
async function spyDeviceAlerts(page: Page) {
  await page.addInitScript(() => {
    const state = window as unknown as { __alerts: string[] };
    state.__alerts = [];
    Object.defineProperty(navigator, 'vibrate', {
      configurable: true,
      value: () => {
        state.__alerts.push('vibrate');
        return true;
      },
    });
    HTMLMediaElement.prototype.play = function play() {
      state.__alerts.push('sound');
      return Promise.resolve();
    };
    const originalStart = OscillatorNode.prototype.start;
    OscillatorNode.prototype.start = function start(...args) {
      state.__alerts.push('sound');
      return originalStart.apply(this, args);
    };
  });
}

const readAlerts = (page: Page) =>
  page.evaluate(() => (window as unknown as { __alerts: string[] }).__alerts);

test.describe('F09 – Giao diện cấu hình thông báo và vé điện tử', () => {
  test('F09-001 Danh sách 6 mẫu bản tin kèm kênh gửi và nhãn Mặc định / Tùy chỉnh', async ({
    page,
  }) => {
    await openNotifications(page);

    await expect(page.getByTestId('template-list').getByRole('button')).toHaveCount(6);
    for (const [code, name, channel, customized] of SIX_TEMPLATES) {
      const option = page.getByTestId(`template-option-${code}`);
      await expect(option).toContainText(name);
      await expect(option).toContainText(customized ? 'Tùy chỉnh' : 'Mặc định');
      await selectTemplate(page, code);
      await expect(editor(page).getByLabel('Kênh gửi')).toHaveValue(
        channel === 'EMAIL' ? 'EMAIL' : 'Thông báo đẩy'
      );
    }
  });

  test('F09-002 Trình sửa mẫu: các trường, giới hạn độ dài và biến giữ chỗ chèn được', async ({
    page,
  }) => {
    await openNotifications(page);
    await selectTemplate(page, 'APT_REMINDER_24H');

    const name = editor(page).getByLabel('Tên mẫu thông báo');
    const subject = editor(page).getByLabel('Tiêu đề');
    const body = editor(page).getByRole('textbox', { name: 'Nội dung' });
    await expect(name).toHaveValue('Nhắc lịch trước 24 giờ');
    await expect(saveButton(page)).toBeEnabled();

    await name.fill('T'.repeat(151));
    await saveButton(page).click();
    await expect(page.getByTestId('template-field-error-templateName')).toContainText('150');
    await name.fill('T'.repeat(150));
    await subject.fill('S'.repeat(256));
    await saveButton(page).click();
    await expect(page.getByTestId('template-field-error-subjectTemplate')).toContainText('255');
    expect(templatePuts).toHaveLength(0);

    await body.fill('Kính gửi ');
    await editor(page).getByRole('button', { name: 'Chèn {{customer_name}}' }).click();
    await expect(body).toHaveValue('Kính gửi {{customer_name}}');

    // Năm biến REQ-NOTI-04 nêu phải chèn được ở mẫu có ngữ cảnh tương ứng.
    const available = new Set<string>();
    for (const [code] of SIX_TEMPLATES) {
      await selectTemplate(page, code);
      for (const chip of await editor(page)
        .getByRole('button', { name: /^Chèn / })
        .all()) {
        available.add(((await chip.textContent()) ?? '').replace(/[{}]/g, ''));
      }
    }
    for (const key of [
      'customer_name',
      'service_name',
      'appointment_time',
      'ticket_code',
      'counter_staff_name',
    ]) {
      expect(available).toContain(key);
    }
  });

  test('F09-003 Nhật ký gửi: đủ cột, lọc theo SĐT / mã vé / kênh / trạng thái, phân trang 20 dòng', async ({
    page,
  }) => {
    tenant.notificationLogs = Array.from({ length: 24 }, (_, index) => log(index + 1));
    tenant.notificationLogs.push(
      log(25, {
        channel: 'EMAIL',
        recipientContact: 'loi@example.com',
        ticketCode: null,
        appointmentCode: 'APT-0025',
        templateCode: 'APT_REMINDER_1H',
        status: 'FAILED',
        errorMessage: 'Kết nối SMTP quá thời gian',
      })
    );
    await openNotifications(page);

    for (const column of [
      'Thời gian',
      'Người nhận',
      'Kênh gửi',
      'Mẫu thông báo',
      'Trạng thái',
      'Phiếu / Lịch hẹn',
      'Lỗi',
    ]) {
      await expect(page.getByRole('columnheader', { name: column, exact: true })).toBeVisible();
    }
    await expect(rows(page)).toHaveCount(20);
    await page.getByRole('button', { name: 'Trang tiếp' }).click();
    await expect(rows(page)).toHaveCount(5);
    const failed = rows(page).filter({ hasText: 'APT-0025' });
    await expect(failed).toContainText('Thất bại');
    await failed.getByRole('button', { name: 'Xem lỗi' }).click();
    await expect(page.getByTestId('notification-log-error-row')).toContainText(
      'Kết nối SMTP quá thời gian'
    );

    const toolbar = page.getByRole('main');
    await toolbar.getByLabel('Người nhận', { exact: true }).fill('0901234507');
    await expect(rows(page)).toHaveCount(1);
    await expect(rows(page)).toContainText('A-007');
    await expect(rows(page)).toContainText('Mời vào quầy');
    await rows(page).getByRole('button', { name: 'Chi tiết' }).click();
    await expect(page.getByTestId('log-message-payload')).toHaveText('Mời khách A-7 đến Quầy 02');
    await page.keyboard.press('Escape');

    await toolbar.getByLabel('Người nhận', { exact: true }).fill('');
    await expect(rows(page)).toHaveCount(20);
    await toolbar.getByLabel('Mã phiếu', { exact: true }).fill('A-012');
    await expect(rows(page)).toHaveCount(1);
    await expect(rows(page)).toContainText('0901234512');
    await toolbar.getByLabel('Mã phiếu', { exact: true }).fill('');
    await expect(rows(page)).toHaveCount(20);
    await toolbar.getByLabel('Lọc theo kênh gửi').selectOption('EMAIL');
    await toolbar.getByRole('combobox', { name: 'Trạng thái', exact: true }).selectOption('FAILED');
    await expect(rows(page)).toHaveCount(1);
    await expect(rows(page)).toContainText('loi@example.com');
    const last = logQueries.at(-1);
    expect(last?.get('channel')).toBe('EMAIL');
    expect(last?.get('status')).toBe('FAILED');
    expect(last?.get('page')).toBe('0');
    expect(last?.get('size')).toBe('20');
  });

  test('F09-004 Vé điện tử đổi màu cam, nhấp nháy và rung / phát chuông khi sắp đến lượt', async ({
    page,
  }) => {
    await spyDeviceAlerts(page);
    servers.state.tickets.set('A-004', publicTicket());
    await page.goto(`${servers.baseUrl}/pk-alpha/tickets/A-004`);
    const card = page.locator('[data-perforated-ticket="true"]');
    await expect(card).toContainText('A-004');
    await servers.sse.waitForTicketClient('A-004');
    const background = () => card.evaluate((element) => getComputedStyle(element).backgroundColor);
    const before = await background();

    servers.sse.emitTicketEvent('A-004', 'queue-progress', {
      peopleAheadCount: 2,
      queuePosition: 3,
      approachingTurnAlert: true,
    });
    await expect(page.locator('[data-metric="peopleAheadCount"]')).toHaveText('2');
    await expect(page.getByText(/Sắp đến lượt của bạn/)).toBeVisible();

    expect
      .soft(await background(), 'UI-01: toàn bộ thẻ vé phải chuyển nền sang cam nhạt')
      .not.toBe(before);
    expect
      .soft(
        await readAlerts(page),
        'REQ-NOTI-02: thiết bị phải rung hoặc phát chuông khi sắp đến lượt'
      )
      .not.toHaveLength(0);
  });

  test('F09-005 Hộp thoại toàn màn hình mời vào quầy kèm âm báo và rung khi được gọi số', async ({
    page,
  }) => {
    await spyDeviceAlerts(page);
    servers.state.tickets.set('A-001', publicTicket({ ticketCode: 'A-001', peopleAheadCount: 0 }));
    await page.goto(`${servers.baseUrl}/pk-alpha/tickets/A-001`);
    await servers.sse.waitForTicketClient('A-001');

    servers.sse.emitTicketEvent('A-001', 'TICKET_CALLED', {
      status: 'CALLING',
      counterLabel: 'Quầy 02',
      calledAt: new Date().toISOString(),
    });
    await expect(page.locator('[data-ticket-status-banner="CALLING"]')).toContainText('Quầy 02');

    expect
      .soft(
        await readAlerts(page),
        'REQ-NOTI-03: phải phát âm báo và rung thiết bị khi vé được gọi'
      )
      .not.toHaveLength(0);
    await expect(
      page.getByRole('dialog').or(page.getByRole('alertdialog')),
      'REQ-NOTI-03: phải hiện hộp thoại toàn màn hình mời khách vào quầy'
    ).toBeVisible({ timeout: 3_000 });
  });
});

test.describe('F09 – Ca bổ sung cho cổng quản trị', () => {
  test('F09-031 Tùy biến mẫu "Xác nhận đặt lịch"', async ({ page }) => {
    await openNotifications(page);
    await selectTemplate(page, 'APT_CONFIRMATION');

    const body = editor(page).getByRole('textbox', { name: 'Nội dung' });
    await expect(body).toBeVisible();
    await expect(
      body,
      'REQ-NOTI-04: quản trị viên phải tùy biến được mẫu "Xác nhận đặt lịch"'
    ).toBeEditable({ timeout: 3_000 });
    await body.fill('Lịch hẹn của {{customer_name}} đã được xác nhận.');
    await saveButton(page).click();
    await expect(page.getByTestId('template-save-status')).toBeVisible();
    expect(templatePuts.map((put) => put.code)).toEqual(['APT_CONFIRMATION']);
  });

  test('F09-032 Tên mẫu trống và nội dung chỉ có khoảng trắng bị chặn tại trình duyệt', async ({
    page,
  }) => {
    await openNotifications(page);
    await selectTemplate(page, 'TICKET_CALLED_ALERT');

    await editor(page).getByLabel('Tên mẫu thông báo').fill('   ');
    await editor(page).getByRole('textbox', { name: 'Nội dung' }).fill('  \n ');
    await saveButton(page).click();

    await expect(page.getByTestId('template-field-error-templateName')).toHaveText(
      'Tên mẫu thông báo không được để trống.'
    );
    await expect(page.getByTestId('template-field-error-bodyTemplate')).toHaveText(
      'Nội dung không được để trống.'
    );
    expect(templatePuts).toHaveLength(0);
  });

  test('F09-033 Lưu mẫu hợp lệ: giữ nguyên kênh gửi, nhãn chuyển sang Tùy chỉnh', async ({
    page,
  }) => {
    await openNotifications(page);
    await selectTemplate(page, 'APT_REMINDER_1H');
    await expect(page.getByTestId('template-option-APT_REMINDER_1H')).toContainText('Mặc định');

    await editor(page).getByLabel('Tiêu đề').fill('Sắp đến giờ hẹn {{service_name}}');
    await editor(page)
      .getByRole('textbox', { name: 'Nội dung' })
      .fill('Chào {{customer_name}}, hẹn lúc {{appointment_time}}.');
    await saveButton(page).click();

    await expect(page.getByTestId('template-save-status')).toHaveText('Đã lưu mẫu thông báo.');
    await expect(page.getByTestId('template-option-APT_REMINDER_1H')).toContainText('Tùy chỉnh');
    expect(templatePuts).toHaveLength(1);
    expect(templatePuts[0]).toMatchObject({
      code: 'APT_REMINDER_1H',
      body: {
        channel: 'EMAIL',
        subjectTemplate: 'Sắp đến giờ hẹn {{service_name}}',
        bodyTemplate: 'Chào {{customer_name}}, hẹn lúc {{appointment_time}}.',
      },
    });
  });

  test('F09-034 Biến giữ chỗ không tồn tại: cảnh báo nêu tên biến nhưng vẫn lưu được', async ({
    page,
  }) => {
    await openNotifications(page);
    await selectTemplate(page, 'TICKET_CALLED_ALERT');

    const body = editor(page).getByRole('textbox', { name: 'Nội dung' });
    await body.fill('Mời {customer_name} đến {{so_quay}}');
    const warning = page.getByTestId('unknown-placeholder-warning');
    await expect(warning).toContainText('{{so_quay}}');
    await expect(warning).not.toContainText('customer_name');
    await saveButton(page).click();
    await expect(page.getByTestId('template-save-status')).toBeVisible();
    expect(templatePuts).toHaveLength(1);

    await body.fill('Mời {customer_name} đến {{counter_label}}');
    await expect(warning).toHaveCount(0);
  });

  test('F09-035 Quét nhắc lịch thủ công: xác nhận, hiển thị kết quả và cập nhật nhật ký', async ({
    page,
  }) => {
    await openNotifications(page);
    await expect(page.getByTestId('notification-logs-empty')).toBeVisible();

    await page.getByTestId('reminder-sweep-button').click();
    const dialog = page.getByRole('alertdialog');
    await expect(dialog).toContainText('24 giờ và 1 giờ');
    await dialog.getByRole('button', { name: 'Hủy' }).click();
    await expect(dialog).toHaveCount(0);
    expect(reminderRuns).toBe(0);

    await page.getByTestId('reminder-sweep-button').click();
    await dialog.getByRole('button', { name: 'Quét nhắc lịch hẹn' }).click();
    await expect(page.getByTestId('reminder-result')).toHaveText(
      'Đã quét nhắc lịch hẹn: 24 giờ: 3, 1 giờ: 2, thất bại: 1.'
    );
    await expect(dialog).toHaveCount(0);
    await expect(rows(page)).toHaveCount(1);
    expect(reminderRuns).toBe(1);
  });

  test('F09-036 Lỗi máy chủ khi quét nhắc lịch và tải nhật ký: báo lỗi, phần mẫu vẫn dùng được', async ({
    page,
  }) => {
    failLogs = true;
    failReminder = true;
    await openNotifications(page);
    const error = page.getByTestId('notification-logs-error');
    await expect(error).toBeVisible();
    await expect(error).not.toContainText(/SYS_005|db down/);
    await selectTemplate(page, 'FEEDBACK_SURVEY');
    await expect(saveButton(page)).toBeEnabled();

    await page.getByTestId('reminder-sweep-button').click();
    const dialog = page.getByRole('alertdialog');
    await dialog.getByRole('button', { name: 'Quét nhắc lịch hẹn' }).click();
    await expect(dialog.getByRole('alert')).toBeVisible();
    await expect(dialog.getByRole('alert')).not.toContainText(/SYS_005|smtp down/);
    await expect(page.getByTestId('reminder-result')).toHaveCount(0);
    await dialog.getByRole('button', { name: 'Hủy' }).click();

    failLogs = false;
    tenant.notificationLogs = [log(1)];
    await page.getByTestId('logs-refresh-button').click();
    await expect(rows(page)).toHaveCount(1);
  });

  test('F09-037 Nhân viên quầy không mở được trang thông báo và không gọi được API', async ({
    page,
  }) => {
    await page.goto(`${servers.baseUrl}/auth/callback?code=code-counter-staff`);
    await page.waitForURL('**/pk-alpha/counter');
    await page.goto(`${servers.baseUrl}/pk-alpha/tenant/notifications`);
    await expect(page.getByRole('main')).toContainText('Truy cập bị từ chối');
    await expect(page.getByTestId('template-list')).toHaveCount(0);

    const list = await page.request.get(`${servers.baseUrl}/api/tenant/notifications/templates`);
    expect(list.status()).toBe(403);
    const sweep = await page.request.post(
      `${servers.baseUrl}/api/tenant/notifications/reminders/run`,
      { headers: { origin: servers.baseUrl } }
    );
    expect(sweep.status()).toBe(403);
    expect(reminderRuns).toBe(0);
  });

  test('F09-038 Thanh điều hướng quản trị mở được các mục Thông báo và Đánh giá trải nghiệm', async ({
    page,
  }) => {
    await page.goto(`${servers.baseUrl}/auth/callback?code=code-tenant-admin`);
    await page.waitForURL('**/pk-alpha/tenant');
    const nav = page.getByRole('navigation', {
      name: 'Phân hệ quản trị cơ sở',
    });
    await expect(nav.getByRole('link', { name: 'Nhân sự' })).toBeVisible();

    for (const [label, path] of [
      ['Thông báo', 'notifications'],
      ['Đánh giá trải nghiệm', 'feedback'],
    ]) {
      // Trang đã hoạt động khi mở trực tiếp, nên mục trên thanh điều hướng cũng phải mở được.
      const direct = await page.request.get(`${servers.baseUrl}/pk-alpha/tenant/${path}`);
      expect(direct.status()).toBe(200);
      await expect(nav.getByText(label, { exact: true })).toBeVisible();
      await expect
        .soft(
          nav.getByRole('link', { name: label, exact: true }),
          `Mục "${label}" bị khóa với chú thích "Tính năng sắp ra mắt" dù trang đã có`
        )
        .toHaveAttribute('href', `/pk-alpha/tenant/${path}`, {
          timeout: 2_000,
        });
    }
  });
});
