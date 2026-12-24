/** @jest-environment node */
/**
 * U81 – BFF tạo ca làm việc và diễn giải lỗi lịch (REQ-CAL-01).
 * Mã được kiểm thử: src/app/api/tenant/calendar/shifts/route.ts#POST, kèm createShiftSchema và
 * CALENDAR_DOMAIN_ERROR_MESSAGES (src/features/tenant-admin/schedule/schedule.schema.ts).
 * Repo NextTurn frontend, branch main, commit 1c7035c.
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet FE Quản trị, bảng U81.
 * Mã lỗi và câu thông báo backend chép nguyên văn từ CalendarErrorCode.java và
 * TenantCalendarValidatorImpl.java (repo backend, commit c62c6f7).
 */
import { POST } from '@/app/api/tenant/calendar/shifts/route';

const BACKEND = 'http://backend.internal:8080';
const ORIGIN = 'http://localhost:3000';
const VALID = {
  staffId: 'sp-1',
  serviceId: 'svc-1',
  workDate: '2026-12-28',
  shiftStart: '08:00',
  shiftEnd: '12:00',
  repeatUntil: '',
  repeatDays: [],
};
const BASE_SENT = {
  staffId: 'sp-1',
  serviceId: 'svc-1',
  workDate: '2026-12-28',
  shiftStart: '08:00:00',
  shiftEnd: '12:00:00',
};

const mockCookieGet = jest.fn();

jest.mock('next/headers', () => ({
  cookies: jest.fn(async () => ({ get: mockCookieGet })),
}));

function givenSession(signedIn: boolean) {
  const values: Record<string, string> = signedIn
    ? {
        nt_access_token: 'jwt-access',
        nt_session_meta: JSON.stringify({
          userId: 'user-1',
          email: 'admin@pk-alpha.vn',
          fullName: 'Nguyễn Văn An',
          primaryRole: 'TENANT_ADMIN',
          roles: ['TENANT_ADMIN'],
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

function createShift(body: unknown, origin: string | null = ORIGIN): Promise<Response> {
  return POST(
    new Request(`${ORIGIN}/api/tenant/calendar/shifts`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...(origin ? { origin } : {}) },
      body: JSON.stringify(body),
    })
  );
}

describe('U81 - POST /api/tenant/calendar/shifts (route.ts)', () => {
  const originalEnv = process.env;
  let fetchSpy: jest.SpyInstance;

  beforeEach(() => {
    process.env = { ...originalEnv, NEXTTURN_BACKEND_URL: BACKEND };
    givenSession(true);
    fetchSpy = jest
      .spyOn(global, 'fetch')
      .mockImplementation(async () => json(201, { success: true, data: [{ id: 'shift-1' }] }));
  });

  afterEach(() => {
    mockCookieGet.mockReset();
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

  async function messageForBackendError(status: number, errorCode: string, message: string) {
    fetchSpy.mockResolvedValueOnce(json(status, { success: false, errorCode, message }));
    const response = await createShift(VALID);
    const body = await response.json();
    expect(response.status).toBe(status);
    expect(body.errorCode).toBe(errorCode);
    return body.message as string;
  }

  it('UTCID01 [N] Ca đơn hợp lệ: trả 201, giờ gửi backend dạng HH:mm:ss, không kèm thông tin lặp', async () => {
    const response = await createShift(VALID);

    expect(response.status).toBe(201);
    expect(fetchSpy.mock.calls[0][0]).toBe(`${BACKEND}/api/v1/calendar/shifts`);
    expect(sentBody()).toEqual(BASE_SENT);
  });

  it('UTCID02 [B] Lặp mọi ngày đúng 90 ngày: gửi repeatUntil, không gửi repeatDays rỗng', async () => {
    const response = await createShift({ ...VALID, repeatUntil: '2027-03-27' });

    expect(response.status).toBe(201);
    expect(sentBody()).toEqual({ ...BASE_SENT, repeatUntil: '2027-03-27' });
  });

  it('UTCID03 [N] Lặp thứ Hai và thứ Tư: gửi repeatUntil và repeatDays', async () => {
    const repeat = { repeatUntil: '2027-01-10', repeatDays: ['MONDAY', 'WEDNESDAY'] };
    const response = await createShift({ ...VALID, ...repeat });

    expect(response.status).toBe(201);
    expect(sentBody()).toEqual({ ...BASE_SENT, ...repeat });
  });

  it('UTCID04 [A] Chưa đăng nhập trả 401', async () => {
    givenSession(false);
    expect((await createShift(VALID)).status).toBe(401);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID05 [A] Origin khác nguồn trả 403', async () => {
    expect((await createShift(VALID, 'https://evil.example')).status).toBe(403);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID06 [A] Chưa chọn nhân sự bị từ chối', async () => {
    await expectFieldError(await createShift({ ...VALID, staffId: ' ' }), 'staffId');
  });

  it('UTCID07 [B] Giờ bắt đầu bằng giờ kết thúc bị từ chối', async () => {
    await expectFieldError(await createShift({ ...VALID, shiftEnd: '08:00' }), 'shiftEnd');
  });

  it('UTCID08 [A] Bỏ trống giờ bắt đầu bị từ chối', async () => {
    await expectFieldError(await createShift({ ...VALID, shiftStart: '' }), 'shiftStart');
  });

  it('UTCID09 [B] Khoảng lặp 91 ngày bị từ chối', async () => {
    await expectFieldError(
      await createShift({ ...VALID, repeatUntil: '2027-03-28' }),
      'repeatUntil'
    );
  });

  it('UTCID10 [A] Không ngày nào khớp thứ đã chọn: trả 400, không gọi backend', async () => {
    const response = await createShift({
      ...VALID,
      repeatUntil: '2026-12-29',
      repeatDays: ['SATURDAY'],
    });

    expect(response.status).toBe(400);
    expect((await response.json()).message).toContain('từ 1 đến 90 ca');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID11 [A] Trùng ca (CAL_010): thông báo nêu giờ ca đã có 10:00–14:00', async () => {
    const message = await messageForBackendError(
      409,
      'CAL_010',
      'Nhân viên đã được phân công ca trực khác từ 10:00 đến 14:00 trong ngày này. Vui lòng kiểm tra lại.'
    );
    expect(message).toContain('10:00');
    expect(message).toContain('14:00');
  });

  it('UTCID12 [A] Ca 20 phút ngắn hơn T_standard 30 phút (CAL_009): thông báo nêu tối thiểu 30 phút', async () => {
    const message = await messageForBackendError(
      400,
      'CAL_009',
      'Tổng thời lượng của ca (20 phút) tối thiểu phải lớn hơn hoặc bằng thời lượng phục vụ chuẩn (30 phút) của dịch vụ mà nhân viên đó đảm nhiệm.'
    );
    expect(message).toContain('tối thiểu 30 phút');
  });

  it('UTCID13 [A] Nhân sự ngừng hoạt động (CAL_002): thông báo nêu nhân sự không hoạt động', async () => {
    const message = await messageForBackendError(
      400,
      'CAL_002',
      'Nhân viên không ở trạng thái hoạt động.'
    );
    expect(message).toMatch(/ngừng hoạt động|không ở trạng thái hoạt động/);
  });

  it('UTCID14 [A] Dịch vụ không thuộc phân công (CAL_005): thông báo nêu chưa được phân công', async () => {
    const message = await messageForBackendError(
      400,
      'CAL_005',
      'Nhân viên không được phân công phụ trách dịch vụ này.'
    );
    expect(message).toContain('phân công');
  });

  it('UTCID15 [A] Mất kết nối tới backend trả 502 kèm thông báo thử lại', async () => {
    fetchSpy.mockRejectedValueOnce(new TypeError('fetch failed'));

    const response = await createShift(VALID);

    expect(response.status).toBe(502);
    expect((await response.json()).message).toContain('Không thể kết nối');
  });
});
