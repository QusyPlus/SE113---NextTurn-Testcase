/**
 * Lab 4 – Thực thi ca kiểm thử hộp đen F08 (Màn hình sảnh công cộng) trên giao diện thật (UI-03).
 * Repo NextTurn frontend, branch main, commit 1c7035c; backend + luồng SSE giả lập (khHarness.ts).
 */
import { expect, type Page, test } from '@playwright/test';

import type { MockLobbyDisplayRecord, MockLobbyTicketRecord } from '../support/e2e-harness';
import { backgroundRgb, isoDay, type KhServers, startKhServers } from './khHarness';

let servers: KhServers;

test.beforeAll(async () => {
  servers = await startKhServers();
});
test.afterAll(async () => {
  await servers?.stop();
});
test.beforeEach(() => servers.reset());

function card(
  ticketCode: string,
  counterLabel: string,
  minute: number,
  status: 'CALLING' | 'SERVING' = 'CALLING',
  recallCount = 0
): MockLobbyTicketRecord {
  const at = `${isoDay(0)}T01:${String(minute).padStart(2, '0')}:00`;
  return {
    ticketCode,
    serviceName: 'Khám tổng quát',
    counterLabel,
    status,
    recallCount,
    calledAt: at,
    servedAt: status === 'SERVING' ? at : null,
  };
}

function board(
  callingTickets: MockLobbyTicketRecord[],
  servingTickets: MockLobbyTicketRecord[] = [],
  workDate = isoDay(0)
): MockLobbyDisplayRecord {
  return {
    tenantCode: 'pk-alpha',
    workDate,
    callingTickets,
    servingTickets,
    generatedAt: new Date().toISOString(),
  };
}

const calling = (page: Page) => page.getByRole('region', { name: 'Đang gọi số' });
const cardOf = (page: Page, code: string) => page.locator(`[data-ticket-code="${code}"]`);

async function openBoard(page: Page, sound = false) {
  await page.goto(`${servers.baseUrl}/pk-alpha/display`);
  await servers.sse.waitForLobbyClient();
  await page
    .getByRole('button', { name: sound ? 'Bật âm thanh' : 'Tiếp tục không âm thanh', exact: true })
    .click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
}

/** Ghi lại mọi tiếng chuông (Web Audio) và câu đọc (speechSynthesis) của trang. */
async function recordSound(page: Page) {
  await page.addInitScript(() => {
    const log = { tones: 0, spoken: [] as string[] };
    (window as unknown as { __sound: typeof log }).__sound = log;
    const start = OscillatorNode.prototype.start;
    OscillatorNode.prototype.start = function (when?: number) {
      log.tones += 1;
      return start.call(this, when);
    };
    if (window.speechSynthesis) {
      SpeechSynthesis.prototype.speak = function (utterance: SpeechSynthesisUtterance) {
        log.spoken.push(utterance.text);
      };
    }
    HTMLMediaElement.prototype.play = async function () {
      log.spoken.push(`audio:${this.src}`);
    };
  });
  return () =>
    page.evaluate(
      () => (window as unknown as { __sound: { tones: number; spoken: string[] } }).__sound
    );
}

test.describe('F08 – Màn hình hiển thị sảnh', () => {
  test.use({ viewport: { width: 1920, height: 1080 } });

  test('F08-001 Bố cục màn hình sảnh', async ({ page }) => {
    // Giả sử backend đã bổ sung danh sách chờ (DF-LOB-01) để tách riêng phần giao diện.
    const waiting = ['A-002', 'A-003'].map((code) => ({ ...card(code, '', 0), status: 'WAITING' }));
    servers.state.lobbyDisplay = {
      ...board([card('A-001', 'Quầy 01', 5)]),
      waitingTickets: waiting,
    } as MockLobbyDisplayRecord;
    await openBoard(page);

    const luminance = (await backgroundRgb(page, '[data-lobby-board]'))
      .slice(0, 3)
      .reduce((sum, value) => sum + value, 0);
    expect(luminance / 3).toBeLessThan(60); // nền tối
    await expect(cardOf(page, 'A-001')).toContainText('Quầy 01');
    await expect(page.locator('footer')).toContainText('Phòng khám Alpha');
    await expect(page.locator('[data-lobby-clock]')).toHaveText(/\d{2}:\d{2}:\d{2}/);

    await expect
      .soft(page.locator('main'), 'Bên trái phải có danh sách mã vé đang chờ')
      .toContainText('A-002', { timeout: 2_000 });
    const share = (await calling(page).boundingBox())!.width / 1920;
    expect.soft(share, 'Khu vực vé đang gọi phải chiếm khoảng 70% chiều rộng').toBeGreaterThan(0.6);
    await expect
      .soft(page.locator('footer').locator('img'), 'Góc dưới phải có logo cơ sở')
      .toBeVisible({ timeout: 2_000 });
  });

  test('F08-002 Hiệu ứng khi có lượt gọi mới', async ({ page }) => {
    await openBoard(page);
    await expect(calling(page)).toContainText('Chưa có số đang gọi');
    servers.sse.emitLobbyEvent('TICKET_CALLED', board([card('A-001', 'Quầy 01', 5)]));
    const highlighted = page.locator('[data-ticket-code="A-001"][data-highlight="called"]');
    await expect(highlighted).toBeVisible();
    const startedAt = Date.now();
    expect(await highlighted.evaluate((element) => getComputedStyle(element).animationName)).not.toBe(
      'none'
    );
    await expect(highlighted).toHaveCount(0, { timeout: 10_000 });
    expect(Date.now() - startedAt, 'Hiệu ứng nhấp nháy phải kéo dài 5 giây (ms)').toBeGreaterThan(4_500);
  });

  test('F08-003 Âm thanh lời mời qua loa sảnh', async ({ page }) => {
    const sound = await recordSound(page);
    await openBoard(page, true);
    servers.sse.emitLobbyEvent('TICKET_CALLED', board([card('A-001', 'Quầy 01', 5)]));
    await expect(cardOf(page, 'A-001')).toBeVisible();
    await expect.poll(async () => (await sound()).tones).toBeGreaterThan(0); // có chuông báo
    await page.waitForTimeout(2_000);
    expect(
      (await sound()).spoken.join(' '),
      'Phải đọc lời mời "Kính mời quý khách số A-001 đến quầy số 01."'
    ).toContain('A-001');
  });

  test('F08-004 Không có lượt gọi trong 2 phút', async ({ page }) => {
    await page.clock.install();
    await openBoard(page);
    const before = await calling(page).innerText();
    await page.clock.runFor(125_000);
    expect(
      await calling(page).innerText(),
      'Sau 2 phút khu vực tâm điểm phải chuyển sang thông tin hướng dẫn / quảng cáo'
    ).not.toBe(before);
  });

  test('F08-005 Mất mạng và tự kết nối lại', async ({ page, context }) => {
    test.setTimeout(90_000);
    servers.state.lobbyDisplay = board([card('A-001', 'Quầy 01', 5)]);
    await openBoard(page);
    await context.setOffline(true);
    servers.cutStreams(); // kết nối SSE đang mở bị đứt, trình duyệt không còn mạng để nối lại
    await expect(page.locator('[data-connection-status]')).toHaveText('Mất kết nối', {
      timeout: 15_000,
    });
    await expect(cardOf(page, 'A-001')).toBeVisible(); // không trắng màn hình
    await expect
      .soft(page.locator('main'), 'Phải có lớp phủ mờ "Đang kết nối lại..."')
      .toContainText('Đang kết nối lại', { timeout: 2_000 });
    await page.waitForTimeout(15_000);

    servers.state.lobbyDisplay = board([card('A-002', 'Quầy 02', 9), card('A-001', 'Quầy 01', 5)]);
    await context.setOffline(false);
    const restoredAt = Date.now();
    await expect(cardOf(page, 'A-002')).toBeVisible({ timeout: 30_000 });
    expect.soft(Date.now() - restoredAt, 'Thời gian nối lại sau khi có mạng (ms)').toBeLessThan(5_000);
    await expect(page.locator('[data-connection-status]')).toHaveText('Đang đồng bộ');
  });

  test('F08-030 Gọi lại một vé khi đang có nhiều vé được gọi', async ({ page }) => {
    // Backend giữ nguyên calledAt khi gọi lại (TenantQueueCallingServiceImpl.recallTicket).
    servers.state.lobbyDisplay = board([card('A-001', 'Quầy 01', 5), card('A-002', 'Quầy 02', 7)]);
    await openBoard(page);
    servers.sse.emitLobbyEvent(
      'TICKET_RECALLED',
      board([card('A-001', 'Quầy 01', 5, 'CALLING', 1), card('A-002', 'Quầy 02', 7)])
    );
    const highlighted = page.locator('[data-highlight="recalled"]');
    await expect(highlighted).toHaveCount(1);
    await expect(highlighted, 'Vé được gọi lại là A-001').toHaveAttribute('data-ticket-code', 'A-001', {
      timeout: 1_000,
    });
  });

  test('F08-031 Máy chủ gián đoạn 15 giây rồi hoạt động lại', async ({ page }) => {
    test.setTimeout(120_000);
    servers.state.lobbyDisplay = board([card('A-001', 'Quầy 01', 5)]);
    await openBoard(page);
    servers.backendDown();
    await page.waitForTimeout(15_000);
    await expect(page.locator('[data-connection-status]')).toHaveText('Mất kết nối');
    servers.state.lobbyDisplay = board([card('A-002', 'Quầy 02', 9)]);
    servers.backendUp();
    const restoredAt = Date.now();
    await expect(cardOf(page, 'A-002')).toBeVisible({ timeout: 70_000 });
    expect(Date.now() - restoredAt, 'Thời gian tự nối lại (ms)').toBeLessThan(5_000);
  });

  test('F08-032 Sang ngày mới: bảng được thay toàn bộ mà không tải lại trang', async ({ page }) => {
    servers.state.lobbyDisplay = board(
      [card('A-098', 'Quầy 01', 5)],
      [card('A-097', 'Quầy 02', 1, 'SERVING')]
    );
    await openBoard(page);
    await page.evaluate(() => {
      (window as unknown as { __sameDocument: boolean }).__sameDocument = true;
    });
    servers.sse.emitLobbyEvent('INITIAL_DISPLAY', board([], [], isoDay(1)));
    await expect(cardOf(page, 'A-098')).toHaveCount(0);
    await expect(cardOf(page, 'A-097')).toHaveCount(0);
    servers.sse.emitLobbyEvent(
      'TICKET_CALLED',
      board([card('A-001', 'Quầy 01', 1)], [], isoDay(1))
    );
    await expect(cardOf(page, 'A-001')).toHaveAttribute('data-highlight', 'called');
    expect(
      await page.evaluate(() => (window as unknown as { __sameDocument?: boolean }).__sameDocument)
    ).toBe(true);
  });

  test('F08-033 Nhiều hơn 4 vé đang gọi: tự lật trang, vé mới về trang 1', async ({ page }) => {
    const six = [1, 2, 3, 4, 5, 6].map((n) => card(`A-00${n}`, `Quầy 0${n}`, n));
    servers.state.lobbyDisplay = board(six);
    await page.clock.install();
    await openBoard(page);
    await expect(calling(page).locator('[data-ticket-code]')).toHaveCount(4);
    await expect(cardOf(page, 'A-006')).toBeVisible();
    await expect(cardOf(page, 'A-001')).toHaveCount(0);
    await page.clock.runFor(8_000);
    await expect(cardOf(page, 'A-001')).toBeVisible();
    await expect(cardOf(page, 'A-006')).toHaveCount(0);
    servers.sse.emitLobbyEvent('TICKET_CALLED', board([...six, card('A-007', 'Quầy 07', 9)]));
    await expect(cardOf(page, 'A-007')).toHaveAttribute('data-highlight', 'called');
  });

  test('F08-034 Hộp thoại bật âm thanh và chuông báo khi gọi số', async ({ page }) => {
    const sound = await recordSound(page);
    await page.clock.install();
    servers.state.lobbyDisplay = board([card('A-001', 'Quầy 01', 5)]);
    await page.goto(`${servers.baseUrl}/pk-alpha/display`);
    await servers.sse.waitForLobbyClient();
    await expect(page.getByRole('dialog', { name: 'Bật âm thanh thông báo' })).toBeVisible();
    await page.clock.runFor(12_500); // TV không có người thao tác: hộp thoại tự đóng
    await expect(page.getByRole('dialog')).toHaveCount(0);
    const toggle = page.getByRole('button', { name: /Âm thanh: / });
    await expect(toggle).toHaveText('Âm thanh: Tắt');
    await toggle.click();
    await expect(toggle).toHaveText('Âm thanh: Bật');
    expect((await sound()).tones).toBe(0);
    servers.sse.emitLobbyEvent('TICKET_COMPLETED', board([]));
    await expect(cardOf(page, 'A-001')).toHaveCount(0);
    expect((await sound()).tones).toBe(0);
    servers.sse.emitLobbyEvent('TICKET_CALLED', board([card('A-002', 'Quầy 02', 7)]));
    await expect.poll(async () => (await sound()).tones).toBe(2);
  });

  test('F08-035 Thời gian từ lúc trình duyệt nhận sự kiện tới lúc nhấp nháy', async ({ page }) => {
    await openBoard(page);
    const delays: number[] = [];
    for (let n = 1; n <= 5; n += 1) {
      const code = `A-00${n}`;
      const seenAt = page.evaluate(
        (selector) =>
          new Promise<number>((resolve) => {
            const observer = new MutationObserver(() => {
              if (document.querySelector(selector)) {
                observer.disconnect();
                resolve(Date.now());
              }
            });
            observer.observe(document.body, { childList: true, attributes: true, subtree: true });
          }),
        `[data-ticket-code="${code}"][data-highlight="called"]`
      );
      await page.waitForTimeout(100);
      const sentAt = Date.now();
      servers.sse.emitLobbyEvent('TICKET_CALLED', board([card(code, 'Quầy 01', n)]));
      delays.push((await seenAt) - sentAt);
    }
    expect(Math.max(...delays), `Độ trễ 5 lần (ms): ${delays.join(', ')}`).toBeLessThan(200);
  });

  test('F08-036 Hai lượt gọi tới liền nhau (hai quầy gọi cùng lúc, hoặc phát bù sau khi nối lại)', async ({ page }) => {
    await openBoard(page);
    const first = card('A-001', 'Quầy 01', 5);
    servers.sse.emitLobbyEvent('TICKET_CALLED', board([first]));
    servers.sse.emitLobbyEvent('TICKET_CALLED', board([first, card('B-001', 'Quầy 02', 6)]));
    await expect(cardOf(page, 'B-001')).toHaveAttribute('data-highlight', 'called');
    await expect(cardOf(page, 'A-001'), 'Vé gọi trước cũng phải được nhấp nháy').toHaveAttribute(
      'data-highlight',
      'called',
      { timeout: 1_000 }
    );
  });
});
