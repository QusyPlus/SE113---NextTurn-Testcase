/**
 * Lab 4 – Thực thi ca kiểm thử hộp đen F07 (Điều phối gọi số tại quầy) trên giao diện thật
 * `/pk-alpha/counter` và `/pk-alpha/counter/intake` (UI-02, REQ-QC-01…04, REQ-CHECK-IN-02).
 * Repo NextTurn frontend, branch main, commit 1c7035c. Backend được giả lập bằng e2e/support của repo.
 * Kỳ vọng viết theo SRS; ca đỏ là lỗi giao diện đã ghi trong bugs_QB.json.
 * Cách chạy: chép vào <frontend>/e2e/lab4/ rồi
 * `npx playwright test e2e/lab4/F07CounterConsole.spec.ts --project=desktop-chromium --workers=1`.
 */
import { expect, type Locator, type Page, test } from '@playwright/test';

import {
  type E2eServerHandle,
  type MockRouteHandler,
  startE2eServers,
} from '../support/e2e-harness';
import {
  type CounterMockState,
  createCounterMockState,
  createMockCounterRoutes,
  type MockCounterBoardTicket,
  resetCounterMockState,
} from '../support/mock-counter-routes';

let servers: E2eServerHandle;
let counter: CounterMockState;
/** Chèn trước backend giả lập để mô phỏng lỗi theo từng ca (trả true = đã xử lý). */
let override: MockRouteHandler | null = null;

const MINUTE = 60_000;
const ago = (ms: number) => new Date(Date.now() - ms).toISOString();

function ticket(
  code: string,
  overrides: Partial<MockCounterBoardTicket> = {}
): MockCounterBoardTicket {
  return {
    id: `tkt-${code}`,
    ticketCode: code,
    sequenceNumber: 1,
    serviceId: 'svc-1',
    serviceCode: 'SVC-0001',
    serviceName: 'Khám tổng quát',
    serviceStandardDuration: 30,
    customerType: 'WALK_IN',
    customerName: 'Nguyễn Thị Hồng',
    customerPhone: '0901234567',
    status: 'WAITING',
    priorityScore: 100,
    waitingMinutes: 5,
    recallCount: 0,
    version: 1,
    autoCompleted: false,
    actualDuration: null,
    counterStaffId: null,
    counterStaffName: null,
    counterLabel: null,
    providerId: null,
    providerName: null,
    receptionPointId: 'rp-main',
    receptionPointName: 'Quầy tiếp đón chính',
    issuedAt: ago(10 * MINUTE),
    calledAt: null,
    servedAt: null,
    completedAt: null,
    callEligible: true,
    callIneligibilityReason: null,
    ...overrides,
  };
}

const calling = (code: string, overrides: Partial<MockCounterBoardTicket> = {}) =>
  ticket(code, {
    status: 'CALLING',
    counterStaffId: 'user-cs-1',
    counterStaffName: 'Lê Minh',
    counterLabel: 'Quầy 02',
    calledAt: ago(5_000),
    version: 2,
    ...overrides,
  });

const serving = (code: string, overrides: Partial<MockCounterBoardTicket> = {}) =>
  calling(code, {
    status: 'SERVING',
    providerId: 'sp-1',
    providerName: 'Bác sĩ Lan',
    servedAt: ago(2 * MINUTE),
    version: 3,
    ...overrides,
  });

const specialist = (available: boolean) => ({
  staffId: 'sp-1',
  staffCode: 'SP-01',
  fullName: 'Bác sĩ Lan',
  busyServingCount: available ? 0 : 1,
  servedCountToday: 2,
  available,
});

test.beforeAll(async () => {
  counter = createCounterMockState();
  servers = await startE2eServers({
    extraRouteHandlers: [
      async (ctx) => (override ? override(ctx) : false),
      ...createMockCounterRoutes(counter),
    ],
  });
});

test.afterAll(async () => {
  await servers?.stop();
});

test.beforeEach(async ({ context }) => {
  servers.resetState();
  resetCounterMockState(counter);
  counter.specialists = [specialist(true)];
  override = null;
  await context.clearCookies();
});

async function openConsole(page: Page, options: { service?: boolean; label?: string } = {}) {
  await page.goto(`${servers.baseUrl}/auth/callback?code=code-counter-staff`);
  await page.waitForURL('**/pk-alpha/counter');
  await expect(page.getByTestId('counter-console')).toBeVisible();
  if (options.service !== false) {
    await page.getByLabel('Dịch vụ đang phụ trách').selectOption('svc-1');
    await expect(page.getByTestId('service-point-dock')).toBeVisible();
  }
  if (options.label) {
    await page.getByLabel('Quầy phục vụ', { exact: true }).fill(options.label);
    // Rời ô nhập để phím tắt có hiệu lực.
    await page.getByLabel('Quầy phục vụ', { exact: true }).blur();
  }
}

const callNextButton = (page: Page) => page.getByRole('button', { name: 'Gọi số tiếp theo' });
const refreshButton = (page: Page) => page.getByRole('button', { name: 'Làm mới' });
const callingCard = (page: Page, code: string) => page.getByTestId(`calling-card-tkt-${code}`);
const servingCard = (page: Page, code: string) => page.getByTestId(`serving-card-tkt-${code}`);
const waitingCard = (page: Page, code: string) => page.getByTestId(`waiting-card-tkt-${code}`);
const actions = (name: string) => counter.actionCalls.filter((call) => call.action === name);

/** Chờ thao tác trước xử lý xong VÀ bảng đã tải lại (thẻ mang version mới nhất). */
async function settle(page: Page) {
  await expect(callNextButton(page)).toBeEnabled();
  await expect(refreshButton(page)).toBeEnabled();
}

/** Màu viền và số phần tử (kể cả chính thẻ) đang có hiệu ứng CSS lặp. */
function readEmphasis(card: Locator) {
  return card.evaluate((element) => ({
    border: getComputedStyle(element).borderTopColor,
    animated: [element, ...element.querySelectorAll('*')].filter(
      (node) => getComputedStyle(node).animationName !== 'none'
    ).length,
  }));
}

test.describe('F07 – Giao diện bảng điều phối (UI-02)', () => {
  test('F07-001 Bảng điều phối có đủ 4 cột, nút gọi số, đồng hồ và tổng số vé chờ', async ({
    page,
  }) => {
    counter.waitingTickets = [ticket('A-003'), ticket('A-004')];
    counter.callingTickets = [calling('A-002')];
    counter.servingTickets = [serving('A-001')];
    counter.completedTickets = [
      serving('A-000', {
        status: 'COMPLETED',
        completedAt: ago(MINUTE),
        actualDuration: 12,
      }),
    ];
    await openConsole(page);

    await expect(page.getByRole('region', { name: 'Đang chờ' })).toContainText('A-004');
    await expect(page.getByRole('region', { name: 'Đang chờ' })).toContainText('2');
    await expect(page.getByRole('region', { name: 'Đang gọi' })).toContainText('A-002');
    await expect(page.getByRole('region', { name: 'Đang phục vụ' })).toContainText('A-001');
    await expect(callNextButton(page)).toBeVisible();
    await expect(callingCard(page, 'A-002').getByRole('button', { name: 'Gọi lại' })).toBeVisible();
    await expect(
      callingCard(page, 'A-002').getByRole('button', { name: 'Vắng mặt' })
    ).toBeVisible();

    // Đồng hồ: trên trang phải có giờ:phút hiện tại (đọc cùng lúc với đồng hồ của trình duyệt).
    const showsClock = await page.evaluate(() => {
      const now = new Date();
      const pad = (value: number) => String(value).padStart(2, '0');
      return document.body.innerText.includes(`${pad(now.getHours())}:${pad(now.getMinutes())}`);
    });
    expect
      .soft(showsClock, 'UI-02: thanh tác vụ phải có đồng hồ hiển thị thời gian hiện tại')
      .toBe(true);
    await expect(
      page.getByRole('heading', { name: /Hoàn tất|Hoàn thành|Vắng mặt/ }),
      'UI-02: thiếu cột 4 "Hoàn tất hoặc Vắng mặt"'
    ).toBeVisible({ timeout: 3_000 });
    await expect(page.getByRole('main')).toContainText('A-000');
  });

  test('F07-002 Thẻ vé có tên khách, loại khách, thời gian chờ và cảnh báo đỏ khi gọi quá 3 phút', async ({
    page,
  }) => {
    counter.waitingTickets = [
      ticket('A-005', { customerType: 'APPOINTMENT', waitingMinutes: 12 }),
      ticket('B-001', { customerName: 'Trần Văn Bình', waitingMinutes: 4 }),
    ];
    counter.callingTickets = [
      calling('A-001', { calledAt: ago(3 * MINUTE + 30_000) }),
      calling('A-002', { calledAt: ago(5_000), counterStaffId: 'user-cs-2' }),
    ];
    await openConsole(page);

    const card = waitingCard(page, 'A-005');
    await expect(card.getByText('A-005')).toBeVisible();
    await expect(card).toContainText('Đặt hẹn');
    await expect(waitingCard(page, 'B-001')).toContainText('Vãng lai');
    await expect(card).toContainText('Đã chờ 12 phút');
    await expect
      .soft(card, 'UI-02: mỗi thẻ vé phải hiển thị tên khách hàng')
      .toContainText('Nguyễn Thị Hồng', { timeout: 2_000 });

    // Thẻ A-001 đã gọi 3 phút 30 giây, A-002 vừa gọi 5 giây: phải khác nhau về viền + nhấp nháy.
    const overdue = await readEmphasis(callingCard(page, 'A-001'));
    const fresh = await readEmphasis(callingCard(page, 'A-002'));
    expect
      .soft(overdue.border, 'UI-02: thẻ gọi quá 3 phút phải đổi viền sang đỏ')
      .not.toBe(fresh.border);
    expect
      .soft(overdue.animated, 'UI-02: thẻ gọi quá 3 phút phải có viền nhấp nháy')
      .toBeGreaterThan(0);
  });

  test('F07-003 Chỉ số chuyên viên rảnh/tổng và khóa nút gọi số khi hết chuyên viên', async ({
    page,
  }) => {
    counter.waitingTickets = [ticket('A-002')];
    counter.servingTickets = [serving('A-001')];
    counter.specialists = [specialist(false)];
    await openConsole(page, { label: 'Quầy 02' });

    await expect(page.getByTestId('service-point-sp-1')).toContainText('Không khả dụng');
    await expect
      .soft(
        page.getByRole('main').getByText(/0\s*\/\s*1/),
        'UI-02: phải hiển thị chỉ số [rảnh/tổng], ví dụ "0/1 Chuyên viên sẵn sàng"'
      )
      .toBeVisible({ timeout: 2_000 });
    await expect
      .soft(callNextButton(page), 'UI-02: hết chuyên viên rảnh thì nút gọi số phải bị vô hiệu hóa')
      .toBeDisabled({ timeout: 2_000 });

    // Hoàn tất lượt đang phục vụ → chuyên viên rảnh, nút phải dùng được.
    counter.specialists = [specialist(true)];
    await servingCard(page, 'A-001').getByRole('button', { name: 'Hoàn thành' }).click();
    await expect(page.getByTestId('service-point-sp-1')).toHaveAttribute('data-state', 'available');
    await expect(callNextButton(page)).toBeEnabled();
  });

  test('F07-004 Phím tắt Space, R, T, N và âm báo khi gọi số', async ({ page }) => {
    await page.addInitScript(() => {
      const state = window as unknown as { __soundCount: number };
      state.__soundCount = 0;
      HTMLMediaElement.prototype.play = function play() {
        state.__soundCount += 1;
        return Promise.resolve();
      };
      const originalStart = OscillatorNode.prototype.start;
      OscillatorNode.prototype.start = function start(...args) {
        state.__soundCount += 1;
        return originalStart.apply(this, args);
      };
    });
    counter.waitingTickets = [ticket('A-001'), ticket('A-002')];
    await openConsole(page, { label: 'Quầy 02' });

    await page.keyboard.press('Space');
    await expect(callingCard(page, 'A-001')).toBeVisible();
    expect(actions('call-next')).toHaveLength(1);
    const sounds = await page.evaluate(
      () => (window as unknown as { __soundCount: number }).__soundCount
    );
    expect.soft(sounds, 'UI-02: gọi số phải phát âm báo ngắn trên máy tại quầy').toBeGreaterThan(0);

    await settle(page);
    await page.keyboard.press('r');
    await expect.poll(() => actions('recall').length).toBe(1);

    await settle(page);
    await page.keyboard.press('t');
    await expect
      .soft(servingCard(page, 'A-001'), 'UI-02: phím T phải chuyển vé sang chuyên môn')
      .toBeVisible({ timeout: 3_000 });
    if (actions('serve').length === 0) {
      await callingCard(page, 'A-001').getByRole('button', { name: 'Tiếp nhận phục vụ' }).click();
      await expect(servingCard(page, 'A-001')).toBeVisible();
    }

    await settle(page);
    await page.evaluate(() => (document.activeElement as HTMLElement | null)?.blur());
    await page.keyboard.press('Space');
    await expect(callingCard(page, 'A-002')).toBeVisible();
    for (let attempt = 1; attempt <= 3; attempt += 1) {
      await settle(page);
      await page.keyboard.press('r');
      await expect.poll(() => counter.callingTickets[0]?.recallCount).toBe(attempt);
    }
    await settle(page);
    await expect(page.getByTestId('no-show-tooltip-tkt-A-002')).toHaveCount(0);
    await page.keyboard.press('n');
    await expect.poll(() => actions('no-show').length).toBe(1);
    await expect(callingCard(page, 'A-002')).toHaveCount(0);
  });

  test('F07-005 Hàng đợi trống: nút gọi số bị khóa kèm dòng thông báo', async ({ page }) => {
    await openConsole(page, { label: 'Quầy 02' });

    await expect(page.getByTestId('waiting-column')).toContainText(/trống/i);
    await expect(
      callNextButton(page),
      'UI-02: hàng đợi trống thì nút "Gọi số tiếp theo" phải xám, không nhấn được'
    ).toBeDisabled({ timeout: 3_000 });
  });

  test('F07-006 Hai nhân viên cùng thao tác một vé: người gửi sau bị từ chối và thẻ về đúng cột', async ({
    page,
    browser,
  }) => {
    counter.callingTickets = [calling('A-001', { recallCount: 3 })];
    await openConsole(page);
    const secondContext = await browser.newContext();
    const second = await secondContext.newPage();
    try {
      await openConsole(second);
      await expect(callingCard(second, 'A-001')).toBeVisible();
      await expect(callingCard(page, 'A-001')).toBeVisible();

      // Người thứ nhất và người thứ hai bấm gần như đồng thời, cùng dựa trên version 2.
      await callingCard(page, 'A-001').getByRole('button', { name: 'Tiếp nhận phục vụ' }).click();
      await expect.poll(() => actions('serve').length).toBe(1);
      await callingCard(second, 'A-001').getByRole('button', { name: 'Vắng mặt' }).click();

      await expect(second.getByTestId('conflict-banner')).toContainText('A-001');
      await expect(second.getByTestId('conflict-banner')).toContainText(
        'đã được thay đổi bởi thao tác khác'
      );
      await expect(
        second.getByText('Phiếu A-001 đã được tiếp nhận phục vụ bởi thao tác khác.')
      ).toBeVisible();
      await expect(servingCard(second, 'A-001')).toBeVisible();
      await expect(callingCard(second, 'A-001')).toHaveCount(0);
      await expect(servingCard(page, 'A-001')).toBeVisible();
      expect(counter.servingTickets.map((item) => item.ticketCode)).toEqual(['A-001']);
      expect(actions('no-show')).toHaveLength(1);
    } finally {
      await secondContext.close();
    }
  });
});

test.describe('F07 – Ca bổ sung cho giao diện quầy', () => {
  test('F07-032 Gọi lại đủ 5 lần thì nút Gọi lại bị khóa và gợi ý đánh dấu vắng mặt', async ({
    page,
  }) => {
    counter.callingTickets = [calling('A-001', { recallCount: 4 })];
    await openConsole(page);

    const recall = callingCard(page, 'A-001').getByRole('button', {
      name: 'Gọi lại',
    });
    await expect(recall).toBeEnabled();
    await recall.click();
    await expect.poll(() => counter.callingTickets[0]?.recallCount).toBe(5);
    await expect(refreshButton(page)).toBeEnabled();
    await expect(callingCard(page, 'A-001')).not.toContainText('Chưa đủ điều kiện vắng mặt');
    await expect(
      recall,
      'UI-02: đã gọi lại 5 lần thì nút "Gọi lại" phải bị vô hiệu hóa'
    ).toBeDisabled({ timeout: 3_000 });
  });

  test('F07-033 Kéo thẻ từ "Đang gọi" thả sang "Đang phục vụ" để chuyển phục vụ', async ({
    page,
  }) => {
    counter.callingTickets = [calling('A-001')];
    await openConsole(page);

    await callingCard(page, 'A-001').dragTo(page.getByTestId('serving-column'), {
      sourcePosition: { x: 12, y: 12 },
    });
    await expect(
      servingCard(page, 'A-001'),
      'UI-02: bảng phải hỗ trợ kéo-thả thẻ giữa các cột'
    ).toBeVisible({ timeout: 3_000 });
    expect(actions('serve')).toHaveLength(1);
  });

  test('F07-034 Vắng mặt bị khóa khi chưa gọi lại đủ 3 lần và chưa quá 3 phút', async ({
    page,
  }) => {
    counter.callingTickets = [calling('A-001', { recallCount: 2, calledAt: ago(60_000) })];
    await openConsole(page);

    const noShow = callingCard(page, 'A-001').getByRole('button', {
      name: 'Vắng mặt',
    });
    await expect(noShow).toHaveAttribute('aria-disabled', 'true');
    await page.keyboard.press('n');
    await expect(page.getByRole('status').getByText('Chưa đủ điều kiện vắng mặt')).toBeVisible();
    expect(actions('no-show')).toHaveLength(0);

    await callingCard(page, 'A-001').getByRole('button', { name: 'Gọi lại' }).click();
    await expect(noShow).not.toHaveAttribute('aria-disabled', 'true');
    await expect(noShow).toBeEnabled();
    await noShow.click();
    await expect.poll(() => actions('no-show').length).toBe(1);
    await expect(callingCard(page, 'A-001')).toHaveCount(0);
  });

  test('F07-035 Gọi số khi chưa nhập nhãn quầy và nhãn quầy tối đa 50 ký tự', async ({ page }) => {
    counter.waitingTickets = [ticket('A-001')];
    await openConsole(page);

    await callNextButton(page).click();
    const label = page.getByLabel('Quầy phục vụ', { exact: true });
    await expect(page.getByText('Nhập quầy phục vụ trước khi gọi số')).toBeVisible();
    await expect(label).toBeFocused();
    expect(counter.actionCalls).toHaveLength(0);

    await label.pressSequentially('Q'.repeat(51));
    await expect(label).toHaveValue('Q'.repeat(50));
    await callNextButton(page).click();
    await expect(callingCard(page, 'A-001')).toBeVisible();
    expect(actions('call-next')[0]?.body).toMatchObject({
      counterLabel: 'Q'.repeat(50),
    });
  });

  test('F07-036 Cấp vé vãng lai tại quầy: số điện thoại 9, 10, 11 chữ số', async ({ page }) => {
    counter.receptionPoints = [
      {
        id: 'rp-main',
        pointCode: 'RP-01',
        pointName: 'Quầy tiếp đón chính',
        locationLabel: 'Tầng 1',
        serviceId: null,
        serviceCode: null,
        serviceName: null,
        qrMode: 'DYNAMIC',
        rotationSeconds: 60,
        status: 'ACTIVE',
        createdAt: '2026-12-20T08:00:00Z',
        updatedAt: '2026-12-20T08:00:00Z',
      },
    ];
    counter.qrTokensByPointId.set('rp-main', 'tok-quay');
    servers.state.receptionPointsByToken.set('tok-quay', {
      tenantCode: 'pk-alpha',
      tenantName: 'Phòng khám Alpha',
      receptionPointId: 'rp-main',
      pointCode: 'RP-01',
      pointName: 'Quầy tiếp đón chính',
      locationLabel: 'Tầng 1',
      qrMode: 'DYNAMIC',
      scopedService: null,
      availableServices: servers.state.services,
      supportsAppointmentCheckIn: true,
      supportsWalkIn: true,
      status: 'ACTIVE',
    });
    await openConsole(page, { service: false });
    await page.getByRole('link', { name: 'Tiếp nhận tại quầy' }).click();
    await page.waitForURL('**/counter/intake');
    await page.getByRole('tab', { name: 'Khách vãng lai' }).click();
    const submit = page.getByRole('button', { name: 'Lấy số vãng lai' });
    await expect(submit).toBeDisabled();

    await page.getByLabel('Điểm tiếp đón').selectOption('rp-main');
    await page.getByLabel('Dịch vụ', { exact: true }).selectOption('svc-1');
    const phone = page.getByLabel(/Số điện thoại/);
    await phone.fill('090123456');
    await submit.click();
    await expect(page.locator('#intake-panel-walkin [role="alert"]').first()).toContainText(
      'đúng 10 chữ số'
    );
    expect(servers.state.walkInCheckInCalls).toHaveLength(0);

    // Gõ 11 chữ số: ô nhập chỉ nhận 10 chữ số đầu nên không thể gửi số quá dài.
    await phone.fill('');
    await phone.pressSequentially('09012345678');
    await expect(phone).toHaveValue('0901234567');
    await submit.click();
    await expect(page.getByTestId('intake-issued-ticket')).toBeVisible();
    expect(servers.state.walkInCheckInCalls).toHaveLength(1);
    expect(servers.state.walkInCheckInCalls[0]).toMatchObject({
      customerPhone: '0901234567',
      serviceId: 'svc-1',
    });
  });

  test('F07-037 Mất kết nối máy chủ: báo lỗi, giữ dữ liệu cũ và tự phục hồi', async ({ page }) => {
    counter.waitingTickets = [ticket('A-001')];
    await openConsole(page);
    await expect(waitingCard(page, 'A-001')).toBeVisible();

    override = ({ pathName, response, writeJson }) => {
      if (pathName !== '/api/v1/queue/board') {
        return false;
      }
      writeJson(response, 503, {
        success: false,
        errorCode: 'SYS_005',
        message: 'down',
      });
      return true;
    };
    await refreshButton(page).click();
    const banner = page.getByTestId('snapshot-error-banner');
    await expect(banner).toBeVisible();
    await expect(banner).not.toContainText('SYS_005');
    await expect(waitingCard(page, 'A-001')).toBeVisible();

    override = null;
    counter.waitingTickets.push(ticket('A-002'));
    // Không bấm gì: bảng tự làm mới sau tối đa 10 giây.
    await expect(waitingCard(page, 'A-002')).toBeVisible({ timeout: 15_000 });
    await expect(banner).toHaveCount(0);
  });

  test('F07-038 Gọi số khi quầy còn lượt đang gọi: hiển thị cảnh báo quầy đang bận', async ({
    page,
  }) => {
    counter.waitingTickets = [ticket('A-001'), ticket('A-002')];
    await openConsole(page, { label: 'Quầy 02' });
    await callNextButton(page).click();
    await expect(callingCard(page, 'A-001')).toHaveAttribute('data-claimed', 'true');

    // Backend thật trả 409 COUNTER_007 khi nhân viên còn vé CALLING.
    override = ({ pathName, response, writeJson }) => {
      if (pathName !== '/api/v1/queue/call-next') {
        return false;
      }
      writeJson(response, 409, {
        success: false,
        errorCode: 'COUNTER_007',
        message:
          'Quầy đang có lượt giao dịch chưa hoàn tất. Vui lòng xử lý xong lượt hiện tại trước khi gọi số kế tiếp.',
      });
      return true;
    };
    const rejected = page.waitForResponse((res) =>
      res.url().endsWith('/api/counter/queue/call-next')
    );
    await expect(callNextButton(page)).toBeEnabled();
    await callNextButton(page).click();
    expect((await rejected).status()).toBe(409);
    await expect(waitingCard(page, 'A-002')).toBeVisible();
    await expect(
      page.getByRole('main').getByText(/xử lý xong lượt hiện tại/),
      'UI-02: phải hiển thị cảnh báo "Quầy đang có lượt giao dịch chưa hoàn tất…"'
    ).toBeVisible({ timeout: 3_000 });
  });

  test('F07-039 Cảnh báo thẻ đang phục vụ vượt thời lượng chuẩn và sắp tự hoàn tất', async ({
    page,
  }) => {
    counter.servingTickets = [
      serving('A-001', { servedAt: ago(29 * MINUTE) }),
      serving('A-002', { servedAt: ago(31 * MINUTE) }),
      serving('A-003', { servedAt: ago(46 * MINUTE) }),
    ];
    await openConsole(page);

    const timer = (code: string) => page.getByTestId(`serving-timer-content-tkt-${code}`);
    await expect(timer('A-001')).toHaveAttribute('data-tone', 'normal');
    await expect(timer('A-001')).toContainText(/29:\d{2}/);
    await expect(timer('A-002')).toContainText('Quá thời lượng chuẩn');
    await expect(timer('A-003')).toContainText('Sắp tự động hoàn thành');
    const colors = await Promise.all(
      ['A-001', 'A-002', 'A-003'].map((code) =>
        timer(code).evaluate((element) => getComputedStyle(element).backgroundColor)
      )
    );
    expect(new Set(colors).size).toBe(3);
  });

  test('F07-040 Bấm Gọi lại liên tiếp khi bảng chưa tải lại xong: không báo nhầm xung đột', async ({
    page,
  }) => {
    counter.callingTickets = [calling('A-001')];
    await openConsole(page);
    await expect(callingCard(page, 'A-001')).toBeVisible();

    // Mạng chậm: mỗi lần tải bảng điều phối mất 1,5 giây.
    override = async ({ pathName }) => {
      if (pathName === '/api/v1/queue/board') {
        await new Promise((resolve) => setTimeout(resolve, 1_500));
      }
      return false;
    };
    const recall = callingCard(page, 'A-001').getByRole('button', {
      name: 'Gọi lại',
    });
    await recall.click();
    await expect.poll(() => actions('recall').length).toBe(1);
    // Nút sáng lại (hoặc chỉ sáng khi đã có version mới) thì nhân viên bấm tiếp lần hai.
    await recall.click();
    await expect.poll(() => actions('recall').length).toBe(2);
    await expect(refreshButton(page)).toBeEnabled({ timeout: 10_000 });

    await expect
      .soft(
        page.getByTestId('conflict-banner'),
        'Chỉ có một nhân viên thao tác nhưng giao diện báo phiếu bị thay đổi bởi thao tác khác'
      )
      .toHaveCount(0, { timeout: 2_000 });
    expect(counter.callingTickets[0]?.recallCount, 'Lần gọi lại thứ hai phải được ghi nhận').toBe(
      2
    );
  });
});
