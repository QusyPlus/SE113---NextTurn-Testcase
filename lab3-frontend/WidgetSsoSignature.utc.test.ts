/**
 * @jest-environment node
 *
 * U67 – Kiểm tra yêu cầu kế thừa định danh từ trang web doanh nghiệp: chữ ký HMAC, tên miền, mốc thời gian (REQ-AUTH-08).
 * Mã được kiểm thử: src/lib/widget/widget-signature.ts#verifyWidgetSsoRequestPayload
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F12 Frontend, bảng U67.
 */
import { createHmac } from 'node:crypto';

import { verifyWidgetSsoRequestPayload } from '@/lib/widget/widget-signature';

const KEY = 'nt_pub_pk_alpha';
const SECRET = 'nt_sec_pk_alpha_0123456789';
const HOST = 'https://portal.pkalpha.vn';
const NOW = 1_790_000_000;

type Fields = Record<string, unknown>;

const FIELDS: Fields = {
  widgetApiKey: KEY,
  externalMemberId: 'MEM-1',
  email: 'khach@example.vn',
  phoneNumber: '0901234567',
  fullName: 'Nguyễn Văn Khách',
  timestamp: NOW,
  originDomain: HOST,
  nonce: 'abcdef0123456789',
};

/** Chữ ký do trang web doanh nghiệp tạo, độc lập với mã đang được kiểm thử. */
function hmac(fields: Fields, names: string[], encoding: 'hex' | 'base64' = 'hex') {
  return createHmac('sha256', SECRET)
    .update(names.map((name) => String(fields[name])).join('|'), 'utf8')
    .digest(encoding);
}

const SIX = ['widgetApiKey', 'externalMemberId', 'email', 'phoneNumber', 'fullName', 'timestamp'];
const EIGHT = [...SIX, 'originDomain', 'nonce'];

function signed(over: Fields = {}, encoding: 'hex' | 'base64' = 'hex'): Fields {
  const fields = { ...FIELDS, ...over };
  return { ...fields, signature: hmac(fields, EIGHT, encoding) };
}

function verify(payload: unknown, hostOrigin: unknown = HOST) {
  return verifyWidgetSsoRequestPayload({
    hostOrigin,
    payload,
    expectedWidgetApiKey: KEY,
    widgetSecretKey: SECRET,
    allowedOrigins: [HOST],
    nowSec: NOW,
  });
}

function expectFailure(result: ReturnType<typeof verify>, status: number, errorCode: string) {
  expect(result).toMatchObject({ ok: false, status, errorCode });
}

describe('U67 - verifyWidgetSsoRequestPayload(input) (widget-signature.ts)', () => {
  it('UTCID01 [N] Chữ ký hợp lệ → chấp nhận, ký lại đúng 6 trường gửi backend', () => {
    const result = verify(signed());
    expect(result).toMatchObject({ ok: true, bridgeSignature: hmac(FIELDS, SIX) });
  });

  it('UTCID02 [N] Chữ ký dạng base64 cũng được chấp nhận', () => {
    expect(verify(signed({}, 'base64')).ok).toBe(true);
  });

  it('UTCID03 [N] Chỉ có số điện thoại, không có email → chấp nhận', () => {
    expect(verify(signed({ email: '' })).ok).toBe(true);
  });

  it('UTCID04 [A] Thiếu nguồn nhúng (hostOrigin) → 400', () => {
    expectFailure(verify(signed(), null), 400, 'WIDGET_VALIDATION_FAILED');
  });

  it('UTCID05 [A] Dữ liệu là mảng, không phải đối tượng → 400', () => {
    expectFailure(verify([signed()]), 400, 'WIDGET_VALIDATION_FAILED');
  });

  it('UTCID06 [A] Trường chứa ký tự phân tách "|" (dồn trường để giả chữ ký) → 400', () => {
    expectFailure(verify(signed({ fullName: 'An|1790000000' })), 400, 'WIDGET_VALIDATION_FAILED');
  });

  it('UTCID07 [A] Thiếu chữ ký → 400', () => {
    expectFailure(verify({ ...FIELDS }), 400, 'WIDGET_VALIDATION_FAILED');
  });

  it('UTCID08 [A] Thiếu mã thành viên → 400', () => {
    expectFailure(verify(signed({ externalMemberId: '' })), 400, 'WIDGET_VALIDATION_FAILED');
  });

  it('UTCID09 [B] Mã thành viên 128 ký tự (biên trên) → chấp nhận', () => {
    expect(verify(signed({ externalMemberId: 'M'.repeat(128) })).ok).toBe(true);
  });

  it('UTCID10 [B] Mã thành viên 129 ký tự → 400', () => {
    expectFailure(verify(signed({ externalMemberId: 'M'.repeat(129) })), 400, 'WIDGET_VALIDATION_FAILED');
  });

  it('UTCID11 [B] Họ tên 151 ký tự → 400', () => {
    expectFailure(verify(signed({ fullName: 'A'.repeat(151) })), 400, 'WIDGET_VALIDATION_FAILED');
  });

  it('UTCID12 [A] Không có cả email lẫn số điện thoại → 400', () => {
    expectFailure(verify(signed({ email: '', phoneNumber: '' })), 400, 'WIDGET_VALIDATION_FAILED');
  });

  it('UTCID13 [A] Email sai định dạng → 400', () => {
    expectFailure(verify(signed({ email: 'khach@' })), 400, 'WIDGET_VALIDATION_FAILED');
  });

  it('UTCID14 [B] Nonce 15 ký tự (thiếu 1) → 400', () => {
    expectFailure(verify(signed({ nonce: 'a'.repeat(15) })), 400, 'WIDGET_VALIDATION_FAILED');
  });

  it('UTCID15 [B] Nonce 16 ký tự chữ thường (biên dưới) → chấp nhận', () => {
    expect(verify(signed({ nonce: 'a'.repeat(16) })).ok).toBe(true);
  });

  it('UTCID16 [A] Mốc thời gian là chuỗi thay vì số → 400', () => {
    expectFailure(verify(signed({ timestamp: String(NOW) })), 400, 'WIDGET_VALIDATION_FAILED');
  });

  it('UTCID17 [A] Khóa tích hợp của cơ sở khác → 401 WIDGET_KEY_INVALID', () => {
    expectFailure(verify(signed({ widgetApiKey: 'nt_pub_bv_tam_duc' })), 401, 'WIDGET_KEY_INVALID');
  });

  it('UTCID18 [A] Tên miền không nằm trong danh sách cho phép → 403', () => {
    const evil = 'https://evil.example';
    expectFailure(verify(signed({ originDomain: evil }), evil), 403, 'WIDGET_ORIGIN_UNTRUSTED');
  });

  it('UTCID19 [A] Nơi nhúng thật khác tên miền đã ký → 403', () => {
    expectFailure(verify(signed(), 'https://evil.example'), 403, 'WIDGET_ORIGIN_UNTRUSTED');
  });

  it('UTCID20 [B] Mốc thời gian cũ đúng 300 giây → chấp nhận', () => {
    expect(verify(signed({ timestamp: NOW - 300 })).ok).toBe(true);
  });

  it('UTCID21 [B] Mốc thời gian cũ 301 giây → 401 WIDGET_SIGNATURE_EXPIRED', () => {
    expectFailure(verify(signed({ timestamp: NOW - 301 })), 401, 'WIDGET_SIGNATURE_EXPIRED');
  });

  it('UTCID22 [B] Mốc thời gian nhanh hơn 301 giây → 401 WIDGET_SIGNATURE_EXPIRED', () => {
    expectFailure(verify(signed({ timestamp: NOW + 301 })), 401, 'WIDGET_SIGNATURE_EXPIRED');
  });

  it('UTCID23 [A] Sửa số điện thoại sau khi ký → 401 WIDGET_SIGNATURE_INVALID', () => {
    expectFailure(verify({ ...signed(), phoneNumber: '0999999999' }), 401, 'WIDGET_SIGNATURE_INVALID');
  });

  it('UTCID24 [A] Chữ ký không phải hex hay base64 → 401 WIDGET_SIGNATURE_INVALID', () => {
    expectFailure(verify({ ...signed(), signature: 'khong-phai-chu-ky' }), 401, 'WIDGET_SIGNATURE_INVALID');
  });
});
