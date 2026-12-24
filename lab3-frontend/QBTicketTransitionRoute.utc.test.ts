/** @jest-environment node */
/**
 * U84 – BFF chuyển trạng thái vé tại quầy: gọi lại, tiếp nhận, hoàn thành, vắng mặt (REQ-QC-02, 03, 04).
 * Mã được kiểm thử: src/lib/bff/counter-queue-routes.ts#handleTicketTransitionRequest
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet "FE Quầy - Báo cáo", bảng U84.
 * Cookie phiên giả lập qua jest.mock('next/headers'); backend giả lập qua jest.spyOn(global.fetch).
 */
import {
  type CounterTicketTransitionAction,
  handleTicketTransitionRequest,
} from '@/lib/bff/counter-queue-routes';

jest.mock('server-only', () => ({}), { virtual: true });

const BACKEND = 'http://backend.internal:8080';
const ORIGIN = 'https://nextturn.test';
const mockCookieGet = jest.fn();

jest.mock('next/headers', () => ({
  cookies: jest.fn(async () => ({ get: mockCookieGet })),
}));

function givenSession(primaryRole: string | null, tenantCode: string | null = 'pk-alpha') {
  const values: Record<string, string> = primaryRole
    ? {
        nt_access_token: 'jwt-cs',
        nt_session_meta: JSON.stringify({
          userId: 'user-cs-1',
          email: 'counter@pk-alpha.vn',
          fullName: 'Lê Minh',
          roles: [primaryRole],
          primaryRole,
          tenantCode,
        }),
      }
    : {};
  mockCookieGet.mockImplementation((name: string) =>
    name in values ? { name, value: values[name] } : undefined
  );
}

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { 'content-type': 'application/json' },
  });

const backendTicket = (status: string) =>
  json(200, {
    success: true,
    data: { id: 'tkt-1', ticketCode: 'A-001', status, version: 4 },
  });

function call(
  action: CounterTicketTransitionAction,
  options: {
    body?: unknown;
    rawBody?: string;
    origin?: string | null;
    id?: string;
  } = {}
) {
  const headers: Record<string, string> = {
    'content-type': 'application/json',
  };
  if (options.origin !== null) {
    headers.origin = options.origin ?? ORIGIN;
  }
  const request = new Request(`${ORIGIN}/api/counter/queue/tickets/tkt-1/${action}`, {
    method: 'POST',
    headers,
    body: options.rawBody ?? JSON.stringify(options.body ?? { expectedVersion: 3 }),
  });
  return handleTicketTransitionRequest(
    request,
    { params: Promise.resolve({ id: options.id ?? 'tkt-1' }) },
    action
  );
}

describe('U84 - handleTicketTransitionRequest(request, context, action)', () => {
  const originalEnv = process.env;
  let fetchSpy: jest.SpyInstance;

  const sentBody = () => JSON.parse(String(fetchSpy.mock.calls[0][1].body));

  beforeEach(() => {
    process.env = { ...originalEnv, NEXTTURN_BACKEND_URL: BACKEND };
    givenSession('COUNTER_STAFF');
    fetchSpy = jest.spyOn(global, 'fetch').mockResolvedValue(backendTicket('CALLING'));
  });

  afterEach(() => {
    process.env = originalEnv;
    mockCookieGet.mockReset();
    jest.restoreAllMocks();
  });

  it('UTCID01 [N] Gọi lại: chuyển tiếp version, nhãn quầy, token và mã cơ sở lấy từ phiên', async () => {
    const response = await call('recall', {
      body: { expectedVersion: 3, counterLabel: ' Quầy 02 ' },
    });

    expect(response.status).toBe(200);
    expect(response.headers.get('cache-control')).toBe('no-store');
    expect((await response.json()).data).toMatchObject({
      id: 'tkt-1',
      status: 'CALLING',
    });
    const [url, init] = fetchSpy.mock.calls[0];
    expect(url).toBe(`${BACKEND}/api/v1/queue/tickets/tkt-1/recall`);
    expect(init.method).toBe('POST');
    expect(init.headers).toMatchObject({
      Authorization: 'Bearer jwt-cs',
      'X-Tenant-Code': 'pk-alpha',
    });
    expect(sentBody()).toEqual({ expectedVersion: 3, counterLabel: 'Quầy 02' });
  });

  it('UTCID02 [N] Tiếp nhận: gửi chuyên viên được chỉ định', async () => {
    fetchSpy.mockResolvedValue(backendTicket('SERVING'));
    const response = await call('serve', {
      body: { expectedVersion: 3, providerId: 'sp-lan' },
    });

    expect(response.status).toBe(200);
    expect(fetchSpy.mock.calls[0][0]).toBe(`${BACKEND}/api/v1/queue/tickets/tkt-1/serve`);
    expect(sentBody()).toEqual({ expectedVersion: 3, providerId: 'sp-lan' });
  });

  it('UTCID03 [N] Hoàn thành: gọi đúng endpoint complete', async () => {
    fetchSpy.mockResolvedValue(backendTicket('COMPLETED'));
    const response = await call('complete');

    expect((await response.json()).data.status).toBe('COMPLETED');
    expect(fetchSpy.mock.calls[0][0]).toBe(`${BACKEND}/api/v1/queue/tickets/tkt-1/complete`);
  });

  it('UTCID04 [N] Quản trị viên cơ sở cũng được đánh dấu vắng mặt', async () => {
    givenSession('TENANT_ADMIN');
    fetchSpy.mockResolvedValue(backendTicket('NO_SHOW'));
    const response = await call('no-show');

    expect(response.status).toBe(200);
    expect(fetchSpy.mock.calls[0][0]).toBe(`${BACKEND}/api/v1/queue/tickets/tkt-1/no-show`);
  });

  it('UTCID05 [A] Thiếu header Origin → 403, không gọi backend', async () => {
    const response = await call('recall', { origin: null });

    expect(response.status).toBe(403);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID06 [A] Origin của trang khác (CSRF) → 403, không gọi backend', async () => {
    const response = await call('complete', { origin: 'https://evil.example' });

    expect(response.status).toBe(403);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID07 [A] Chưa đăng nhập → 401 SYS_008', async () => {
    givenSession(null);
    const response = await call('recall');

    expect(response.status).toBe(401);
    expect((await response.json()).errorCode).toBe('SYS_008');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID08 [A] Vai trò SUPERADMIN → 403 SYS_009', async () => {
    givenSession('SUPERADMIN', null);
    const response = await call('recall');

    expect(response.status).toBe(403);
    expect((await response.json()).errorCode).toBe('SYS_009');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID09 [B] expectedVersion = −1 → 400 kèm lỗi theo trường', async () => {
    const response = await call('complete', { body: { expectedVersion: -1 } });

    expect(response.status).toBe(400);
    const body = await response.json();
    expect(body.errorCode).toBe('SYS_002');
    expect(body.data.expectedVersion).toBe('Phiên bản phiếu không hợp lệ.');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID10 [B] expectedVersion = 0 (vé vừa tạo) → hợp lệ', async () => {
    const response = await call('recall', { body: { expectedVersion: 0 } });

    expect(response.status).toBe(200);
    expect(sentBody()).toEqual({ expectedVersion: 0 });
  });

  it('UTCID11 [B] Nhãn quầy đúng 50 ký tự → hợp lệ', async () => {
    const response = await call('recall', {
      body: { counterLabel: 'Q'.repeat(50) },
    });

    expect(response.status).toBe(200);
    expect(sentBody().counterLabel).toHaveLength(50);
  });

  it('UTCID12 [B] Nhãn quầy 51 ký tự → 400', async () => {
    const response = await call('recall', {
      body: { counterLabel: 'Q'.repeat(51) },
    });

    expect(response.status).toBe(400);
    expect((await response.json()).data.counterLabel).toContain('50 ký tự');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID13 [A] Thân yêu cầu không phải JSON → 400', async () => {
    const response = await call('serve', { rawBody: '{hỏng' });

    expect(response.status).toBe(400);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID14 [A] Mã vé chỉ có khoảng trắng → 400', async () => {
    const response = await call('recall', { id: '   ' });

    expect(response.status).toBe(400);
    expect((await response.json()).message).toBe('Mã phiếu thứ tự không hợp lệ.');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID15 [A] Mã vé chứa "../" được mã hóa, không đổi được đường dẫn backend', async () => {
    await call('recall', { id: '../../staff/1' });

    expect(fetchSpy.mock.calls[0][0]).toBe(
      `${BACKEND}/api/v1/queue/tickets/..%2F..%2Fstaff%2F1/recall`
    );
  });

  it('UTCID16 [A] Backend báo xung đột version → 409 QUEUE_012, thông báo tiếng Việt không lộ mã lỗi', async () => {
    fetchSpy.mockResolvedValue(
      json(409, {
        success: false,
        errorCode: 'QUEUE_012',
        message: 'conflict',
      })
    );
    const response = await call('serve');

    expect(response.status).toBe(409);
    const body = await response.json();
    expect(body.errorCode).toBe('QUEUE_012');
    expect(body.message).toContain('đã được thay đổi bởi thao tác khác');
    expect(body.message).not.toContain('QUEUE_012');
  });

  it('UTCID17 [A] Chưa đủ điều kiện vắng mặt (QUEUE_011) → 400 nêu điều kiện 3 lần / 3 phút', async () => {
    fetchSpy.mockResolvedValue(json(400, { success: false, errorCode: 'QUEUE_011', message: 'x' }));
    const response = await call('no-show');

    expect(response.status).toBe(400);
    expect((await response.json()).message).toMatch(/3 lần.*3 phút/);
  });

  it('UTCID18 [A] Không kết nối được backend → 502 SYS_001', async () => {
    fetchSpy.mockRejectedValue(new TypeError('fetch failed'));
    const response = await call('complete');

    expect(response.status).toBe(502);
    expect((await response.json()).errorCode).toBe('SYS_001');
  });

  it('UTCID19 [A] Backend trả 200 nhưng thiếu dữ liệu vé → 502 SYS_005', async () => {
    fetchSpy.mockResolvedValue(json(200, { success: true, data: { id: 'tkt-1' } }));
    const response = await call('complete');

    expect(response.status).toBe(502);
    expect((await response.json()).errorCode).toBe('SYS_005');
  });
});
