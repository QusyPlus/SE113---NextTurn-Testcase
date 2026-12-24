/**
 * Lab 4 – Thực thi ca kiểm thử hộp đen F12 (Xác thực) trên giao diện frontend thật:
 * trang nhập mã cơ sở /login, chuyển hướng tới trang đăng nhập cơ sở (REQ-AUTH-01).
 * Repo NextTurn frontend, branch main, commit 1c7035c. Backend + Keycloak được giả lập bằng
 * e2e/support/e2e-harness.ts của repo (mock HTTP server + `next start`).
 * Cách chạy: chép vào <frontend>/e2e/lab4/ rồi `npx playwright test e2e/lab4 --project=desktop-chromium`.
 */
import { expect, type Locator, type Page, test } from '@playwright/test';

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

async function openLogin(page: Page) {
  await page.goto(`${servers.baseUrl}/login`);
  return {
    input: page.getByLabel('Mã cơ sở'),
    submit: page.getByRole('button', { name: 'Tiếp tục' }),
  };
}

function trackVerifyRequests(page: Page): string[] {
  const bodies: string[] = [];
  page.on('request', (request) => {
    if (request.url().endsWith('/api/auth/tenant/verify')) {
      bodies.push(request.postData() ?? '');
    }
  });
  return bodies;
}

async function expectTouchTarget(locator: Locator) {
  const box = await locator.boundingBox();
  expect(box?.height ?? 0).toBeGreaterThanOrEqual(44);
  expect(box?.width ?? 0).toBeGreaterThanOrEqual(44);
}

const banner = (page: Page) => page.locator('main [role="alert"]').first();

test.describe('F12 – Trang nhập mã cơ sở (/login)', () => {
  test('F12-001 Trang nhập mã cơ sở hiển thị đủ thành phần, đường đăng nhập superadmin tách riêng', async ({
    page,
  }) => {
    const { input, submit } = await openLogin(page);

    await expect(page).toHaveTitle(/Đăng nhập nhân sự/);
    await expect(page.getByRole('heading', { name: 'Đăng nhập nhân sự' })).toBeVisible();
    await expect(input).toBeVisible();
    await expect(input).toHaveAttribute('placeholder', 'pk-alpha');
    await expect(page.locator('#tenantCode-help')).toContainText('3–30 ký tự');
    await expect(submit).toBeVisible();
    await expect(page.getByText(/Quên mã cơ sở\?/)).toContainText('hỗ trợ nền tảng');
    // Giao diện mới có liên kết sang trang đăng nhập superadmin riêng (SRS không cấm), không đăng nhập chung tại đây.
    await expect(page.locator('a[href="/admin/login"]')).toBeVisible();
    await expect(page.locator('input[type="password"]')).toHaveCount(0);
  });

  test('F12-006 Mã cơ sở đúng định dạng "pk-alpha" được chấp nhận, chuyển tới trang đăng nhập của cơ sở', async ({
    page,
  }) => {
    const { input, submit } = await openLogin(page);

    await input.fill('pk-alpha');
    await submit.click();

    await page.waitForURL('**/mock-keycloak/tenant?tenantCode=pk-alpha');
    await expect(page.getByTestId('mock-keycloak')).toContainText('/mock-keycloak/tenant');
  });

  test('F12-007 Mã cơ sở để trống hoặc "ab" bị từ chối ngay trên trình duyệt', async ({ page }) => {
    const requests = trackVerifyRequests(page);
    const { input, submit } = await openLogin(page);

    await submit.click();
    await expect(page.locator('#tenantCode-error')).toHaveText('Vui lòng nhập mã cơ sở.');
    await expect(input).toHaveAttribute('aria-invalid', 'true');

    await input.fill('ab');
    await submit.click();
    await expect(page.locator('#tenantCode-error')).toHaveText(
      'Mã cơ sở phải có từ 3 đến 30 ký tự.'
    );
    await expect(input).toHaveAttribute('aria-invalid', 'true');

    expect(requests).toHaveLength(0);
    await expect(page).toHaveURL(/\/login$/);
  });

  test('F12-009 Mã cơ sở không tồn tại hiển thị "Không tìm thấy cơ sở", BFF trả 404', async ({
    page,
  }) => {
    const { input, submit } = await openLogin(page);

    await input.fill('khong-ton-tai');
    const [response] = await Promise.all([
      page.waitForResponse((r) => r.url().endsWith('/api/auth/tenant/verify')),
      submit.click(),
    ]);

    expect(response.status()).toBe(404);
    expect((await response.json()).errorCode).toBe('AUTH_003');
    await expect(banner(page)).toContainText('Không tìm thấy cơ sở');
    await expect(banner(page)).toContainText('không tồn tại');
    await expect(page).toHaveURL(/\/login$/);
  });

  test('F12-027 Mã cơ sở đang bị khóa "pk-suspended": từ chối chuyển hướng, thông báo tạm ngưng, BFF trả 403', async ({
    page,
  }) => {
    const { input, submit } = await openLogin(page);

    await input.fill('pk-suspended');
    const [response] = await Promise.all([
      page.waitForResponse((r) => r.url().endsWith('/api/auth/tenant/verify')),
      submit.click(),
    ]);

    expect(response.status()).toBe(403);
    const body = await response.json();
    expect(body.errorCode).toBe('AUTH_004');
    expect(body.tenantStatus).toBe('SUSPENDED');
    await expect(banner(page)).toContainText('Cơ sở đang tạm ngưng');
    await expect(banner(page)).toContainText('tạm ngưng hoạt động');
    await expect(page).toHaveURL(/\/login$/);
  });

  test.describe('Màn hình điện thoại 375×812', () => {
    test.use({ viewport: { width: 375, height: 812 }, isMobile: true, hasTouch: true });

    test('F12-048 Trang nhập mã cơ sở trên điện thoại không tràn ngang, vùng chạm ≥ 44px', async ({
      page,
    }) => {
      const { input, submit } = await openLogin(page);

      await expectTouchTarget(input);
      await expectTouchTarget(submit);
      const overflow = await page.evaluate(
        () => document.documentElement.scrollWidth > document.documentElement.clientWidth
      );
      expect(overflow).toBe(false);
    });
  });

  test('F12-049 Trong lúc xác minh mã: nút hiện "Đang xác minh...", ô nhập và nút bị khóa', async ({
    page,
  }) => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    await page.route('**/api/auth/tenant/verify', async (route) => {
      await gate;
      await route.continue();
    });
    const { input } = await openLogin(page);

    await input.fill('pk-alpha');
    await page.getByRole('button', { name: 'Tiếp tục' }).click();

    const pendingButton = page.getByRole('button', { name: /Đang xác minh/ });
    await expect(pendingButton).toBeVisible();
    await expect(pendingButton).toBeDisabled();
    await expect(input).toBeDisabled();

    release();
    await page.waitForURL('**/mock-keycloak/tenant?tenantCode=pk-alpha');
  });

  test('F12-050 Truy cập trang gốc "/" tự chuyển tới trang nhập mã cơ sở', async ({ page }) => {
    await page.goto(`${servers.baseUrl}/`);

    await page.waitForURL('**/login');
    await expect(page.getByLabel('Mã cơ sở')).toBeVisible();
  });

  test('F12-054 Mã cơ sở 3 ký tự "abc" (biên dưới) hợp lệ về định dạng và được gửi đi kiểm tra', async ({
    page,
  }) => {
    const requests = trackVerifyRequests(page);
    const { input, submit } = await openLogin(page);

    await input.fill('abc');
    await submit.click();

    await expect(banner(page)).toContainText('Không tìm thấy cơ sở');
    await expect(page.locator('#tenantCode-error')).toHaveCount(0);
    expect(requests).toEqual([JSON.stringify({ tenantCode: 'abc' })]);
  });

  test('F12-055 Mã cơ sở 30 ký tự được chấp nhận, 31 ký tự bị từ chối "Mã cơ sở tối đa 30 ký tự."', async ({
    page,
  }) => {
    const requests = trackVerifyRequests(page);
    const { input, submit } = await openLogin(page);
    const code30 = 'pk-' + 'a'.repeat(27);
    const code31 = 'pk-' + 'a'.repeat(28);

    await input.fill(code31);
    await submit.click();
    await expect(page.locator('#tenantCode-error')).toHaveText('Mã cơ sở tối đa 30 ký tự.');
    expect(requests).toHaveLength(0);

    await input.fill(code30);
    await submit.click();
    await expect(banner(page)).toContainText('Không tìm thấy cơ sở');
    await expect(page.locator('#tenantCode-error')).toHaveCount(0);
    expect(requests).toEqual([JSON.stringify({ tenantCode: code30 })]);
  });

  test('F12-056 Mã cơ sở chứa chữ hoa, gạch dưới, khoảng trắng, chữ có dấu bị từ chối, không gửi đi', async ({
    page,
  }) => {
    const requests = trackVerifyRequests(page);
    const { input, submit } = await openLogin(page);

    for (const value of ['PK-ALPHA', 'pk_alpha', 'pk alpha', 'phòng-khám']) {
      await input.fill(value);
      await submit.click();
      await expect(page.locator('#tenantCode-error')).toHaveText(
        'Mã cơ sở chỉ gồm chữ thường không dấu, số và dấu gạch ngang (-).'
      );
      await expect(input).toHaveValue(value);
    }
    expect(requests).toHaveLength(0);
  });

  test('F12-057 Khoảng trắng đầu/cuối "  pk-alpha  " được cắt bỏ và chấp nhận', async ({ page }) => {
    const requests = trackVerifyRequests(page);
    const { input, submit } = await openLogin(page);

    await input.fill('  pk-alpha  ');
    await submit.click();

    await page.waitForURL('**/mock-keycloak/tenant?tenantCode=pk-alpha');
    expect(requests).toEqual([JSON.stringify({ tenantCode: 'pk-alpha' })]);
  });

  test('F12-058 Máy chủ từ chối định dạng (SYS_002): thông báo hiện dưới ô nhập, giữ nguyên giá trị', async ({
    page,
  }) => {
    const { input, submit } = await openLogin(page);

    await input.fill('pk-sys002');
    await submit.click();

    await expect(page.locator('#tenantCode-error')).toHaveText(
      'Mã cơ sở không hợp lệ theo quy định máy chủ.'
    );
    await expect(input).toHaveAttribute('aria-invalid', 'true');
    await expect(input).toHaveValue('pk-sys002');
    await expect(page).toHaveURL(/\/login$/);
  });

  test('F12-061 Cơ sở đang chờ phê duyệt "pk-pending": thông báo chờ phê duyệt, không chuyển hướng', async ({
    page,
  }) => {
    const { input, submit } = await openLogin(page);

    await input.fill('pk-pending');
    const [response] = await Promise.all([
      page.waitForResponse((r) => r.url().endsWith('/api/auth/tenant/verify')),
      submit.click(),
    ]);

    expect(response.status()).toBe(403);
    await expect(banner(page)).toContainText('Cơ sở đang chờ phê duyệt');
    await expect(page).toHaveURL(/\/login$/);
  });

  test('F12-062 Cơ sở bị từ chối đăng ký "pk-rejected": thông báo không được phê duyệt', async ({
    page,
  }) => {
    const { input, submit } = await openLogin(page);

    await input.fill('pk-rejected');
    await submit.click();

    await expect(banner(page)).toContainText('Đăng ký cơ sở không được phê duyệt');
    await expect(page).toHaveURL(/\/login$/);
  });

  test('F12-063 Mất kết nối khi xác minh: báo lỗi kèm "Thử lại"; có kết nối lại thì "Thử lại" chuyển hướng thành công', async ({
    page,
  }) => {
    await page.route('**/api/auth/tenant/verify', (route) => route.abort('connectionrefused'));
    const { input, submit } = await openLogin(page);

    await input.fill('pk-alpha');
    await submit.click();

    await expect(banner(page)).toContainText('Không thể kết nối đến hệ thống xác thực');
    const retry = page.getByRole('button', { name: 'Thử lại' });
    await expect(retry).toBeVisible();
    await expect(input).toHaveValue('pk-alpha');

    await page.unroute('**/api/auth/tenant/verify');
    await retry.click();
    await page.waitForURL('**/mock-keycloak/tenant?tenantCode=pk-alpha');
  });
});
