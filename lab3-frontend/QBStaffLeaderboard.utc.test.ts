/**
 * U87 – Sắp bảng xếp hạng hiệu suất nhân sự trên giao diện (REQ-DASHBOARD-03; liên quan DF-DASH-01).
 * Mã được kiểm thử: src/features/tenant-admin/analytics/analytics-model.ts#sortStaffLeaderboard
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet "FE Quầy - Báo cáo", bảng U87.
 * Hàm thuần, không cần giả lập.
 */
import { sortStaffLeaderboard } from '@/features/tenant-admin/analytics/analytics-model';
import type { StaffLeaderboardRow } from '@/features/tenant-admin/overview/overview.schema';

function row(
  staffCode: string | null,
  servedCount: number,
  positiveFeedbackRate?: number | null,
  staffName = `NV ${staffCode}`
): StaffLeaderboardRow {
  return {
    staffId: staffName,
    staffCode,
    staffName,
    servedCount,
    avgServeMinutes: 12,
    overtimeCount: 0,
    totalFeedbackCount: 10,
    positiveFeedbackCount: 5,
    positiveFeedbackRate,
  };
}

const codes = (rows: ReadonlyArray<StaffLeaderboardRow>) => rows.map((item) => item.staffCode);

describe('U87 - sortStaffLeaderboard(rows)', () => {
  it('UTCID01 [N] Backend trả tăng dần (DF-DASH-01) → hiển thị giảm dần theo số lượt', () => {
    expect(codes(sortStaffLeaderboard([row('S1', 2), row('S2', 3), row('S3', 5)]))).toEqual([
      'S3',
      'S2',
      'S1',
    ]);
  });

  it('UTCID02 [N] Đã giảm dần sẵn → giữ nguyên thứ tự', () => {
    expect(codes(sortStaffLeaderboard([row('S1', 9), row('S2', 4)]))).toEqual(['S1', 'S2']);
  });

  it('UTCID03 [N] Cùng số lượt → tỷ lệ đánh giá tích cực cao hơn đứng trước', () => {
    expect(codes(sortStaffLeaderboard([row('S1', 5, 80), row('S2', 5, 95.5)]))).toEqual([
      'S2',
      'S1',
    ]);
  });

  it('UTCID04 [A] Cùng số lượt, người chưa có đánh giá (null) đứng sau', () => {
    expect(codes(sortStaffLeaderboard([row('S1', 5, null), row('S2', 5, 10)]))).toEqual([
      'S2',
      'S1',
    ]);
  });

  it('UTCID05 [A] Người chưa có đánh giá nằm sau sẵn (undefined) → vẫn đứng sau', () => {
    expect(codes(sortStaffLeaderboard([row('S1', 5, 10), row('S2', 5, undefined)]))).toEqual([
      'S1',
      'S2',
    ]);
  });

  it('UTCID06 [B] Tỷ lệ 0% khác với chưa có đánh giá: 0% đứng trước null', () => {
    expect(codes(sortStaffLeaderboard([row('S1', 5, null), row('S2', 5, 0)]))).toEqual([
      'S2',
      'S1',
    ]);
  });

  it('UTCID07 [N] Cùng số lượt, đều chưa có đánh giá → theo mã nhân sự tăng dần', () => {
    expect(codes(sortStaffLeaderboard([row('S3', 5, null), row('S1', 5), row('S2', 5)]))).toEqual([
      'S1',
      'S2',
      'S3',
    ]);
  });

  it('UTCID08 [N] Cùng số lượt, cùng tỷ lệ → theo mã nhân sự tăng dần', () => {
    expect(codes(sortStaffLeaderboard([row('S2', 5, 90), row('S1', 5, 90)]))).toEqual(['S1', 'S2']);
  });

  it('UTCID09 [B] Chưa phục vụ lượt nào nhưng tỷ lệ 100% → vẫn ở cuối bảng', () => {
    expect(codes(sortStaffLeaderboard([row('S1', 0, 100), row('S2', 1, null)]))).toEqual([
      'S2',
      'S1',
    ]);
  });

  it('UTCID10 [A] Trùng mọi tiêu chí, thiếu mã nhân sự → không lỗi, giữ thứ tự ban đầu', () => {
    const sorted = sortStaffLeaderboard([row(null, 5, 90, 'An'), row(null, 5, 90, 'Bình')]);
    expect(sorted.map((item) => item.staffName)).toEqual(['An', 'Bình']);
  });

  it('UTCID11 [B] Danh sách rỗng → rỗng', () => {
    expect(sortStaffLeaderboard([])).toEqual([]);
  });

  it('UTCID12 [N] Không làm thay đổi mảng đầu vào', () => {
    const input = [row('S1', 1), row('S2', 2)];
    sortStaffLeaderboard(input);
    expect(codes(input)).toEqual(['S1', 'S2']);
  });

  it('UTCID13 [A] Đều chưa có đánh giá và trùng mã nhân sự → giữ thứ tự ban đầu', () => {
    const sorted = sortStaffLeaderboard([row('S1', 5, null, 'An'), row('S1', 5, null, 'Bình')]);
    expect(sorted.map((item) => item.staffName)).toEqual(['An', 'Bình']);
  });
});
