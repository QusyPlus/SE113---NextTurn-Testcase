/** @jest-environment node */
/**
 * U79 – BFF khởi tạo dịch vụ mới (REQ-SVC-01).
 * Mã được kiểm thử: src/app/api/tenant/services/route.ts#POST, kèm createServiceSchema
 * (src/features/tenant-admin/services/service-catalog.schema.ts).
 * Repo NextTurn frontend, branch main, commit 1c7035c.
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet FE Quản trị, bảng U79.
 */
import { POST } from '@/app/api/tenant/services/route';

const BACKEND = 'http://backend.internal:8080';
const ORIGIN = 'http://localhost:3000';
const VALID = { serviceName: 'Khám tổng quát', standardDuration: 30, price: 200000 };

const mockCookieGet = jest.fn();

jest.mock('next/headers', () => ({
  cookies: jest.fn(async () => ({ get: mockCookieGet })),
}));

function givenSession(primaryRole: 'TENANT_ADMIN' | 'COUNTER_STAFF' | null) {
  const values: Record<string, string> = primaryRole
    ? {
        nt_access_token: 'jwt-access',
        nt_session_meta: JSON.stringify({
          userId: 'user-1',
          email: 'admin@pk-alpha.vn',
          fullName: 'Nguyễn Văn An',
          primaryRole,
          roles: [primaryRole],
          tenantCode: 'pk-alpha',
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

function createService(body: unknown, origin: string | null = ORIGIN): Promise<Response> {
  return POST(
    new Request(`${ORIGIN}/api/tenant/services`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...(origin ? { origin } : {}) },
      body: JSON.stringify(body),
    })
  );
}

describe('U79 - POST /api/tenant/services (route.ts)', () => {
  const originalEnv = process.env;
  let fetchSpy: jest.SpyInstance;

  beforeEach(() => {
    process.env = { ...originalEnv, NEXTTURN_BACKEND_URL: BACKEND };
    givenSession('TENANT_ADMIN');
    // Backend giả lập: lưu thành công và trả lại đúng dữ liệu nhận được.
    fetchSpy = jest.spyOn(global, 'fetch').mockImplementation(async (...[, init]) =>
      json(201, {
        success: true,
        data: {
          id: 'svc-9',
          serviceCode: 'SVC-0009',
          status: 'ACTIVE',
          ...JSON.parse(String(init?.body)),
        },
      })
    );
  });

  afterEach(() => {
    mockCookieGet.mockReset();
    process.env = originalEnv;
    jest.restoreAllMocks();
  });

  async function expectFieldError(response: Response, field: string) {
    expect(response.status).toBe(400);
    const body = await response.json();
    expect(body.errorCode).toBe('SYS_002');
    expect(Object.keys(body.data)).toEqual([field]);
    expect(fetchSpy).not.toHaveBeenCalled();
  }

  it('UTCID01 [N] Dịch vụ hợp lệ: trả 201 ACTIVE, mã cơ sở lấy từ phiên đăng nhập', async () => {
    const response = await createService({ ...VALID, serviceName: '  Khám tổng quát  ' });
    const body = await response.json();

    expect(response.status).toBe(201);
    expect(body.data).toMatchObject({ serviceCode: 'SVC-0009', status: 'ACTIVE', ...VALID });
    const [url, init] = fetchSpy.mock.calls[0];
    expect(url).toBe(`${BACKEND}/api/v1/services`);
    expect(init.headers['X-Tenant-Code']).toBe('pk-alpha');
    expect(JSON.parse(init.body)).toEqual(VALID);
  });

  it('UTCID02 [B] Tên 3 ký tự, thời lượng 1 phút, đơn giá 0 (biên dưới) được chấp nhận', async () => {
    const response = await createService({ serviceName: 'Tim', standardDuration: 1, price: 0 });
    expect(response.status).toBe(201);
  });

  it('UTCID03 [B] Tên dịch vụ 2 ký tự bị từ chối', async () => {
    await expectFieldError(await createService({ ...VALID, serviceName: 'Ti' }), 'serviceName');
  });

  it('UTCID04 [B] Tên dịch vụ 255 ký tự (biên trên theo SRS) được chấp nhận', async () => {
    const response = await createService({ ...VALID, serviceName: 'A'.repeat(255) });
    expect({ status: response.status, body: await response.json() }).toMatchObject({
      status: 201,
    });
  });

  it('UTCID05 [B] Tên dịch vụ 256 ký tự bị từ chối', async () => {
    await expectFieldError(
      await createService({ ...VALID, serviceName: 'A'.repeat(256) }),
      'serviceName'
    );
  });

  it('UTCID06 [A] Tên dịch vụ chứa thẻ <script> bị từ chối', async () => {
    await expectFieldError(
      await createService({ ...VALID, serviceName: '<script>alert(1)</script>' }),
      'serviceName'
    );
  });

  it('UTCID07 [B] Thời lượng chuẩn bằng 0 bị từ chối', async () => {
    await expectFieldError(
      await createService({ ...VALID, standardDuration: 0 }),
      'standardDuration'
    );
  });

  it('UTCID08 [A] Thời lượng chuẩn 1,5 phút (không nguyên) bị từ chối', async () => {
    await expectFieldError(
      await createService({ ...VALID, standardDuration: 1.5 }),
      'standardDuration'
    );
  });

  it('UTCID09 [A] Thiếu thời lượng chuẩn bị từ chối', async () => {
    await expectFieldError(
      await createService({ serviceName: VALID.serviceName, price: VALID.price }),
      'standardDuration'
    );
  });

  it('UTCID10 [B] Đơn giá -1 bị từ chối', async () => {
    await expectFieldError(await createService({ ...VALID, price: -1 }), 'price');
  });

  it('UTCID11 [A] Đơn giá 1000,5 đồng (không nguyên) bị từ chối', async () => {
    await expectFieldError(await createService({ ...VALID, price: 1000.5 }), 'price');
  });

  it('UTCID12 [A] Chưa đăng nhập trả 401 SYS_008', async () => {
    givenSession(null);
    const response = await createService(VALID);
    expect(response.status).toBe(401);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID13 [A] Nhân viên quầy bị từ chối 403 SYS_009', async () => {
    givenSession('COUNTER_STAFF');
    const response = await createService(VALID);
    expect(response.status).toBe(403);
    expect((await response.json()).errorCode).toBe('SYS_009');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID14 [A] Thiếu header Origin (CSRF) bị từ chối 403', async () => {
    const response = await createService(VALID, null);
    expect(response.status).toBe(403);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID15 [A] Trùng tên dịch vụ (SVC_001) trả 409 kèm hướng dẫn nhập tên khác', async () => {
    fetchSpy.mockResolvedValueOnce(
      json(409, { success: false, errorCode: 'SVC_001', message: 'Tên dịch vụ đã tồn tại ...' })
    );

    const response = await createService(VALID);
    const body = await response.json();

    expect(response.status).toBe(409);
    expect(body.errorCode).toBe('SVC_001');
    expect(body.message).toMatch(/Tên dịch vụ đã tồn tại.*tên khác/);
  });

  it('UTCID16 [A] Mất kết nối tới backend trả 502 kèm thông báo thử lại', async () => {
    fetchSpy.mockRejectedValueOnce(new TypeError('fetch failed'));

    const response = await createService(VALID);

    expect(response.status).toBe(502);
    expect((await response.json()).message).toContain('Không thể kết nối');
  });

  it('UTCID17 [A] Backend trả bản ghi thiếu id/serviceCode: trả 502, không báo thành công', async () => {
    fetchSpy.mockResolvedValueOnce(json(201, { success: true, data: VALID }));

    const response = await createService(VALID);

    expect(response.status).toBe(502);
    expect((await response.json()).success).toBe(false);
  });
});
