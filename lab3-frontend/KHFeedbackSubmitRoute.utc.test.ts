/** @jest-environment node */
/**
 * U75 – BFF gửi đánh giá dịch vụ (REQ-FEEDBACK-02).
 * Mã được kiểm thử: src/app/api/public/[tenantSlug]/feedback/[token]/route.ts#POST
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet FE Khách hàng, bảng U75.
 * Backend được giả lập bằng jest.spyOn(global.fetch).
 */
import { POST } from '@/app/api/public/[tenantSlug]/feedback/[token]/route';
import { resetDefaultRateLimitStore } from '@/lib/bff/rate-limit';

const BACKEND = 'http://backend.internal:8080';
const ORIGIN = 'http://localhost:3000';
const TOKEN = 'fb_Token-123';

function submit(
  body: unknown,
  {
    tenant = 'pk-alpha',
    token = TOKEN,
    origin = ORIGIN,
  }: { tenant?: string; token?: string; origin?: string } = {}
) {
  const request = new Request(`${ORIGIN}/api/public/pk-alpha/feedback/x`, {
    method: 'POST',
    headers: { origin, 'content-type': 'application/json', 'x-forwarded-for': '10.2.2.2' },
    body: typeof body === 'string' ? body : JSON.stringify(body),
  });
  return POST(request, { params: Promise.resolve({ tenantSlug: tenant, token }) });
}

function json(status: number, payload: unknown): Response {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { 'content-type': 'application/json' },
  });
}

describe('U75 - POST /api/public/[tenantSlug]/feedback/[token] (route.ts)', () => {
  const originalEnv = process.env;
  let fetchSpy: jest.SpyInstance;

  beforeEach(() => {
    process.env = { ...originalEnv, NEXTTURN_BACKEND_URL: BACKEND };
    resetDefaultRateLimitStore();
    fetchSpy = jest
      .spyOn(global, 'fetch')
      .mockImplementation(async () => json(201, { success: true, data: { id: 'fb-1' } }));
  });

  afterEach(() => {
    process.env = originalEnv;
    jest.restoreAllMocks();
  });

  it('UTCID01 [N] Gửi 5 sao kèm tiêu chí và nhận xét: chuyển tiếp nguyên vẹn, trả 201', async () => {
    const payload = {
      ratingScore: 5,
      criteriaRatings: { 'Thái độ phục vụ': 5 },
      comment: 'Phục vụ tốt',
    };
    const response = await submit(payload);
    expect(response.status).toBe(201);
    expect(response.headers.get('cache-control')).toBe('no-store');
    expect(response.headers.get('referrer-policy')).toBe('no-referrer');
    const [url, init] = fetchSpy.mock.calls[0];
    expect(url).toBe(`${BACKEND}/api/v1/public/feedback/${TOKEN}`);
    expect(init.headers['X-Tenant-Code']).toBe('pk-alpha');
    expect(JSON.parse(init.body)).toEqual(payload);
  });

  it('UTCID02 [B] Số sao biên dưới 1 được chấp nhận', async () => {
    expect((await submit({ ratingScore: 1 })).status).toBe(201);
  });

  it('UTCID03 [B] Số sao 0 (dưới biên) trả 400, không gọi backend', async () => {
    expect((await submit({ ratingScore: 0 })).status).toBe(400);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID04 [B] Số sao 6 (trên biên) trả 400, không gọi backend', async () => {
    expect((await submit({ ratingScore: 6 })).status).toBe(400);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID05 [A] Số sao 4.5 không nguyên trả 400 (chặn trước lỗi DF-FB-02 của backend)', async () => {
    expect((await submit({ ratingScore: 4.5 })).status).toBe(400);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID06 [A] Thiếu số sao trả 400 SYS_002', async () => {
    const response = await submit({ comment: 'Chỉ có nhận xét' });
    expect(response.status).toBe(400);
    expect((await response.json()).errorCode).toBe('SYS_002');
  });

  it('UTCID07 [B] Nhận xét đúng 500 ký tự được chấp nhận', async () => {
    expect((await submit({ ratingScore: 4, comment: 'a'.repeat(500) })).status).toBe(201);
  });

  it('UTCID08 [B] Nhận xét 501 ký tự trả 400, không gọi backend', async () => {
    expect((await submit({ ratingScore: 4, comment: 'a'.repeat(501) })).status).toBe(400);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID09 [A] Yêu cầu từ trang web khác (Origin lạ) bị từ chối 403', async () => {
    const response = await submit({ ratingScore: 5 }, { origin: 'https://evil.example' });
    expect(response.status).toBe(403);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID10 [A] Mã cơ sở sai định dạng trả 400', async () => {
    const response = await submit({ ratingScore: 5 }, { tenant: 'PK_Alpha' });
    expect(response.status).toBe(400);
    expect((await response.json()).message).toBe('Mã cơ sở không hợp lệ.');
  });

  it('UTCID11 [A] Mã đánh giá chứa "../admin" bị chặn 400, không gọi backend', async () => {
    const response = await submit({ ratingScore: 5 }, { token: '../admin' });
    expect(response.status).toBe(400);
    expect((await response.json()).message).toBe('Liên kết đánh giá không hợp lệ.');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID12 [B] Lần gửi thứ 20 trong một phút được xử lý, lần thứ 21 trả 429', async () => {
    const statuses: number[] = [];
    for (let count = 0; count < 21; count += 1) {
      statuses.push((await submit({ ratingScore: 5 })).status);
    }
    expect(statuses[19]).toBe(201);
    expect(statuses[20]).toBe(429);
  });

  it('UTCID13 [A] Thân yêu cầu không phải JSON trả 400', async () => {
    expect((await submit('khong-phai-json')).status).toBe(400);
  });

  it('UTCID14 [A] Thiếu cấu hình máy chủ trả 503', async () => {
    delete process.env.NEXTTURN_BACKEND_URL;
    expect((await submit({ ratingScore: 5 })).status).toBe(503);
  });

  it('UTCID15 [A] Không kết nối được backend trả 503', async () => {
    fetchSpy.mockRejectedValueOnce(new TypeError('fetch failed'));
    expect((await submit({ ratingScore: 5 })).status).toBe(503);
  });

  it('UTCID16 [A] Backend trả HTML 500 → 502', async () => {
    fetchSpy.mockResolvedValueOnce(new Response('<html/>', { status: 500 }));
    expect((await submit({ ratingScore: 5 })).status).toBe(502);
  });

  it('UTCID17 [N] Lượt phục vụ đã được đánh giá (409 FEEDBACK_003) báo chỉ nhận một đánh giá', async () => {
    fetchSpy.mockResolvedValueOnce(
      json(409, { success: false, errorCode: 'FEEDBACK_003', message: 'Already submitted' })
    );
    const response = await submit({ ratingScore: 5 });
    const body = await response.json();
    expect(response.status).toBe(409);
    expect(body.errorCode).toBe('FEEDBACK_003');
    expect(body.message).toContain('chỉ nhận một đánh giá');
  });

  it('UTCID18 [N] Đường dẫn quá 24 giờ (410 FEEDBACK_002) báo hết hiệu lực', async () => {
    fetchSpy.mockResolvedValueOnce(
      json(410, { success: false, errorCode: 'FEEDBACK_002', message: 'Expired' })
    );
    const response = await submit({ ratingScore: 5 });
    expect(response.status).toBe(410);
    expect((await response.json()).message).toContain('24 giờ');
  });
});
