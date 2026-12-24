/** @jest-environment node */
/**
 * U73 – BFF check-in lịch hẹn qua QR điểm tiếp đón (REQ-CHECK-IN-01).
 * Mã được kiểm thử: src/app/api/public/[tenantSlug]/check-in/appointment/route.ts#POST
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet FE Khách hàng, bảng U73.
 * Phản hồi lỗi của backend được dựng đúng dạng thật: BaseResponse.error(status, message, errorCode), không có data
 * (backend c62c6f7, TenantTicketValidatorImpl + GlobalExceptionHandler).
 */
import { POST } from '@/app/api/public/[tenantSlug]/check-in/appointment/route';

const BACKEND = 'http://backend.internal:8080';
const ORIGIN = 'http://localhost:3000';
const VALID_BODY = { appointmentId: 'APT-20261224-0001', receptionQrToken: 'rp-token' };
const TICKET = {
  ticketCode: 'A-001',
  status: 'WAITING',
  serviceName: 'Khám tổng quát',
  receptionPointId: 'rp-1',
  receptionPointName: 'Quầy tiếp đón sảnh chính',
  peopleAheadCount: 2,
  customerName: 'Nguyễn Thị Hồng',
  customerPhone: '0912345678',
  providerName: 'Bác sĩ Lan',
};

function checkIn(
  body: unknown = VALID_BODY,
  { tenant = 'pk-alpha', origin = ORIGIN }: { tenant?: string; origin?: string } = {}
) {
  const request = new Request(`${ORIGIN}/api/public/pk-alpha/check-in/appointment`, {
    method: 'POST',
    headers: { origin, 'content-type': 'application/json' },
    body: typeof body === 'string' ? body : JSON.stringify(body),
  });
  return POST(request, { params: Promise.resolve({ tenantSlug: tenant }) });
}

function json(status: number, payload: unknown): Response {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { 'content-type': 'application/json' },
  });
}

const backendError = (errorCode: string, message: string, status = 400) =>
  json(status, { status, success: false, errorCode, message });

describe('U73 - POST /api/public/[tenantSlug]/check-in/appointment (route.ts)', () => {
  const originalEnv = process.env;
  let fetchSpy: jest.SpyInstance;

  beforeEach(() => {
    process.env = { ...originalEnv, NEXTTURN_BACKEND_URL: BACKEND };
    fetchSpy = jest
      .spyOn(global, 'fetch')
      .mockImplementation(async () => json(200, { success: true, data: TICKET }));
    jest.spyOn(console, 'warn').mockImplementation(() => undefined);
  });

  afterEach(() => {
    process.env = originalEnv;
    jest.restoreAllMocks();
  });

  it('UTCID01 [N] Check-in bằng mã lịch hẹn trả vé A-001, không kèm thông tin cá nhân', async () => {
    const response = await checkIn();
    const text = await response.text();

    expect(response.status).toBe(200);
    expect(JSON.parse(text).data).toMatchObject({ ticketCode: 'A-001', status: 'WAITING' });
    expect(text).not.toMatch(/Nguyễn Thị Hồng|0912345678|Bác sĩ Lan/);
    const [url, init] = fetchSpy.mock.calls[0];
    expect(url).toBe(`${BACKEND}/api/v1/public/check-in/appointment`);
    expect(init.headers['X-Tenant-Code']).toBe('pk-alpha');
    expect(JSON.parse(init.body)).toEqual(VALID_BODY);
  });

  it('UTCID02 [N] Check-in bằng mã QR lịch hẹn chỉ gửi qrToken lên backend', async () => {
    const response = await checkIn({ qrToken: 'qr.lich.hen', receptionQrToken: 'rp-token' });
    expect(response.status).toBe(200);
    expect(JSON.parse(fetchSpy.mock.calls[0][1].body)).toEqual({
      qrToken: 'qr.lich.hen',
      receptionQrToken: 'rp-token',
    });
  });

  it('UTCID03 [A] Yêu cầu từ trang web khác (Origin lạ) bị từ chối 403', async () => {
    expect((await checkIn(VALID_BODY, { origin: 'https://evil.example' })).status).toBe(403);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID04 [A] Mã cơ sở "PK_Alpha" sai định dạng trả 400', async () => {
    const response = await checkIn(VALID_BODY, { tenant: 'PK_Alpha' });
    expect(response.status).toBe(400);
    expect((await response.json()).message).toBe('Mã cơ sở không hợp lệ.');
  });

  it('UTCID05 [A] Thân yêu cầu không phải JSON trả 400', async () => {
    const response = await checkIn('khong-phai-json');
    expect(response.status).toBe(400);
    expect((await response.json()).message).toBe('Dữ liệu gửi lên không hợp lệ.');
  });

  it('UTCID06 [A] appointmentId kiểu số trả 400 SYS_002', async () => {
    const response = await checkIn({ appointmentId: 123, receptionQrToken: 'rp-token' });
    expect(response.status).toBe(400);
    expect((await response.json()).errorCode).toBe('SYS_002');
  });

  it('UTCID07 [A] Mã QR điểm tiếp đón chỉ có khoảng trắng trả 400 CHECKIN_004, không gọi backend', async () => {
    const response = await checkIn({ ...VALID_BODY, receptionQrToken: '   ' });
    expect(response.status).toBe(400);
    expect((await response.json()).errorCode).toBe('CHECKIN_004');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID08 [A] Mã lịch hẹn chỉ có khoảng trắng trả 400 "Vui lòng nhập mã lịch hẹn."', async () => {
    const response = await checkIn({ appointmentId: '   ', receptionQrToken: 'rp-token' });
    expect(response.status).toBe(400);
    expect((await response.json()).data.appointmentId).toBe('Vui lòng nhập mã lịch hẹn.');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('UTCID09 [A] Thiếu cấu hình máy chủ trả 503', async () => {
    delete process.env.NEXTTURN_BACKEND_URL;
    expect((await checkIn()).status).toBe(503);
  });

  it('UTCID10 [A] Không kết nối được backend trả 503', async () => {
    fetchSpy.mockRejectedValueOnce(new TypeError('fetch failed'));
    const response = await checkIn();
    expect(response.status).toBe(503);
    expect((await response.json()).message).toContain('Không thể kết nối đến hệ thống check-in');
  });

  it('UTCID11 [A] Backend trả HTML 500 → 502', async () => {
    fetchSpy.mockResolvedValueOnce(new Response('<html/>', { status: 500 }));
    expect((await checkIn()).status).toBe(502);
  });

  it('UTCID12 [N] Mã QR động hết hạn (CHECKIN_005) hướng dẫn quét lại mã mới', async () => {
    fetchSpy.mockResolvedValueOnce(backendError('CHECKIN_005', 'Reception QR expired'));
    const body = await (await checkIn()).json();
    expect(body.errorCode).toBe('CHECKIN_005');
    expect(body.message).toContain('Vui lòng quét lại mã mới nhất');
  });

  it('UTCID13 [N] Đến quá sớm (TICKET_012): phản hồi phải cho biết giờ hẹn 08:00 và giờ được check-in 07:45', async () => {
    fetchSpy.mockResolvedValueOnce(
      backendError(
        'TICKET_012',
        'Bạn đến quá sớm so với giờ hẹn (08:00). Vui lòng quét mã lại trong khoảng thời gian từ 07:45 để được xếp hàng.'
      )
    );
    const response = await checkIn();
    const text = await response.text();
    expect(response.status).toBe(400);
    expect(JSON.parse(text).errorCode).toBe('TICKET_012');
    // REQ-CHECK-IN-01: thông báo phải có [Giờ hẹn] và [Giờ hẹn - 15 phút].
    expect(text).toContain('08:00');
    expect(text).toContain('07:45');
  });

  it('UTCID14 [N] Đến quá muộn (TICKET_013) hướng dẫn lấy số vãng lai', async () => {
    fetchSpy.mockResolvedValueOnce(
      backendError(
        'TICKET_013',
        'Lịch hẹn của bạn đã quá hạn tiếp nhận. Vui lòng đăng ký lượt mới theo diện khách vãng lai tại màn hình tiếp đón.'
      )
    );
    const body = await (await checkIn()).json();
    expect(body.errorCode).toBe('TICKET_013');
    expect(body.message).toContain('vãng lai');
  });

  it('UTCID15 [A] Điểm tiếp đón tạm ngưng (CHECKIN_003) trả thông báo tạm ngưng', async () => {
    fetchSpy.mockResolvedValueOnce(backendError('CHECKIN_003', 'Reception point inactive'));
    const body = await (await checkIn()).json();
    expect(body.errorCode).toBe('CHECKIN_003');
    expect(body.message).toContain('tạm ngưng');
  });

  it('UTCID16 [A] Mã QR giả mạo (CHECKIN_004) trả thông báo mã không hợp lệ', async () => {
    fetchSpy.mockResolvedValueOnce(backendError('CHECKIN_004', 'Invalid token'));
    const body = await (await checkIn()).json();
    expect(body.errorCode).toBe('CHECKIN_004');
    expect(body.message).toContain('không hợp lệ');
  });

  it('UTCID17 [A] Điểm tiếp đón không tồn tại (404 CHECKIN_001) giữ mã 404', async () => {
    fetchSpy.mockResolvedValueOnce(backendError('CHECKIN_001', 'Not found', 404));
    const response = await checkIn();
    expect(response.status).toBe(404);
    expect((await response.json()).errorCode).toBe('CHECKIN_001');
  });

  it('UTCID18 [A] Lỗi 500 khác của backend trả thông báo chung, không lộ chi tiết kỹ thuật', async () => {
    fetchSpy.mockResolvedValueOnce(backendError('SYS_005', 'NullPointerException at ...', 500));
    const text = await (await checkIn()).text();
    expect(text).not.toContain('NullPointerException');
    expect(JSON.parse(text).message).toContain('Vui lòng thử lại sau');
  });

  it('UTCID19 [A] Backend trả 200 nhưng vé thiếu ticketCode → 502', async () => {
    fetchSpy.mockResolvedValueOnce(
      json(200, { success: true, data: { ...TICKET, ticketCode: undefined } })
    );
    expect((await checkIn()).status).toBe(502);
  });
});
