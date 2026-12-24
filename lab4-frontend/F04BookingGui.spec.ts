/**
 * Lab 4 – Thực thi ca kiểm thử hộp đen F04 (Đặt lịch hẹn) trên giao diện khách hàng:
 * đặt lịch 3 bước, tra cứu, hủy, đổi khung giờ (UI-01, REQ-APT-01…04).
 * Repo NextTurn frontend, branch main, commit 1c7035c; backend giả lập (khHarness.ts).
 * Cách chạy: chép vào <frontend>/e2e/lab4/ rồi `npx playwright test e2e/lab4 --project=desktop-chromium`.
 */
import { expect, test } from '@playwright/test';

import {
  appointment,
  backgroundRgb,
  fail,
  fillContact,
  holdSlotAndOpenForm,
  isoDay,
  type KhServers,
  lookUpAppointment,
  ok,
  openSlotGrid,
  pickDate,
  startKhServers,
  verifyEmailOtp,
} from './khHarness';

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

function slot(start: string, overrides: Record<string, unknown> = {}) {
  return {
    id: `slot-${start}`,
    serviceId: 'svc-1',
    serviceName: 'Khám tổng quát',
    workDate: isoDay(1),
    slotStart: `${start}:00`,
    slotEnd: `${start.slice(0, 2)}:30:00`,
    capacityPerSlot: 2,
    bookedCount: 0,
    availableCount: 2,
    status: 'AVAILABLE',
    ...overrides,
  };
}

test.describe('F04 – Đặt lịch hẹn trên cổng khách hàng', () => {
  test.use({ viewport: { width: 375, height: 812 } });

  test('F04-001 Thanh tiến trình 3 bước đặt lịch', async ({ page }) => {
    const steps = page.getByRole('navigation', { name: 'Các bước đặt lịch hẹn' }).locator('li');
    const current = page.locator('li[aria-current="step"]');
    const textColor = (index: number) =>
      steps.nth(index).evaluate((element) => getComputedStyle(element).color);

    await page.goto(`${servers.baseUrl}/pk-alpha/book?serviceId=svc-1`);
    await expect(steps).toHaveCount(3);
    await expect(steps.nth(0)).toContainText('Dịch vụ');
    await expect(steps.nth(1)).toContainText('Chọn khung giờ');
    await expect(current).toContainText('Dịch vụ');
    expect(await textColor(0)).not.toBe(await textColor(1)); // bước chưa tới hiển thị mờ hơn
    expect(await textColor(1)).toBe(await textColor(2));

    await pickDate(page, isoDay(1));
    await expect(current).toContainText('Chọn khung giờ');

    await page.getByRole('button', { name: /09:00 - 09:30/ }).click();
    await verifyEmailOtp(page);
    await expect(current).toContainText('Thông tin liên hệ', { timeout: 15_000 });
  });

  test('F04-002 Lưới khung giờ dạng ô vuông theo trạng thái', async ({ page }) => {
    servers.onBackend('GET', '/api/v1/public/appointments/slots', () =>
      ok([
        slot('09:00'),
        slot('10:00', { status: 'BOOKED', bookedCount: 2, availableCount: 0 }),
        slot('11:00', { status: 'HOLDING', bookedCount: 1, availableCount: 0 }),
      ])
    );
    await openSlotGrid(page, servers.baseUrl);

    const free = page.getByRole('button', { name: /09:00 - 09:30/ });
    await expect(free).toBeEnabled();
    const box = await free.boundingBox();
    expect(box!.width).toBeGreaterThanOrEqual(44);
    expect(box!.height).toBeGreaterThanOrEqual(44);

    const [red, green, blue] = await backgroundRgb(page, 'button:has-text("09:00 - 09:30")');
    expect
      .soft(green > red && green > blue, `Ô còn trống phải nền xanh lá nhạt, thực tế rgb(${red}, ${green}, ${blue})`)
      .toBe(true);
    await expect
      .soft(page.getByRole('button', { name: /10:00 - 10:30/ }), 'Ô đã kín phải hiển thị xám và bị khóa')
      .toBeDisabled({ timeout: 2_000 });
    await expect
      .soft(page.getByRole('button', { name: /11:00 - 11:30/ }), 'Ô đang được giữ chỗ phải hiển thị nền vàng')
      .toBeVisible({ timeout: 2_000 });
  });

  test('F04-003 Thanh chọn ngày cuộn ngang theo cửa sổ mở lịch', async ({ page }) => {
    servers.state.calendarSettings.maxAdvanceBookingDays = 30;
    await page.goto(`${servers.baseUrl}/pk-alpha/book?serviceId=svc-1`);
    const loading = page.getByText('Đang kiểm tra ngày còn khung giờ trống...');
    const radios = page.getByRole('radiogroup', { name: 'Chọn ngày hẹn' }).getByRole('radio');
    await expect(radios.first()).toBeVisible({ timeout: 15_000 });

    const days: Array<{ day: string; enabled: boolean }> = [];
    for (;;) {
      await expect(loading).toHaveCount(0, { timeout: 15_000 });
      for (const radio of await radios.all()) {
        const label = (await radio.getAttribute('aria-label')) ?? '';
        days.push({ day: /\d{4}-\d{2}-\d{2}/.exec(label)![0], enabled: await radio.isEnabled() });
      }
      const next = page.getByRole('button', { name: 'Tháng sau' });
      if ((await next.count()) === 0 || (await next.isDisabled())) break;
      await next.click();
    }

    const selectable = days.filter((item) => item.enabled).map((item) => item.day);
    expect(selectable[0]).toBe(isoDay(1));
    expect(selectable.at(-1)).toBe(isoDay(30));
    expect(selectable).not.toContain(isoDay(-1));
    expect(days.map((item) => item.day)).not.toContain(isoDay(31));
  });

  test('F04-004 Biểu mẫu nhập thông tin kèm đồng hồ đếm ngược 10 phút', async ({ page }) => {
    await page.clock.install();
    await holdSlotAndOpenForm(page, servers.baseUrl);

    const banner = page.getByRole('status').filter({ hasText: 'Giữ chỗ còn' });
    await expect(banner).toContainText(/Giữ chỗ còn (10:00|09:5\d)/);
    await expect(banner).toContainText('09:00 - 09:30');
    await expect(page.getByLabel('Số điện thoại liên hệ')).toBeVisible();
    await expect(page.getByLabel('Email xác nhận')).toBeVisible();
    await expect(page.getByLabel('Ghi chú (không bắt buộc)')).toBeVisible();

    await page.clock.fastForward('10:01');

    await expect(page.getByText(/giữ chỗ đã hết hạn\. Vui lòng chọn lại khung giờ/)).toBeVisible();
    await expect(page.getByLabel('Họ và tên')).toHaveCount(0);
    await expect(page.getByRole('button', { name: /09:00 - 09:30/ })).toBeVisible();
  });

  test('F04-005 Thông báo lỗi nhập liệu và hộp thoại đặt hẹn thành công', async ({ page }) => {
    await holdSlotAndOpenForm(page, servers.baseUrl);
    await fillContact(page, '091234567');
    const submit = page.getByRole('button', { name: 'Xác nhận đặt hẹn' });
    await submit.click();
    const phoneError = page.getByText('Số điện thoại phải gồm đúng 10 chữ số.');
    await expect(phoneError).toBeVisible();
    const errorBox = await phoneError.boundingBox();
    const inputBox = await page.getByLabel('Số điện thoại liên hệ').boundingBox();
    expect(errorBox!.y).toBeGreaterThan(inputBox!.y);
    expect(servers.state.createAppointmentCalls).toHaveLength(0);

    await fillContact(page);
    await submit.click();
    await expect(page.getByText('Đặt lịch thành công')).toBeVisible({ timeout: 15_000 });
    await expect(page.getByText(/APT-\d{8}-\d{4}/).first()).toBeVisible();
    await expect(
      page.getByRole('link', { name: /Xem vé/ }).or(page.getByRole('button', { name: /Xem vé/ })),
      'Thiếu nút "Xem vé của tôi" sau khi đặt hẹn thành công'
    ).toBeVisible({ timeout: 3_000 });
  });

  test('F04-006 Trang "Tra cứu lịch hẹn" và nút Hủy / Đổi khung giờ', async ({ page }) => {
    servers.state.appointments.set('APT-20261225-0001', appointment());
    await lookUpAppointment(page, servers.baseUrl);
    const card = page.getByRole('region', { name: 'Thông tin lịch hẹn' });
    await expect(card).toContainText('Khám tổng quát', { timeout: 15_000 });
    await expect(card).toContainText('09:00 - 09:30');
    await expect(card).toContainText('Đã xác nhận');
    await expect(card.getByRole('button', { name: 'Hủy lịch hẹn' })).toBeEnabled();
    await expect(card.getByRole('button', { name: 'Đổi lịch hẹn' })).toBeEnabled();

    // Cuộc hẹn quá hạn chót: backend trả canModify = false.
    servers.state.appointments.set(
      'APT-20261225-0002',
      appointment({ appointmentCode: 'APT-20261225-0002', canModify: false })
    );
    await lookUpAppointment(page, servers.baseUrl, 'APT-20261225-0002');
    await expect(card).toContainText('APT-20261225-0002', { timeout: 15_000 });
    await expect(card.getByRole('button', { name: 'Hủy lịch hẹn', disabled: false })).toHaveCount(0);
    await expect(card.getByRole('button', { name: 'Đổi lịch hẹn', disabled: false })).toHaveCount(0);
    await expect(
      page.locator('main'),
      'Khi khóa hủy/đổi phải hướng dẫn khách liên hệ tổng đài cơ sở'
    ).toContainText(/liên hệ.*(tổng đài|hotline|cơ sở)/i, { timeout: 3_000 });
  });

  test('F04-033 Hủy lịch khi bỏ trống lý do hủy', async ({ page }) => {
    servers.state.appointments.set('APT-20261225-0001', appointment());
    servers.onBackend('POST', /\/appointments\/appt-1\/cancel$/, () =>
      ok(appointment({ status: 'CANCELLED', canModify: false }))
    );
    await lookUpAppointment(page, servers.baseUrl);
    await page.getByRole('button', { name: 'Hủy lịch hẹn' }).click();
    const dialog = page.getByRole('dialog', { name: 'Hủy lịch hẹn' });
    await dialog.getByRole('button', { name: 'Xác nhận hủy lịch' }).click();

    await page.waitForTimeout(2_000);
    expect(
      servers.calls.map((call) => call.body),
      'Bỏ trống lý do phải được yêu cầu nhập, không được tự điền lý do thay khách'
    ).toEqual([]);
  });

  test('F04-034 Khung giờ vừa bị khách khác giữ chỗ', async ({ page }) => {
    servers.onBackend('POST', /\/slots\/slot-[\d-]+-0900\/hold$/, () =>
      fail(409, 'APPT_002', 'Khung giờ này vừa được người khác chọn giữ chỗ.')
    );
    await openSlotGrid(page, servers.baseUrl);
    await page.getByRole('button', { name: /09:00 - 09:30/ }).click();
    await verifyEmailOtp(page);

    const alert = page.getByRole('alert').filter({ hasText: 'Khung giờ vừa thay đổi' });
    await expect(alert).toContainText(/khách khác/, { timeout: 15_000 });
    await expect(page.getByLabel('Họ và tên')).toHaveCount(0);
    await alert.getByRole('button', { name: /10:00 - 10:30/ }).click();
    await expect(page.getByLabel('Họ và tên')).toBeVisible({ timeout: 15_000 });
    await expect(page.getByText('Khung giờ đang giữ: 10:00 - 10:30')).toBeVisible();
  });

  test('F04-035 Kiểm tra biểu mẫu trước khi gửi: họ tên, SĐT nhập lại, ô xác nhận', async ({ page }) => {
    await holdSlotAndOpenForm(page, servers.baseUrl);
    const submit = page.getByRole('button', { name: 'Xác nhận đặt hẹn' });

    await page.getByLabel('Họ và tên').fill(' A ');
    await page.getByLabel('Số điện thoại liên hệ').fill('0912345678');
    await page.getByLabel('Nhập lại số điện thoại').fill('0912345679');
    await submit.click();
    await expect(page.getByText('Họ và tên phải có từ 2 đến 100 ký tự.')).toBeVisible();
    await expect(page.getByText('Số điện thoại nhập lại chưa khớp.')).toBeVisible();
    await expect(page.getByText('Vui lòng xác nhận số điện thoại liên hệ và tra cứu.')).toBeVisible();
    expect(servers.state.createAppointmentCalls).toHaveLength(0);

    await page.getByLabel('Họ và tên').fill('An');
    await page.getByLabel('Nhập lại số điện thoại').fill('0912345678');
    await page.getByRole('checkbox', { name: /Tôi xác nhận số điện thoại này/ }).check();
    await submit.click();
    await expect(page.getByText('Đặt lịch thành công')).toBeVisible({ timeout: 15_000 });
    expect(servers.state.createAppointmentCalls[0]).toMatchObject({
      customerName: 'An',
      customerPhone: '0912345678',
    });
  });

  test('F04-036 Hủy giữ chỗ trả khung giờ về lưới', async ({ page }) => {
    servers.onBackend('POST', /\/slots\/[^/]+\/release$/, () => ok({ released: true }));
    await holdSlotAndOpenForm(page, servers.baseUrl);
    await page.getByRole('button', { name: 'Hủy giữ chỗ' }).click();

    await expect(page.getByLabel('Họ và tên')).toHaveCount(0);
    await expect(page.getByText('Giữ chỗ còn')).toHaveCount(0);
    await expect(page.getByRole('button', { name: /09:00 - 09:30/ })).toBeEnabled();
    expect(servers.calls).toHaveLength(1);
    expect(`${servers.calls[0].query} ${JSON.stringify(servers.calls[0].body)}`).toContain(
      `hold-slot-${isoDay(1)}-0900`
    );
  });

  test('F04-037 Lỗi tải khung giờ và nút "Thử lại"', async ({ page }) => {
    await page.goto(`${servers.baseUrl}/pk-alpha/book?serviceId=svc-1`);
    await expect(page.getByText('Đang kiểm tra ngày còn khung giờ trống...')).toHaveCount(0);
    await expect(page.getByRole('radiogroup', { name: 'Chọn ngày hẹn' })).toBeVisible({
      timeout: 15_000,
    });
    // Chỉ API khung giờ gặp sự cố.
    let broken = true;
    servers.onBackend('GET', '/api/v1/public/appointments/slots', () =>
      broken ? fail(500, 'SYS_005', 'Database error') : ok([slot('09:00')])
    );
    await pickDate(page, isoDay(1));
    const alert = page.getByRole('alert').filter({ hasText: 'Không thể tải khung giờ' });
    await expect(alert).toBeVisible({ timeout: 15_000 });
    await expect(alert).not.toContainText(/SYS_005|Database/);

    broken = false;
    await alert.getByRole('button', { name: 'Thử lại' }).click();
    await expect(page.getByRole('button', { name: /09:00 - 09:30/ })).toBeVisible();
    await expect(alert).toHaveCount(0);
  });

  test('F04-038 Hủy lịch hẹn trên giao diện kèm lý do', async ({ page }) => {
    servers.state.appointments.set('APT-20261225-0001', appointment());
    servers.onBackend('POST', /\/appointments\/appt-1\/cancel$/, () =>
      ok(appointment({ status: 'CANCELLED', canModify: false }))
    );
    await lookUpAppointment(page, servers.baseUrl);
    await page.getByRole('button', { name: 'Hủy lịch hẹn' }).click();
    const dialog = page.getByRole('dialog', { name: 'Hủy lịch hẹn' });
    await dialog.getByLabel('Lý do hủy (không bắt buộc)').fill('Bận việc đột xuất');
    await dialog.getByRole('button', { name: 'Xác nhận hủy lịch' }).click();

    await expect(page.getByText('Đã hủy lịch hẹn thành công.')).toBeVisible();
    await expect(page.getByText('Đã hủy', { exact: true })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Hủy lịch hẹn' })).toHaveCount(0);
    expect(JSON.stringify(servers.calls[0].body)).toContain('Bận việc đột xuất');
  });

  test('F04-039 Đổi khung giờ trên giao diện', async ({ page }) => {
    servers.state.appointments.set('APT-20261225-0001', appointment());
    await lookUpAppointment(page, servers.baseUrl);
    await page.getByRole('button', { name: 'Đổi lịch hẹn' }).click();
    const dialog = page.getByRole('dialog', { name: 'Đổi lịch hẹn' });
    const confirm = dialog.getByRole('button', { name: 'Xác nhận đổi lịch' });
    await expect(confirm).toBeDisabled({ timeout: 15_000 });
    await pickDate(page, isoDay(2));
    await dialog.getByRole('button', { name: /10:00 - 10:30/ }).click();
    await confirm.click();

    await expect(page.getByText('Đổi lịch hẹn thành công.')).toBeVisible();
    await expect(page.getByRole('region', { name: 'Thông tin lịch hẹn' })).toContainText(
      '10:00 - 10:30'
    );
    expect(servers.state.appointments.get('APT-20261225-0001')?.workDate).toBe(isoDay(2));
  });

  test('F04-040 Tra cứu lịch hẹn: sai định dạng và không khớp', async ({ page }) => {
    servers.state.appointments.set('APT-20261225-0001', appointment());
    await lookUpAppointment(page, servers.baseUrl, 'APT-2026-1', '09123');
    await expect(page.getByText('Mã lịch hẹn không đúng định dạng.')).toBeVisible();
    await expect(page.getByText('Số điện thoại phải gồm đúng 10 chữ số.')).toBeVisible();
    expect(servers.state.appointmentLookupCalls).toHaveLength(0);

    const alert = page.locator('main').getByRole('alert');
    await lookUpAppointment(page, servers.baseUrl, 'APT-20261225-0001', '0999999999');
    await expect(alert).toContainText('Không tìm thấy lịch hẹn phù hợp');
    const wrongPhoneMessage = await alert.innerText();
    await lookUpAppointment(page, servers.baseUrl, 'APT-20261225-9999', '0912345678');
    await expect(alert).toContainText('Không tìm thấy lịch hẹn phù hợp');
    expect(await alert.innerText()).toBe(wrongPhoneMessage); // không tiết lộ mã nào có thật
  });

  test('F04-041 Mở thẳng đường dẫn lịch hẹn khi chưa xác minh', async ({ page }) => {
    servers.state.appointments.set('APT-20261225-0001', appointment());
    const response = page.waitForResponse(/\/api\/public\/pk-alpha\/appointments\/APT-20261225-0001/);
    await page.goto(`${servers.baseUrl}/pk-alpha/appointments/APT-20261225-0001`);
    const apiResponse = await response;
    expect(apiResponse.status()).toBe(401);
    expect(await apiResponse.text()).not.toMatch(/Nguyễn Thị Hồng|0912345678|qr-bi-mat/);
    await expect(page.getByRole('heading', { name: 'Xác minh lịch hẹn' })).toBeVisible();
    await expect(page.locator('main')).not.toContainText('Nguyễn Thị Hồng');
    await expect(page.getByRole('button', { name: 'Hủy lịch hẹn' })).toHaveCount(0);
  });
});
