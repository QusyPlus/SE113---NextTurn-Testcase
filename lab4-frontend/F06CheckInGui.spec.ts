/**
 * Lab 4 – Thực thi ca kiểm thử hộp đen F06 (Tiếp nhận tại sảnh) trên giao diện (UI-01, REQ-CHECK-IN-01…03).
 * Repo NextTurn frontend, branch main, commit 1c7035c; backend giả lập (khHarness.ts).
 * Lỗi TICKET_012/013 được dựng đúng dạng backend thật trả về (BaseResponse.error, không có data).
 */
import { expect, type Page, test } from '@playwright/test';

import type { MockReceptionPointRecord } from '../support/e2e-harness';
import { createCounterMockState, createMockCounterRoutes } from '../support/mock-counter-routes';
import {
  appointment,
  fail,
  type KhServers,
  lookUpAppointment,
  ok,
  startKhServers,
  ticket,
} from './khHarness';

let servers: KhServers;
const counterState = createCounterMockState();

test.beforeAll(async () => {
  servers = await startKhServers({ extraRouteHandlers: createMockCounterRoutes(counterState) });
});
test.afterAll(async () => {
  await servers?.stop();
});
test.beforeEach(async ({ context }) => {
  servers.reset();
  await context.clearCookies();
});

const GENERAL = {
  id: 'svc-1',
  serviceCode: 'SVC-0001',
  serviceName: 'Khám tổng quát',
  standardDuration: 15,
  price: 200000,
  status: 'ACTIVE' as const,
};
const BLOOD = { ...GENERAL, id: 'svc-2', serviceCode: 'SVC-0002', serviceName: 'Xét nghiệm máu' };
const CLOSED = {
  ...GENERAL,
  id: 'svc-3',
  serviceCode: 'SVC-0003',
  serviceName: 'Nội soi',
  status: 'INACTIVE' as const,
};

function point(overrides: Partial<MockReceptionPointRecord> = {}): MockReceptionPointRecord {
  return {
    tenantCode: 'pk-alpha',
    tenantName: 'Phòng khám Alpha',
    receptionPointId: 'rp-main',
    pointCode: 'RP-01',
    pointName: 'Quầy tiếp đón sảnh chính',
    locationLabel: 'Tầng 1',
    qrMode: 'DYNAMIC',
    scopedService: null,
    availableServices: [GENERAL, BLOOD, CLOSED],
    supportsAppointmentCheckIn: true,
    supportsWalkIn: true,
    status: 'ACTIVE',
    ...overrides,
  };
}

async function scan(page: Page, token = 'tok-1') {
  await page.goto(`${servers.baseUrl}/pk-alpha/check-in?token=${token}`);
}

async function openWalkIn(page: Page, token = 'tok-1') {
  await scan(page, token);
  await page.getByRole('tab', { name: 'Lấy số vãng lai' }).click();
}

const phoneInput = (page: Page) => page.getByLabel('Số điện thoại (bắt buộc, 10 chữ số)');
const takeNumber = (page: Page) => page.getByRole('button', { name: 'Lấy số vãng lai' });

test.describe('F06 – Tiếp nhận tại sảnh trên điện thoại', () => {
  test.use({ viewport: { width: 375, height: 812 } });

  test('F06-001 Nút "Quét mã QR" mở camera', async ({ page }) => {
    servers.state.tickets.set('A-001', ticket('A-001'));
    servers.state.appointments.set('APT-20261225-0001', appointment());
    const scanButton = page
      .getByRole('button', { name: /Quét mã QR/i })
      .or(page.getByRole('link', { name: /Quét mã QR/i }));

    await page.goto(`${servers.baseUrl}/pk-alpha/tickets/A-001`);
    await expect(page.locator('[data-perforated-ticket]')).toBeVisible();
    await expect.soft(scanButton, 'Trang vé phải có nút "Quét mã QR"').toBeVisible({ timeout: 2_000 });
    await lookUpAppointment(page, servers.baseUrl);
    await expect(page.getByRole('heading', { name: 'Lịch hẹn của bạn' })).toBeVisible();
    await expect.soft(scanButton, 'Trang lịch hẹn phải có nút "Quét mã QR"').toBeVisible({ timeout: 2_000 });
    await page.goto(`${servers.baseUrl}/pk-alpha/check-in`);
    await expect(page.locator('[data-checkin-recovery="missing_token"]')).toBeVisible();
    await expect.soft(scanButton, 'Trang check-in phải có nút "Quét mã QR"').toBeVisible({ timeout: 2_000 });
  });

  test('F06-002 Trang tiếp nhận sau khi quét QR điểm tiếp đón', async ({ page }) => {
    servers.state.receptionPointsByToken.set('tok-1', point());
    await scan(page);
    await expect(page.getByRole('heading', { name: 'Quầy tiếp đón sảnh chính' })).toBeVisible();
    await expect(page.getByText('Phòng khám Alpha')).toBeVisible();
    await expect(page.getByRole('tab', { name: 'Tôi đã đặt lịch hẹn' })).toBeVisible();
    await expect(page.getByRole('tab', { name: 'Lấy số vãng lai' })).toBeVisible();
  });

  test('F06-003 Biểu mẫu đăng ký vãng lai', async ({ page }) => {
    servers.state.receptionPointsByToken.set('tok-1', point());
    await openWalkIn(page);
    const services = page.getByRole('radiogroup', { name: 'Chọn dịch vụ' });
    await expect(services.getByRole('radio')).toHaveCount(2);
    await expect(services).not.toContainText('Nội soi');
    await services.getByRole('radio', { name: /Khám tổng quát/ }).click();
    await phoneInput(page).fill('09123');
    await takeNumber(page).click();
    const error = page.getByText('Vui lòng nhập số điện thoại gồm đúng 10 chữ số.');
    await expect(error).toBeVisible();
    expect((await error.boundingBox())!.y).toBeGreaterThan((await phoneInput(page).boundingBox())!.y);
    expect(servers.state.walkInCheckInCalls).toHaveLength(0);
  });

  test('F06-004 Thông báo khi quét quá sớm / quá muộn', async ({ page }) => {
    servers.state.receptionPointsByToken.set('tok-1', point());
    servers.onBackend('POST', '/api/v1/public/check-in/appointment', ({ body }) =>
      body.appointmentId === 'APT-20261224-0001'
        ? fail(
            400,
            'TICKET_012',
            'Bạn đến quá sớm so với giờ hẹn (08:00). Vui lòng quét mã lại trong khoảng thời gian từ 07:45 để được xếp hàng.'
          )
        : fail(
            400,
            'TICKET_013',
            'Lịch hẹn của bạn đã quá hạn tiếp nhận. Vui lòng đăng ký lượt mới theo diện khách vãng lai tại màn hình tiếp đón.'
          )
    );
    await scan(page);
    const code = page.getByLabel('Mã lịch hẹn hoặc mã QR lịch hẹn');
    const submit = page.getByRole('button', { name: 'Xác nhận check-in lịch hẹn' });

    await code.fill('APT-20261224-0002');
    await submit.click();
    const late = page.locator('[data-appointment-recovery="late"]');
    await expect(late).toContainText('quá khung giờ check-in');
    await expect(late.getByRole('button', { name: 'Lấy số vãng lai' })).toBeVisible();

    await code.fill('APT-20261224-0001');
    await submit.click();
    const early = page.locator('[data-appointment-recovery="early"]');
    await expect(early).toContainText('Chưa đến giờ check-in');
    await expect.soft(early, 'Phải cho khách biết giờ hẹn').toContainText('08:00', { timeout: 2_000 });
    await expect
      .soft(early, 'Phải cho khách biết từ mấy giờ được check-in')
      .toContainText('07:45', { timeout: 2_000 });
  });

  test('F06-034 Mã QR hết hạn khi đang điền biểu mẫu', async ({ page }) => {
    servers.state.receptionPointsByToken.set('tok-1', point());
    servers.state.receptionPointsByToken.set('tok-2', point());
    servers.state.expiredCheckInSubmitTokens.add('tok-1');
    await openWalkIn(page);
    await page.getByRole('radio', { name: /Xét nghiệm máu/ }).click();
    await phoneInput(page).fill('0912345678');
    await page.getByLabel('Họ và tên (không bắt buộc)').fill('Nguyễn Thị Hồng');
    await takeNumber(page).click();
    const expired = page.locator('[data-checkin-recovery="expired_qr"]');
    await expect(expired).toContainText('Mã QR đã hết hạn');
    await expect(expired).toContainText('đã được lưu tạm');

    await scan(page, 'tok-2');
    await expect(phoneInput(page)).toHaveValue('0912345678');
    await expect(page.getByLabel('Họ và tên (không bắt buộc)')).toHaveValue('Nguyễn Thị Hồng');
    await expect(page.getByRole('radio', { name: /Xét nghiệm máu/ })).toBeChecked();
    await takeNumber(page).click();
    await page.waitForURL('**/pk-alpha/tickets/W001');
  });

  test('F06-035 Mã QR giả mạo, tạm ngưng, hết hạn, thiếu mã', async ({ page }) => {
    servers.state.receptionPointsByToken.set('tok-off', point({ status: 'INACTIVE' }));
    servers.state.receptionPointsByToken.set('tok-old', point({ status: 'EXPIRED' }));
    const cases: Array<[string, string, string]> = [
      ['?token=gia-mao', 'invalid_qr', 'Mã QR không hợp lệ'],
      ['?token=tok-off', 'inactive_point', 'Điểm tiếp đón đang tạm ngưng'],
      ['?token=tok-old', 'expired_qr', 'Mã QR đã hết hạn'],
      ['', 'missing_token', 'Quét mã QR tại điểm tiếp đón'],
    ];
    for (const [query, kind, heading] of cases) {
      await page.goto(`${servers.baseUrl}/pk-alpha/check-in${query}`);
      const view = page.locator(`[data-checkin-recovery="${kind}"]`);
      await expect(view.getByRole('heading', { name: heading })).toBeVisible();
      await expect(page.getByRole('tab')).toHaveCount(0);
      await expect(page.locator('main')).not.toContainText('CHECKIN_');
    }
  });

  test('F06-036 Vãng lai: chưa chọn dịch vụ và SĐT giữ chỗ 0000000000', async ({ page }) => {
    servers.state.receptionPointsByToken.set('tok-1', point());
    await openWalkIn(page);
    await phoneInput(page).fill('0912345678');
    await takeNumber(page).click();
    await expect(page.getByText('Vui lòng chọn dịch vụ bạn cần thực hiện.')).toBeVisible();
    await page.getByRole('radio', { name: /Khám tổng quát/ }).click();
    await phoneInput(page).fill('0000000000');
    await takeNumber(page).click();
    await expect(page.getByText(/Vui lòng nhập số điện thoại thật/)).toBeVisible();
    await phoneInput(page).fill('');
    await phoneInput(page).pressSequentially('091234567899');
    await expect(phoneInput(page)).toHaveValue('0912345678');
    expect(servers.state.walkInCheckInCalls).toHaveLength(0);
  });

  test('F06-037 SĐT đã có vé đang chờ cho cùng dịch vụ', async ({ page }) => {
    servers.state.receptionPointsByToken.set('tok-1', point());
    servers.state.tickets.set('B-002', ticket('B-002', { serviceId: 'svc-2' }));
    servers.state.tickets.set('A-007', ticket('A-007', { serviceId: 'svc-1' }));
    servers.state.ticketRecoverByPhone.set('0912345678', ['B-002', 'A-007']);
    servers.state.walkInDuplicatePhones.set('0912345678', 'A-007');
    await openWalkIn(page);
    await page.getByRole('radio', { name: /Khám tổng quát/ }).click();
    await phoneInput(page).fill('0912345678');
    await takeNumber(page).click();
    const duplicate = page.locator('[data-walkin-recovery="duplicate"]');
    await expect(duplicate).toContainText('A-007');
    await expect(duplicate).not.toContainText('B-002');
    await duplicate.getByRole('link', { name: 'Mở phiếu' }).click();
    await page.waitForURL('**/pk-alpha/tickets/A-007');
  });

  test('F06-038 Dịch vụ đã ngưng phát số trong ca', async ({ page }) => {
    servers.state.receptionPointsByToken.set('tok-1', point({ scopedService: GENERAL }));
    servers.onBackend('POST', '/api/v1/public/check-in/walk-in', () =>
      fail(400, 'TICKET_011', 'Dịch vụ này hiện đã ngưng phát số tiếp nhận trực tiếp.')
    );
    await openWalkIn(page);
    await expect(page.locator('[data-scoped-service]')).toContainText('Khám tổng quát');
    await expect(page.getByRole('radiogroup', { name: 'Chọn dịch vụ' })).toHaveCount(0);
    await phoneInput(page).fill('0912345678');
    await takeNumber(page).click();
    const full = page.locator('[data-walkin-recovery="capacity_full"]');
    await expect(full).toContainText('đã hết lượt tiếp nhận trực tiếp hôm nay');
    await expect(full.getByRole('link', { name: /Đặt lịch hẹn/ })).toHaveAttribute(
      'href',
      '/pk-alpha/book'
    );
  });

  test('F06-039 Đến muộn chuyển sang lấy số vãng lai', async ({ page }) => {
    servers.state.receptionPointsByToken.set('tok-1', point());
    servers.onBackend('POST', '/api/v1/public/check-in/appointment', () =>
      fail(400, 'TICKET_013', 'Lịch hẹn của bạn đã quá hạn tiếp nhận.')
    );
    await scan(page);
    await page.getByLabel('Mã lịch hẹn hoặc mã QR lịch hẹn').fill('APT-20261224-0002');
    await page.getByRole('button', { name: 'Xác nhận check-in lịch hẹn' }).click();
    await page
      .locator('[data-appointment-recovery="late"]')
      .getByRole('button', { name: 'Lấy số vãng lai' })
      .click();
    await expect(page.getByRole('tab', { name: 'Lấy số vãng lai' })).toHaveAttribute(
      'aria-selected',
      'true'
    );
    await page.getByRole('radio', { name: /Khám tổng quát/ }).click();
    await phoneInput(page).fill('0912345678');
    await takeNumber(page).click();
    await page.waitForURL('**/pk-alpha/tickets/W001');
    await expect(page.locator('[data-metric="peopleAheadCount"]')).toHaveText('2');
  });

  test('F06-040 Lỗi máy chủ khi xác thực mã QR và nút "Thử lại"', async ({ page }) => {
    servers.state.receptionPointsByToken.set('tok-1', point());
    let broken = true;
    servers.onBackend('GET', '/api/v1/public/check-in/resolve', () =>
      broken ? fail(500, 'SYS_005', 'Database error') : ok(point())
    );
    await scan(page);
    const view = page.locator('[data-checkin-recovery="network_error"]');
    await expect(view).toContainText('Không thể xác thực mã QR');
    broken = false;
    await view.getByRole('button', { name: 'Thử lại' }).click();
    await expect(page.getByRole('heading', { name: 'Quầy tiếp đón sảnh chính' })).toBeVisible();
  });
});

test.describe('F06 – Màn hình QR của điểm tiếp đón', () => {
  test('F06-005 Màn hình QR động tại sảnh tự làm mới', async ({ page }) => {
    const base = {
      locationLabel: null,
      serviceId: null,
      serviceCode: null,
      serviceName: null,
      rotationSeconds: 60,
      status: 'ACTIVE' as const,
      createdAt: '2026-12-20T08:00:00Z',
      updatedAt: '2026-12-20T08:00:00Z',
    };
    const dynamicPoint = {
      ...base,
      id: 'rp-dyn',
      pointCode: 'RP-01',
      pointName: 'Sảnh chính',
      qrMode: 'DYNAMIC' as const,
    };
    const staticPoint = {
      ...base,
      id: 'rp-sta',
      pointCode: 'RP-02',
      pointName: 'Cổng phụ',
      qrMode: 'STATIC' as const,
    };
    counterState.receptionPoints = [dynamicPoint, staticPoint];
    let issued = 0;
    servers.onBackend('GET', /\/reception-points\/rp-dyn\/qr$/, () => {
      issued += 1;
      const now = Date.now();
      return ok({
        ...dynamicPoint,
        receptionPointId: 'rp-dyn',
        tenantCode: 'pk-alpha',
        qrToken: `ma-${issued}`,
        checkInUrl: `/pk-alpha/check-in?token=ma-${issued}`,
        issuedAt: new Date(now).toISOString(),
        expiresAt: new Date(now + 60_000).toISOString(),
        remainingSeconds: 60,
      });
    });

    await page.clock.install();
    await page.goto(`${servers.baseUrl}/auth/callback?code=code-tenant-admin`);
    await page.waitForURL('**/pk-alpha/tenant');
    await page.goto(`${servers.baseUrl}/pk-alpha/tenant/reception-points`);
    await page.getByRole('button', { name: 'Xem chi tiết Sảnh chính' }).click();

    await expect(page.getByText(/Làm mới sau (60|5\d)s/)).toBeVisible();
    await expect(page.getByRole('img', { name: 'Mã QR check-in Sảnh chính' })).toBeVisible();
    await expect(page.getByText('token=ma-1')).toBeVisible();
    await expect(page.getByRole('button', { name: 'In áp phích QR' })).toHaveCount(0);
    await page.clock.runFor(60_000);
    await expect(page.getByText('token=ma-2')).toBeVisible();
    await page.clock.runFor(60_000);
    await expect(page.getByText('token=ma-3')).toBeVisible();

    await page.getByRole('button', { name: 'Xem chi tiết Cổng phụ' }).click();
    await expect(page.getByRole('button', { name: 'In áp phích QR' })).toBeVisible();
    await expect(page.getByText(/Làm mới sau/)).toHaveCount(0);
  });
});
