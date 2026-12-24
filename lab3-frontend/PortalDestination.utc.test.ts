/**
 * U60 – Xác định cổng làm việc theo vai trò và mã cơ sở (REQ-AUTH-03).
 * Mã được kiểm thử: src/features/auth/auth-session.schema.ts#computePortalDestination
 * (repo NextTurn frontend, branch main, commit 8ee67f2).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F12 Frontend, bảng U60.
 * Cách chạy: chép vào <frontend>/src/__lab3__/ rồi `npx jest src/__lab3__`.
 */
import { computePortalDestination } from '@/features/auth/auth-session.schema';

const CODE_30 = 'a'.repeat(28) + '-1'; // 30 ký tự
const CODE_31 = 'a'.repeat(29) + '-1'; // 31 ký tự

describe('U60 - computePortalDestination(primaryRole, tenantCode)', () => {
  it('UTCID01 [N] TENANT_ADMIN của "pk-alpha" được chuyển đến cổng quản trị cơ sở', () => {
    expect(computePortalDestination('TENANT_ADMIN', 'pk-alpha')).toBe('/pk-alpha/tenant');
  });

  it('UTCID02 [N] COUNTER_STAFF của "pk-alpha" được chuyển đến cổng nhân viên quầy', () => {
    expect(computePortalDestination('COUNTER_STAFF', 'pk-alpha')).toBe('/pk-alpha/counter');
  });

  it('UTCID03 [N] SUPERADMIN không có mã cơ sở được chuyển đến /admin', () => {
    expect(computePortalDestination('SUPERADMIN', null)).toBe('/admin');
  });

  it('UTCID04 [N] SUPERADMIN kèm mã cơ sở vẫn vào /admin, bỏ qua mã cơ sở', () => {
    expect(computePortalDestination('SUPERADMIN', 'pk-alpha')).toBe('/admin');
  });

  it('UTCID05 [A] Vai trò END_USER (khách đặt lịch) không có cổng quản lý', () => {
    expect(computePortalDestination('END_USER', 'pk-alpha')).toBeNull();
  });

  it('UTCID06 [A] Vai trò rỗng trả về null', () => {
    expect(computePortalDestination('', 'pk-alpha')).toBeNull();
  });

  it('UTCID07 [A] Vai trò viết thường "tenant_admin" không được chấp nhận', () => {
    expect(computePortalDestination('tenant_admin', 'pk-alpha')).toBeNull();
  });

  it('UTCID08 [A] TENANT_ADMIN thiếu mã cơ sở (null) trả về null', () => {
    expect(computePortalDestination('TENANT_ADMIN', null)).toBeNull();
  });

  it('UTCID09 [A] COUNTER_STAFF không truyền mã cơ sở (undefined) trả về null', () => {
    expect(computePortalDestination('COUNTER_STAFF', undefined)).toBeNull();
  });

  it('UTCID10 [B] Mã cơ sở 3 ký tự "abc" (biên dưới) được chấp nhận', () => {
    expect(computePortalDestination('TENANT_ADMIN', 'abc')).toBe('/abc/tenant');
  });

  it('UTCID11 [B] Mã cơ sở 2 ký tự "ab" (dưới biên) bị từ chối', () => {
    expect(computePortalDestination('TENANT_ADMIN', 'ab')).toBeNull();
  });

  it('UTCID12 [B] Mã cơ sở 30 ký tự (biên trên) được chấp nhận', () => {
    expect(computePortalDestination('COUNTER_STAFF', CODE_30)).toBe(`/${CODE_30}/counter`);
  });

  it('UTCID13 [B] Mã cơ sở 31 ký tự (trên biên) bị từ chối', () => {
    expect(computePortalDestination('COUNTER_STAFF', CODE_31)).toBeNull();
  });

  it('UTCID14 [A] Mã cơ sở chữ hoa "PK-ALPHA" bị từ chối', () => {
    expect(computePortalDestination('COUNTER_STAFF', 'PK-ALPHA')).toBeNull();
  });

  it('UTCID15 [A] Mã cơ sở có dấu gạch dưới "pk_alpha" bị từ chối', () => {
    expect(computePortalDestination('TENANT_ADMIN', 'pk_alpha')).toBeNull();
  });

  it('UTCID16 [A] Mã cơ sở chứa "../admin" không tạo ra đường dẫn vượt thư mục', () => {
    expect(computePortalDestination('TENANT_ADMIN', '../admin')).toBeNull();
  });

  it('UTCID17 [B] Mã cơ sở có khoảng trắng hai đầu được cắt trước khi tạo đường dẫn', () => {
    expect(computePortalDestination('TENANT_ADMIN', '  pk-alpha  ')).toBe('/pk-alpha/tenant');
  });
});
