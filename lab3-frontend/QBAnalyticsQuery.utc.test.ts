/**
 * U86 – Kiểm tra bộ lọc báo cáo phân tích (REQ-DASHBOARD-02, REQ-DASHBOARD-04, UI-04).
 * Mã được kiểm thử: src/features/tenant-admin/overview/overview-model.ts#parseAnalyticsQuery
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet "FE Quầy - Báo cáo", bảng U86.
 * Hàm thuần, không cần giả lập.
 */
import { parseAnalyticsQuery } from '@/features/tenant-admin/overview/overview-model';

const parse = (params: Record<string, string>) => parseAnalyticsQuery(new URLSearchParams(params));

function expectRangeRejected(params: Record<string, string>) {
  const result = parse({ preset: 'CUSTOM', ...params });
  expect(result).toMatchObject({ ok: false, errorCode: 'DASH_001' });
  expect(result).toHaveProperty('message', expect.stringContaining('Khoảng ngày không hợp lệ'));
}

describe('U86 - parseAnalyticsQuery(params)', () => {
  it('UTCID01 [N] Không có tham số → mặc định Hôm nay', () => {
    expect(parse({})).toEqual({ ok: true, query: { preset: 'TODAY' } });
  });

  it('UTCID02 [N] 7 ngày qua kèm lọc dịch vụ và nhân sự', () => {
    expect(parse({ preset: 'LAST_7_DAYS', serviceId: 'svc-1', staffId: 'stf-1' })).toEqual({
      ok: true,
      query: { preset: 'LAST_7_DAYS', serviceId: 'svc-1', staffId: 'stf-1' },
    });
  });

  it('UTCID03 [N] Tháng này: bỏ qua fromDate / toDate gửi kèm', () => {
    expect(
      parse({
        preset: 'THIS_MONTH',
        fromDate: '2026-01-01',
        toDate: '2026-01-31',
      })
    ).toEqual({ ok: true, query: { preset: 'THIS_MONTH' } });
  });

  it('UTCID04 [A] Kỳ báo cáo không hỗ trợ (YESTERDAY) → về Hôm nay', () => {
    expect(parse({ preset: 'YESTERDAY' })).toEqual({
      ok: true,
      query: { preset: 'TODAY' },
    });
  });

  it('UTCID05 [N] Khoảng tùy chọn hợp lệ → giữ đủ hai ngày', () => {
    expect(parse({ preset: 'CUSTOM', fromDate: '2026-12-01', toDate: '2026-12-20' })).toEqual({
      ok: true,
      query: { preset: 'CUSTOM', fromDate: '2026-12-01', toDate: '2026-12-20' },
    });
  });

  it('UTCID06 [B] Ngày bắt đầu = ngày kết thúc → hợp lệ', () => {
    expect(parse({ preset: 'CUSTOM', fromDate: '2026-12-20', toDate: '2026-12-20' }).ok).toBe(true);
  });

  it('UTCID07 [B] Ngày bắt đầu sau ngày kết thúc 1 ngày → DASH_001', () => {
    expectRangeRejected({ fromDate: '2026-12-21', toDate: '2026-12-20' });
  });

  it('UTCID08 [A] Thiếu ngày bắt đầu → DASH_001', () => {
    expectRangeRejected({ toDate: '2026-12-20' });
  });

  it('UTCID09 [A] Thiếu ngày kết thúc → DASH_001', () => {
    expectRangeRejected({ fromDate: '2026-12-20' });
  });

  it('UTCID10 [A] Ngày sai định dạng 20/12/2026 → DASH_001', () => {
    expectRangeRejected({ fromDate: '20/12/2026', toDate: '2026-12-20' });
  });

  it('UTCID11 [B] 29/02 của năm không nhuận (2026) → DASH_001', () => {
    expectRangeRejected({ fromDate: '2026-02-01', toDate: '2026-02-29' });
  });

  it('UTCID12 [B] 29/02 của năm nhuận (2028) → hợp lệ', () => {
    expect(parse({ preset: 'CUSTOM', fromDate: '2028-02-01', toDate: '2028-02-29' }).ok).toBe(true);
  });

  it('UTCID13 [B] Tháng 13 → DASH_001', () => {
    expectRangeRejected({ fromDate: '2026-13-01', toDate: '2026-12-31' });
  });

  it('UTCID14 [A] Bộ lọc dịch vụ / nhân sự chỉ có khoảng trắng → không gửi lọc', () => {
    expect(parse({ preset: 'LAST_30_DAYS', serviceId: '  ', staffId: '' })).toEqual({
      ok: true,
      query: { preset: 'LAST_30_DAYS' },
    });
  });

  it('UTCID15 [N] Khoảng tùy chọn kèm bộ lọc có khoảng trắng thừa → cắt gọn', () => {
    expect(
      parse({
        preset: ' CUSTOM ',
        fromDate: ' 2026-12-01 ',
        toDate: ' 2026-12-20 ',
        serviceId: ' svc-1 ',
        staffId: ' stf-1 ',
      })
    ).toEqual({
      ok: true,
      query: {
        preset: 'CUSTOM',
        fromDate: '2026-12-01',
        toDate: '2026-12-20',
        serviceId: 'svc-1',
        staffId: 'stf-1',
      },
    });
  });
});
