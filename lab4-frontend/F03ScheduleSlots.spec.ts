/**
 * Lab 4 – Thực thi ca kiểm thử hộp đen F03 (Ca trực và khung giờ) trên giao diện frontend thật:
 * /<mã cơ sở>/tenant/schedule và bước chọn ngày, giờ trên widget (REQ-CAL-01…05, REQ-APT-01).
 * Repo NextTurn frontend, branch main, commit 1c7035c. Backend + Keycloak được giả lập bằng
 * e2e/support/* của repo; các phản hồi cần thêm được khai báo trong `overrides` bên dưới, câu thông
 * báo lỗi backend chép nguyên văn từ mã nguồn backend (commit c62c6f7).
 * Cách chạy: chép vào <frontend>/e2e/lab4/ rồi `npx playwright test e2e/lab4 --project=desktop-chromium`.
 */
import { expect, type Page, test } from '@playwright/test';

import { type E2eServerHandle, startE2eServers } from '../support/e2e-harness';
import {
  createMockTenantAdminRoutes,
  createTenantAdminMockState,
  type MockTenantShift,
  type MockTenantSlot,
  resetTenantAdminMockState,
  type TenantAdminMockState,
} from '../support/mock-tenant-admin-routes';

interface MockReply {
  status: number;
  body: unknown;
}

let servers: E2eServerHandle;
let tenant: TenantAdminMockState;
/** Phản hồi riêng cho từng ca, khóa "<METHOD> <đường dẫn backend>"; ưu tiên hơn mock mặc định. */
const overrides = new Map<string, MockReply>();
const calls: Array<{ key: string; body: Record<string, unknown> }> = [];

const SHIFTS_API = '/api/v1/calendar/shifts';
const SETTINGS_API = '/api/v1/calendar/settings';
const TIMESTAMPS = { createdAt: '2026-12-01T08:00:00Z', updatedAt: '2026-12-01T08:00:00Z' };
const DAY_MS = 86_400_000;

/** Ngày hiện tại theo giờ Việt Nam (UTC+7), dạng YYYY-MM-DD, lệch `offset` ngày. */
function vnDate(offset = 0): string {
  return new Date(Date.now() + 7 * 3_600_000 + offset * DAY_MS).toISOString().slice(0, 10);
}

const dayMonth = (iso: string) => `${iso.slice(8, 10)}/${iso.slice(5, 7)}`;

function weekday(iso: string): number {
  return new Date(`${iso}T00:00:00Z`).getUTCDay();
}

const SERVICE = {
  id: 'svc-1',
  serviceCode: 'SVC-0001',
  serviceName: 'Khám tổng quát',
  standardDuration: 30,
  price: 200000,
  status: 'ACTIVE' as const,
  ...TIMESTAMPS,
};

function shift(fields: Partial<MockTenantShift> = {}): MockTenantShift {
  return {
    id: 'shift-1',
    staffId: 'sp-1',
    staffCode: 'STAFF-0002',
    staffFullName: 'Lê Minh Tuấn',
    serviceId: 'svc-1',
    serviceName: 'Khám tổng quát',
    workDate: vnDate(),
    shiftStart: '08:00:00',
    shiftEnd: '12:00:00',
    status: 'SCHEDULED',
    createdAt: TIMESTAMPS.createdAt,
    ...fields,
  };
}

function slot(
  start: string,
  end: string,
  status: MockTenantSlot['status'],
  bookedCount: number,
  availableCount: number,
  workDate = vnDate()
): MockTenantSlot {
  return {
    id: `slot-${workDate}-${start}`,
    serviceId: 'svc-1',
    serviceName: 'Khám tổng quát',
    workDate,
    slotStart: `${start}:00`,
    slotEnd: `${end}:00`,
    capacityPerSlot: 2,
    bookedCount,
    availableCount,
    status,
  };
}

test.beforeAll(async () => {
  tenant = createTenantAdminMockState();
  const tenantRoutes = createMockTenantAdminRoutes(tenant);
  servers = await startE2eServers({
    extraRouteHandlers: [
      async ({ request, response, pathName, readJsonBody, writeJson }) => {
        const key = `${request.method} ${pathName}`;
        const reply = overrides.get(key);
        if (!reply) {
          return false;
        }
        calls.push({ key, body: await readJsonBody(request) });
        writeJson(response, reply.status, reply.body);
        return true;
      },
      ...tenantRoutes,
    ],
  });
});

test.afterAll(async () => {
  await servers?.stop();
});

test.beforeEach(async ({ context }) => {
  servers.resetState();
  resetTenantAdminMockState(tenant);
  overrides.clear();
  calls.length = 0;
  await context.clearCookies();

  tenant.services = [{ ...SERVICE }];
  tenant.staff = [
    {
      id: 'sp-1',
      staffCode: 'STAFF-0002',
      keycloakUserId: null,
      fullName: 'Lê Minh Tuấn',
      email: 'tuan@pk-alpha.vn',
      phoneNumber: '0912345678',
      role: 'SPECIALIST',
      status: 'ACTIVE',
      assignedServices: [{ ...SERVICE }],
      ...TIMESTAMPS,
    },
  ];
});

async function openSchedule(page: Page) {
  await page.goto(`${servers.baseUrl}/auth/callback?code=code-tenant-admin`);
  await page.waitForURL('**/pk-alpha/tenant');
  await page
    .getByRole('navigation')
    .getByRole('link', { name: /Lịch ca/ })
    .first()
    .click();
  await expect(page.getByRole('heading', { name: 'Lịch ca làm việc' })).toBeVisible();
  await expect(page.getByText('Lê Minh Tuấn').first()).toBeVisible();
}

async function openCreateShift(page: Page) {
  await openSchedule(page);
  await page.getByRole('button', { name: 'Tạo ca làm việc' }).click();
  const drawer = page.getByRole('dialog', { name: 'Tạo ca làm việc' });
  await expect(drawer.getByLabel('Dịch vụ')).toHaveValue('svc-1');
  return drawer;
}

function countShiftPosts(page: Page): () => number {
  let count = 0;
  page.on('request', (request) => {
    if (request.method() === 'POST' && request.url().endsWith('/api/tenant/calendar/shifts')) {
      count += 1;
    }
  });
  return () => count;
}

test.describe('F03 – Lịch làm việc và chính sách đặt hẹn', () => {
  test('F03-001 Lưới lịch làm việc theo tuần', async ({ page }) => {
    tenant.shifts = [shift()];
    await openSchedule(page);

    await expect(page.getByRole('button', { name: 'Tạo ca làm việc' })).toBeVisible();
    const headers = page.getByRole('columnheader');
    await expect(headers).toHaveCount(8);
    await expect(headers.nth(1)).toContainText('T2');
    await expect(headers.nth(7)).toContainText('CN');

    const row = page.locator('tbody tr', { hasText: 'Lê Minh Tuấn' });
    await expect(row.locator('td')).toHaveCount(8);
    await expect(row.locator('[data-shift-status="SCHEDULED"]')).toContainText('08:00–12:00');

    // Cột hôm nay có nền riêng so với các cột ngày khác.
    const background = (index: number) =>
      headers.nth(index).evaluate((cell) => getComputedStyle(cell).backgroundColor);
    const todayIndex = weekday(vnDate()) || 7;
    await expect(headers.nth(todayIndex)).toContainText(dayMonth(vnDate()));
    expect(await background(todayIndex)).not.toBe(await background(todayIndex === 7 ? 6 : 7));

    // Tuần trước: mọi ngày đã qua đều bị làm mờ; tuần sau: không bị làm mờ.
    const opacity = (index: number) =>
      headers.nth(index).evaluate((cell) => Number(getComputedStyle(cell).opacity));
    await page.getByRole('button', { name: 'Tuần trước' }).click();
    await expect(headers.nth(todayIndex)).toContainText(dayMonth(vnDate(-7)));
    expect(await opacity(7)).toBeLessThan(1);
    await page.getByRole('button', { name: 'Hôm nay' }).click();
    await page.getByRole('button', { name: 'Tuần sau' }).click();
    await expect(headers.nth(todayIndex)).toContainText(dayMonth(vnDate(7)));
    expect(await opacity(1)).toBe(1);
  });

  test('F03-002 Biểu mẫu tạo ca trực', async ({ page }) => {
    const drawer = await openCreateShift(page);
    await expect(drawer.getByLabel('Điểm phục vụ')).toHaveValue('sp-1');
    await expect(drawer.getByLabel('Dịch vụ').locator('option')).toHaveText([
      'Khám tổng quát (30 phút)',
    ]);
    await expect(drawer.getByLabel('Ngày làm việc')).toHaveValue(vnDate());
    await expect(drawer.getByLabel('Ngày làm việc')).toHaveAttribute('min', vnDate());
    await expect(drawer.getByLabel('Giờ bắt đầu')).toBeEditable();
    await expect(drawer.getByLabel('Giờ kết thúc')).toBeEditable();
    await expect(drawer.getByRole('button', { name: 'Tạo ca làm việc' })).toBeEnabled();
    await drawer.getByRole('button', { name: 'Hủy' }).click();
    await expect(drawer).toHaveCount(0);
  });

  test('F03-003 Chi tiết ca trực và các khung giờ', async ({ page }) => {
    tenant.shifts = [shift()];
    tenant.slots = [
      slot('08:00', '08:30', 'AVAILABLE', 0, 2),
      slot('08:30', '09:00', 'HOLDING', 1, 0),
      slot('09:00', '09:30', 'BOOKED', 2, 0),
    ];
    await openSchedule(page);
    const card = page.locator('[data-shift-status="SCHEDULED"]');
    await expect(card).toContainText('08:00–12:00');
    await expect(card).toContainText('Khám tổng quát');
    await expect(card.getByRole('button', { name: 'Hủy ca 08:00' })).toBeVisible();

    await page.getByRole('button', { name: 'Kiểm tra khung giờ' }).click();
    const drawer = page.getByRole('dialog', { name: 'Kiểm tra khung giờ' });
    await expect(drawer.getByLabel('Dịch vụ')).toHaveValue('svc-1');
    await expect(drawer.getByLabel('Ngày')).toHaveValue(vnDate());
    await expect(drawer).toContainText(/08:00 – 08:30\s*Đã đặt 0 \/ 2 · Còn trống 2/);
    await expect(drawer).toContainText(/08:30 – 09:00\s*Đã đặt 1 \/ 2 · Còn trống 0/);
    await expect(drawer).toContainText(/09:00 – 09:30\s*Đã đặt 2 \/ 2 · Còn trống 0/);
  });

  test('F03-004 Mục chính sách đặt hẹn', async ({ page }) => {
    overrides.set(`GET ${SETTINGS_API}`, {
      status: 200,
      body: {
        success: true,
        data: {
          minLeadTimeHours: 4,
          maxAdvanceBookingDays: 14,
          cancellationDeadlineHours: 6,
          specialistSelectionMode: 'NONE',
        },
      },
    });
    await openSchedule(page);
    await page.getByRole('button', { name: 'Chính sách đặt hẹn' }).click();
    const drawer = page.getByRole('dialog', { name: 'Chính sách đặt hẹn' });
    await expect(drawer.getByLabel('Thời gian đặt trước tối thiểu (giờ)')).toHaveValue('4');
    await expect(drawer.getByLabel('Số ngày đặt trước tối đa (ngày)')).toHaveValue('14');
    await expect(drawer.getByLabel('Thời hạn khách tự hủy trước giờ hẹn (giờ)')).toHaveValue('6');
    await expect(drawer.getByRole('button', { name: 'Lưu chính sách' })).toBeEnabled();
  });

  test('F03-005 Bước chọn ngày & khung giờ trên widget', async ({ page }) => {
    test.setTimeout(60_000);
    const tomorrow = new Date(Date.now() + DAY_MS).toISOString().slice(0, 10);
    await page.goto(`${servers.baseUrl}/pk-alpha/widget`);
    await page.getByRole('button', { name: 'Xác thực bằng email' }).click({ timeout: 20_000 });
    await page.getByLabel('Email nhận mã').fill('khach@example.vn');
    await page.getByRole('button', { name: 'Gửi mã xác minh' }).click();
    await page.getByLabel('Mã xác minh (6 chữ số)').fill('123456');
    await page.getByRole('button', { name: 'Xác nhận mã' }).click();
    await page.getByRole('button', { name: 'Đặt lịch hẹn cho Khám tổng quát' }).click();

    const steps = page.getByRole('navigation', { name: 'Các bước đặt lịch hẹn' });
    await expect(steps.getByRole('listitem')).toHaveText([
      /Dịch vụ & điểm phục vụ/,
      /Chọn khung giờ/,
      /Thông tin liên hệ/,
    ]);

    // Dải ngày: hôm nay không có khung giờ (mock trả danh sách rỗng) nên bị khóa.
    const dates = page.getByRole('radiogroup', { name: 'Chọn ngày hẹn' });
    await expect(page.getByText('Đang kiểm tra ngày còn khung giờ trống...')).toHaveCount(0, {
      timeout: 15_000,
    });
    await expect(dates.getByRole('radio').first()).toBeDisabled();

    // Một khung còn chỗ, một khung đang giữ hết sức chứa và một khung đã kín. Mock của repo luôn trả
    // khung trống nên trạng thái được sửa trên phản hồi thật của BFF.
    await page.route('**/api/public/pk-alpha/slots?**', async (route) => {
      const response = await route.fetch();
      const body = (await response.json()) as { data: Array<Record<string, unknown>> };
      const [base] = body.data;
      body.data = [
        { ...base, bookedCount: 1, availableCount: 1 },
        {
          ...base,
          id: 'slot-holding',
          slotStart: '09:30:00',
          slotEnd: '10:00:00',
          availableCount: 0,
          status: 'HOLDING',
        },
        {
          ...base,
          id: 'slot-booked',
          slotStart: '10:00:00',
          slotEnd: '10:30:00',
          bookedCount: 2,
          availableCount: 0,
          status: 'BOOKED',
        },
      ];
      await route.fulfill({ response, json: body });
    });
    const tomorrowRadio = dates.getByRole('radio', { name: new RegExp(tomorrow) });
    if ((await tomorrowRadio.count()) === 0) {
      await page.getByRole('button', { name: 'Tháng sau' }).click();
    }
    await tomorrowRadio.click();

    await expect(page.getByRole('button', { name: /09:00 - 09:30/ })).toContainText('Còn 1 chỗ');
    await expect(page.getByRole('button', { name: /09:00 - 09:30/ })).toBeEnabled();
    for (const full of [/09:30 - 10:00/, /10:00 - 10:30/]) {
      await expect(page.getByRole('button', { name: full, disabled: false })).toHaveCount(0);
    }
    await expect(
      page.getByText(/10:00 - 10:30/).first(),
      'UI-01 yêu cầu ô đã kín vẫn hiện trên lưới, nền xám và bị khóa'
    ).toBeVisible();

    await page.getByRole('button', { name: 'Thay đổi' }).click();
    await expect(page.getByRole('radiogroup', { name: 'Dịch vụ' })).toBeVisible();
  });

  test('F03-024 Không chỉnh sửa ca trong quá khứ', async ({ page }) => {
    tenant.shifts = [shift({ workDate: vnDate(-7) }), shift({ id: 'shift-2' })];
    await openSchedule(page);
    await expect(page.getByRole('button', { name: 'Hủy ca 08:00' })).toBeVisible();

    await page.getByRole('button', { name: 'Tuần trước' }).click();
    const past = page.locator('[data-shift-status]');
    await expect(past).toHaveCount(1);
    await expect(past).toContainText('08:00–12:00');
    await expect(past.getByRole('button')).toHaveCount(0);
    await past.click();
    await expect(page.getByRole('dialog')).toHaveCount(0);
    await expect(page.getByRole('alertdialog')).toHaveCount(0);
  });

  test('F03-027 Cảnh báo ca ngắn hơn T_standard ngay khi chọn giờ', async ({ page }) => {
    const drawer = await openCreateShift(page);
    const submit = drawer.getByRole('button', { name: 'Tạo ca làm việc' });
    await drawer.getByLabel('Giờ bắt đầu').fill('08:00');
    await drawer.getByLabel('Giờ kết thúc').fill('08:29');
    await expect(drawer.getByText(/phải đạt tối thiểu 30 phút/)).toBeVisible();
    await expect(submit).toBeDisabled();

    await drawer.getByLabel('Giờ kết thúc').fill('08:30');
    await expect(drawer.getByText(/phải đạt tối thiểu 30 phút/)).toHaveCount(0);
    await expect(submit).toBeEnabled();
  });

  test('F03-028 Rút ngắn ca dưới T_standard: thông báo nêu đúng thời lượng tối thiểu', async ({
    page,
  }) => {
    tenant.shifts = [shift()];
    overrides.set(`PUT ${SHIFTS_API}/shift-1`, {
      status: 400,
      body: {
        success: false,
        errorCode: 'CAL_009',
        message:
          'Tổng thời lượng của ca (20 phút) tối thiểu phải lớn hơn hoặc bằng thời lượng phục vụ chuẩn (30 phút) của dịch vụ mà nhân viên đó đảm nhiệm.',
      },
    });
    await openSchedule(page);
    await page.getByRole('button', { name: 'Chỉnh sửa giờ ca 08:00' }).click();
    const drawer = page.getByRole('dialog', { name: 'Chỉnh sửa giờ ca làm việc' });
    await drawer.getByLabel('Giờ kết thúc').fill('08:20');
    await drawer.getByRole('button', { name: 'Lưu giờ mới' }).click();

    await expect(drawer.getByRole('alert')).toContainText('tối thiểu');
    await expect(
      drawer.getByRole('alert'),
      'T_standard của dịch vụ là 30 phút, 20 phút là thời lượng ca vừa nhập'
    ).toContainText('tối thiểu 30 phút');
  });

  test('F03-029 Tạo ca trùng: thông báo nêu giờ của ca đã có', async ({ page }) => {
    overrides.set(`POST ${SHIFTS_API}`, {
      status: 409,
      body: {
        success: false,
        errorCode: 'CAL_010',
        message:
          'Nhân viên đã được phân công ca trực khác từ 10:00 đến 14:00 trong ngày này. Vui lòng kiểm tra lại.',
      },
    });
    const drawer = await openCreateShift(page);
    await drawer.getByLabel('Giờ bắt đầu').fill('13:00');
    await drawer.getByLabel('Giờ kết thúc').fill('16:00');
    await drawer.getByRole('button', { name: 'Tạo ca làm việc' }).click();

    await expect(drawer.getByRole('alert')).toContainText('trùng');
    await expect(
      drawer.getByRole('alert'),
      'REQ-CAL-01: cảnh báo phải nêu ca đã có từ 10:00 đến 14:00'
    ).toContainText(/10:00.*14:00/);
  });

  test('F03-030 Hủy ca đã có lịch hẹn: cảnh báo nêu số lịch hẹn và cách xử lý', async ({
    page,
  }) => {
    tenant.shifts = [shift()];
    tenant.slots = [
      slot('08:00', '08:30', 'AVAILABLE', 1, 1),
      slot('08:30', '09:00', 'BOOKED', 2, 0),
    ];
    await openSchedule(page);
    await page.getByRole('button', { name: 'Hủy ca 08:00' }).click();
    const dialog = page.getByRole('alertdialog');

    await expect(dialog.getByRole('button', { name: 'Xác nhận hủy ca' })).toBeDisabled();
    await expect(dialog.getByRole('alert')).toContainText('lịch hẹn');
    await expect(
      dialog.getByRole('alert'),
      'REQ-CAL-04: cảnh báo phải nêu ca hiện có 3 lịch hẹn đã xác nhận'
    ).toContainText('3 lịch hẹn');
    await expect(dialog.getByRole('alert')).toContainText(/hủy lịch hẹn|điều chuyển/);
  });

  test('F03-031 Bỏ trống giờ bắt đầu khi tạo ca phải báo lỗi', async ({ page }) => {
    const posts = countShiftPosts(page);
    const drawer = await openCreateShift(page);
    await drawer.getByLabel('Giờ bắt đầu').fill('');
    await drawer.getByRole('button', { name: 'Tạo ca làm việc' }).click();

    await expect(
      drawer.getByText('Giờ bắt đầu không hợp lệ.'),
      'Nhấn "Tạo ca làm việc" không gửi yêu cầu và cũng không hiển thị lỗi nào'
    ).toBeVisible();
    expect(posts()).toBe(0);
  });

  test('F03-032 Tạo ca lặp lại theo thứ trong tuần', async ({ page }) => {
    overrides.set(`POST ${SHIFTS_API}`, { status: 201, body: { success: true, data: [] } });
    // Chọn thứ Hai kế tiếp làm ngày bắt đầu để kết quả không phụ thuộc ngày chạy.
    const monday = vnDate(8 - (weekday(vnDate()) || 7));
    const addDays = (days: number) =>
      new Date(Date.parse(`${monday}T00:00:00Z`) + days * DAY_MS).toISOString().slice(0, 10);

    const drawer = await openCreateShift(page);
    await expect(drawer.getByText('Sẽ tạo 1 ca')).toBeVisible();
    await drawer.getByLabel('Ngày làm việc').fill(monday);
    await drawer.getByLabel(/Lặp lại đến ngày/).fill(addDays(13));
    await expect(drawer.getByText('Sẽ tạo 14 ca')).toBeVisible();
    await drawer.getByRole('button', { name: 'T2', exact: true }).click();
    await drawer.getByRole('button', { name: 'T4', exact: true }).click();
    await expect(drawer.getByText('Sẽ tạo 4 ca')).toBeVisible();
    await drawer.getByRole('button', { name: 'Tạo ca làm việc' }).click();

    await expect(drawer).toHaveCount(0);
    expect(calls.filter((call) => call.key.startsWith('POST'))).toEqual([
      {
        key: `POST ${SHIFTS_API}`,
        body: {
          staffId: 'sp-1',
          serviceId: 'svc-1',
          workDate: monday,
          shiftStart: '08:00:00',
          shiftEnd: '12:00:00',
          repeatUntil: addDays(13),
          repeatDays: ['MONDAY', 'WEDNESDAY'],
        },
      },
    ]);
  });

  test('F03-033 Không tải được khung giờ phải báo lỗi, không báo "không có khung giờ"', async ({
    page,
  }) => {
    overrides.set('GET /api/v1/calendar/slots', {
      status: 500,
      body: { success: false, errorCode: 'SYS_005', message: 'Database error' },
    });
    await openSchedule(page);
    await page.getByRole('button', { name: 'Kiểm tra khung giờ' }).click();
    const drawer = page.getByRole('dialog', { name: 'Kiểm tra khung giờ' });
    await expect(drawer.getByLabel('Dịch vụ')).toHaveValue('svc-1');
    await expect(drawer.getByText('Đang tải danh sách khung giờ…')).toHaveCount(0, {
      timeout: 15_000,
    });

    await expect(
      drawer.getByText('Không có khung giờ nào được tạo cho ngày đã chọn.'),
      'API khung giờ lỗi 500 nhưng ngăn kéo báo như thể ngày này chưa có khung giờ'
    ).toHaveCount(0);
    await expect(drawer.getByRole('alert')).toBeVisible();
  });

  test('F03-034 Lưu chính sách đặt hẹn: chặn giá trị âm, lưu giá trị hợp lệ', async ({ page }) => {
    const settings = {
      minLeadTimeHours: 2,
      maxAdvanceBookingDays: 30,
      cancellationDeadlineHours: 12,
      specialistSelectionMode: 'OPTIONAL',
    };
    const saved = { ...settings, minLeadTimeHours: 4, maxAdvanceBookingDays: 14 };
    overrides.set(`GET ${SETTINGS_API}`, { status: 200, body: { success: true, data: settings } });
    overrides.set(`PUT ${SETTINGS_API}`, { status: 200, body: { success: true, data: saved } });
    await openSchedule(page);
    await page.getByRole('button', { name: 'Chính sách đặt hẹn' }).click();
    const drawer = page.getByRole('dialog', { name: 'Chính sách đặt hẹn' });
    const lead = drawer.getByLabel('Thời gian đặt trước tối thiểu (giờ)');
    const advance = drawer.getByLabel('Số ngày đặt trước tối đa (ngày)');
    await expect(advance).toHaveValue('30');

    await lead.fill('-3');
    await advance.fill('0');
    await drawer.getByRole('button', { name: 'Lưu chính sách' }).click();
    await expect(drawer.getByText('Thời gian đặt trước tối thiểu không được âm.')).toBeVisible();
    await expect(
      drawer.getByText('Số ngày đặt trước tối đa phải từ 1 ngày trở lên.')
    ).toBeVisible();
    expect(calls.filter((call) => call.key.startsWith('PUT'))).toEqual([]);

    await lead.fill('4');
    await advance.fill('14');
    await drawer.getByRole('button', { name: 'Lưu chính sách' }).click();
    await expect(drawer.getByText('Đã lưu chính sách đặt hẹn thành công.')).toBeVisible();
    expect(calls.filter((call) => call.key.startsWith('PUT'))).toEqual([
      { key: `PUT ${SETTINGS_API}`, body: saved },
    ]);
  });
});
