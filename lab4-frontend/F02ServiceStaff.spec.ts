/**
 * Lab 4 – Thực thi ca kiểm thử hộp đen F02 (Dịch vụ và nhân viên) trên giao diện frontend thật:
 * /<mã cơ sở>/tenant/services và /<mã cơ sở>/tenant/staff (REQ-SVC-01…04, REQ-STAFF-01…03).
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
  type MockTenantService,
  type MockTenantStaff,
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
/** Mọi yêu cầu ghi (POST/PUT/DELETE) tới API dịch vụ và nhân viên của backend. */
const writes: Array<{ key: string; body: Record<string, unknown> }> = [];

const TIMESTAMPS = { createdAt: '2026-12-01T08:00:00Z', updatedAt: '2026-12-01T08:00:00Z' };

function service(fields: Partial<MockTenantService> = {}): MockTenantService {
  return {
    id: 'svc-1',
    serviceCode: 'SVC-0001',
    serviceName: 'Khám tổng quát',
    standardDuration: 30,
    price: 200000,
    status: 'ACTIVE',
    ...TIMESTAMPS,
    ...fields,
  };
}

function staff(fields: Partial<MockTenantStaff> = {}): MockTenantStaff {
  return {
    id: 'stf-1',
    staffCode: 'STAFF-0001',
    keycloakUserId: 'kc-1',
    fullName: 'Nguyễn Thị Hồng',
    email: 'hong@pk-alpha.vn',
    phoneNumber: '0901234567',
    role: 'COUNTER',
    status: 'ACTIVE',
    assignedServices: [],
    ...TIMESTAMPS,
    ...fields,
  };
}

const specialist = () =>
  staff({
    id: 'stf-2',
    staffCode: 'STAFF-0002',
    keycloakUserId: null,
    fullName: 'Lê Minh Tuấn',
    email: 'tuan@pk-alpha.vn',
    phoneNumber: '0912345678',
    role: 'SPECIALIST',
    assignedServices: [service()],
  });

test.beforeAll(async () => {
  tenant = createTenantAdminMockState();
  servers = await startE2eServers({
    extraRouteHandlers: [
      async ({ request, response, pathName, readJsonBody, writeJson }) => {
        const key = `${request.method} ${pathName}`;
        const reply = overrides.get(key);
        if (!reply) {
          return false;
        }
        writes.push({ key, body: await readJsonBody(request) });
        writeJson(response, reply.status, reply.body);
        return true;
      },
      ...createMockTenantAdminRoutes(tenant),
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
  writes.length = 0;
  await context.clearCookies();
});

async function openPortal(page: Page, menu: string, heading = menu) {
  await page.goto(`${servers.baseUrl}/auth/callback?code=code-tenant-admin`);
  await page.waitForURL('**/pk-alpha/tenant');
  await page.getByRole('navigation').getByRole('link', { name: menu }).first().click();
  await expect(page.getByRole('heading', { name: heading, exact: true })).toBeVisible();
}

const openServices = (page: Page) => openPortal(page, 'Danh mục dịch vụ');
const openStaff = (page: Page) => openPortal(page, 'Nhân sự');
const rowOf = (page: Page, name: string) => page.locator('tbody tr', { hasText: name });

function trackWrites(page: Page, apiPath: string): string[] {
  const sent: string[] = [];
  page.on('request', (request) => {
    if (request.method() !== 'GET' && new URL(request.url()).pathname.startsWith(apiPath)) {
      sent.push(`${request.method()} ${new URL(request.url()).pathname}`);
    }
  });
  return sent;
}

test.describe('F02 – Giao diện dịch vụ', () => {
  test('F02-001 Trang danh mục dịch vụ', async ({ page }) => {
    tenant.services = [
      service(),
      service({ id: 'svc-2', serviceCode: 'SVC-0002', serviceName: 'Tư vấn', price: 0 }),
      service({
        id: 'svc-3',
        serviceCode: 'SVC-0003',
        serviceName: 'Siêu âm',
        status: 'INACTIVE',
      }),
    ];
    await openServices(page);

    await expect(page.getByRole('button', { name: 'Thêm dịch vụ' })).toBeVisible();
    await expect(page.getByLabel('Tìm kiếm dịch vụ')).toHaveAttribute(
      'placeholder',
      'Tìm theo mã hoặc tên dịch vụ…'
    );
    await expect(page.getByLabel('Lọc theo trạng thái dịch vụ').locator('option')).toHaveText([
      'Tất cả trạng thái',
      'Hoạt động',
      'Ngừng hoạt động',
    ]);
    for (const column of [
      'Mã dịch vụ',
      'Tên dịch vụ',
      'Thời lượng chuẩn',
      'Đơn giá',
      'Trạng thái',
    ]) {
      await expect(page.getByRole('columnheader', { name: column })).toBeVisible();
    }
    const row = rowOf(page, 'Khám tổng quát');
    await expect(row).toContainText('SVC-0001');
    await expect(row).toContainText('30 phút');
    await expect(row).toContainText('200.000 đ');
    await expect(row.locator('[data-status="ACTIVE"]')).toHaveText('Hoạt động');
    await expect(row.getByRole('button', { name: 'Chỉnh sửa Khám tổng quát' })).toBeVisible();
    await expect(row.getByRole('button', { name: 'Ngừng hoạt động Khám tổng quát' })).toBeVisible();
    await expect(rowOf(page, 'Tư vấn')).toContainText('Miễn phí');
    await expect(rowOf(page, 'Siêu âm').locator('[data-status="INACTIVE"]')).toBeVisible();
    await expect(page.getByLabel('Số bản ghi mỗi trang')).toHaveValue('20');
    await expect(page.getByText('trên 3 bản ghi')).toBeVisible();
  });

  test('F02-002 Biểu mẫu thêm dịch vụ', async ({ page }) => {
    await openServices(page);
    await page.getByRole('button', { name: 'Thêm dịch vụ' }).click();

    const drawer = page.getByRole('dialog', { name: 'Thêm dịch vụ mới' });
    await expect(drawer.getByLabel('Tên dịch vụ')).toHaveValue('');
    await expect(drawer.getByLabel('Thời lượng chuẩn (phút)')).toHaveValue('15');
    await expect(drawer.getByLabel('Đơn giá (VND)')).toHaveValue('0');
    await expect(drawer.getByRole('button', { name: 'Tạo dịch vụ' })).toBeEnabled();
    await drawer.getByRole('button', { name: 'Hủy' }).click();
    await expect(drawer).toHaveCount(0);
  });

  test('F02-025 Thêm dịch vụ sai dữ liệu: lỗi hiện dưới từng ô, không gửi yêu cầu', async ({
    page,
  }) => {
    const sent = trackWrites(page, '/api/tenant/services');
    await openServices(page);
    await page.getByRole('button', { name: 'Thêm dịch vụ' }).click();
    const drawer = page.getByRole('dialog', { name: 'Thêm dịch vụ mới' });

    await drawer.getByLabel('Tên dịch vụ').fill('Ti');
    await drawer.getByLabel('Thời lượng chuẩn (phút)').fill('0');
    await drawer.getByLabel('Đơn giá (VND)').fill('-1');
    await drawer.getByRole('button', { name: 'Tạo dịch vụ' }).click();
    await expect(drawer.getByText('Tên dịch vụ phải có ít nhất 3 ký tự.')).toBeVisible();
    await expect(drawer.getByText('Thời lượng chuẩn phải từ 1 phút trở lên.')).toBeVisible();
    await expect(drawer.getByText('Đơn giá không được âm.')).toBeVisible();

    await drawer.getByLabel('Thời lượng chuẩn (phút)').fill('');
    await expect(drawer.getByText('Vui lòng nhập thời lượng chuẩn hợp lệ.')).toBeVisible();
    expect(sent).toEqual([]);
  });

  test('F02-026 Thêm dịch vụ trùng tên: báo lỗi và giữ dữ liệu trên biểu mẫu', async ({ page }) => {
    tenant.services = [service()];
    await openServices(page);
    overrides.set('POST /api/v1/services', {
      status: 409,
      body: {
        success: false,
        errorCode: 'SVC_001',
        message:
          'Tên dịch vụ [khám tổng quát] đã tồn tại trong danh mục này. Vui lòng nhập tên khác.',
      },
    });
    await page.getByRole('button', { name: 'Thêm dịch vụ' }).click();
    const drawer = page.getByRole('dialog', { name: 'Thêm dịch vụ mới' });
    await drawer.getByLabel('Tên dịch vụ').fill('khám tổng quát');
    await drawer.getByLabel('Thời lượng chuẩn (phút)').fill('45');
    await drawer.getByLabel('Đơn giá (VND)').fill('350000');
    await drawer.getByRole('button', { name: 'Tạo dịch vụ' }).click();

    await expect(drawer.getByText(/Tên dịch vụ đã tồn tại.*tên khác/)).toBeVisible();
    await expect(drawer.getByLabel('Tên dịch vụ')).toHaveValue('khám tổng quát');
    await expect(drawer.getByLabel('Thời lượng chuẩn (phút)')).toHaveValue('45');
    await expect(drawer.getByLabel('Đơn giá (VND)')).toHaveValue('350000');
  });

  test('F02-027 Ngừng dịch vụ còn lịch hẹn: cảnh báo và gợi ý chuyển trạng thái', async ({
    page,
  }) => {
    tenant.services = [service()];
    await openServices(page);
    overrides.set('DELETE /api/v1/services/svc-1', {
      status: 409,
      body: {
        success: false,
        errorCode: 'SVC_004',
        message:
          'Dịch vụ này hiện đang có lịch hẹn hoặc vé chờ chưa hoàn tất. Hệ thống không thể xóa dịch vụ. Quản trị viên vui lòng chuyển sang trạng thái “Tạm ngưng hoạt động” (Inactive) để dừng tiếp nhận lượt mới.',
      },
    });
    await page.getByRole('button', { name: 'Ngừng hoạt động Khám tổng quát' }).click();
    const dialog = page.getByRole('alertdialog');
    await dialog.getByRole('button', { name: 'Xác nhận ngừng hoạt động' }).click();

    await expect(dialog.getByRole('alert')).toContainText(/lịch hẹn hoặc (vé|phiếu) chờ/);
    await expect(rowOf(page, 'Khám tổng quát').locator('[data-status="ACTIVE"]')).toBeVisible();
    await expect(
      dialog.getByRole('alert'),
      'REQ-SVC-03: cảnh báo phải hướng dẫn chuyển dịch vụ sang trạng thái Tạm ngưng (Inactive)'
    ).toContainText(/chuyển sang|chỉnh sửa trạng thái|đổi trạng thái/i);
  });

  test('F02-028 Mất kết nối khi tải danh mục dịch vụ', async ({ page }) => {
    overrides.set('GET /api/v1/services', {
      status: 503,
      body: { success: false, errorCode: 'SYS_001', message: 'Service unavailable' },
    });
    await openServices(page);

    await expect(page.locator('main').getByRole('alert')).toContainText(
      'Hệ thống đang gặp sự cố. Vui lòng thử lại sau.',
      { timeout: 15_000 }
    );
    await expect(page.getByText('Service unavailable')).toHaveCount(0);
  });

  test('F02-031 Nhân viên quầy không truy cập được danh mục dịch vụ và nhân sự', async ({
    page,
  }) => {
    tenant.services = [service()];
    tenant.staff = [staff()];
    await page.goto(`${servers.baseUrl}/auth/callback?code=code-counter-staff`);
    await page.waitForURL('**/pk-alpha/counter');

    for (const [screen, secret] of [
      ['services', 'Khám tổng quát'],
      ['staff', 'hong@pk-alpha.vn'],
    ]) {
      await page.goto(`${servers.baseUrl}/pk-alpha/tenant/${screen}`);
      await expect(page.getByText('Không có quyền truy cập')).toBeVisible();
      const api = await page.request.get(`${servers.baseUrl}/api/tenant/${screen}`);
      expect(api.status()).toBe(403);
      expect(await api.text()).not.toContain(secret);
    }
  });
});

test.describe('F02 – Giao diện nhân viên', () => {
  test('F02-003 Trang nhân viên & chuyên viên', async ({ page }) => {
    tenant.staff = [staff(), specialist()];
    await openStaff(page);

    const counter = rowOf(page, 'Nguyễn Thị Hồng');
    for (const text of [
      'STAFF-0001',
      'hong@pk-alpha.vn',
      '0901234567',
      'Nhân viên quầy',
      'Hoạt động',
    ]) {
      await expect(counter).toContainText(text);
    }

    await page.getByLabel('Lọc theo vai trò').selectOption({ label: 'Điểm phục vụ' });
    await expect(counter).toHaveCount(0);
    const row = rowOf(page, 'Lê Minh Tuấn');
    for (const text of [
      'STAFF-0002',
      '0912345678',
      'tuan@pk-alpha.vn',
      'Khám tổng quát',
      'Hoạt động',
    ]) {
      await expect(row).toContainText(text);
    }
    await expect(page.getByText('trên 1 bản ghi')).toBeVisible();
  });

  test('F02-004 Biểu mẫu thêm nhân sự và thêm chuyên viên', async ({ page }) => {
    tenant.services = [service()];
    tenant.staff = [specialist()];
    await openStaff(page);
    await page.getByRole('button', { name: 'Thêm nhân sự' }).click();
    const drawer = page.getByRole('dialog', { name: 'Thêm nhân sự mới' });
    for (const label of ['Họ và tên', 'Email', 'Số điện thoại']) {
      await expect(drawer.getByLabel(label)).toBeEditable();
    }
    await expect(drawer.getByLabel('Vai trò').locator('option')).toHaveText([
      'Quản trị viên cơ sở',
      'Nhân viên quầy',
      'Điểm phục vụ',
    ]);
    await expect(drawer.getByText('không đăng nhập nền tảng')).toHaveCount(0);
    await drawer.getByLabel('Vai trò').selectOption('SPECIALIST');
    await expect(drawer.getByText('không đăng nhập nền tảng')).toBeVisible();
    await drawer.getByRole('button', { name: 'Hủy' }).click();

    // Dịch vụ phụ trách của chuyên viên được chọn ở ngăn "Phân công dịch vụ".
    await page.getByRole('button', { name: 'Phân công dịch vụ cho Lê Minh Tuấn' }).click();
    const assign = page.getByRole('dialog', { name: 'Phân công dịch vụ' });
    await expect(assign.getByRole('checkbox', { name: /Khám tổng quát/ })).toBeChecked();
  });

  test('F02-023 Tạm ngưng chuyên viên đang ảnh hưởng vận hành', async ({ page }) => {
    tenant.staff = [specialist()];
    await openStaff(page);
    overrides.set('DELETE /api/v1/staff/stf-2', {
      status: 409,
      body: {
        success: false,
        errorCode: 'STF_006',
        message:
          'Nhân viên hiện đang có 2 cuộc hẹn trong tương lai chưa hoàn tất (APT-20261226-0001, APT-20261227-0004). Vui lòng chuyển giao các cuộc hẹn này sang nhân viên khác trước khi vô hiệu hóa.',
      },
    });
    await page.getByRole('button', { name: 'Ngừng hoạt động Lê Minh Tuấn' }).click();
    const dialog = page.getByRole('alertdialog');
    await dialog.getByRole('button', { name: 'Xác nhận ngừng hoạt động' }).click();

    const alert = dialog.getByRole('alert');
    await expect(alert).toContainText('lịch hẹn');
    await expect(rowOf(page, 'Lê Minh Tuấn').locator('[data-status="ACTIVE"]')).toBeVisible();
    await expect(
      alert,
      'REQ-STAFF-03: cảnh báo phải liệt kê các cuộc hẹn bị ảnh hưởng'
    ).toContainText('APT-20261226-0001');
    await expect(alert).toContainText('APT-20261227-0004');
  });

  test('F02-029 Thêm nhân sự sai email và sai đầu số điện thoại', async ({ page }) => {
    const sent = trackWrites(page, '/api/tenant/staff');
    await openStaff(page);
    await page.getByRole('button', { name: 'Thêm nhân sự' }).click();
    const drawer = page.getByRole('dialog', { name: 'Thêm nhân sự mới' });
    await drawer.getByLabel('Họ và tên').fill('H');
    await drawer.getByLabel('Email').fill('hong@');
    await drawer.getByLabel('Số điện thoại').fill('0212345678');
    await drawer.getByRole('button', { name: 'Tạo nhân sự' }).click();

    await expect(drawer.getByText('Họ tên phải có ít nhất 2 ký tự.')).toBeVisible();
    await expect(drawer.getByText('Vui lòng nhập địa chỉ email hợp lệ.')).toBeVisible();
    await expect(drawer.getByText(/bắt đầu bằng 03, 05, 07, 08 hoặc 09/)).toBeVisible();
    expect(sent).toEqual([]);
  });

  test('F02-030 Phân công dịch vụ: bắt buộc chọn ít nhất một dịch vụ', async ({ page }) => {
    const second = service({ id: 'svc-2', serviceCode: 'SVC-0002', serviceName: 'Siêu âm' });
    tenant.services = [service(), second];
    tenant.staff = [specialist()];
    overrides.set('PUT /api/v1/staff/stf-2/services', {
      status: 200,
      body: { success: true, data: { ...specialist(), assignedServices: [second] } },
    });
    await openStaff(page);
    await page.getByRole('button', { name: 'Phân công dịch vụ cho Lê Minh Tuấn' }).click();
    const drawer = page.getByRole('dialog', { name: 'Phân công dịch vụ' });
    await drawer.getByRole('checkbox', { name: /Khám tổng quát/ }).uncheck();
    await drawer.getByRole('button', { name: 'Lưu phân công' }).click();
    await expect(drawer.getByRole('alert')).toContainText('Vui lòng chọn ít nhất một dịch vụ');
    expect(writes).toEqual([]);

    await drawer.getByRole('checkbox', { name: /Siêu âm/ }).check();
    await drawer.getByRole('button', { name: 'Lưu phân công' }).click();
    await expect(drawer).toHaveCount(0);
    expect(writes).toEqual([
      { key: 'PUT /api/v1/staff/stf-2/services', body: { serviceIds: ['svc-2'] } },
    ]);
  });
});
