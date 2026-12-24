/**
 * Lab 4 – Thực thi ca kiểm thử hộp đen F01 (Tổ chức) trên giao diện frontend thật:
 * trang đăng ký /register và cổng nền tảng /admin/tenants (REQ-TNT-01…06, UI-05).
 * Repo NextTurn frontend, branch main, commit 1c7035c. Backend + Keycloak được giả lập bằng
 * e2e/support/* của repo; các phản hồi lỗi cần thêm được khai báo trong `overrides` bên dưới.
 * Cách chạy: chép vào <frontend>/e2e/lab4/ rồi `npx playwright test e2e/lab4 --project=desktop-chromium`.
 */
import { expect, type Page, test } from '@playwright/test';

import { type E2eServerHandle, startE2eServers } from '../support/e2e-harness';
import {
  createMockPlatformRoutes,
  createPlatformMockState,
  type MockPlatformTenant,
  type PlatformMockState,
  resetPlatformMockState,
} from '../support/mock-platform-routes';

interface MockReply {
  status: number;
  body: unknown;
}

let servers: E2eServerHandle;
let platform: PlatformMockState;
/** Phản hồi riêng cho từng ca, khóa "<METHOD> <đường dẫn backend>"; ưu tiên hơn mock mặc định. */
const overrides = new Map<string, MockReply>();
const backendCalls: Array<{ key: string; body: Record<string, unknown> }> = [];

const TENANTS_API = '/api/v1/central/tenants';
const QUOTA = { maxStaffs: 20, dailyTicketQuota: 500, maxServices: 30, maxAppointments: 1000 };

function tenant(overridesFields: Partial<MockPlatformTenant>): MockPlatformTenant {
  return {
    id: 't-alpha',
    tenantCode: 'pk-alpha',
    tenantName: 'Phòng khám Alpha',
    adminEmail: 'admin@pk-alpha.vn',
    phoneNumber: '0901234567',
    status: 'ACTIVE',
    activeStaffCount: 7,
    todayTicketsCount: 42,
    quotas: { ...QUOTA },
    createdAt: '2026-11-03T08:00:00Z',
    updatedAt: '2026-11-03T08:00:00Z',
    ...overridesFields,
  };
}

const pendingTenant = () =>
  tenant({
    id: 't-pending',
    tenantCode: 'pk-cho-duyet',
    tenantName: 'Phòng khám Chờ Duyệt',
    adminEmail: 'chu@pk-cho-duyet.vn',
    phoneNumber: '0987654321',
    status: 'PENDING_APPROVAL',
    activeStaffCount: 0,
    todayTicketsCount: 0,
    quotas: null,
  });

test.beforeAll(async () => {
  platform = createPlatformMockState();
  servers = await startE2eServers({
    extraRouteHandlers: [
      async ({ request, response, pathName, readJsonBody, writeJson }) => {
        const key = `${request.method} ${pathName}`;
        const reply = overrides.get(key);
        if (!reply) {
          return false;
        }
        backendCalls.push({ key, body: await readJsonBody(request) });
        writeJson(response, reply.status, reply.body);
        return true;
      },
      ...createMockPlatformRoutes(platform),
    ],
  });
});

test.afterAll(async () => {
  await servers?.stop();
});

test.beforeEach(async ({ context }) => {
  servers.resetState();
  resetPlatformMockState(platform);
  overrides.clear();
  backendCalls.length = 0;
  await context.clearCookies();
});

async function openTenants(page: Page, tenants: MockPlatformTenant[]) {
  platform.tenants = tenants;
  await page.goto(`${servers.baseUrl}/auth/callback?code=code-superadmin`);
  await page.waitForURL('**/admin');
  await page.getByRole('link', { name: /^Cơ sở/ }).click();
  await page.waitForURL('**/admin/tenants');
  await expect(page.getByRole('heading', { name: 'Quản lý cơ sở' })).toBeVisible();
}

const rowOf = (page: Page, name: string) => page.locator('tbody tr', { hasText: name });

async function fillRegistration(page: Page, tenantCode = 'pk-sai-gon') {
  await page.getByLabel('Tên cơ sở *').fill('Phòng khám Đa khoa Sài Gòn');
  await page.getByLabel('Mã cơ sở *').fill(tenantCode);
  await page.getByLabel('Email quản trị *').fill('admin@saigonclinic.vn');
  await page.getByLabel('Số điện thoại liên hệ *').fill('0912345678');
}

const submitRegistration = (page: Page) => page.getByRole('button', { name: 'Gửi hồ sơ đăng ký' });

test.describe('F01 – Giao diện quản lý tổ chức', () => {
  test('F01-001 Trang danh sách tổ chức', async ({ page }) => {
    const many = [...Array(21).keys()].map((index) => {
      const seq = String(index + 1).padStart(2, '0');
      return tenant({ id: `t-${seq}`, tenantCode: `pk-${seq}`, tenantName: `Phòng khám ${seq}` });
    });
    many[1].status = 'SUSPENDED';
    await openTenants(page, many);

    await expect(page.getByRole('searchbox', { name: 'Tìm kiếm cơ sở' })).toHaveAttribute(
      'placeholder',
      'Tìm theo tên hoặc mã cơ sở...'
    );
    const filters = page.getByRole('tablist', { name: 'Lọc cơ sở theo trạng thái' });
    for (const label of ['Tất cả', 'Hoạt động', 'Tạm ngưng', 'Chờ phê duyệt']) {
      await expect(filters.getByRole('tab', { name: label, exact: true })).toBeVisible();
    }
    await expect(page.getByRole('button', { name: 'Tạo cơ sở mới' })).toBeVisible();

    const first = rowOf(page, 'Phòng khám 01');
    await expect(first).toContainText('pk-01');
    await expect(first).toContainText('Hoạt động');
    await expect(first).toContainText('42');
    await expect(first).toContainText('7 / 20');
    await expect(first).toContainText('500');
    await expect(first.getByRole('button', { name: 'Tạm ngưng' })).toBeVisible();
    const suspended = rowOf(page, 'Phòng khám 02');
    await expect(suspended).toContainText('Tạm ngưng');
    await expect(suspended.getByRole('button', { name: 'Kích hoạt' })).toBeVisible();

    await expect(page.locator('tbody tr')).toHaveCount(20);
    await expect(page.getByText('Tổng số: 21 cơ sở · Trang 1/2')).toBeVisible();

    // UI-05: bảng danh sách tổ chức phải có cột "Ngày khởi tạo".
    await expect(
      page.getByRole('columnheader', { name: /Ngày (khởi )?tạo/ }),
      'UI-05 yêu cầu cột "Ngày khởi tạo" trong bảng danh sách tổ chức'
    ).toBeVisible();
  });

  test('F01-002 Biểu mẫu "Thêm tổ chức"', async ({ page }) => {
    await openTenants(page, [tenant({})]);
    await page.getByRole('button', { name: 'Tạo cơ sở mới' }).click();

    const dialog = page.getByRole('dialog');
    await expect(dialog).toContainText('Tạo cơ sở trực tiếp');
    for (const label of ['Tên cơ sở *', 'Mã cơ sở *', 'Email quản trị *', 'Số điện thoại *']) {
      await expect(dialog.getByLabel(label)).toBeEditable();
    }
    await expect(dialog.getByRole('button', { name: 'Tạo cơ sở' })).toBeEnabled();
    await dialog.getByRole('button', { name: 'Hủy' }).click();
    await expect(dialog).toHaveCount(0);
  });

  test('F01-003 Trang đăng ký đối tác', async ({ page }) => {
    await page.goto(`${servers.baseUrl}/login`);
    await page.locator('a[href="/register"]').first().click();
    await page.waitForURL('**/register');

    await expect(
      page.getByRole('heading', { name: 'Đăng ký cơ sở mới trên nền tảng' })
    ).toBeVisible();
    for (const label of [
      'Tên cơ sở *',
      'Mã cơ sở *',
      'Email quản trị *',
      'Số điện thoại liên hệ *',
    ]) {
      await expect(page.getByLabel(label)).toBeEditable();
    }
    await expect(
      page.getByText('3–30 ký tự gồm chữ thường, chữ số và dấu gạch ngang.')
    ).toBeVisible();
    await expect(submitRegistration(page)).toBeEnabled();

    await page.getByRole('link', { name: 'Đăng nhập cổng nhân sự' }).click();
    await page.waitForURL('**/login');
  });

  test('F01-004 Trang phê duyệt hồ sơ', async ({ page }) => {
    await openTenants(page, [tenant({}), pendingTenant()]);
    const tab = page.getByRole('tab', { name: /Chờ phê duyệt/ });
    await expect(tab.locator('[data-tab-pending-count]')).toHaveText('1');
    await tab.click();

    await expect(page.locator('tbody tr')).toHaveCount(1);
    const row = rowOf(page, 'Phòng khám Chờ Duyệt');
    await expect(row).toContainText('pk-cho-duyet');
    await expect(row).toContainText('Chờ phê duyệt');
    await expect(row.getByRole('button', { name: 'Từ chối' })).toBeVisible();
    await expect(row.getByRole('button', { name: 'Phê duyệt' })).toBeVisible();

    await row.getByRole('button', { name: /Phòng khám Chờ Duyệt/ }).click();
    const detail = page.getByRole('dialog');
    await expect(detail).toContainText('chu@pk-cho-duyet.vn');
    await expect(detail).toContainText('0987654321');
    await expect(detail.getByRole('button', { name: 'Từ chối' })).toBeVisible();
    await expect(detail.getByRole('button', { name: 'Phê duyệt' })).toBeVisible();
  });

  test('F01-005 Hộp thoại "Cấu hình hạn ngạch"', async ({ page }) => {
    await openTenants(page, [tenant({})]);
    await rowOf(page, 'Phòng khám Alpha')
      .getByRole('button', { name: 'Điều chỉnh hạn ngạch' })
      .click();

    const dialog = page.getByRole('dialog');
    await expect(dialog).toContainText('Phòng khám Alpha');
    await expect(dialog.getByLabel('Hạn ngạch nhân sự tối đa')).toHaveValue('20');
    await expect(dialog.locator('#quota-dailyTicketQuota')).toHaveValue('500');
    await expect(dialog.locator('#quota-maxServices')).toHaveValue('30');
    await expect(dialog.locator('#quota-maxAppointments')).toHaveValue('1000');
    await expect(dialog.getByRole('checkbox', { name: /Không giới hạn/ })).toHaveCount(3);
    await expect(dialog.getByRole('button', { name: 'Lưu hạn ngạch' })).toBeEnabled();
    await expect(dialog.getByRole('button', { name: 'Đóng' }).last()).toBeVisible();
  });

  test('F01-025 Hủy thao tác tạm ngừng', async ({ page }) => {
    overrides.set(`POST ${TENANTS_API}/t-alpha/suspend`, { status: 200, body: { success: true } });
    await openTenants(page, [tenant({})]);
    const row = rowOf(page, 'Phòng khám Alpha');
    await row.getByRole('button', { name: 'Tạm ngưng' }).click();

    const dialog = page.getByRole('dialog');
    await expect(dialog).toContainText('Nhân sự sẽ không thể đăng nhập');
    await dialog.getByRole('button', { name: 'Hủy' }).click();

    await expect(dialog).toHaveCount(0);
    await expect(row.locator('[data-status="ACTIVE"]')).toBeVisible();
    expect(backendCalls).toHaveLength(0);
  });

  test('F01-030 Trang đăng ký báo lỗi định dạng ngay dưới ô nhập', async ({ page }) => {
    await page.goto(`${servers.baseUrl}/register`);
    await fillRegistration(page);

    const cases: Array<[string, string, string]> = [
      ['Mã cơ sở *', 'PK_Tam Duc', 'Mã cơ sở chỉ gồm chữ thường, chữ số và dấu gạch ngang (-).'],
      ['Tên cơ sở *', 'PK', 'Tên cơ sở phải từ 3 đến 150 ký tự.'],
      ['Email quản trị *', 'admin@', 'Email quản trị không đúng định dạng.'],
      ['Số điện thoại liên hệ *', '091234567', 'Số điện thoại liên hệ phải gồm đúng 10 chữ số.'],
    ];
    for (const [label, value, message] of cases) {
      const input = page.getByLabel(label);
      await input.fill(value);
      await expect(input.locator('xpath=..').getByRole('alert')).toHaveText(message);
    }

    await submitRegistration(page).click();
    await expect(page.locator('main form [role="alert"]')).toHaveCount(4);
    expect(platform.registerCalls).toHaveLength(0);
  });

  test('F01-031 Đăng ký trùng mã hoặc email: báo lỗi và giữ nguyên dữ liệu đã nhập', async ({
    page,
  }) => {
    overrides.set('POST /api/v1/public/tenants/register', {
      status: 409,
      body: { success: false, errorCode: 'TENANT_010', message: 'Mã định danh tổ chức ...' },
    });
    await page.goto(`${servers.baseUrl}/register`);
    await fillRegistration(page, 'pk-alpha');
    await submitRegistration(page).click();

    await expect(page.locator('main').getByRole('alert')).toHaveText(
      'Mã cơ sở hoặc email quản trị đã được đăng ký.'
    );
    await expect(page.getByLabel('Tên cơ sở *')).toHaveValue('Phòng khám Đa khoa Sài Gòn');
    await expect(page.getByLabel('Mã cơ sở *')).toHaveValue('pk-alpha');
    await expect(page.getByLabel('Email quản trị *')).toHaveValue('admin@saigonclinic.vn');
    await expect(page.locator('[data-registration-confirmation]')).toHaveCount(0);
  });

  test('F01-032 Mất kết nối khi gửi đăng ký rồi gửi lại thành công', async ({ page }) => {
    await page.route('**/api/register', (route) => route.abort('connectionfailed'), { times: 1 });
    await page.goto(`${servers.baseUrl}/register`);
    await fillRegistration(page);
    await submitRegistration(page).click();

    await expect(page.locator('main').getByRole('alert')).toContainText('Không thể kết nối');
    await expect(page.getByLabel('Mã cơ sở *')).toHaveValue('pk-sai-gon');

    await submitRegistration(page).click();
    const confirmation = page.locator('[data-registration-confirmation="true"]');
    await expect(confirmation).toContainText('Chờ phê duyệt');
    await expect(confirmation).toContainText('pk-sai-gon');
    expect(platform.registerCalls).toHaveLength(1);
  });

  test('F01-033 Phê duyệt thất bại do lỗi hệ thống phải có thông báo lỗi', async ({ page }) => {
    overrides.set(`POST ${TENANTS_API}/t-pending/approve`, {
      status: 500,
      body: { success: false, errorCode: 'TENANT_011', message: 'Keycloak sync failed' },
    });
    await openTenants(page, [pendingTenant()]);
    const row = rowOf(page, 'Phòng khám Chờ Duyệt');
    const responded = page.waitForResponse('**/api/admin/tenants/t-pending/approve');
    await row.getByRole('button', { name: 'Phê duyệt' }).click();
    expect((await responded).status()).toBe(500);

    await expect(row.getByRole('button', { name: 'Phê duyệt' })).toBeEnabled();
    await expect(row).toContainText('Chờ phê duyệt');
    await expect(
      page.locator('main').getByRole('alert'),
      'Phê duyệt lỗi 500 nhưng màn hình không hiển thị thông báo nào'
    ).toBeVisible();
  });

  test('F01-034 Không tải được danh sách tổ chức phải báo lỗi, không báo "không có cơ sở"', async ({
    page,
  }) => {
    overrides.set(`GET ${TENANTS_API}`, {
      status: 500,
      body: { success: false, errorCode: 'SYS_005', message: 'Database error' },
    });
    await openTenants(page, [tenant({})]);
    await expect(page.getByText('Đang tải danh sách cơ sở...')).toHaveCount(0, { timeout: 15_000 });

    await expect(
      page.getByText('Không có cơ sở nào phù hợp với bộ lọc hiện tại.'),
      'API danh sách lỗi 500 nhưng bảng báo như thể không có dữ liệu'
    ).toHaveCount(0);
    await expect(page.locator('main').getByRole('alert')).toBeVisible();
  });

  test('F01-035 Thêm tổ chức với hạn ngạch bằng 0 phải báo lỗi tại ô hạn ngạch', async ({
    page,
  }) => {
    overrides.set(`POST ${TENANTS_API}`, {
      status: 201,
      body: { success: true, data: tenant({ id: 't-new', tenantCode: 'qa-test-a' }) },
    });
    await openTenants(page, [tenant({})]);
    await page.getByRole('button', { name: 'Tạo cơ sở mới' }).click();
    const dialog = page.getByRole('dialog');
    await dialog.getByLabel('Tên cơ sở *').fill('Tổ chức kiểm thử A');
    await dialog.getByLabel('Mã cơ sở *').fill('qa-test-a');
    await dialog.getByLabel('Email quản trị *').fill('admin@qa-test-a.vn');
    await dialog.getByLabel('Số điện thoại *').fill('0912345678');
    await dialog.getByLabel(/Nhân sự tối đa/).fill('0');
    await dialog.getByRole('button', { name: 'Tạo cơ sở' }).click();

    await expect(dialog.getByRole('button', { name: 'Tạo cơ sở' })).toBeEnabled();
    expect(backendCalls.filter((call) => call.key.startsWith('POST'))).toHaveLength(0);
    await expect(
      dialog.getByRole('alert'),
      'Biểu mẫu chặn gửi vì hạn ngạch sai nhưng không hiển thị lỗi nào'
    ).toBeVisible();
  });

  test('F01-036 Hồ sơ đã được quản trị viên khác xử lý', async ({ page }) => {
    const pending = pendingTenant();
    await openTenants(page, [pending]);
    const row = rowOf(page, 'Phòng khám Chờ Duyệt');
    await expect(row.getByRole('button', { name: 'Phê duyệt' })).toBeVisible();

    // Quản trị viên khác vừa phê duyệt trong lúc màn hình này còn mở.
    pending.status = 'ACTIVE';
    pending.quotas = { ...QUOTA };
    await row.getByRole('button', { name: 'Phê duyệt' }).click();

    await expect(page.locator('main').getByRole('status')).toContainText('Hồ sơ đã được xử lý');
    await expect(row.locator('[data-status="ACTIVE"]')).toBeVisible();
    await expect(row.getByRole('button', { name: 'Phê duyệt' })).toHaveCount(0);
    expect(platform.quotaPutCalls).toHaveLength(0);
  });

  test('F01-037 Bật/tắt "Không giới hạn" khi cấu hình hạn ngạch', async ({ page }) => {
    await openTenants(page, [tenant({})]);
    await rowOf(page, 'Phòng khám Alpha')
      .getByRole('button', { name: 'Điều chỉnh hạn ngạch' })
      .click();
    const dialog = page.getByRole('dialog');
    const ticketsUnlimited = dialog.getByRole('checkbox', {
      name: 'Không giới hạn Hạn ngạch vé mỗi ngày',
    });
    await dialog.locator('#quota-dailyTicketQuota').fill('750');
    await ticketsUnlimited.check();
    await expect(dialog.locator('#quota-dailyTicketQuota')).toHaveCount(0);
    await ticketsUnlimited.uncheck();
    await expect(dialog.locator('#quota-dailyTicketQuota')).toHaveValue('750');

    await dialog.getByRole('checkbox', { name: 'Không giới hạn Hạn ngạch dịch vụ' }).check();
    await dialog.getByRole('button', { name: 'Lưu hạn ngạch' }).click();

    await expect(page.locator('main').getByRole('status')).toContainText('Đã cập nhật hạn ngạch.');
    expect(platform.quotaPutCalls).toEqual([
      {
        tenantId: 't-alpha',
        body: { maxStaffs: 20, dailyTicketQuota: 750, maxServices: -1, maxAppointments: 1000 },
      },
    ]);
  });

  test('F01-038 Quản trị viên cơ sở không vào được cổng quản lý tổ chức', async ({ page }) => {
    platform.tenants = [
      tenant({ id: 't-beta', tenantCode: 'pk-beta', tenantName: 'Phòng khám Beta' }),
    ];
    await page.goto(`${servers.baseUrl}/auth/callback?code=code-tenant-admin`);
    await page.waitForURL('**/pk-alpha/tenant');
    await page.goto(`${servers.baseUrl}/admin/tenants`);

    await expect(page.getByText('Không có quyền truy cập')).toBeVisible();
    await expect(page.getByText('Phòng khám Beta')).toHaveCount(0);

    const api = await page.request.get(`${servers.baseUrl}/api/admin/tenants`);
    expect(api.status()).toBe(403);
    expect(await api.text()).not.toContain('pk-beta');
  });

  test('F01-039 Cổng nền tảng có tab nhật ký kiểm toán các thao tác trên tổ chức', async ({ page }) => {
    await openTenants(page, [
      tenant({ id: 't-beta', tenantCode: 'pk-beta', tenantName: 'Phòng khám Beta' }),
    ]);

    await expect(
      page.getByRole('link', { name: /nhật ký|kiểm toán/i }).or(page.getByRole('tab', { name: /nhật ký|kiểm toán/i })),
      'UI-05 yêu cầu tab nhật ký kiểm toán: thao tác, thời gian, người thực hiện, địa chỉ IP'
    ).toBeVisible();
  });
});
