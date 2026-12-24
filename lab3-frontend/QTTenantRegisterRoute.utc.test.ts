/** @jest-environment node */
/**
 * U78 – BFF đăng ký cơ sở mới từ phía người dùng (REQ-TNT-05, ràng buộc theo REQ-TNT-01).
 * Mã được kiểm thử: src/app/api/register/route.ts#POST
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet FE Quản trị, bảng U78.
 * Backend được giả lập bằng jest.spyOn(global.fetch).
 */
import { POST } from '@/app/api/register/route';

const BACKEND = 'http://backend.internal:8080';
const ORIGIN = 'http://localhost:3000';
const MINIMAL = {
  tenantName: 'Phòng khám Sài Gòn',
  tenantCode: 'pk-sai-gon',
  adminEmail: 'admin@saigonclinic.vn',
  phoneNumber: '0912345678',
};

function json(status: number, payload: unknown): Response {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { 'content-type': 'application/json' },
  });
}

function created(overrides: Record<string, unknown> = {}): Response {
  return json(200, {
    status: 0,
    success: true,
    data: { id: 't-new', ...MINIMAL, status: 'PENDING_APPROVAL', ...overrides },
  });
}

function register(body: unknown, options: { origin?: string | null; raw?: boolean } = {}) {
  const origin = options.origin === undefined ? ORIGIN : options.origin;
  return POST(
    new Request(`${ORIGIN}/api/register`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...(origin ? { origin } : {}) },
      body: options.raw ? String(body) : JSON.stringify(body),
    })
  );
}

describe('U78 - POST /api/register (route.ts)', () => {
  const originalEnv = process.env;
  let fetchSpy: jest.SpyInstance;

  beforeEach(() => {
    process.env = { ...originalEnv, NEXTTURN_BACKEND_URL: BACKEND };
    fetchSpy = jest.spyOn(global, 'fetch');
  });

  afterEach(() => {
    process.env = originalEnv;
    jest.restoreAllMocks();
  });

  const sentBody = () => JSON.parse(fetchSpy.mock.calls[0][1].body);

  async function expectFieldError(response: Response, field: string) {
    const body = await response.json();
    expect(response.status).toBe(400);
    expect(body.errorCode).toBe('SYS_002');
    expect(Object.keys(body.data)).toEqual([field]);
    expect(fetchSpy).not.toHaveBeenCalled();
  }

  it('UTCID01 [N] Chỉ có 4 trường bắt buộc: trả 201 PENDING_APPROVAL, không gửi trường tùy chọn rỗng', async () => {
    fetchSpy.mockResolvedValueOnce(created());

    const response = await register({
      ...MINIMAL,
      adminFullName: '',
      logoUrl: '',
      initialPassword: '',
    });
    const body = await response.json();

    expect(response.status).toBe(201);
    expect(body.success).toBe(true);
    expect(body.data.status).toBe('PENDING_APPROVAL');
    expect(body).not.toHaveProperty('status');
    expect(fetchSpy.mock.calls[0][0]).toBe(`${BACKEND}/api/v1/public/tenants/register`);
    expect(sentBody()).toEqual(MINIMAL);
  });

  it('UTCID02 [N] Có họ tên quản trị viên: gửi kèm adminFullName', async () => {
    fetchSpy.mockResolvedValueOnce(created());

    expect((await register({ ...MINIMAL, adminFullName: ' Trần Thị Mai ' })).status).toBe(201);
    expect(sentBody()).toEqual({ ...MINIMAL, adminFullName: 'Trần Thị Mai' });
  });

  it('UTCID03 [N] Có đường dẫn logo https: gửi kèm logoUrl', async () => {
    fetchSpy.mockResolvedValueOnce(created());
    const logoUrl = 'https://cdn.example.vn/logo.png';

    expect((await register({ ...MINIMAL, logoUrl })).status).toBe(201);
    expect(sentBody()).toEqual({ ...MINIMAL, logoUrl });
  });

  it('UTCID04 [B] Mật khẩu khởi tạo đúng 8 ký tự: gửi kèm initialPassword', async () => {
    fetchSpy.mockResolvedValueOnce(created());

    expect((await register({ ...MINIMAL, initialPassword: 'Abcd123!' })).status).toBe(201);
    expect(sentBody()).toEqual({ ...MINIMAL, initialPassword: 'Abcd123!' });
  });

  it('UTCID05 [B] Tên 3 ký tự và mã 3 ký tự (biên dưới) được chấp nhận', async () => {
    fetchSpy.mockResolvedValueOnce(created());

    expect((await register({ ...MINIMAL, tenantName: 'PKA', tenantCode: 'pka' })).status).toBe(201);
  });

  it('UTCID06 [B] Tên 150 ký tự và mã 30 ký tự (biên trên) được chấp nhận', async () => {
    fetchSpy.mockResolvedValueOnce(created());

    const response = await register({
      ...MINIMAL,
      tenantName: 'A'.repeat(150),
      tenantCode: 'a'.repeat(30),
    });
    expect(response.status).toBe(201);
  });

  it('UTCID07 [B] Tên cơ sở 151 ký tự bị từ chối', async () => {
    await expectFieldError(
      await register({ ...MINIMAL, tenantName: 'A'.repeat(151) }),
      'tenantName'
    );
  });

  it('UTCID08 [B] Mã cơ sở 2 ký tự bị từ chối', async () => {
    await expectFieldError(await register({ ...MINIMAL, tenantCode: 'pk' }), 'tenantCode');
  });

  it('UTCID09 [A] Mã cơ sở có chữ hoa và gạch dưới "PK_Alpha" bị từ chối', async () => {
    await expectFieldError(await register({ ...MINIMAL, tenantCode: 'PK_Alpha' }), 'tenantCode');
  });

  it('UTCID10 [A] Tên cơ sở chứa thẻ <script> bị từ chối', async () => {
    await expectFieldError(
      await register({ ...MINIMAL, tenantName: '<script>alert(1)</script>' }),
      'tenantName'
    );
  });

  it('UTCID11 [A] Email quản trị sai định dạng "admin@" bị từ chối', async () => {
    await expectFieldError(await register({ ...MINIMAL, adminEmail: 'admin@' }), 'adminEmail');
  });

  it('UTCID12 [B] Số điện thoại 9 chữ số bị từ chối', async () => {
    await expectFieldError(await register({ ...MINIMAL, phoneNumber: '091234567' }), 'phoneNumber');
  });

  it('UTCID13 [A] Đường dẫn logo dạng javascript: bị từ chối', async () => {
    await expectFieldError(
      await register({ ...MINIMAL, logoUrl: 'javascript:alert(1)' }),
      'logoUrl'
    );
  });

  it('UTCID14 [A] Origin khác nguồn trả 403, không gọi backend', async () => {
    const response = await register(MINIMAL, { origin: 'https://evil.example' });

    expect(response.status).toBe(403);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID15 [A] Thân yêu cầu không phải JSON trả 400 SYS_002', async () => {
    const response = await register('tenantCode=pk', { raw: true });

    expect(response.status).toBe(400);
    expect((await response.json()).errorCode).toBe('SYS_002');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID16 [A] Chưa cấu hình địa chỉ backend trả 503', async () => {
    delete process.env.NEXTTURN_BACKEND_URL;

    const response = await register(MINIMAL);

    expect(response.status).toBe(503);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID17 [A] Mất kết nối tới backend trả 503', async () => {
    fetchSpy.mockRejectedValueOnce(new TypeError('fetch failed'));

    const response = await register(MINIMAL);

    expect(response.status).toBe(503);
    expect((await response.json()).message).toContain('Không thể kết nối');
  });

  it('UTCID18 [A] Backend trả nội dung không phải JSON: trả 502', async () => {
    fetchSpy.mockResolvedValueOnce(new Response('<html/>', { status: 200 }));

    expect((await register(MINIMAL)).status).toBe(502);
  });

  it('UTCID19 [A] Trùng mã hoặc email (TENANT_010) trả 409 kèm thông báo đã được đăng ký', async () => {
    fetchSpy.mockResolvedValueOnce(
      json(409, { success: false, errorCode: 'TENANT_010', message: 'Mã định danh ...' })
    );

    const response = await register(MINIMAL);
    const body = await response.json();

    expect(response.status).toBe(409);
    expect(body.errorCode).toBe('TENANT_010');
    expect(body.message).toBe('Mã cơ sở hoặc email quản trị đã được đăng ký.');
  });

  it('UTCID20 [A] Backend lỗi 500 TENANT_011 (Keycloak): giữ mã 500, thông báo tiếng Việt chung', async () => {
    fetchSpy.mockResolvedValueOnce(
      json(500, { success: false, errorCode: 'TENANT_011', message: 'Keycloak sync failed' })
    );

    const response = await register(MINIMAL);
    const body = await response.json();

    expect(response.status).toBe(500);
    expect(body.success).toBe(false);
    expect(body.message).not.toContain('Keycloak');
  });

  it('UTCID21 [A] Backend trả thành công nhưng dữ liệu là mảng: trả 502', async () => {
    fetchSpy.mockResolvedValueOnce(json(200, []));

    expect((await register(MINIMAL)).status).toBe(502);
  });
});
