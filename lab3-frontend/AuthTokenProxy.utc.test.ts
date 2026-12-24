/** @jest-environment node */
/**
 * U62 – BFF đổi mã xác thực / làm mới phiên và ghi cookie httpOnly (REQ-AUTH-03).
 * Mã được kiểm thử: src/lib/bff/auth-token-proxy.ts#proxyAuthTokenExchange
 * (repo NextTurn frontend, branch main, commit 8ee67f2).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F12 Frontend, bảng U62.
 * Backend được giả lập bằng jest.spyOn(global.fetch).
 */
import { proxyAuthTokenExchange, type ProxyAuthTokenOptions } from '@/lib/bff/auth-token-proxy';

const BACKEND = 'http://backend.internal:8080';
const COOKIES = ['nt_access_token', 'nt_refresh_token', 'nt_session_meta'];

const tokenOptions: ProxyAuthTokenOptions = {
  endpointPath: '/api/v1/auth/token',
  requestBody: { code: 'code-tenant-admin' },
  clearCookiesPolicy: 'always',
};

const refreshOptions: ProxyAuthTokenOptions = {
  endpointPath: '/api/v1/auth/refresh',
  requestBody: { refreshToken: 'jwt-ta-refresh' },
  clearCookiesPolicy: 'auth-rejected',
};

function jsonResponse(status: number, payload: unknown): Response {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { 'content-type': 'application/json' },
  });
}

function tokenData(overrides: Record<string, unknown> = {}) {
  return {
    accessToken: 'jwt-ta-access',
    refreshToken: 'jwt-ta-refresh',
    expiresIn: 300,
    refreshExpiresIn: 1800,
    userId: 'user-ta-1',
    email: 'admin@pk-alpha.vn',
    fullName: 'Nguyễn Văn An',
    roles: ['TENANT_ADMIN'],
    primaryRole: 'TENANT_ADMIN',
    tenantCode: 'pk-alpha',
    targetDashboardUrl: '/tenant/dashboard',
    ...overrides,
  };
}

function setCookie(response: Response, name: string): string | undefined {
  return response.headers.getSetCookie().find((header) => header.startsWith(`${name}=`));
}

function expectCookiesCleared(response: Response) {
  for (const name of COOKIES) {
    expect(setCookie(response, name)).toContain('Max-Age=0');
  }
}

function expectCookiesUntouched(response: Response) {
  for (const name of COOKIES) {
    expect(setCookie(response, name)).toBeUndefined();
  }
}

describe('U62 - proxyAuthTokenExchange(options) (auth-token-proxy.ts)', () => {
  const originalEnv = process.env;

  beforeEach(() => {
    process.env = { ...originalEnv, NEXTTURN_BACKEND_URL: BACKEND };
  });

  afterEach(() => {
    process.env = originalEnv;
    jest.restoreAllMocks();
  });

  it('UTCID01 [N] Đổi mã thành công cho TENANT_ADMIN: 200, redirectPath "/pk-alpha/tenant", ghi 3 cookie httpOnly, không lộ token trong JSON', async () => {
    const fetchSpy = jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(jsonResponse(200, { success: true, data: tokenData() }));

    const response = await proxyAuthTokenExchange(tokenOptions);
    const rawBody = await response.text();
    const body = JSON.parse(rawBody);

    expect(response.status).toBe(200);
    expect(body.data.redirectPath).toBe('/pk-alpha/tenant');
    expect(body.data.user.tenantCode).toBe('pk-alpha');
    expect(rawBody).not.toContain('jwt-ta-access');
    expect(rawBody).not.toContain('jwt-ta-refresh');
    expect(fetchSpy.mock.calls[0]?.[0]).toBe(`${BACKEND}/api/v1/auth/token`);
    const access = setCookie(response, 'nt_access_token') ?? '';
    expect(access).toContain('nt_access_token=jwt-ta-access');
    expect(access).toContain('HttpOnly');
    expect(access.toLowerCase()).toContain('samesite=lax');
    expect(access).toContain('Path=/');
    expect(setCookie(response, 'nt_refresh_token')).toContain('HttpOnly');
    expect(setCookie(response, 'nt_session_meta')).toContain('HttpOnly');
  });

  it('UTCID02 [N] COUNTER_STAFF được chuyển đến "/pk-alpha/counter"', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(200, {
        success: true,
        data: tokenData({ roles: ['COUNTER_STAFF'], primaryRole: 'COUNTER_STAFF' }),
      })
    );

    const response = await proxyAuthTokenExchange(tokenOptions);
    const body = await response.json();

    expect(response.status).toBe(200);
    expect(body.data.redirectPath).toBe('/pk-alpha/counter');
  });

  it('UTCID03 [N] SUPERADMIN (tenantCode null) được chuyển đến "/admin", bỏ qua targetDashboardUrl', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(200, {
        success: true,
        data: tokenData({
          roles: ['SUPERADMIN'],
          primaryRole: 'SUPERADMIN',
          tenantCode: null,
          targetDashboardUrl: 'https://evil.example/admin',
        }),
      })
    );

    const response = await proxyAuthTokenExchange(tokenOptions);
    const body = await response.json();

    expect(response.status).toBe(200);
    expect(body.data.redirectPath).toBe('/admin');
  });

  it('UTCID04 [A] Thiếu NEXTTURN_BACKEND_URL → 503 SYS_001, không gọi backend', async () => {
    delete process.env.NEXTTURN_BACKEND_URL;
    const fetchSpy = jest.spyOn(global, 'fetch');

    const response = await proxyAuthTokenExchange(tokenOptions);
    const body = await response.json();

    expect(response.status).toBe(503);
    expect(body.errorCode).toBe('SYS_001');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID05 [A] Lỗi mạng khi đổi mã (policy always) → 503 SYS_001 và xóa cookie phiên', async () => {
    jest.spyOn(global, 'fetch').mockRejectedValueOnce(new TypeError('fetch failed'));

    const response = await proxyAuthTokenExchange(tokenOptions);
    const body = await response.json();

    expect(response.status).toBe(503);
    expect(body.errorCode).toBe('SYS_001');
    expectCookiesCleared(response);
  });

  it('UTCID06 [A] Lỗi mạng khi làm mới phiên (policy auth-rejected) → 503, giữ nguyên cookie', async () => {
    jest.spyOn(global, 'fetch').mockRejectedValueOnce(new TypeError('fetch failed'));

    const response = await proxyAuthTokenExchange(refreshOptions);

    expect(response.status).toBe(503);
    expectCookiesUntouched(response);
  });

  it('UTCID07 [A] Backend trả 503 không phải JSON → 503 AUTH_011', async () => {
    jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(new Response('Service Unavailable', { status: 503 }));

    const response = await proxyAuthTokenExchange(tokenOptions);
    const body = await response.json();

    expect(response.status).toBe(503);
    expect(body.errorCode).toBe('AUTH_011');
  });

  it('UTCID08 [A] Backend trả 200 nhưng thân không phải JSON → 502 SYS_001', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(new Response('OK', { status: 200 }));

    const response = await proxyAuthTokenExchange(tokenOptions);
    const body = await response.json();

    expect(response.status).toBe(502);
    expect(body.errorCode).toBe('SYS_001');
  });

  it('UTCID09 [A] Mã xác thực hết hạn (401 AUTH_005) → 401 kèm thông báo tiếng Việt, xóa cookie', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(401, {
        success: false,
        errorCode: 'AUTH_005',
        message: 'Invalid authorization code',
      })
    );

    const response = await proxyAuthTokenExchange(tokenOptions);
    const body = await response.json();

    expect(response.status).toBe(401);
    expect(body.errorCode).toBe('AUTH_005');
    expect(body.message).toBe('Mã xác thực không hợp lệ hoặc đã hết hạn. Vui lòng đăng nhập lại.');
    expectCookiesCleared(response);
  });

  it('UTCID10 [A] Refresh token bị thu hồi (401 AUTH_008) → 401, xóa cookie dù policy auth-rejected', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(401, { success: false, errorCode: 'AUTH_008', message: 'Expired' })
    );

    const response = await proxyAuthTokenExchange(refreshOptions);
    const body = await response.json();

    expect(response.status).toBe(401);
    expect(body.errorCode).toBe('AUTH_008');
    expectCookiesCleared(response);
  });

  it('UTCID11 [A] Làm mới phiên bị 400 SYS_002 (policy auth-rejected) → 400, giữ nguyên cookie', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(400, { success: false, errorCode: 'SYS_002', message: 'Validation failed' })
    );

    const response = await proxyAuthTokenExchange(refreshOptions);
    const body = await response.json();

    expect(response.status).toBe(400);
    expect(body.errorCode).toBe('SYS_002');
    expectCookiesUntouched(response);
  });

  it('UTCID12 [A] Cơ sở tạm ngưng (403 AUTH_004 SUSPENDED) → 403 kèm tenantStatus', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(403, {
        success: false,
        errorCode: 'AUTH_004',
        message: 'Tenant inactive. Current status: SUSPENDED',
      })
    );

    const response = await proxyAuthTokenExchange(tokenOptions);
    const body = await response.json();

    expect(response.status).toBe(403);
    expect(body.errorCode).toBe('AUTH_004');
    expect(body.tenantStatus).toBe('SUSPENDED');
  });

  it('UTCID13 [A] Tài khoản khách END_USER (403 AUTH_010) → 403 AUTH_010, xóa cookie', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(403, { success: false, errorCode: 'AUTH_010', message: 'END_USER' })
    );

    const response = await proxyAuthTokenExchange(tokenOptions);
    const body = await response.json();

    expect(response.status).toBe(403);
    expect(body.errorCode).toBe('AUTH_010');
    expect(body.message).toContain('cổng đặt lịch dành cho khách hàng');
    expectCookiesCleared(response);
  });

  it('UTCID14 [A] Backend 500 mã lỗi lạ → 500 SYS_001 với thông báo chung', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(500, { success: false, errorCode: 'XYZ_999', message: 'boom' })
    );

    const response = await proxyAuthTokenExchange(tokenOptions);
    const body = await response.json();

    expect(response.status).toBe(500);
    expect(body.message).toBe('Không thể hoàn tất đăng nhập. Vui lòng thử lại.');
  });

  it('UTCID15 [A] Backend 200 thiếu accessToken → 502 AUTH_012, xóa cookie', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(200, { success: true, data: tokenData({ accessToken: '' }) })
    );

    const response = await proxyAuthTokenExchange(tokenOptions);
    const body = await response.json();

    expect(response.status).toBe(502);
    expect(body.errorCode).toBe('AUTH_012');
    expectCookiesCleared(response);
  });

  it('UTCID16 [A] Backend 200 với primaryRole END_USER → 502 AUTH_012, không ghi token', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(200, {
        success: true,
        data: tokenData({ roles: ['END_USER'], primaryRole: 'END_USER' }),
      })
    );

    const response = await proxyAuthTokenExchange(tokenOptions);
    const body = await response.json();

    expect(response.status).toBe(502);
    expect(body.errorCode).toBe('AUTH_012');
    expect(setCookie(response, 'nt_access_token')).toContain('Max-Age=0');
  });

  it('UTCID17 [A] TENANT_ADMIN thiếu tenantCode → 502 AUTH_012 "Thiếu thông tin cơ sở"', async () => {
    jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(jsonResponse(200, { success: true, data: tokenData({ tenantCode: null }) }));

    const response = await proxyAuthTokenExchange(tokenOptions);
    const body = await response.json();

    expect(response.status).toBe(502);
    expect(body.message).toContain('Thiếu thông tin cơ sở');
  });

  it('UTCID18 [B] expiresIn 300 / refreshExpiresIn 1800 → Max-Age tương ứng của cookie', async () => {
    jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(jsonResponse(200, { success: true, data: tokenData() }));

    const response = await proxyAuthTokenExchange(tokenOptions);

    expect(setCookie(response, 'nt_access_token')).toContain('Max-Age=300');
    expect(setCookie(response, 'nt_refresh_token')).toContain('Max-Age=1800');
    expect(setCookie(response, 'nt_session_meta')).toContain('Max-Age=1800');
  });

  it('UTCID19 [B] expiresIn 0 → cookie accessToken không đặt Max-Age (cookie phiên)', async () => {
    jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(jsonResponse(200, { success: true, data: tokenData({ expiresIn: 0 }) }));

    const response = await proxyAuthTokenExchange(tokenOptions);

    expect(response.status).toBe(200);
    expect(setCookie(response, 'nt_access_token')).not.toContain('Max-Age');
  });

  it('UTCID20 [N] Làm mới phiên: gửi refreshToken tới /api/v1/auth/refresh và xoay vòng cookie', async () => {
    const fetchSpy = jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(200, {
        success: true,
        data: tokenData({ accessToken: 'jwt-ta-access-rotated', refreshToken: 'jwt-ta-refresh-rotated' }),
      })
    );

    const response = await proxyAuthTokenExchange(refreshOptions);

    expect(response.status).toBe(200);
    const [url, init] = fetchSpy.mock.calls[0] ?? [];
    expect(url).toBe(`${BACKEND}/api/v1/auth/refresh`);
    expect(init?.body).toBe(JSON.stringify({ refreshToken: 'jwt-ta-refresh' }));
    expect(setCookie(response, 'nt_access_token')).toContain('jwt-ta-access-rotated');
    expect(setCookie(response, 'nt_refresh_token')).toContain('jwt-ta-refresh-rotated');
  });
});
