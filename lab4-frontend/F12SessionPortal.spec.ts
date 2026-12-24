/**
 * Lab 4 – Thực thi ca kiểm thử hộp đen F12 (Xác thực) trên giao diện frontend thật:
 * callback OIDC, phiên làm việc httpOnly, phân quyền cổng, đăng xuất (REQ-AUTH-01, 02, 03, 09).
 * Repo NextTurn frontend, branch main, commit 1c7035c. Backend + Keycloak được giả lập bằng
 * e2e/support/e2e-harness.ts của repo: việc "đăng nhập thành công tại Keycloak" được mô phỏng bằng
 * cách mở /auth/callback?code=<mã> giống như Keycloak chuyển hướng về.
 * Cách chạy: chép vào <frontend>/e2e/lab4/ rồi `npx playwright test e2e/lab4 --project=desktop-chromium`.
 */
import { type BrowserContext, expect, type Page, test } from '@playwright/test';

import { type E2eServerHandle, startE2eServers } from '../support/e2e-harness';

let servers: E2eServerHandle;

test.beforeAll(async () => {
  servers = await startE2eServers();
});

test.afterAll(async () => {
  await servers?.stop();
});

test.beforeEach(async ({ context }) => {
  servers.resetState();
  await context.clearCookies();
});

const SESSION_COOKIES = ['nt_access_token', 'nt_refresh_token', 'nt_session_meta'];

async function loginViaCallback(page: Page, code: string, portalGlob: string) {
  await page.goto(`${servers.baseUrl}/auth/callback?code=${code}`);
  await page.waitForURL(portalGlob);
}

async function cookieNames(context: BrowserContext): Promise<string[]> {
  return (await context.cookies()).map((cookie) => cookie.name);
}

/** Thanh điều hướng chỉ có khi cổng tương ứng thực sự được mở – dùng cho cả kiểm tra "vào được" và "bị chặn". */
const tenantAdminNav = (page: Page) => page.getByRole('navigation', { name: 'Phân hệ quản trị cơ sở' });
const platformNav = (page: Page) => page.getByRole('navigation', { name: 'Điều hướng nền tảng' });

const alertBox = (page: Page) => page.locator('main [role="alert"]').first();

test.describe('F12 – Phiên đăng nhập, phân quyền cổng và đăng xuất', () => {
  test('F12-018 Admin "pk-alpha" đăng nhập đúng được chuyển tới cổng quản trị cơ sở', async ({
    page,
    context,
  }) => {
    await page.goto(`${servers.baseUrl}/login`);
    await page.getByLabel('Mã cơ sở').fill('pk-alpha');
    await page.getByRole('button', { name: 'Tiếp tục' }).click();
    await page.waitForURL('**/mock-keycloak/tenant?tenantCode=pk-alpha');

    // Keycloak xác thực thành công và chuyển hướng về callback kèm mã xác thực.
    await loginViaCallback(page, 'code-tenant-admin', '**/pk-alpha/tenant');

    await expect(tenantAdminNav(page)).toBeVisible();
    await expect(page.getByText('Quản trị viên cơ sở', { exact: true }).first()).toBeVisible();
    await expect(page.getByText('pk-alpha', { exact: true }).first()).toBeVisible();
    await expect(page.getByText('Nguyễn Văn An', { exact: true }).first()).toBeVisible();
    expect(servers.state.tokenExchangeCalls).toBe(1);
    expect(await cookieNames(context)).toEqual(expect.arrayContaining(SESSION_COOKIES));
  });

  test('F12-019 Nhân viên quầy "pk-alpha" đăng nhập đúng được chuyển tới cổng vận hành quầy', async ({
    page,
  }) => {
    await loginViaCallback(page, 'code-counter-staff', '**/pk-alpha/counter');

    await expect(page.getByText('Lê Minh').first()).toBeVisible();
    await expect(page.getByRole('button', { name: /gọi số/i }).first()).toBeVisible();
    await expect(tenantAdminNav(page)).toHaveCount(0);
  });

  test('F12-045 Đăng xuất: xóa phiên, thu hồi token ở backend, Back không vào lại được cổng', async ({
    page,
    context,
  }) => {
    await page.goto(`${servers.baseUrl}/login`);
    await loginViaCallback(page, 'code-tenant-admin', '**/pk-alpha/tenant');

    await page.getByRole('button', { name: 'Đăng xuất' }).click();
    await page.waitForURL('**/login');
    await expect(page.getByLabel('Mã cơ sở')).toBeVisible();
    expect(servers.state.logoutCalls).toBe(1);
    const remaining = await cookieNames(context);
    for (const name of SESSION_COOKIES) {
      expect(remaining).not.toContain(name);
    }

    await page.goBack();
    await page.waitForLoadState('networkidle');
    await expect(tenantAdminNav(page)).toHaveCount(0);

    await page.goto(`${servers.baseUrl}/pk-alpha/tenant`);
    await page.waitForURL('**/login');
    await expect(page.getByLabel('Mã cơ sở')).toBeVisible();
  });

  test('F12-046 Nhân viên quầy mở trực tiếp cổng quản trị cơ sở bị từ chối 403', async ({ page }) => {
    await loginViaCallback(page, 'code-counter-staff', '**/pk-alpha/counter');

    await page.goto(`${servers.baseUrl}/pk-alpha/tenant`);

    await expect(alertBox(page)).toContainText('Truy cập bị từ chối');
    await expect(alertBox(page)).toContainText('Vai trò hiện tại không có quyền mở cổng làm việc này.');
    await expect(tenantAdminNav(page)).toHaveCount(0);
  });

  test('F12-047 Admin "pk-alpha" mở cổng của "bv-tam-duc" bị từ chối 403, không thấy dữ liệu cơ sở khác', async ({
    page,
  }) => {
    await loginViaCallback(page, 'code-tenant-admin', '**/pk-alpha/tenant');

    await page.goto(`${servers.baseUrl}/bv-tam-duc/tenant`);

    await expect(alertBox(page)).toContainText('Truy cập bị từ chối');
    await expect(alertBox(page)).toContainText('Tài khoản này thuộc cơ sở khác');
    await expect(page.getByText('bv-tam-duc', { exact: true })).toHaveCount(0);
  });

  test('F12-051 Trang callback hiển thị "Đang hoàn tất đăng nhập" trong lúc đổi mã xác thực', async ({
    page,
  }) => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    await page.route('**/api/auth/token', async (route) => {
      await gate;
      await route.continue();
    });

    await page.goto(`${servers.baseUrl}/auth/callback?code=code-tenant-admin`);

    await expect(page.getByRole('heading', { name: 'Đang hoàn tất đăng nhập' })).toBeVisible();
    await expect(page.getByText('Vui lòng đợi trong giây lát…')).toBeVisible();
    release();
    await page.waitForURL('**/pk-alpha/tenant');
  });

  test('F12-052 Trang từ chối truy cập hiển thị lý do và nút "Quay lại cổng của bạn" về đúng cổng', async ({
    page,
  }) => {
    await loginViaCallback(page, 'code-counter-staff', '**/pk-alpha/counter');

    await page.goto(`${servers.baseUrl}/pk-alpha/tenant`);

    await expect(page.getByText('Không có quyền truy cập', { exact: true })).toBeVisible();
    await expect(alertBox(page)).toContainText('Truy cập bị từ chối');
    const back = page.getByRole('link', { name: 'Quay lại cổng của bạn' });
    await expect(back).toHaveAttribute('href', '/pk-alpha/counter');
    await back.click();
    await page.waitForURL('**/pk-alpha/counter');
  });

  test('F12-053 Cổng superadmin gián đoạn: thông báo lỗi, có "Thử lại", không có ô/nút đổi mã cơ sở', async ({
    page,
  }) => {
    servers.state.platformAdminOutage = true;

    await page.goto(`${servers.baseUrl}/admin/login`);
    await page.getByRole('link', { name: 'Đăng nhập', exact: true }).click();

    await expect(page.getByText('Đăng nhập cổng nền tảng')).toBeVisible();
    await expect(alertBox(page)).toContainText('Không thể khởi tạo phiên đăng nhập');
    await expect(page.getByRole('link', { name: 'Thử lại' })).toBeVisible();
    await expect(page.getByText(/Đổi mã cơ sở/i)).toHaveCount(0);
    await expect(page.getByLabel(/Mã cơ sở/i)).toHaveCount(0);
  });

  test('F12-059 Callback thiếu tham số code: báo "Thiếu mã xác thực", có nút quay lại, xóa phiên cũ', async ({
    page,
  }) => {
    await page.goto(`${servers.baseUrl}/auth/callback`);

    await expect(alertBox(page)).toContainText('Thiếu mã xác thực');
    await expect(page.getByRole('link', { name: 'Quay lại chọn cơ sở' })).toHaveAttribute(
      'href',
      '/login'
    );
    await expect.poll(() => servers.state.logoutCalls).toBe(1);
    expect(servers.state.tokenExchangeCalls).toBe(0);
  });

  test('F12-060 Callback với mã xác thực không hợp lệ/hết hạn: báo lỗi, không tạo cookie phiên', async ({
    page,
    context,
  }) => {
    await page.goto(`${servers.baseUrl}/auth/callback?code=code-expired`);

    await expect(alertBox(page)).toContainText('Mã xác thực đã hết hạn');
    await expect(alertBox(page)).toContainText('đăng nhập lại');
    expect(servers.state.tokenExchangeCalls).toBe(1);
    const names = await cookieNames(context);
    expect(names).not.toContain('nt_access_token');
    await expect(page).toHaveURL(/\/auth\/callback\?code=code-expired$/);
  });

  test('F12-064 Người đã đăng nhập mở /login được chuyển thẳng về cổng của mình', async ({ page }) => {
    await loginViaCallback(page, 'code-counter-staff', '**/pk-alpha/counter');

    await page.goto(`${servers.baseUrl}/login`);

    await page.waitForURL('**/pk-alpha/counter');
    await expect(page.getByLabel('Mã cơ sở')).toHaveCount(0);
  });

  test('F12-065 Chưa đăng nhập mở trực tiếp cổng quản trị / cổng quầy bị chuyển về /login', async ({
    page,
  }) => {
    for (const portal of ['/pk-alpha/tenant', '/pk-alpha/counter']) {
      await page.goto(`${servers.baseUrl}${portal}`);
      await page.waitForURL('**/login');
      await expect(page.getByLabel('Mã cơ sở')).toBeVisible();
    }
  });

  test('F12-066 Tài khoản khách đặt lịch (END_USER) bị chặn khỏi cổng nhân sự, không có cookie phiên', async ({
    page,
    context,
  }) => {
    await page.goto(`${servers.baseUrl}/auth/callback?code=code-end-user`);

    await expect(alertBox(page)).toContainText('Tài khoản không có quyền truy cập');
    await expect(alertBox(page)).toContainText('không thể đăng nhập vào cổng quản lý nhân sự');
    const names = await cookieNames(context);
    for (const name of SESSION_COOKIES) {
      expect(names).not.toContain(name);
    }
  });

  test('F12-067 Superadmin vào /admin không cần mã cơ sở, đăng nhập xong vào cổng quản trị nền tảng', async ({
    page,
  }) => {
    await page.goto(`${servers.baseUrl}/admin`);
    await page.waitForURL('**/admin/login');
    await expect(page.getByLabel('Mã cơ sở')).toHaveCount(0);
    await page.getByRole('link', { name: 'Đăng nhập', exact: true }).click();
    await page.waitForURL('**/mock-keycloak/superadmin');

    await loginViaCallback(page, 'code-superadmin', '**/admin');

    await expect(platformNav(page)).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Tổng quan nền tảng' })).toBeVisible();
    await expect(page.getByText('super@nextturn.vn').first()).toBeVisible();
    await expect(page.getByText(/Đổi mã cơ sở/i)).toHaveCount(0);
  });

  test('F12-068 Admin cơ sở mở /admin bị từ chối 403 (giao diện nền tảng), có liên kết về /pk-alpha/tenant', async ({
    page,
  }) => {
    await loginViaCallback(page, 'code-tenant-admin', '**/pk-alpha/tenant');

    await page.goto(`${servers.baseUrl}/admin`);

    await expect(alertBox(page)).toContainText('Truy cập bị từ chối');
    await expect(alertBox(page)).toContainText('chỉ dành cho tài khoản Quản trị viên nền tảng');
    await expect(page.getByRole('link', { name: 'Quay lại cổng của bạn' })).toHaveAttribute(
      'href',
      '/pk-alpha/tenant'
    );
    await expect(platformNav(page)).toHaveCount(0);
  });

  test('F12-069 Token chỉ nằm trong cookie httpOnly SameSite=Lax, không lộ ra JavaScript hay phản hồi JSON', async ({
    page,
    context,
  }) => {
    const tokenResponse = page.waitForResponse((r) => r.url().endsWith('/api/auth/token'));
    await page.goto(`${servers.baseUrl}/auth/callback?code=code-tenant-admin`);
    const responseText = await (await tokenResponse).text();
    await page.waitForURL('**/pk-alpha/tenant');

    expect(responseText).not.toContain('jwt-ta-access');
    expect(responseText).not.toContain('jwt-ta-refresh');
    const exposed = await page.evaluate(() => ({
      cookie: document.cookie,
      local: window.localStorage.length,
      session: window.sessionStorage.length,
    }));
    expect(exposed.cookie).not.toContain('nt_');
    expect(exposed.local).toBe(0);
    expect(exposed.session).toBe(0);
    for (const cookie of await context.cookies()) {
      if (SESSION_COOKIES.includes(cookie.name)) {
        expect(cookie.httpOnly).toBe(true);
        expect(cookie.sameSite).toBe('Lax');
        expect(cookie.path).toBe('/');
      }
    }
  });

  test('F12-070 Làm mới phiên: refresh hợp lệ xoay vòng cookie; refresh không hợp lệ trả 401 AUTH_008 và xóa phiên', async ({
    page,
    context,
  }) => {
    await loginViaCallback(page, 'code-tenant-admin', '**/pk-alpha/tenant');

    const ok = await page.evaluate(async () => {
      const response = await fetch('/api/auth/refresh', { method: 'POST' });
      return { status: response.status, body: await response.text() };
    });
    expect(ok.status).toBe(200);
    expect(ok.body).not.toContain('jwt-ta-access-rotated');
    const rotated = await context.cookies();
    expect(rotated.find((c) => c.name === 'nt_access_token')?.value).toBe('jwt-ta-access-rotated');
    expect(rotated.find((c) => c.name === 'nt_refresh_token')?.value).toBe('jwt-ta-refresh-rotated');

    await context.addCookies([
      {
        name: 'nt_refresh_token',
        value: 'refresh-da-bi-thu-hoi',
        url: servers.baseUrl,
        httpOnly: true,
        sameSite: 'Lax',
      },
    ]);
    const rejected = await page.evaluate(async () => {
      const response = await fetch('/api/auth/refresh', { method: 'POST' });
      return { status: response.status, body: (await response.json()) as { errorCode?: string } };
    });
    expect(rejected.status).toBe(401);
    expect(rejected.body.errorCode).toBe('AUTH_008');
    const names = await cookieNames(context);
    for (const name of SESSION_COOKIES) {
      expect(names).not.toContain(name);
    }
  });

  test('F12-071 Superadmin đăng xuất: về trang đăng nhập, backend nhận yêu cầu thu hồi phiên', async ({
    page,
    context,
  }) => {
    await loginViaCallback(page, 'code-superadmin', '**/admin');

    await page.getByRole('button', { name: 'Đăng xuất' }).click();

    await page.waitForURL(/\/login$/);
    await expect(platformNav(page)).toHaveCount(0);
    expect(servers.state.logoutCalls).toBe(1);
    expect(await cookieNames(context)).not.toContain('nt_access_token');
  });

  test('F12-072 Sửa cookie nt_session_meta để nâng quyền lên SUPERADMIN phải bị từ chối', async ({
    page,
    context,
  }) => {
    await loginViaCallback(page, 'code-tenant-admin', '**/pk-alpha/tenant');
    const meta = (await context.cookies()).find((c) => c.name === 'nt_session_meta');
    expect(meta).toBeDefined();
    const summary = JSON.parse(decodeURIComponent(meta?.value ?? '{}')) as Record<string, unknown>;
    const forged = { ...summary, primaryRole: 'SUPERADMIN', roles: ['SUPERADMIN'], tenantCode: null };
    await context.addCookies([
      {
        name: 'nt_session_meta',
        value: encodeURIComponent(JSON.stringify(forged)),
        url: servers.baseUrl,
        httpOnly: true,
        sameSite: 'Lax',
      },
    ]);

    await page.goto(`${servers.baseUrl}/admin`);
    await page.waitForLoadState('networkidle');

    // Access token vẫn là của TENANT_ADMIN "pk-alpha": cổng nền tảng không được mở cho phiên giả mạo.
    await expect(
      platformNav(page),
      'Cổng Quản trị viên nền tảng hiển thị cho phiên có cookie nt_session_meta bị sửa tay'
    ).toHaveCount(0);
  });

  test('F12-073 Callback nhận mã xác thực không do trình duyệt này khởi tạo (thiếu state) phải bị từ chối', async ({
    page,
    context,
  }) => {
    // Nạn nhân chưa bắt đầu đăng nhập; kẻ tấn công gửi liên kết callback chứa mã của chính hắn.
    await page.goto(`${servers.baseUrl}/auth/callback?code=code-tenant-admin`);
    await Promise.race([page.waitForURL('**/pk-alpha/tenant'), alertBox(page).waitFor()]);

    const names = await cookieNames(context);
    expect(
      names,
      'Phiên đăng nhập được tạo từ mã xác thực không gắn với yêu cầu đăng nhập nào của trình duyệt (không có state)'
    ).not.toContain('nt_access_token');
    await expect(page).not.toHaveURL(/\/pk-alpha\/tenant$/);
  });

  test('F12-074 Hủy đăng nhập tại Keycloak khi đang có phiên: báo "Bạn đã hủy đăng nhập" và xóa phiên cũ', async ({
    page,
    context,
  }) => {
    await loginViaCallback(page, 'code-tenant-admin', '**/pk-alpha/tenant');

    await page.goto(`${servers.baseUrl}/auth/callback?error=access_denied`);

    await expect(alertBox(page)).toContainText('Bạn đã hủy đăng nhập');
    await expect
      .poll(async () => (await cookieNames(context)).includes('nt_access_token'))
      .toBe(false);
    expect(servers.state.logoutCalls).toBe(1);
    await page.getByRole('link', { name: 'Quay lại chọn cơ sở' }).click();
    await page.waitForURL('**/login');
    await expect(page.getByLabel('Mã cơ sở')).toBeVisible();
  });
});
