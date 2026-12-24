/** @jest-environment node */
/**
 * U71 – BFF giữ chỗ khung giờ tạm thời 10 phút (REQ-APT-02).
 * Mã được kiểm thử: src/app/api/public/[tenantSlug]/slots/[slotId]/hold/route.ts#POST
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet FE Khách hàng, bảng U71.
 * Backend giả lập bằng jest.spyOn(global.fetch); phiên khách, phiên tiện ích và xác nhận email người nhận được mock.
 */
import { POST } from '@/app/api/public/[tenantSlug]/slots/[slotId]/hold/route';
import { getServerBookingContactAssertion } from '@/lib/auth/booking-contact-assertion';
import { getServerCustomerSessionForTenant } from '@/lib/auth/customer-session';
import { resetDefaultRateLimitStore } from '@/lib/bff/rate-limit';
import { resolveServerWidgetSessionForTenant } from '@/lib/widget/widget-session';

jest.mock('@/lib/auth/booking-contact-assertion', () => ({
  getServerBookingContactAssertion: jest.fn(),
}));
jest.mock('@/lib/auth/customer-session', () => ({
  getServerCustomerSessionForTenant: jest.fn(),
}));
jest.mock('@/lib/widget/widget-session', () => ({
  ...jest.requireActual('@/lib/widget/widget-session'),
  resolveServerWidgetSessionForTenant: jest.fn(),
}));

const BACKEND = 'http://backend.internal:8080';
const ORIGIN = 'http://localhost:3000';
const HOLDING = {
  slotId: 'slot-1',
  holdingToken: 'hold-1',
  holdingExpiresAt: '2026-12-24T09:10:00',
  status: 'HOLDING',
};

const assertionMock = getServerBookingContactAssertion as jest.Mock;
const customerMock = getServerCustomerSessionForTenant as jest.Mock;
const widgetMock = resolveServerWidgetSessionForTenant as jest.Mock;

interface HoldInput {
  tenant?: string;
  slotId?: string;
  body?: string;
  headers?: Record<string, string>;
}

function hold({ tenant = 'pk-alpha', slotId = 'slot-1', body = '{}', headers = {} }: HoldInput = {}) {
  const request = new Request(`${ORIGIN}/api/public/pk-alpha/slots/slot-1/hold`, {
    method: 'POST',
    headers: { origin: ORIGIN, 'content-type': 'application/json', ...headers },
    body,
  });
  return POST(request, { params: Promise.resolve({ tenantSlug: tenant, slotId }) });
}

function json(status: number, payload: unknown): Response {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { 'content-type': 'application/json' },
  });
}

describe('U71 - POST /api/public/[tenantSlug]/slots/[slotId]/hold (route.ts)', () => {
  const originalEnv = process.env;
  let fetchSpy: jest.SpyInstance;

  beforeEach(() => {
    process.env = {
      ...originalEnv,
      NEXTTURN_BACKEND_URL: BACKEND,
      CUSTOMER_SESSION_SECRET: 'v1:11111111111111111111111111111111',
    };
    resetDefaultRateLimitStore();
    widgetMock.mockResolvedValue({ status: 'absent' });
    customerMock.mockResolvedValue({ status: 'authenticated', session: {} });
    assertionMock.mockResolvedValue({ ok: false, reason: 'missing' });
    fetchSpy = jest
      .spyOn(global, 'fetch')
      .mockImplementation(async () => json(200, { success: true, data: HOLDING }));
  });

  afterEach(() => {
    process.env = originalEnv;
    jest.restoreAllMocks();
    jest.resetAllMocks();
  });

  it('UTCID01 [N] Khách đã xác minh email giữ chỗ thành công trong 10 phút', async () => {
    const response = await hold();
    const body = await response.json();

    expect(response.status).toBe(200);
    expect(body.data).toEqual(HOLDING);
    expect(response.headers.get('cache-control')).toBe('no-store');
    const [url, init] = fetchSpy.mock.calls[0];
    expect(url).toBe(`${BACKEND}/api/v1/public/appointments/slots/slot-1/hold`);
    expect(init.headers['X-Tenant-Code']).toBe('pk-alpha');
    expect(JSON.parse(init.body)).toEqual({ holdingMinutes: 10 });
  });

  it('UTCID02 [A] Yêu cầu từ trang web khác (Origin lạ) bị từ chối 403, không gọi backend', async () => {
    const response = await hold({ headers: { origin: 'https://evil.example' } });
    expect(response.status).toBe(403);
    expect((await response.json()).errorCode).toBe('SYS_009');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID03 [A] Mã cơ sở "PK_Alpha" sai định dạng trả 400', async () => {
    const response = await hold({ tenant: 'PK_Alpha' });
    expect(response.status).toBe(400);
    expect((await response.json()).message).toBe('Mã cơ sở không hợp lệ.');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID04 [A] Mã khung giờ chỉ có khoảng trắng trả 400', async () => {
    const response = await hold({ slotId: '   ' });
    expect(response.status).toBe(400);
    expect((await response.json()).message).toBe('Khung giờ không hợp lệ.');
  });

  it('UTCID05 [B] Lần giữ chỗ thứ 30 trong một phút vẫn được, lần thứ 31 trả 429', async () => {
    const statuses: number[] = [];
    for (let count = 0; count < 31; count += 1) {
      statuses.push((await hold({ headers: { 'x-forwarded-for': '10.1.1.1' } })).status);
    }
    expect(statuses.slice(0, 30)).toEqual(Array(30).fill(200));
    expect(statuses[30]).toBe(429);
    expect(fetchSpy).toHaveBeenCalledTimes(30);
  });

  it('UTCID06 [A] Thiếu cấu hình máy chủ (NEXTTURN_BACKEND_URL) trả 503', async () => {
    delete process.env.NEXTTURN_BACKEND_URL;
    const response = await hold();
    expect(response.status).toBe(503);
    expect((await response.json()).errorCode).toBe('SYS_001');
  });

  it('UTCID07 [N] Đặt hộ: email người nhận đã xác minh thì giữ chỗ được', async () => {
    assertionMock.mockResolvedValue({ ok: true, assertion: {} });
    const response = await hold({ body: '{"bookingMode":"delegated"}' });
    expect(response.status).toBe(200);
    expect(customerMock).not.toHaveBeenCalled();
  });

  it('UTCID08 [A] Đặt hộ: chưa xác minh email người nhận trả 401 dù người đặt đã đăng nhập', async () => {
    const response = await hold({ body: '{"bookingMode":"delegated"}' });
    expect(response.status).toBe(401);
    expect((await response.json()).message).toContain('email người nhận');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID09 [N] Phiên tiện ích nhúng còn hiệu lực giữ chỗ được, không cần phiên OTP', async () => {
    widgetMock.mockResolvedValue({ status: 'authenticated', session: {} });
    const response = await hold();
    expect(response.status).toBe(200);
    expect(customerMock).not.toHaveBeenCalled();
  });

  it('UTCID10 [A] Mã phiên tiện ích trong bộ nhớ đã hết hạn trả 401 WIDGET_SESSION_EXPIRED', async () => {
    widgetMock.mockResolvedValue({ status: 'expired', transport: 'memory' });
    const response = await hold();
    expect(response.status).toBe(401);
    expect((await response.json()).errorCode).toBe('WIDGET_SESSION_EXPIRED');
    expect(customerMock).not.toHaveBeenCalled();
  });

  it('UTCID11 [N] Cookie tiện ích hết hạn nhưng phiên OTP còn hiệu lực thì vẫn giữ chỗ được', async () => {
    widgetMock.mockResolvedValue({ status: 'expired', transport: 'cookie' });
    expect((await hold()).status).toBe(200);
  });

  it('UTCID12 [N] Không có phiên khách nhưng có xác nhận email liên hệ thì giữ chỗ được', async () => {
    customerMock.mockResolvedValue({ status: 'unauthenticated' });
    assertionMock.mockResolvedValue({ ok: true, assertion: {} });
    expect((await hold()).status).toBe(200);
  });

  it('UTCID13 [A] Chưa xác minh email trả 401 AUTH_008, không gọi backend', async () => {
    customerMock.mockResolvedValue({ status: 'unauthenticated' });
    const response = await hold();
    const body = await response.json();
    expect(response.status).toBe(401);
    expect(body.errorCode).toBe('AUTH_008');
    expect(body.message).toBe('Vui lòng xác minh email trước khi giữ chỗ.');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID14 [A] Cookie tiện ích hết hạn và không còn chứng thực nào khác trả WIDGET_SESSION_EXPIRED', async () => {
    widgetMock.mockResolvedValue({ status: 'expired', transport: 'cookie' });
    customerMock.mockResolvedValue({ status: 'unauthenticated' });
    const response = await hold();
    expect(response.status).toBe(401);
    expect((await response.json()).errorCode).toBe('WIDGET_SESSION_EXPIRED');
  });

  it('UTCID15 [A] Không kết nối được backend trả 503', async () => {
    fetchSpy.mockRejectedValueOnce(new TypeError('fetch failed'));
    const response = await hold();
    expect(response.status).toBe(503);
    expect((await response.json()).message).toContain('Không thể kết nối để giữ chỗ');
  });

  it('UTCID16 [A] Backend trả HTML 500 → 502 "Phản hồi giữ chỗ khung giờ không hợp lệ"', async () => {
    fetchSpy.mockResolvedValueOnce(new Response('<html/>', { status: 500 }));
    const response = await hold();
    expect(response.status).toBe(502);
    expect((await response.json()).message).toContain('không hợp lệ');
  });

  it('UTCID17 [B] Backend trả HTML 503 → giữ nguyên mã 503', async () => {
    fetchSpy.mockResolvedValueOnce(new Response('<html/>', { status: 503 }));
    expect((await hold()).status).toBe(503);
  });

  it('UTCID18 [N] Khung giờ vừa bị khách khác giữ (APPT_002) trả 409 kèm thông báo tiếng Việt', async () => {
    fetchSpy.mockResolvedValueOnce(
      json(409, { success: false, errorCode: 'APPT_002', message: 'Slot unavailable' })
    );
    const response = await hold();
    const body = await response.json();
    expect(response.status).toBe(409);
    expect(body.errorCode).toBe('APPT_002');
    expect(body.message).toContain('vừa được giữ chỗ bởi khách khác');
  });

  it('UTCID19 [A] Backend trả 200 nhưng thiếu holdingToken → 502', async () => {
    fetchSpy.mockResolvedValueOnce(
      json(200, { success: true, data: { ...HOLDING, holdingToken: undefined } })
    );
    expect((await hold()).status).toBe(502);
  });

  it('UTCID20 [N] Thân yêu cầu không phải JSON được hiểu là tự đặt cho mình', async () => {
    expect((await hold({ body: 'khong-phai-json' })).status).toBe(200);
    expect(customerMock).toHaveBeenCalledTimes(1);
  });

  it('UTCID21 [A] bookingMode lạ ("admin") không cấp thêm quyền, vẫn kiểm tra phiên khách', async () => {
    customerMock.mockResolvedValue({ status: 'unauthenticated' });
    expect((await hold({ body: '{"bookingMode":"admin"}' })).status).toBe(401);
  });
});
