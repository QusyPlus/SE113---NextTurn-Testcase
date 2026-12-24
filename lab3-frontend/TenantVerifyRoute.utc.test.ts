/** @jest-environment node */
/**
 * U61 – BFF kiểm tra mã cơ sở và lấy đường dẫn đăng nhập (REQ-AUTH-01).
 * Mã được kiểm thử: src/app/api/auth/tenant/verify/route.ts#POST
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F12 Frontend, bảng U61.
 * Backend được giả lập bằng jest.spyOn(global.fetch).
 */
import { POST } from '@/app/api/auth/tenant/verify/route';

const BACKEND = 'http://backend.internal:8080';
const LOGIN_URL = 'https://auth.nextturn.vn/realms/nextturn/login?tenant_code=pk-alpha';

function verifyRequest(body: unknown, raw = false): Request {
  return new Request('http://localhost:3000/api/auth/tenant/verify', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: raw ? String(body) : JSON.stringify(body),
  });
}

function jsonResponse(status: number, payload: unknown): Response {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { 'content-type': 'application/json' },
  });
}

function activeTenant(overrides: Record<string, unknown> = {}) {
  return {
    success: true,
    data: {
      tenantId: 't-alpha',
      tenantCode: 'pk-alpha',
      tenantName: 'Phòng khám Alpha',
      status: 'ACTIVE',
      organisationId: 'org-alpha',
      loginUrl: LOGIN_URL,
      allowedRoles: ['TENANT_ADMIN', 'COUNTER_STAFF'],
      ...overrides,
    },
  };
}

describe('U61 - POST /api/auth/tenant/verify (route.ts)', () => {
  const originalEnv = process.env;

  beforeEach(() => {
    process.env = { ...originalEnv, NEXTTURN_BACKEND_URL: BACKEND };
  });

  afterEach(() => {
    process.env = originalEnv;
    jest.restoreAllMocks();
  });

  it('UTCID01 [N] Mã "pk-alpha" đang hoạt động trả 200 kèm loginUrl, không gửi X-Tenant-Code', async () => {
    const fetchSpy = jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(jsonResponse(200, activeTenant()));

    const response = await POST(verifyRequest({ tenantCode: 'pk-alpha' }));
    const body = await response.json();

    expect(response.status).toBe(200);
    expect(body.success).toBe(true);
    expect(body.data.loginUrl).toBe(LOGIN_URL);
    expect(body.data.tenantName).toBe('Phòng khám Alpha');
    const [url, init] = fetchSpy.mock.calls[0] ?? [];
    expect(url).toBe(`${BACKEND}/api/v1/auth/tenant/verify`);
    expect(JSON.stringify(init?.headers ?? {})).not.toContain('X-Tenant-Code');
    expect(init?.body).toBe(JSON.stringify({ tenantCode: 'pk-alpha' }));
  });

  it('UTCID02 [A] Thân yêu cầu không phải JSON trả 400 SYS_002, không gọi backend', async () => {
    const fetchSpy = jest.spyOn(global, 'fetch');

    const response = await POST(verifyRequest('tenantCode=pk-alpha', true));
    const body = await response.json();

    expect(response.status).toBe(400);
    expect(body.errorCode).toBe('SYS_002');
    expect(body.data.tenantCode).toBe('Vui lòng nhập mã cơ sở.');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID03 [A] Mã cơ sở rỗng trả 400 "Vui lòng nhập mã cơ sở."', async () => {
    const fetchSpy = jest.spyOn(global, 'fetch');

    const response = await POST(verifyRequest({ tenantCode: '' }));
    const body = await response.json();

    expect(response.status).toBe(400);
    expect(body.errorCode).toBe('SYS_002');
    expect(body.message).toBe('Vui lòng nhập mã cơ sở.');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID04 [B] Mã cơ sở 2 ký tự "ab" trả 400 báo độ dài 3–30', async () => {
    const fetchSpy = jest.spyOn(global, 'fetch');

    const response = await POST(verifyRequest({ tenantCode: 'ab' }));
    const body = await response.json();

    expect(response.status).toBe(400);
    expect(body.data.tenantCode).toBe('Mã cơ sở phải có từ 3 đến 30 ký tự.');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID05 [B] Mã cơ sở 3 ký tự "abc" hợp lệ, được gửi lên backend', async () => {
    const fetchSpy = jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(jsonResponse(200, activeTenant({ tenantCode: 'abc' })));

    const response = await POST(verifyRequest({ tenantCode: 'abc' }));

    expect(response.status).toBe(200);
    expect(fetchSpy).toHaveBeenCalledTimes(1);
  });

  it('UTCID06 [B] Mã cơ sở 31 ký tự trả 400 "Mã cơ sở tối đa 30 ký tự."', async () => {
    const fetchSpy = jest.spyOn(global, 'fetch');

    const response = await POST(verifyRequest({ tenantCode: 'a'.repeat(31) }));
    const body = await response.json();

    expect(response.status).toBe(400);
    expect(body.message).toBe('Mã cơ sở tối đa 30 ký tự.');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID07 [B] Mã cơ sở 30 ký tự hợp lệ, được gửi lên backend', async () => {
    const code30 = 'a'.repeat(30);
    const fetchSpy = jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(jsonResponse(200, activeTenant({ tenantCode: code30 })));

    const response = await POST(verifyRequest({ tenantCode: code30 }));

    expect(response.status).toBe(200);
    expect(fetchSpy).toHaveBeenCalledTimes(1);
  });

  it('UTCID08 [A] Mã cơ sở "PK_Alpha" sai định dạng trả 400, không gọi backend', async () => {
    const fetchSpy = jest.spyOn(global, 'fetch');

    const response = await POST(verifyRequest({ tenantCode: 'PK_Alpha' }));
    const body = await response.json();

    expect(response.status).toBe(400);
    expect(body.message).toContain('chỉ gồm chữ thường không dấu');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID09 [A] Thiếu cấu hình NEXTTURN_BACKEND_URL trả 503 SYS_001', async () => {
    delete process.env.NEXTTURN_BACKEND_URL;
    const fetchSpy = jest.spyOn(global, 'fetch');

    const response = await POST(verifyRequest({ tenantCode: 'pk-alpha' }));
    const body = await response.json();

    expect(response.status).toBe(503);
    expect(body.errorCode).toBe('SYS_001');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID10 [A] Không kết nối được backend trả 503 SYS_001', async () => {
    jest.spyOn(global, 'fetch').mockRejectedValueOnce(new TypeError('fetch failed'));

    const response = await POST(verifyRequest({ tenantCode: 'pk-alpha' }));
    const body = await response.json();

    expect(response.status).toBe(503);
    expect(body.errorCode).toBe('SYS_001');
    expect(body.message).toBe('Không thể kết nối đến hệ thống xác thực. Vui lòng thử lại.');
  });

  it('UTCID11 [A] Backend trả 502 dạng HTML (không phải JSON) → 502 SYS_001', async () => {
    jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(new Response('<html>Bad gateway</html>', { status: 502 }));

    const response = await POST(verifyRequest({ tenantCode: 'pk-alpha' }));
    const body = await response.json();

    expect(response.status).toBe(502);
    expect(body.errorCode).toBe('SYS_001');
  });

  it('UTCID12 [A] Backend trả 503 dạng HTML → 503 AUTH_011', async () => {
    jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(new Response('Service Unavailable', { status: 503 }));

    const response = await POST(verifyRequest({ tenantCode: 'pk-alpha' }));
    const body = await response.json();

    expect(response.status).toBe(503);
    expect(body.errorCode).toBe('AUTH_011');
  });

  it('UTCID13 [N] Cơ sở "pk-suspended" (403 AUTH_004 SUSPENDED) trả 403 kèm tenantStatus', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(403, {
        success: false,
        errorCode: 'AUTH_004',
        message: 'Tenant inactive. Current status: SUSPENDED',
      })
    );

    const response = await POST(verifyRequest({ tenantCode: 'pk-suspended' }));
    const body = await response.json();

    expect(response.status).toBe(403);
    expect(body.errorCode).toBe('AUTH_004');
    expect(body.tenantStatus).toBe('SUSPENDED');
    expect(body.message).toBe('Cơ sở hiện chưa sẵn sàng hoạt động.');
  });

  it('UTCID14 [A] AUTH_004 không nêu trạng thái → 403 không có tenantStatus', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(403, { success: false, errorCode: 'AUTH_004', message: 'Tenant inactive' })
    );

    const response = await POST(verifyRequest({ tenantCode: 'pk-alpha' }));
    const body = await response.json();

    expect(response.status).toBe(403);
    expect(body.errorCode).toBe('AUTH_004');
    expect(body.tenantStatus).toBeUndefined();
  });

  it('UTCID15 [N] Mã không tồn tại (404 AUTH_003) trả 404 "Không tìm thấy cơ sở với mã đã nhập."', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(404, { success: false, errorCode: 'AUTH_003', message: 'Tenant not found' })
    );

    const response = await POST(verifyRequest({ tenantCode: 'khong-ton-tai' }));
    const body = await response.json();

    expect(response.status).toBe(404);
    expect(body.errorCode).toBe('AUTH_003');
    expect(body.message).toBe('Không tìm thấy cơ sở với mã đã nhập.');
  });

  it('UTCID16 [A] Backend 400 SYS_002 kèm lỗi trường → chuyển tiếp thông báo của trường tenantCode', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(400, {
        success: false,
        errorCode: 'SYS_002',
        message: 'Validation failed',
        data: { tenantCode: 'Mã cơ sở không hợp lệ theo quy định máy chủ.' },
      })
    );

    const response = await POST(verifyRequest({ tenantCode: 'pk-sys002' }));
    const body = await response.json();

    expect(response.status).toBe(400);
    expect(body.errorCode).toBe('SYS_002');
    expect(body.data.tenantCode).toBe('Mã cơ sở không hợp lệ theo quy định máy chủ.');
  });

  it('UTCID17 [A] Backend 400 AUTH_009 → 400 AUTH_009 "không nhất quán"', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(400, { success: false, errorCode: 'AUTH_009', message: 'Mismatch' })
    );

    const response = await POST(verifyRequest({ tenantCode: 'pk-alpha' }));
    const body = await response.json();

    expect(response.status).toBe(400);
    expect(body.errorCode).toBe('AUTH_009');
  });

  it('UTCID18 [A] Backend 503 AUTH_011 (Keycloak gián đoạn) → 503 AUTH_011', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(503, { success: false, errorCode: 'AUTH_011', message: 'Keycloak down' })
    );

    const response = await POST(verifyRequest({ tenantCode: 'pk-alpha' }));
    const body = await response.json();

    expect(response.status).toBe(503);
    expect(body.errorCode).toBe('AUTH_011');
  });

  it('UTCID19 [A] Backend 500 lỗi khác → giữ mã 500 SYS_001 "Không thể khởi tạo phiên đăng nhập"', async () => {
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(500, { success: false, errorCode: 'SYS_001', message: 'Internal error' })
    );

    const response = await POST(verifyRequest({ tenantCode: 'pk-alpha' }));
    const body = await response.json();

    expect(response.status).toBe(500);
    expect(body.errorCode).toBe('SYS_001');
    expect(body.message).toBe('Không thể khởi tạo phiên đăng nhập. Vui lòng thử lại.');
  });

  it('UTCID20 [A] Backend 200 nhưng trạng thái cơ sở SUSPENDED → 502 AUTH_012, không lộ loginUrl', async () => {
    jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(jsonResponse(200, activeTenant({ status: 'SUSPENDED' })));

    const response = await POST(verifyRequest({ tenantCode: 'pk-alpha' }));
    const body = await response.json();

    expect(response.status).toBe(502);
    expect(body.errorCode).toBe('AUTH_012');
    expect(JSON.stringify(body)).not.toContain(LOGIN_URL);
  });

  it('UTCID21 [A] Backend 200 với loginUrl "javascript:" → 502 AUTH_012 (chặn chuyển hướng không an toàn)', async () => {
    jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(jsonResponse(200, activeTenant({ loginUrl: 'javascript:alert(1)' })));

    const response = await POST(verifyRequest({ tenantCode: 'pk-alpha' }));
    const body = await response.json();

    expect(response.status).toBe(502);
    expect(body.errorCode).toBe('AUTH_012');
  });

  it('UTCID22 [N] Mã "  pk-alpha  " được cắt khoảng trắng trước khi gửi lên backend', async () => {
    const fetchSpy = jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(jsonResponse(200, activeTenant()));

    const response = await POST(verifyRequest({ tenantCode: '  pk-alpha  ' }));

    expect(response.status).toBe(200);
    expect(fetchSpy.mock.calls[0]?.[1]?.body).toBe(JSON.stringify({ tenantCode: 'pk-alpha' }));
  });
});
