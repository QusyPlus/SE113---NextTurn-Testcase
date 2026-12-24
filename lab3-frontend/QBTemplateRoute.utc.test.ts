/** @jest-environment node */
/**
 * U85 – BFF cập nhật mẫu thông báo của cơ sở (REQ-NOTI-04).
 * Mã được kiểm thử: src/app/api/tenant/notifications/templates/[templateCode]/route.ts#PUT
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet "FE Quầy - Báo cáo", bảng U85.
 * Cookie phiên giả lập qua jest.mock('next/headers'); backend giả lập qua jest.spyOn(global.fetch):
 * lần gọi 1 = GET danh sách mẫu, lần gọi 2 = PUT mẫu.
 */
import { PUT } from '@/app/api/tenant/notifications/templates/[templateCode]/route';

jest.mock('server-only', () => ({}), { virtual: true });

const BACKEND = 'http://backend.internal:8080';
const ORIGIN = 'https://nextturn.test';
const mockCookieGet = jest.fn();

jest.mock('next/headers', () => ({
  cookies: jest.fn(async () => ({ get: mockCookieGet })),
}));

function givenSession(primaryRole: string | null) {
  const values: Record<string, string> = primaryRole
    ? {
        nt_access_token: 'jwt-ta',
        nt_session_meta: JSON.stringify({
          userId: 'user-1',
          email: 'admin@pk-alpha.vn',
          fullName: 'Nguyễn Văn An',
          roles: [primaryRole],
          primaryRole,
          tenantCode: 'pk-alpha',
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

const template = (templateCode: string, channel: string) => ({
  id: null,
  templateCode,
  templateName: 'Mẫu gốc',
  channel,
  subjectTemplate: null,
  bodyTemplate: 'Nội dung gốc',
  isActive: true,
  customized: false,
  updatedAt: null,
});

const TEMPLATES = [
  template('APT_CONFIRMATION', 'EMAIL'),
  template('APT_REMINDER_24H', 'EMAIL'),
  template('TICKET_CALLED_ALERT', 'PUSH'),
];

const VALID = {
  templateName: 'Nhắc lịch của phòng khám',
  subjectTemplate: 'Nhắc lịch {{service_name}}',
  bodyTemplate: 'Chào {{customer_name}}',
};

function call(templateCode: string, body: unknown = VALID, origin: string | null = ORIGIN) {
  const request = new Request(`${ORIGIN}/api/tenant/notifications/templates/x`, {
    method: 'PUT',
    headers: {
      'content-type': 'application/json',
      ...(origin ? { origin } : {}),
    },
    body: JSON.stringify(body),
  });
  return PUT(request, { params: Promise.resolve({ templateCode }) });
}

describe('U85 - PUT /api/tenant/notifications/templates/[templateCode] (route.ts)', () => {
  const originalEnv = process.env;
  let fetchSpy: jest.SpyInstance;

  function givenBackend(list: () => Response | Promise<Response>, put?: () => Promise<Response>) {
    fetchSpy.mockImplementation(async (_url: string, init: RequestInit) => {
      if (init.method === 'GET') {
        return list();
      }
      if (put) {
        return put();
      }
      const sent = JSON.parse(String(init.body));
      return json(200, {
        success: true,
        data: {
          ...template(String(_url).split('/').pop() ?? '', sent.channel),
          ...sent,
          customized: true,
        },
      });
    });
  }
  const okList = () => json(200, { success: true, data: TEMPLATES });
  const putCalls = () => fetchSpy.mock.calls.filter(([, init]) => init.method === 'PUT');
  const putBody = () => JSON.parse(String(putCalls()[0][1].body));

  beforeEach(() => {
    process.env = { ...originalEnv, NEXTTURN_BACKEND_URL: BACKEND };
    givenSession('TENANT_ADMIN');
    fetchSpy = jest.spyOn(global, 'fetch');
    givenBackend(okList);
  });

  afterEach(() => {
    process.env = originalEnv;
    mockCookieGet.mockReset();
    jest.restoreAllMocks();
  });

  it('UTCID01 [N] Lưu mẫu email hợp lệ: gửi tên, tiêu đề, nội dung và trả mẫu đã tùy chỉnh', async () => {
    const response = await call('APT_REMINDER_24H');

    expect(response.status).toBe(200);
    expect(response.headers.get('cache-control')).toBe('no-store');
    expect((await response.json()).data).toMatchObject({
      ...VALID,
      customized: true,
    });
    const [url, init] = putCalls()[0];
    expect(url).toBe(`${BACKEND}/api/v1/notifications/templates/APT_REMINDER_24H`);
    expect(init.headers).toMatchObject({
      Authorization: 'Bearer jwt-ta',
      'X-Tenant-Code': 'pk-alpha',
    });
    expect(putBody()).toMatchObject({ ...VALID, channel: 'EMAIL' });
  });

  it('UTCID02 [N] Mẫu PUSH không có tiêu đề: tiêu đề gửi lên bị bỏ (null)', async () => {
    const response = await call('TICKET_CALLED_ALERT');

    expect(response.status).toBe(200);
    expect(putBody()).toMatchObject({ channel: 'PUSH', subjectTemplate: null });
  });

  it('UTCID03 [A] Trình duyệt cố đổi kênh gửi: vẫn giữ kênh hiện tại của mẫu', async () => {
    await call('APT_REMINDER_24H', { ...VALID, channel: 'SMS' });

    expect(putBody().channel).toBe('EMAIL');
  });

  it('UTCID04 [B] Tên mẫu đúng 150 ký tự → lưu được', async () => {
    const response = await call('APT_REMINDER_24H', {
      ...VALID,
      templateName: 'T'.repeat(150),
    });

    expect(response.status).toBe(200);
    expect(putBody().templateName).toHaveLength(150);
  });

  it('UTCID05 [B] Tên mẫu 151 ký tự → 400, không gọi backend', async () => {
    const response = await call('APT_REMINDER_24H', {
      ...VALID,
      templateName: 'T'.repeat(151),
    });

    expect(response.status).toBe(400);
    expect((await response.json()).data.templateName).toContain('150 ký tự');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID06 [B] Tiêu đề 256 ký tự → 400', async () => {
    const response = await call('APT_REMINDER_24H', {
      ...VALID,
      subjectTemplate: 'S'.repeat(256),
    });

    expect(response.status).toBe(400);
    expect((await response.json()).data.subjectTemplate).toContain('255 ký tự');
  });

  it('UTCID07 [A] Nội dung chỉ có khoảng trắng → 400', async () => {
    const response = await call('APT_REMINDER_24H', {
      ...VALID,
      bodyTemplate: ' \n ',
    });

    expect(response.status).toBe(400);
    expect((await response.json()).data.bodyTemplate).toBe('Nội dung không được để trống.');
  });

  it('UTCID08 [B] Tiêu đề rỗng ở mẫu email → gửi null', async () => {
    const response = await call('APT_REMINDER_24H', {
      ...VALID,
      subjectTemplate: '  ',
    });

    expect(response.status).toBe(200);
    expect(putBody().subjectTemplate).toBeNull();
  });

  it('UTCID09 [A] Thiếu header Origin → 403, không gọi backend', async () => {
    const response = await call('APT_REMINDER_24H', VALID, null);

    expect(response.status).toBe(403);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID10 [A] Chưa đăng nhập → 401', async () => {
    givenSession(null);
    const response = await call('APT_REMINDER_24H');

    expect(response.status).toBe(401);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID11 [A] Nhân viên quầy → 403', async () => {
    givenSession('COUNTER_STAFF');
    const response = await call('APT_REMINDER_24H');

    expect(response.status).toBe(403);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID12 [A] Mã mẫu ngoài danh mục (KHUYEN_MAI) → 400, không gọi backend', async () => {
    const response = await call('KHUYEN_MAI');

    expect(response.status).toBe(400);
    expect((await response.json()).message).toBe('Mã mẫu thông báo không hợp lệ.');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID13 [N] Tùy biến mẫu "Xác nhận đặt lịch" → lưu được như các mẫu khác', async () => {
    // REQ-NOTI-04 liệt kê "Xác nhận đặt lịch" trong các mẫu quản trị viên được tùy biến.
    const response = await call('APT_CONFIRMATION');

    expect(response.status).toBe(200);
    expect(putCalls()).toHaveLength(1);
  });

  it('UTCID14 [A] Không tải được danh sách mẫu (503) → báo lỗi, không ghi đè', async () => {
    givenBackend(() => json(503, { success: false, errorCode: 'SYS_001', message: 'down' }));
    const response = await call('APT_REMINDER_24H');

    expect(response.status).toBeGreaterThanOrEqual(500);
    expect((await response.json()).message).not.toContain('down');
    expect(putCalls()).toHaveLength(0);
  });

  it('UTCID15 [A] Danh sách mẫu sai cấu trúc → 502 SYS_005, không ghi đè', async () => {
    givenBackend(() =>
      json(200, {
        success: true,
        data: [{ templateCode: 'APT_REMINDER_24H' }],
      })
    );
    const response = await call('APT_REMINDER_24H');

    expect(response.status).toBe(502);
    expect((await response.json()).errorCode).toBe('SYS_005');
    expect(putCalls()).toHaveLength(0);
  });

  it('UTCID16 [A] Cơ sở không có mẫu cần sửa → 404 NOTIF_005', async () => {
    const response = await call('FEEDBACK_SURVEY');

    expect(response.status).toBe(404);
    expect((await response.json()).errorCode).toBe('NOTIF_005');
    expect(putCalls()).toHaveLength(0);
  });

  it('UTCID17 [A] Backend từ chối nội dung (NOTIF_006) → 400, thông báo tiếng Việt', async () => {
    givenBackend(okList, async () =>
      json(400, {
        success: false,
        errorCode: 'NOTIF_006',
        message: 'invalid template',
      })
    );
    const response = await call('APT_REMINDER_24H');

    expect(response.status).toBe(400);
    expect((await response.json()).message).toContain('Thông tin mẫu thông báo không hợp lệ');
  });

  it('UTCID18 [A] Backend lưu xong nhưng trả dữ liệu hỏng → 502 SYS_005', async () => {
    givenBackend(okList, async () => json(200, { success: true, data: {} }));
    const response = await call('APT_REMINDER_24H');

    expect(response.status).toBe(502);
    expect((await response.json()).errorCode).toBe('SYS_005');
  });

  it('UTCID19 [A] Mất kết nối khi lưu → 502 SYS_001', async () => {
    givenBackend(okList, async () => {
      throw new TypeError('fetch failed');
    });
    const response = await call('APT_REMINDER_24H');

    expect(response.status).toBe(502);
    expect((await response.json()).errorCode).toBe('SYS_001');
  });
});
