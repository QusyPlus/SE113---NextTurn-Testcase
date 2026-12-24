/** @jest-environment node */
/**
 * U80 – Xác định các ngày của ca làm việc lặp lại (REQ-CAL-01).
 * Mã được kiểm thử: src/features/tenant-admin/schedule/schedule.schema.ts#resolveRecurrenceDates
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet FE Quản trị, bảng U80.
 * 28/12/2026 là thứ Hai.
 */
import { resolveRecurrenceDates } from '@/features/tenant-admin/schedule/schedule.schema';

describe('U80 - resolveRecurrenceDates (schedule.schema.ts)', () => {
  it('UTCID01 [N] Không lặp: chỉ trả ngày làm việc', () => {
    expect(resolveRecurrenceDates({ workDate: '2026-12-28' })).toEqual(['2026-12-28']);
  });

  it('UTCID02 [N] Lặp mọi ngày, vắt qua năm mới: trả đủ các ngày liên tiếp', () => {
    expect(resolveRecurrenceDates({ workDate: '2026-12-30', repeatUntil: '2027-01-02' })).toEqual([
      '2026-12-30',
      '2026-12-31',
      '2027-01-01',
      '2027-01-02',
    ]);
  });

  it('UTCID03 [N] Lặp thứ Hai, Tư, Sáu trong tuần 28/12–03/01', () => {
    expect(
      resolveRecurrenceDates({
        workDate: '2026-12-28',
        repeatUntil: '2027-01-03',
        repeatDays: ['MONDAY', 'WEDNESDAY', 'FRIDAY'],
      })
    ).toEqual(['2026-12-28', '2026-12-30', '2027-01-01']);
  });

  it('UTCID04 [N] Lặp Chủ nhật trong hai tuần', () => {
    expect(
      resolveRecurrenceDates({
        workDate: '2026-12-28',
        repeatUntil: '2027-01-10',
        repeatDays: ['SUNDAY'],
      })
    ).toEqual(['2027-01-03', '2027-01-10']);
  });

  it('UTCID05 [B] Danh sách thứ rỗng: lặp mọi ngày', () => {
    expect(
      resolveRecurrenceDates({ workDate: '2026-12-28', repeatUntil: '2026-12-30', repeatDays: [] })
    ).toHaveLength(3);
  });

  it('UTCID06 [B] Ngày kết thúc lặp trùng ngày làm việc: 1 ca', () => {
    expect(resolveRecurrenceDates({ workDate: '2026-12-28', repeatUntil: '2026-12-28' })).toEqual([
      '2026-12-28',
    ]);
  });

  it('UTCID07 [B] Khoảng lặp đúng 90 ngày (tính cả ngày đầu): 90 ca', () => {
    const dates = resolveRecurrenceDates({ workDate: '2026-12-28', repeatUntil: '2027-03-27' });
    expect(dates).toHaveLength(90);
    expect(dates[89]).toBe('2027-03-27');
  });

  it('UTCID08 [B] Khoảng lặp 91 ngày: không sinh ca nào', () => {
    expect(resolveRecurrenceDates({ workDate: '2026-12-28', repeatUntil: '2027-03-28' })).toEqual(
      []
    );
  });

  it('UTCID09 [B] Qua ngày 29/02 của năm nhuận 2028', () => {
    expect(resolveRecurrenceDates({ workDate: '2028-02-28', repeatUntil: '2028-03-01' })).toEqual([
      '2028-02-28',
      '2028-02-29',
      '2028-03-01',
    ]);
  });

  it('UTCID10 [A] Ngày làm việc sai định dạng "28/12/2026": không sinh ca', () => {
    expect(resolveRecurrenceDates({ workDate: '28/12/2026' })).toEqual([]);
  });

  it('UTCID11 [A] Ngày kết thúc lặp trước ngày làm việc: không sinh ca', () => {
    expect(resolveRecurrenceDates({ workDate: '2026-12-28', repeatUntil: '2026-12-27' })).toEqual(
      []
    );
  });

  it('UTCID12 [A] Không ngày nào trong khoảng khớp thứ đã chọn: không sinh ca', () => {
    expect(
      resolveRecurrenceDates({
        workDate: '2026-12-28',
        repeatUntil: '2026-12-29',
        repeatDays: ['SATURDAY'],
      })
    ).toEqual([]);
  });
});
