/**
 * Lab 4 – Thực thi ca kiểm thử hộp đen F10 (Khảo sát và đánh giá) trên giao diện (REQ-FEEDBACK-01, 02, 04).
 * Repo NextTurn frontend, branch main, commit 1c7035c; backend giả lập (khHarness.ts).
 */
import { expect, type Page, test } from '@playwright/test';

import {
  createMockTenantAdminRoutes,
  createTenantAdminMockState,
} from '../support/mock-tenant-admin-routes';
import { fail, type KhServers, ok, startKhServers, ticket } from './khHarness';

let servers: KhServers;

test.beforeAll(async () => {
  servers = await startKhServers({
    extraRouteHandlers: createMockTenantAdminRoutes(createTenantAdminMockState()),
  });
});
test.afterAll(async () => {
  await servers?.stop();
});
test.beforeEach(async ({ context }) => {
  servers.reset();
  await context.clearCookies();
});

const API = '/api/v1/public/feedback/fb-token-1';
const FORM = {
  feedbackToken: 'fb-token-1',
  ticketCode: 'A-001',
  serviceName: 'Khám tổng quát',
  providerName: 'Bác sĩ Lan',
  availableCriteriaTags: ['Thái độ phục vụ', 'Thời gian chờ', 'Không gian cơ sở'],
};

const submits = () => servers.calls.filter((call) => call.method === 'POST');
const send = (page: Page) => page.getByRole('button', { name: 'Gửi đánh giá' });
const star = (page: Page, score: number) => page.getByRole('radio', { name: new RegExp(`^${score} sao`) });

async function openForm(page: Page) {
  servers.onBackend('GET', API, () => ok(FORM));
  servers.onBackend('POST', API, () => ok({ id: 'fb-1' }, 201));
  await page.goto(`${servers.baseUrl}/pk-alpha/feedback/fb-token-1`);
  await expect(send(page)).toBeVisible();
}

test.describe('F10 – Đánh giá của khách hàng', () => {
  test.use({ viewport: { width: 375, height: 812 } });

  test('F10-001 Biểu mẫu đánh giá dịch vụ', async ({ page }) => {
    await openForm(page);
    const summary = page.getByRole('region', { name: 'Thông tin lượt phục vụ' });
    await expect(summary).toContainText('A-001');
    await expect(summary).toContainText('Khám tổng quát');
    await expect(summary).toContainText('Bác sĩ Lan');
    const stars = page.getByRole('radiogroup', { name: 'Mức độ hài lòng' }).getByRole('radio');
    await expect(stars).toHaveCount(5);
    await expect(star(page, 1)).toHaveAccessibleName('1 sao - Rất không hài lòng');
    await expect(star(page, 5)).toHaveAccessibleName('5 sao - Rất hài lòng');
    for (const tag of FORM.availableCriteriaTags) {
      await expect(page.getByRole('button', { name: tag })).toBeVisible();
    }
    await expect(page.getByText('0/500 ký tự')).toBeVisible();
  });

  test('F10-002 Tự chuyển sang biểu mẫu đánh giá khi hoàn tất phục vụ', async ({ page }) => {
    servers.onBackend('GET', API, () => ok(FORM));
    servers.state.tickets.set('A-001', ticket('A-001', { status: 'SERVING', counterLabel: 'Quầy 01' }));
    await page.goto(`${servers.baseUrl}/pk-alpha/tickets/A-001`);
    await servers.sse.waitForTicketClient('A-001');
    servers.sse.emitTicketEvent('A-001', 'TICKET_COMPLETED', {
      status: 'COMPLETED',
      feedbackToken: 'fb-token-1',
    });
    await expect(page.getByRole('link', { name: 'Đánh giá trải nghiệm' })).toBeVisible();
    await expect(page, 'Trang vé phải tự chuyển sang biểu mẫu đánh giá').toHaveURL(
      /\/pk-alpha\/feedback\/fb-token-1/,
      { timeout: 6_000 }
    );
  });

  test('F10-004 Thông điệp cảm ơn / đã đánh giá / hết hạn', async ({ page }) => {
    await openForm(page);
    await star(page, 4).click();
    await send(page).click();
    await expect(page.getByText('Cảm ơn bạn đã đánh giá')).toBeVisible();
    await expect(send(page)).toHaveCount(0);

    servers.onBackend('GET', API, () => fail(409, 'FEEDBACK_003', 'Bạn đã hoàn thành đánh giá'));
    await page.reload();
    await expect(page.locator('main')).toContainText('Bạn đã gửi đánh giá cho lượt phục vụ này');
    await expect(page.locator('main')).toContainText('Cảm ơn');

    servers.onBackend('GET', API, () => fail(410, 'FEEDBACK_002', 'Phiên đánh giá đã hết hạn'));
    await page.reload();
    await expect(page.locator('main')).toContainText('Liên kết đánh giá đã hết hạn');
    await expect(send(page)).toHaveCount(0);
  });

  test('F10-030 Gửi đánh giá khi chưa chọn sao', async ({ page }) => {
    await openForm(page);
    await page.getByLabel('Ý kiến đóng góp (không bắt buộc)').fill('Phục vụ tốt');
    await send(page).click();
    await expect(
      page.getByText('Vui lòng chọn số sao hài lòng trước khi gửi đánh giá.')
    ).toBeVisible();
    expect(submits()).toHaveLength(0);
  });

  test('F10-031 Giới hạn 500 ký tự và nội dung gửi đi', async ({ page }) => {
    await openForm(page);
    const comment = page.getByLabel('Ý kiến đóng góp (không bắt buộc)');
    await comment.fill('a'.repeat(499));
    await comment.press('End');
    await comment.pressSequentially('bc');
    await expect(page.getByText('500/500 ký tự')).toBeVisible();
    await expect(comment).toHaveValue(`${'a'.repeat(499)}b`);
    await star(page, 2).click();
    await star(page, 5).click(); // đổi ý: lấy lần chọn cuối
    await page.getByRole('button', { name: 'Thời gian chờ' }).click();
    await page.getByRole('button', { name: 'Thái độ phục vụ' }).click();
    await page.getByRole('button', { name: 'Thời gian chờ' }).click(); // bỏ chọn
    await send(page).click();
    await expect(page.getByText('Cảm ơn bạn đã đánh giá')).toBeVisible();
    expect(submits()[0].body).toEqual({
      ratingScore: 5,
      criteriaRatings: { 'Thái độ phục vụ': 5 },
      comment: `${'a'.repeat(499)}b`,
    });
  });

  test('F10-032 Lỗi máy chủ khi gửi: giữ nguyên nội dung để gửi lại', async ({ page }) => {
    await openForm(page);
    servers.onBackend('POST', API, () => fail(500, 'SYS_005', 'Database error'));
    await star(page, 4).click();
    await page.getByLabel('Ý kiến đóng góp (không bắt buộc)').fill('Rất hài lòng');
    await send(page).click();
    await expect(page.locator('main').getByRole('alert')).toContainText('sự cố tạm thời');
    await expect(page.getByLabel('Ý kiến đóng góp (không bắt buộc)')).toHaveValue('Rất hài lòng');
    await expect(star(page, 4)).toBeChecked();

    servers.onBackend('POST', API, () => ok({ id: 'fb-1' }, 201));
    await send(page).click();
    await expect(page.getByText('Cảm ơn bạn đã đánh giá')).toBeVisible();
  });

  test('F10-033 Bấm "Gửi đánh giá" hai lần liên tiếp', async ({ page }) => {
    await openForm(page);
    await star(page, 5).click();
    await send(page).dblclick();
    await expect(page.getByText('Cảm ơn bạn đã đánh giá')).toBeVisible();
    expect(submits()).toHaveLength(1);
  });

  test('F10-034 Chấm sao và gửi chỉ bằng bàn phím', async ({ page }) => {
    await openForm(page);
    await star(page, 1).focus();
    for (let step = 0; step < 3; step += 1) await page.keyboard.press('Tab');
    await expect(star(page, 4)).toBeFocused();
    await page.keyboard.press('Space');
    await expect(star(page, 4)).toBeChecked();
    await send(page).focus();
    await page.keyboard.press('Enter');
    await expect(page.getByText('Cảm ơn bạn đã đánh giá')).toBeVisible();
    expect(submits()[0].body.ratingScore).toBe(4);
  });

  test('F10-035 Đường dẫn không tồn tại và lượt phục vụ chưa hoàn tất', async ({ page }) => {
    const url = `${servers.baseUrl}/pk-alpha/feedback/fb-token-1`;
    servers.onBackend('GET', API, () => fail(404, 'FEEDBACK_001', 'Not found'));
    await page.goto(url);
    await expect(page.locator('main')).toContainText('Không tìm thấy liên kết đánh giá');
    servers.onBackend('GET', API, () => fail(409, 'FEEDBACK_005', 'Not completed'));
    await page.goto(url);
    await expect(page.locator('main')).toContainText('Lượt phục vụ chưa hoàn tất');
    await expect(page.locator('main')).not.toContainText('FEEDBACK_');
    await expect(send(page)).toHaveCount(0);
  });
});

test.describe('F10 – Trang quản lý đánh giá của quản trị viên', () => {
  const row = (id: string, ratingScore: number, comment: string) => ({
    id,
    ticketCode: `A-00${id}`,
    customerName: 'Nguyễn Thị Hồng',
    customerPhone: '0912345678',
    serviceName: 'Khám tổng quát',
    providerName: 'Bác sĩ Lan',
    ratingScore,
    criteriaRatings: { 'Thời gian chờ': ratingScore },
    comment,
    negativeFlag: ratingScore <= 2,
    createdAt: '2026-12-23T03:00:00',
  });

  async function openAdmin(page: Page) {
    const rows = [row('1', 1, 'Chờ quá lâu'), row('2', 5, 'Rất tốt'), row('3', 2, 'Chưa hài lòng')];
    servers.onBackend('GET', '/api/v1/feedbacks', () => ({
      status: 200,
      body: {
        success: true,
        data: rows,
        pagination: { page: 0, size: 20, totalElements: 45, totalPages: 3 },
      },
    }));
    servers.onBackend('GET', '/api/v1/feedbacks/summary', () =>
      ok({
        totalFeedbacks: 45,
        averageRating: 4.2,
        csatPercentage: 80,
        negativeCount: 5,
        ratingDistribution: { '1': 2, '2': 3, '3': 4, '4': 16, '5': 20 },
      })
    );
    await page.goto(`${servers.baseUrl}/auth/callback?code=code-tenant-admin`);
    await page.waitForURL('**/pk-alpha/tenant');
    await page.goto(`${servers.baseUrl}/pk-alpha/tenant/feedback`);
    await expect(page.getByTestId('feedback-row')).toHaveCount(3);
  }

  const listCalls = () => servers.calls.filter((call) => call.path === '/api/v1/feedbacks');

  test('F10-003 Trang "Quản lý Đánh giá"', async ({ page }) => {
    await openAdmin(page);
    await expect(page.getByTestId('feedback-summary-total')).toHaveText('45');
    await expect(page.getByTestId('feedback-summary-average')).toHaveText(/4[.,]2\/5/);
    await expect(page.getByTestId('feedback-summary-csat')).toHaveText(/80([.,]0)?\s?%/);
    await expect(page.getByTestId('feedback-summary-negative')).toHaveText('5');
    for (const label of ['Số sao', 'Dịch vụ', 'Điểm phục vụ', 'Từ ngày', 'Đến ngày']) {
      await expect(page.getByLabel(label, { exact: true })).toBeVisible();
    }
    const rows = page.getByTestId('feedback-row');
    const background = (index: number) =>
      rows.nth(index).evaluate((element) => getComputedStyle(element).backgroundColor);
    expect(await background(0)).not.toBe(await background(1)); // dòng 1 sao nổi bật so với dòng 5 sao
    expect(await background(2)).toBe(await background(0));

    await page.getByLabel('Số sao', { exact: true }).selectOption('1');
    await expect.poll(() => listCalls().at(-1)?.query.get('ratingScore')).toBe('1');
    await page.goto(`${servers.baseUrl}/pk-alpha/tenant/feedback?page=2`);
    await expect.poll(() => listCalls().at(-1)?.query.get('page')).toBe('1'); // trang 2, backend đếm từ 0
  });

  test('F10-036 Lọc theo khoảng ngày thiếu hoặc ngược', async ({ page }) => {
    await openAdmin(page);
    const error = page.getByTestId('feedback-date-error');
    await page.getByLabel('Từ ngày').fill('2026-12-20');
    await expect(error).toContainText('Khoảng ngày không hợp lệ');
    await page.getByLabel('Đến ngày').fill('2026-12-19');
    await expect(error).toBeVisible();
    await page.waitForTimeout(500);
    expect(listCalls().some((call) => call.query.has('fromDate'))).toBe(false);
    await page.getByLabel('Đến ngày').fill('2026-12-20');
    await expect(error).toHaveCount(0);
    await expect.poll(() => listCalls().at(-1)?.query.get('toDate')).toBe('2026-12-20');
    expect(listCalls().at(-1)?.query.get('fromDate')).toBe('2026-12-20');
  });

  test('F10-037 Nhân viên quầy không xem được trang quản lý đánh giá', async ({ page }) => {
    servers.onBackend('GET', '/api/v1/feedbacks', () => ok([]));
    await page.goto(`${servers.baseUrl}/auth/callback?code=code-counter-staff`);
    await page.waitForURL('**/pk-alpha/counter');
    await page.goto(`${servers.baseUrl}/pk-alpha/tenant/feedback`);
    await expect(page.locator('main [role="alert"]').first()).toContainText('Truy cập bị từ chối');
    await expect(page.getByLabel('Số sao')).toHaveCount(0);
    const api = await page.request.get(`${servers.baseUrl}/api/tenant/feedbacks`);
    expect(api.status()).toBe(403);
    expect(listCalls()).toHaveLength(0);
  });
});
