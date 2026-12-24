/**
 * Lab 4 – F12 trên giao diện frontend thật (commit 1c7035c): đăng nhập superadmin, OTP email của khách,
 * cấu hình SSO doanh nghiệp, kế thừa định danh qua widget (REQ-AUTH-02, 04, 06, 07, 08).
 * Backend + Keycloak giả lập bằng e2e/support/e2e-harness.ts của repo.
 */
import { expect, type Page, test } from '@playwright/test';

import {
  E2E_WIDGET_HOST_ORIGIN,
  type E2eServerHandle,
  signE2eWidgetSsoPayload,
  startE2eServers,
} from '../support/e2e-harness';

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

const EMAIL = 'khach.otp@example.vn';
const otpInput = (page: Page) => page.getByLabel('Mã xác minh (6 chữ số)');
const confirmButton = (page: Page) => page.getByRole('button', { name: 'Xác nhận mã' });

/** Mở trang "Lịch hẹn của tôi" khi chưa có phiên → khối xác minh email; gửi mã và tới bước nhập OTP. */
async function openOtpStep(page: Page) {
  await page.goto(`${servers.baseUrl}/pk-alpha/account`);
  await page.getByLabel('Email nhận mã').fill(EMAIL);
  await page.getByRole('button', { name: 'Gửi mã xác minh' }).click();
  await expect(otpInput(page)).toBeVisible();
}

/** Gọi API như iframe widget chạy trên miền HTTPS của NextTurn sau reverse proxy (proxy.ts chỉ nhận nguồn HTTPS). */
async function postWidgetSso(page: Page, payload: Record<string, unknown>) {
  const appOrigin = 'https://app.nextturn.vn';
  const response = await page.request.post(`${servers.baseUrl}/api/widget/pk-alpha/sso`, {
    headers: {
      origin: appOrigin,
      referer: `${appOrigin}/pk-alpha/widget`,
      'sec-fetch-site': 'same-origin',
      'x-forwarded-host': 'app.nextturn.vn',
      'x-forwarded-proto': 'https',
    },
    data: { hostOrigin: E2E_WIDGET_HOST_ORIGIN, payload },
  });
  const json = (await response.json()) as { errorCode?: string };
  return { status: response.status(), errorCode: json.errorCode };
}

test.describe('F12 – Superadmin, OTP khách hàng, SSO và widget', () => {
  test('F12-003 Trang đăng nhập superadmin riêng: không hỏi mã cơ sở, có đường về trang nhân sự', async ({
    page,
  }) => {
    await page.goto(`${servers.baseUrl}/admin/login`);

    await expect(page.getByText('Đăng nhập cổng nền tảng')).toBeVisible();
    await expect(page.getByLabel('Mã cơ sở')).toHaveCount(0);
    await expect(page.locator('main a[href="/login"]')).toBeVisible();
    await page.getByRole('link', { name: 'Đăng nhập', exact: true }).click();
    await page.waitForURL('**/mock-keycloak/superadmin');
  });

  test('F12-004 Màn hình nhập OTP: email đã gửi, ô mã 6 số, đồng hồ 5 phút, nút gửi lại đếm ngược 60 giây', async ({
    page,
  }) => {
    await openOtpStep(page);

    await expect(page.getByText(EMAIL)).toBeVisible();
    await expect(page.getByText(/^0[45]:\d\d$/)).toBeVisible();
    await expect(page.getByRole('button', { name: /Gửi lại mã sau (60|5\d) giây/ })).toBeDisabled();
    await expect(page.getByRole('button', { name: 'Đổi email' })).toBeVisible();
    await expect(confirmButton(page)).toBeVisible();
    expect(servers.state.otpSendCalls).toHaveLength(1);
  });

  test('F12-013 Nhập OTP 6 chữ số: ký tự khác chữ số bị loại, mã đúng được gửi đi và mở được trang', async ({
    page,
  }) => {
    await openOtpStep(page);

    await otpInput(page).pressSequentially('12a3-456');
    await expect(otpInput(page)).toHaveValue('123456');
    await confirmButton(page).click();

    await expect(otpInput(page)).toHaveCount(0);
    expect(servers.state.otpVerifyCalls).toMatchObject([{ email: EMAIL, otp: '123456' }]);
  });

  test('F12-015 Dán chuỗi "12345678" vào ô OTP: chỉ giữ 6 chữ số đầu', async ({ page, context }) => {
    await context.grantPermissions(['clipboard-read', 'clipboard-write']);
    await openOtpStep(page);

    await page.evaluate(() => navigator.clipboard.writeText('12345678'));
    await otpInput(page).focus();
    await page.keyboard.press('ControlOrMeta+V');

    await expect(otpInput(page)).toHaveValue('123456');
  });

  test('F12-039 Nhấn "Đổi email" ở màn hình OTP: quay lại bước nhập email', async ({ page }) => {
    await openOtpStep(page);

    await page.getByRole('button', { name: 'Đổi email' }).click();

    await expect(page.getByLabel('Email nhận mã')).toBeEditable();
    await expect(otpInput(page)).toHaveCount(0);
  });

  test('F12-031 Cấu hình SSO: có nút "Kiểm tra kết nối" để thẩm định thông số trước khi lưu', async ({
    page,
  }) => {
    await page.goto(`${servers.baseUrl}/auth/callback?code=code-tenant-admin`);
    await page.waitForURL('**/pk-alpha/tenant');
    // Harness không có API cấu hình SSO: trả trạng thái "chưa cấu hình" đúng như BFF trả cho cơ sở mới.
    await page.route('**/api/tenant/idp', (route) =>
      route.fulfill({ json: { success: true, data: { configured: false, config: null } } })
    );
    await page.goto(`${servers.baseUrl}/pk-alpha/tenant/sso`);
    const clientId = page.getByLabel('Mã ứng dụng (Client ID)');
    await expect(clientId).toBeVisible();

    await expect(
      page.getByRole('button', { name: /kiểm tra kết nối/i }),
      'REQ-AUTH-04 yêu cầu nút kiểm tra kết nối tới nhà cung cấp định danh trước khi lưu'
    ).toBeVisible();
  });

  test('F12-076 Gửi lại OTP: khóa trong 60 giây, sau đó gửi được mã mới và đếm lại', async ({ page }) => {
    await page.clock.install();
    await openOtpStep(page);

    await page.clock.runFor(58_000);
    await expect(page.getByRole('button', { name: /Gửi lại mã sau \d+ giây/ })).toBeDisabled();
    await page.clock.runFor(3_000);
    await page.getByRole('button', { name: 'Gửi lại mã xác minh' }).click();

    await expect(page.getByRole('button', { name: /Gửi lại mã sau \d+ giây/ })).toBeDisabled();
    expect(servers.state.otpSendCalls).toHaveLength(2);
  });

  test('F12-077 Quá 5 phút: báo mã hết hiệu lực và khóa nút xác nhận', async ({ page }) => {
    await page.clock.install();
    await openOtpStep(page);
    await otpInput(page).fill('123456');

    await page.clock.runFor(301_000);

    await expect(page.getByRole('alert').filter({ hasText: 'hết hiệu lực' })).toBeVisible();
    await expect(confirmButton(page)).toBeDisabled();
    expect(servers.state.otpVerifyCalls).toHaveLength(0);
  });

  test('F12-078 Nhập sai OTP 3 lần: hiện số lần còn lại rồi khóa, buộc xin mã mới', async ({ page }) => {
    await page.route('**/api/auth/customer/otp/verify', (route) =>
      route.fulfill({
        status: 400,
        contentType: 'application/json',
        body: JSON.stringify({ success: false, errorCode: 'AUTH_013', message: 'Mã xác minh không đúng.' }),
      })
    );
    await openOtpStep(page);

    for (const left of [2, 1]) {
      await otpInput(page).fill('000000');
      await confirmButton(page).click();
      await expect(page.getByText(`Còn ${left} lần thử`)).toBeVisible();
    }
    await otpInput(page).fill('000000');
    await confirmButton(page).click();

    await expect(page.getByText(/nhập sai mã xác minh 3 lần/)).toBeVisible();
    await expect(confirmButton(page)).toBeDisabled();
  });

  test('F12-079 Widget: phát lại cùng một yêu cầu định danh đã ký bị từ chối 409', async ({ page }) => {
    const payload = signE2eWidgetSsoPayload();

    expect((await postWidgetSso(page, payload)).status).toBe(200);
    expect(await postWidgetSso(page, payload)).toEqual({ status: 409, errorCode: 'WIDGET_NONCE_REPLAYED' });
    expect(servers.state.widgetSsoCalls).toBe(1);
  });

  test('F12-080 Widget: sửa số điện thoại sau khi ký hoặc chữ ký quá 5 phút đều bị từ chối 401', async ({
    page,
  }) => {
    expect(
      await postWidgetSso(page, { ...signE2eWidgetSsoPayload(), phoneNumber: '0999999999' })
    ).toEqual({ status: 401, errorCode: 'WIDGET_SIGNATURE_INVALID' });
    expect(
      await postWidgetSso(page, signE2eWidgetSsoPayload({ timestamp: Math.floor(Date.now() / 1000) - 310 }))
    ).toEqual({ status: 401, errorCode: 'WIDGET_SIGNATURE_EXPIRED' });
    expect(servers.state.widgetSsoCalls).toBe(0);
  });
});
