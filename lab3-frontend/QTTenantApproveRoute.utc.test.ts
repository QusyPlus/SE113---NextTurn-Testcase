/** @jest-environment node */
/**
 * U77 – BFF phê duyệt hồ sơ và áp dụng hạn ngạch chuẩn (REQ-TNT-06, REQ-TNT-02).
 * Mã được kiểm thử: src/app/api/admin/tenants/[tenantId]/approve/route.ts#POST
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet FE Quản trị, bảng U77.
 * Cookie phiên giả lập qua jest.mock('next/headers'); backend qua jest.spyOn(global.fetch).
 */
import { POST } from '@/app/api/admin/tenants/[tenantId]/approve/route';

const BACKEND = 'http://backend.internal:8080';
const ORIGIN = 'http://localhost:3000';
const STANDARD_QUOTA = {
  maxStaffs: 200,
  dailyTicketQuota: 10000,
  maxServices: 100,
  maxAppointments: 25000,
};
const ACTIVATED = { id: 't-1', tenantCode: 'pk-moi', status: 'ACTIVE' };

const mockCookieGet = jest.fn();

jest.mock('next/headers', () => ({
  cookies: jest.fn(async () => ({ get: mockCookieGet })),
}));

function givenSession(primaryRole: 'SUPERADMIN' | 'TENANT_ADMIN' | null) {
  const values: Record<string, string> = primaryRole
    ? {
        nt_access_token: 'jwt-access',
        nt_session_meta: JSON.stringify({
          userId: 'user-1',
          email: 'super@nextturn.vn',
          fullName: 'Quản trị nền tảng',
          primaryRole,
          roles: [primaryRole],
          tenantCode: primaryRole === 'SUPERADMIN' ? null : 'pk-alpha',
        }),
      }
    : {};
  mockCookieGet.mockImplementation((name: string) =>
    name in values ? { name, value: values[name] } : undefined
  );
}

function json(status: number, payload: unknown): Response {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { 'content-type': 'application/json' },
  });
}

function approve(tenantId = 't-1', origin: string | null = ORIGIN): Promise<Response> {
  const request = new Request(`${ORIGIN}/api/admin/tenants/x/approve`, {
    method: 'POST',
    headers: origin ? { origin } : {},
  });
  return POST(request, { params: Promise.resolve({ tenantId }) });
}

describe('U77 - POST /api/admin/tenants/[tenantId]/approve (route.ts)', () => {
  const originalEnv = process.env;
  let fetchSpy: jest.SpyInstance;

  beforeEach(() => {
    process.env = { ...originalEnv, NEXTTURN_BACKEND_URL: BACKEND };
    givenSession('SUPERADMIN');
    fetchSpy = jest.spyOn(global, 'fetch');
    jest.spyOn(console, 'error').mockImplementation(() => undefined);
  });

  afterEach(() => {
    mockCookieGet.mockReset();
    process.env = originalEnv;
    jest.restoreAllMocks();
  });

  async function expectQuotaWarning(response: Response) {
    const body = await response.json();
    expect(response.status).toBe(200);
    expect(body.success).toBe(true);
    expect(body.data).toEqual(ACTIVATED);
    expect(body.warning).toMatchObject({ code: 'QUOTA_ELEVATION_FAILED', retryable: true });
  }

  it('UTCID01 [N] Phê duyệt xong gọi tiếp PUT quotas với hạn ngạch chuẩn, trả hồ sơ ACTIVE kèm quotas', async () => {
    fetchSpy
      .mockResolvedValueOnce(json(200, { success: true, data: ACTIVATED }))
      .mockResolvedValueOnce(json(200, { success: true, data: STANDARD_QUOTA }));

    const response = await approve();
    const body = await response.json();

    expect(response.status).toBe(200);
    expect(body).toEqual({ success: true, data: { ...ACTIVATED, quotas: STANDARD_QUOTA } });
    expect(fetchSpy.mock.calls.map(([url, init]) => `${init.method} ${url}`)).toEqual([
      `POST ${BACKEND}/api/v1/central/tenants/t-1/approve`,
      `PUT ${BACKEND}/api/v1/central/tenants/t-1/quotas`,
    ]);
    expect(JSON.parse(fetchSpy.mock.calls[1][1].body)).toEqual(STANDARD_QUOTA);
    expect(fetchSpy.mock.calls[0][1].headers.Authorization).toBe('Bearer jwt-access');
  });

  it('UTCID02 [N] Backend trả nguyên hồ sơ tổ chức khi lưu quotas: dùng hồ sơ mới nhất đó', async () => {
    const fullTenant = { ...ACTIVATED, quotas: STANDARD_QUOTA };
    fetchSpy
      .mockResolvedValueOnce(json(200, { success: true, data: ACTIVATED }))
      .mockResolvedValueOnce(json(200, { success: true, data: fullTenant }));

    const body = await (await approve()).json();

    expect(body).toEqual({ success: true, data: fullTenant });
  });

  it('UTCID03 [A] Thiếu header Origin trả 403, không gọi backend', async () => {
    const response = await approve('t-1', null);

    expect(response.status).toBe(403);
    expect((await response.json()).errorCode).toBe('SYS_009');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID04 [A] Origin khác nguồn (https://evil.example) trả 403, không gọi backend', async () => {
    const response = await approve('t-1', 'https://evil.example');

    expect(response.status).toBe(403);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID05 [A] Chưa đăng nhập trả 401 SYS_008, không gọi backend', async () => {
    givenSession(null);

    const response = await approve();

    expect(response.status).toBe(401);
    expect((await response.json()).errorCode).toBe('SYS_008');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID06 [A] Vai trò TENANT_ADMIN trả 403 SYS_009, không gọi backend', async () => {
    givenSession('TENANT_ADMIN');

    const response = await approve();

    expect(response.status).toBe(403);
    expect((await response.json()).errorCode).toBe('SYS_009');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID07 [B] Mã định danh hồ sơ chỉ có khoảng trắng trả 400 SYS_002', async () => {
    const response = await approve('   ');

    expect(response.status).toBe(400);
    expect((await response.json()).errorCode).toBe('SYS_002');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID08 [A] Mất kết nối khi phê duyệt trả 503, không gọi PUT quotas', async () => {
    fetchSpy.mockRejectedValueOnce(new TypeError('fetch failed'));

    const response = await approve();

    expect(response.status).toBe(503);
    expect((await response.json()).success).toBe(false);
    expect(fetchSpy).toHaveBeenCalledTimes(1);
  });

  it('UTCID09 [A] Phản hồi phê duyệt không phải JSON trả 502', async () => {
    fetchSpy.mockResolvedValueOnce(new Response('<html>Bad gateway</html>', { status: 500 }));

    const response = await approve();

    expect(response.status).toBe(502);
    expect(fetchSpy).toHaveBeenCalledTimes(1);
  });

  it('UTCID10 [A] Hồ sơ đã được xử lý (TENANT_019) trả 409, không gọi PUT quotas', async () => {
    fetchSpy.mockResolvedValueOnce(
      json(400, {
        success: false,
        errorCode: 'TENANT_019',
        message: 'Tổ chức không ở trạng thái chờ phê duyệt (PENDING_APPROVAL).',
      })
    );

    const response = await approve();
    const body = await response.json();

    expect(response.status).toBe(409);
    expect(body.errorCode).toBe('TENANT_019');
    expect(body.message).toContain('đã được xử lý');
    expect(fetchSpy).toHaveBeenCalledTimes(1);
  });

  it('UTCID11 [A] Tổ chức không tồn tại (404 TENANT_001) giữ mã 404, không gọi PUT quotas', async () => {
    fetchSpy.mockResolvedValueOnce(
      json(404, { success: false, errorCode: 'TENANT_001', message: 'Tenant not found' })
    );

    const response = await approve();
    const body = await response.json();

    expect(response.status).toBe(404);
    expect(body.errorCode).toBe('TENANT_001');
    expect(body.message).not.toContain('Tenant not found');
    expect(fetchSpy).toHaveBeenCalledTimes(1);
  });

  it('UTCID12 [A] Phê duyệt xong nhưng mất kết nối khi lưu quotas: 200 kèm cảnh báo cho thử lại', async () => {
    fetchSpy
      .mockResolvedValueOnce(json(200, { success: true, data: ACTIVATED }))
      .mockRejectedValueOnce(new TypeError('fetch failed'));

    await expectQuotaWarning(await approve());
  });

  it('UTCID13 [A] Phê duyệt xong nhưng lưu quotas lỗi 500: 200 kèm cảnh báo cho thử lại', async () => {
    fetchSpy
      .mockResolvedValueOnce(json(200, { success: true, data: ACTIVATED }))
      .mockResolvedValueOnce(json(500, { success: false, errorCode: 'SYS_005', message: 'DB' }));

    await expectQuotaWarning(await approve());
  });

  it('UTCID14 [B] Mã hồ sơ chứa "/" được mã hóa trong URL gửi backend', async () => {
    fetchSpy
      .mockResolvedValueOnce(json(200, { success: true, data: ACTIVATED }))
      .mockResolvedValueOnce(json(200, { success: true, data: STANDARD_QUOTA }));

    await approve('t-1/../t-2');

    expect(fetchSpy.mock.calls[0][0]).toBe(
      `${BACKEND}/api/v1/central/tenants/t-1%2F..%2Ft-2/approve`
    );
  });
});
