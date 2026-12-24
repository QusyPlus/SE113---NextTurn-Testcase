/** @jest-environment node */
/**
 * U63 – BFF đăng xuất và kết thúc phiên làm việc (REQ-AUTH-09).
 * Mã được kiểm thử: src/app/api/auth/logout/route.ts#POST
 * (repo NextTurn frontend, branch main, commit 8ee67f2).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F12 Frontend, bảng U63.
 * Cookie yêu cầu được giả lập qua jest.mock('next/headers'); backend qua jest.spyOn(global.fetch).
 */
import { POST } from '@/app/api/auth/logout/route';

const BACKEND = 'http://backend.internal:8080';
const COOKIES = ['nt_access_token', 'nt_refresh_token', 'nt_session_meta'];

const mockCookieGet = jest.fn();

jest.mock('next/headers', () => ({
  cookies: jest.fn(async () => ({ get: mockCookieGet })),
}));

function givenCookies(values: Record<string, string>) {
  mockCookieGet.mockImplementation((name: string) =>
    name in values ? { name, value: values[name] } : undefined
  );
}

function okResponse(): Response {
  return new Response(JSON.stringify({ success: true, message: 'OK' }), {
    status: 200,
    headers: { 'content-type': 'application/json' },
  });
}

function setCookie(response: Response, name: string): string | undefined {
  return response.headers.getSetCookie().find((header) => header.startsWith(`${name}=`));
}

async function expectLoggedOutResponse(response: Response) {
  const body = await response.json();
  expect(response.status).toBe(200);
  expect(body.success).toBe(true);
  expect(body.data.redirectPath).toBe('/login');
  for (const name of COOKIES) {
    expect(setCookie(response, name)).toContain('Max-Age=0');
  }
}

function headersOf(init: RequestInit | undefined): Record<string, string> {
  return (init?.headers ?? {}) as Record<string, string>;
}

describe('U63 - POST /api/auth/logout (route.ts)', () => {
  const originalEnv = process.env;

  beforeEach(() => {
    process.env = { ...originalEnv, NEXTTURN_BACKEND_URL: BACKEND };
  });

  afterEach(() => {
    mockCookieGet.mockReset();
    process.env = originalEnv;
    jest.restoreAllMocks();
  });

  it('UTCID01 [N] Có đủ access/refresh token: gửi Bearer + refreshToken tới backend, trả 200 và xóa 3 cookie', async () => {
    givenCookies({ nt_access_token: 'jwt-ta-access', nt_refresh_token: 'jwt-ta-refresh' });
    const fetchSpy = jest.spyOn(global, 'fetch').mockResolvedValueOnce(okResponse());

    const response = await POST();

    const [url, init] = fetchSpy.mock.calls[0] ?? [];
    expect(url).toBe(`${BACKEND}/api/v1/auth/logout`);
    expect(init?.method).toBe('POST');
    expect(headersOf(init).Authorization).toBe('Bearer jwt-ta-access');
    expect(init?.body).toBe(JSON.stringify({ refreshToken: 'jwt-ta-refresh' }));
    await expectLoggedOutResponse(response);
  });

  it('UTCID02 [N] Cookie bị xóa vẫn giữ thuộc tính HttpOnly, SameSite=Lax, Path=/', async () => {
    givenCookies({ nt_access_token: 'jwt-ta-access', nt_refresh_token: 'jwt-ta-refresh' });
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(okResponse());

    const response = await POST();

    const cleared = setCookie(response, 'nt_refresh_token') ?? '';
    expect(cleared).toContain('HttpOnly');
    expect(cleared.toLowerCase()).toContain('samesite=lax');
    expect(cleared).toContain('Path=/');
  });

  it('UTCID03 [A] Chỉ còn refresh token: không gửi Authorization, vẫn thu hồi refresh token', async () => {
    givenCookies({ nt_refresh_token: 'jwt-ta-refresh' });
    const fetchSpy = jest.spyOn(global, 'fetch').mockResolvedValueOnce(okResponse());

    const response = await POST();

    const init = fetchSpy.mock.calls[0]?.[1];
    expect(headersOf(init).Authorization).toBeUndefined();
    expect(init?.body).toBe(JSON.stringify({ refreshToken: 'jwt-ta-refresh' }));
    await expectLoggedOutResponse(response);
  });

  it('UTCID04 [A] Chỉ còn access token: gửi Bearer, thân yêu cầu rỗng {}', async () => {
    givenCookies({ nt_access_token: 'jwt-ta-access' });
    const fetchSpy = jest.spyOn(global, 'fetch').mockResolvedValueOnce(okResponse());

    const response = await POST();

    const init = fetchSpy.mock.calls[0]?.[1];
    expect(headersOf(init).Authorization).toBe('Bearer jwt-ta-access');
    expect(init?.body).toBe('{}');
    await expectLoggedOutResponse(response);
  });

  it('UTCID05 [A] Không có cookie phiên: vẫn trả 200 /login và xóa cookie', async () => {
    givenCookies({});
    const fetchSpy = jest.spyOn(global, 'fetch').mockResolvedValueOnce(okResponse());

    const response = await POST();

    const init = fetchSpy.mock.calls[0]?.[1];
    expect(headersOf(init).Authorization).toBeUndefined();
    expect(init?.body).toBe('{}');
    await expectLoggedOutResponse(response);
  });

  it('UTCID06 [A] Backend không kết nối được: vẫn trả 200 và xóa cookie trên trình duyệt', async () => {
    givenCookies({ nt_access_token: 'jwt-ta-access', nt_refresh_token: 'jwt-ta-refresh' });
    jest.spyOn(global, 'fetch').mockRejectedValueOnce(new TypeError('fetch failed'));

    const response = await POST();

    await expectLoggedOutResponse(response);
  });

  it('UTCID07 [A] Backend trả 500: vẫn trả 200 và xóa cookie', async () => {
    givenCookies({ nt_access_token: 'jwt-ta-access', nt_refresh_token: 'jwt-ta-refresh' });
    jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(new Response('Internal error', { status: 500 }));

    const response = await POST();

    await expectLoggedOutResponse(response);
  });

  it('UTCID08 [A] Thiếu NEXTTURN_BACKEND_URL: không gọi backend, vẫn trả 200 và xóa cookie', async () => {
    delete process.env.NEXTTURN_BACKEND_URL;
    givenCookies({ nt_access_token: 'jwt-ta-access', nt_refresh_token: 'jwt-ta-refresh' });
    const fetchSpy = jest.spyOn(global, 'fetch');

    const response = await POST();

    expect(fetchSpy).not.toHaveBeenCalled();
    await expectLoggedOutResponse(response);
  });

  it('UTCID09 [B] Token chỉ gồm khoảng trắng được coi như không có (không gửi "Bearer   ")', async () => {
    givenCookies({ nt_access_token: '   ', nt_refresh_token: '   ' });
    const fetchSpy = jest.spyOn(global, 'fetch').mockResolvedValueOnce(okResponse());

    const response = await POST();

    const init = fetchSpy.mock.calls[0]?.[1];
    expect(headersOf(init).Authorization).toBeUndefined();
    expect(init?.body).toBe('{}');
    await expectLoggedOutResponse(response);
  });

  it('UTCID10 [N] Phản hồi đăng xuất không chứa token nào', async () => {
    givenCookies({ nt_access_token: 'jwt-ta-access', nt_refresh_token: 'jwt-ta-refresh' });
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(okResponse());

    const response = await POST();
    const rawBody = await response.text();

    expect(rawBody).not.toContain('jwt-ta-access');
    expect(rawBody).not.toContain('jwt-ta-refresh');
  });
});
