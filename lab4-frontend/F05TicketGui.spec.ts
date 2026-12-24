/**
 * Lab 4 – Thực thi ca kiểm thử hộp đen F05 (Vé điện tử) trên giao diện khách hàng (UI-01, REQ-TICKET-02…04).
 * Repo NextTurn frontend, branch main, commit 1c7035c; backend giả lập + SSE giả lập (khHarness.ts).
 */
import { expect, type Page, test } from '@playwright/test';

import { backgroundRgb, type KhServers, smallTouchTargets, startKhServers, ticket } from './khHarness';

let servers: KhServers;

test.beforeAll(async () => {
  servers = await startKhServers();
});
test.afterAll(async () => {
  await servers?.stop();
});
test.beforeEach(async ({ context }) => {
  servers.reset();
  await context.clearCookies();
});

const metric = (page: Page, name: string) => page.locator(`[data-metric="${name}"]`);

async function openTicket(page: Page, code: string, live = true) {
  await page.goto(`${servers.baseUrl}/pk-alpha/tickets/${code}`);
  await expect(page.locator('[data-perforated-ticket]')).toBeVisible();
  if (live) await servers.sse.waitForTicketClient(code);
}

test.describe('F05 – Vé điện tử trên điện thoại', () => {
  test.use({ viewport: { width: 375, height: 812 } });

  test('F05-001 Bố cục thẻ vé điện tử – nửa trên', async ({ page }) => {
    servers.state.tickets.set('A-001', ticket('A-001'));
    await openTicket(page, 'A-001');
    const code = page.locator('[data-ticket-hero-code]');
    await expect(code).toHaveText('A-001');
    const size = await code.evaluate((element) => parseFloat(getComputedStyle(element).fontSize));
    expect(size).toBeGreaterThanOrEqual(48);
    await expect(page.getByText('Khám tổng quát')).toBeVisible();
    const card = (await page.locator('[data-perforated-ticket]').boundingBox())!;
    expect(card.width / 375).toBeGreaterThan(0.9);
    // Đường răng cưa: nét đứt nằm giữa mã vé và khối thông tin hàng đợi.
    const tear = page.locator('[data-perforated-ticket] .border-dashed');
    expect(await tear.evaluate((element) => getComputedStyle(element).borderTopStyle)).toBe('dashed');
    const tearY = (await tear.boundingBox())!.y;
    expect(tearY).toBeGreaterThan((await code.boundingBox())!.y);
    expect(tearY).toBeLessThan((await metric(page, 'peopleAheadCount').boundingBox())!.y);
  });

  test('F05-002 Bố cục thẻ vé điện tử – nửa dưới', async ({ page }) => {
    servers.state.tickets.set('A-003', ticket('A-003'));
    await openTicket(page, 'A-003');
    await expect(metric(page, 'peopleAheadCount')).toHaveText('2');
    await expect(metric(page, 'estimatedWaitMinutes')).toHaveText('30 phút');
    await expect(metric(page, 'currentServingNumber')).toHaveText('A-001');
    await expect(
      page.locator('main').locator('[role="progressbar"], progress, meter'),
      'Thiếu thanh tiến trình thể hiện vị trí tương đối trong hàng đợi'
    ).toBeVisible({ timeout: 3_000 });
  });

  test('F05-003 Thẻ vé đổi màu khi sắp đến lượt', async ({ page }) => {
    servers.state.tickets.set('A-004', ticket('A-004', { peopleAheadCount: 3, queuePosition: 4 }));
    await openTicket(page, 'A-004');
    await expect(metric(page, 'peopleAheadCount')).toHaveText('3');
    servers.sse.emitTicketEvent('A-004', 'queue-progress', {
      peopleAheadCount: 2,
      queuePosition: 3,
      approachingTurnAlert: true,
    });
    await expect(metric(page, 'peopleAheadCount')).toHaveText('2');
    await expect(page.locator('[data-approaching-alert]')).toContainText('Sắp đến lượt');

    const [red, , blue] = await backgroundRgb(page, '[data-perforated-ticket]');
    expect
      .soft(red - blue, 'Toàn bộ thẻ vé phải chuyển nền cam nhạt (kênh đỏ lớn hơn hẳn kênh xanh dương)')
      .toBeGreaterThan(15);
    expect
      .soft(
        await page
          .locator('[data-perforated-ticket]')
          .evaluate((element) => getComputedStyle(element).animationName),
        'Viền thẻ vé phải nhấp nháy nhẹ'
      )
      .not.toBe('none');
  });

  test('F05-004 Hộp thoại khi được gọi chính thức', async ({ page }) => {
    servers.state.tickets.set('A-002', ticket('A-002', { peopleAheadCount: 0, queuePosition: 1 }));
    await openTicket(page, 'A-002');
    servers.sse.emitTicketEvent('A-002', 'TICKET_CALLED', {
      status: 'CALLING',
      counterLabel: 'Quầy 01',
    });
    await expect(page.locator('[data-ticket-status-banner="CALLING"]')).toContainText('Quầy 01');
    await expect(
      page.getByRole('dialog').getByRole('button', { name: 'Tôi đã sẵn sàng' }),
      'Phải có hộp thoại toàn màn hình kèm nút "Tôi đã sẵn sàng"'
    ).toBeVisible({ timeout: 3_000 });
  });

  test('F05-005 Chức năng "Tìm vé của tôi" trên trang chủ', async ({ page }) => {
    servers.state.tickets.set('A-001', ticket('A-001'));
    servers.state.ticketRecoverByPhone.set('0912345678', ['A-001']);
    // Phần tra cứu: kiểm ở trang "Phiếu của bạn".
    await page.goto(`${servers.baseUrl}/pk-alpha/tickets/recover`);
    const phone = page.getByLabel('Số điện thoại (10 chữ số)');
    const search = page.getByRole('button', { name: 'Tìm phiếu đang hoạt động' });
    await phone.fill('09123');
    await search.click();
    const error = page.getByText('Vui lòng nhập số điện thoại gồm đúng 10 chữ số.');
    await expect(error).toBeVisible();
    expect((await error.boundingBox())!.y).toBeGreaterThan((await phone.boundingBox())!.y);
    await phone.fill('0912345678');
    await search.click();
    await page.locator('[data-recovered-ticket-list]').getByRole('link', { name: /A-001/ }).click();
    await page.waitForURL('**/pk-alpha/tickets/A-001');

    // Lối vào từ trang chủ.
    await page.goto(`${servers.baseUrl}/pk-alpha`);
    await expect(page.getByRole('heading', { name: 'Chọn dịch vụ đặt hẹn' })).toBeVisible();
    await expect(
      page.locator('a[href*="/tickets/recover"]').or(page.getByRole('button', { name: /vé|phiếu/i })),
      'Trang chủ của cơ sở phải có chức năng "Tìm vé của tôi"'
    ).toBeVisible({ timeout: 3_000 });
  });

  test('F05-006 Hiển thị trên trình duyệt di động', async ({ page }) => {
    servers.state.tickets.set('A-001', ticket('A-001'));
    await openTicket(page, 'A-001');
    const overflow = () =>
      page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(await overflow()).toBeLessThanOrEqual(0);
    expect(await smallTouchTargets(page)).toEqual([]);
    await page.goto(`${servers.baseUrl}/pk-alpha/tickets/recover`);
    await expect(page.locator('[data-device-ticket-list]')).toBeVisible();
    expect(await overflow()).toBeLessThanOrEqual(0);
    expect(await smallTouchTargets(page)).toEqual([]);
  });

  test('F05-035 Tìm vé bằng SĐT không có vé trong ngày', async ({ page }) => {
    await page.goto(`${servers.baseUrl}/pk-alpha/tickets/recover`);
    await page.getByLabel('Số điện thoại (10 chữ số)').fill('0999999999');
    await page.getByRole('button', { name: 'Tìm phiếu đang hoạt động' }).click();
    const empty = page.locator('[data-recover-empty]');
    await expect(empty).toContainText('Không tìm thấy phiếu đang hoạt động hôm nay');
    await expect(empty.getByRole('link', { name: 'Đặt lịch hẹn' })).toHaveAttribute(
      'href',
      '/pk-alpha/book'
    );
    await expect(page.locator('main')).not.toContainText('TICKET_009');
  });

  test('F05-036 Trang vé không lộ họ tên, SĐT của khách', async ({ page }) => {
    servers.state.tickets.set('A-001', ticket('A-001'));
    servers.state.ticketRecoverByPhone.set('0912345678', ['A-001']);
    const secrets = /Nguyễn Thị Hồng|0912345678|Bác sĩ Lan/;
    await openTicket(page, 'A-001');
    servers.sse.emitTicketEvent('A-001', 'queue-progress', { peopleAheadCount: 1 });
    await expect(metric(page, 'peopleAheadCount')).toHaveText('1');
    expect(await page.content()).not.toMatch(secrets);
    for (const path of [
      '/api/public/tickets/A-001?tenantCode=pk-alpha',
      '/api/public/pk-alpha/tickets/recover?customerPhone=0912345678',
    ]) {
      const response = await page.request.get(`${servers.baseUrl}${path}`);
      expect(response.status()).toBe(200);
      expect(await response.text()).not.toMatch(secrets);
    }
  });

  test('F05-037 Mất kết nối khi đang theo dõi vé và nút "Làm mới"', async ({ page }) => {
    servers.state.tickets.set('A-005', ticket('A-005', { peopleAheadCount: 4 }));
    await openTicket(page, 'A-005');
    servers.backendDown();
    await expect(page.locator('[data-connection-status]')).toHaveText('Mất kết nối', {
      timeout: 15_000,
    });
    await expect(page.locator('[data-ticket-hero-code]')).toHaveText('A-005'); // không trắng màn hình

    servers.state.tickets.get('A-005')!.peopleAheadCount = 1;
    servers.backendUp();
    await page.getByRole('button', { name: 'Làm mới' }).click();
    await expect(page.locator('[data-connection-status]')).toHaveText('Đang đồng bộ');
    await expect(metric(page, 'peopleAheadCount')).toHaveText('1');
  });

  test('F05-038 Mở lại vé đã xem trên cùng thiết bị', async ({ page, context }) => {
    servers.state.tickets.set('A-001', ticket('A-001'));
    await openTicket(page, 'A-001');
    await page.close();
    const reopened = await context.newPage();
    await reopened.goto(`${servers.baseUrl}/pk-alpha/tickets/recover`);
    await expect(reopened.locator('[data-device-ticket-list]')).toContainText('A-001');
    await reopened.goto(`${servers.baseUrl}/pk-beta/tickets/recover`);
    await expect(
      reopened.getByText('Chưa có phiếu thứ tự nào được lưu trên thiết bị này hôm nay.')
    ).toBeVisible();
  });

  test('F05-039 Vé chuyển sang vắng mặt', async ({ page }) => {
    servers.state.tickets.set('A-001', ticket('A-001', { status: 'CALLING', counterLabel: 'Quầy 01' }));
    await openTicket(page, 'A-001');
    servers.sse.emitTicketEvent('A-001', 'TICKET_NO_SHOW', { status: 'NO_SHOW' });
    const banner = page.locator('[data-ticket-status-banner="NO_SHOW"]');
    await expect(banner).toContainText('vắng mặt');
    await expect(banner).toContainText('liên hệ nhân viên quầy');
    await expect(page.getByRole('link', { name: 'Đánh giá trải nghiệm' })).toHaveCount(0);
    await expect.poll(() => servers.sse.getTicketClientCount('A-001')).toBe(0);
    await page.waitForTimeout(1_500);
    expect(servers.state.ticketStreamConnectCounts.get('A-001')).toBe(1); // không nối lại vô ích
  });

  test('F05-040 Thời gian cập nhật số người chờ khi có lượt gọi mới', async ({ page }) => {
    servers.state.tickets.set('A-009', ticket('A-009', { peopleAheadCount: 8 }));
    await openTicket(page, 'A-009');
    const delays: number[] = [];
    for (let ahead = 7; ahead >= 3; ahead -= 1) {
      const seenAt = page.evaluate(
        (expected) =>
          new Promise<number>((resolve) => {
            const node = document.querySelector('[data-metric="peopleAheadCount"]')!;
            const observer = new MutationObserver(() => {
              if (node.textContent === expected) {
                observer.disconnect();
                resolve(Date.now());
              }
            });
            observer.observe(node, { childList: true, characterData: true, subtree: true });
          }),
        String(ahead)
      );
      await page.waitForTimeout(100);
      const sentAt = Date.now();
      servers.sse.emitTicketEvent('A-009', 'queue-progress', { peopleAheadCount: ahead });
      delays.push((await seenAt) - sentAt);
    }
    expect(Math.max(...delays), `Độ trễ 5 lần (ms): ${delays.join(', ')}`).toBeLessThan(300);
  });

  test('F05-041 Mở đường dẫn vé không tồn tại', async ({ page }) => {
    await page.goto(`${servers.baseUrl}/pk-alpha/tickets/Z-999`);
    await expect(page.getByRole('heading', { name: 'Không tìm thấy phiếu thứ tự' })).toBeVisible();
    await expect(page.getByRole('link', { name: 'Tra cứu phiếu của bạn' })).toHaveAttribute(
      'href',
      '/pk-alpha/tickets/recover'
    );
    await expect(page.locator('main')).not.toContainText('TICKET_001');
  });
});
