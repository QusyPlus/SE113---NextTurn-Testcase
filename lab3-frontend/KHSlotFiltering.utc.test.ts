/**
 * U70 – Lọc khung giờ khách được chọn trên lưới đặt lịch (REQ-APT-01).
 * Mã được kiểm thử: src/features/booking/slot-filtering.ts#filterEligibleTimeSlots
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet FE Khách hàng, bảng U70.
 * Cách chạy: chép vào <frontend>/src/__lab3__/ rồi `npx jest src/__lab3__`.
 */
import type { TimeSlot } from '@/features/booking/booking.schema';
import { filterEligibleTimeSlots } from '@/features/booking/slot-filtering';

const NOW = new Date('2026-12-24T08:00:00Z');

function slot(id: string, overrides: Partial<TimeSlot> = {}): TimeSlot {
  return {
    id,
    serviceId: 'svc-1',
    serviceName: 'Khám tổng quát',
    workDate: '2026-12-24',
    slotStart: '14:00:00',
    slotEnd: '14:30:00',
    capacityPerSlot: 2,
    bookedCount: 0,
    availableCount: 2,
    status: 'AVAILABLE',
    ...overrides,
  };
}

function run(slots: TimeSlot[], selectedServicePointId: string | null = null, minLeadTimeHours = 2) {
  const result = filterEligibleTimeSlots(slots, {
    selectedServicePointId,
    minLeadTimeHours,
    now: NOW,
  });
  return {
    eligible: result.eligible.map((item) => item.id),
    blocked: result.leadTimeBlocked.map((item) => item.id),
  };
}

describe('U70 - filterEligibleTimeSlots(slots, options)', () => {
  it('UTCID01 [B] Danh sách khung giờ rỗng trả về hai danh sách rỗng', () => {
    expect(run([])).toEqual({ eligible: [], blocked: [] });
  });

  it('UTCID02 [N] Khung giờ còn chỗ, không chọn điểm phục vụ, đủ giờ đặt trước được chọn', () => {
    expect(run([slot('s1')])).toEqual({ eligible: ['s1'], blocked: [] });
  });

  it('UTCID03 [B] Khung giờ hết chỗ (availableCount = 0) bị loại', () => {
    expect(run([slot('s1', { availableCount: 0, bookedCount: 2 })])).toEqual({
      eligible: [],
      blocked: [],
    });
  });

  it('UTCID04 [B] Khung giờ còn đúng 1 chỗ vẫn được chọn', () => {
    expect(run([slot('s1', { availableCount: 1, bookedCount: 1 })]).eligible).toEqual(['s1']);
  });

  it('UTCID05 [A] Khung giờ trạng thái HOLDING bị loại dù số chỗ còn lại lớn hơn 0', () => {
    expect(run([slot('s1', { status: 'HOLDING' })])).toEqual({ eligible: [], blocked: [] });
  });

  it('UTCID06 [A] Khung giờ trạng thái BOOKED bị loại', () => {
    expect(run([slot('s1', { status: 'BOOKED' })])).toEqual({ eligible: [], blocked: [] });
  });

  it('UTCID07 [A] Đã chọn điểm phục vụ nhưng khung giờ không có danh sách điểm thì bị loại', () => {
    expect(run([slot('s1')], 'sp-lan')).toEqual({ eligible: [], blocked: [] });
  });

  it('UTCID08 [A] Điểm phục vụ đã chọn không trực khung giờ này thì bị loại', () => {
    expect(run([slot('s1', { availableServicePointIds: ['sp-c302'] })], 'sp-lan')).toEqual({
      eligible: [],
      blocked: [],
    });
  });

  it('UTCID09 [N] Điểm phục vụ đã chọn có trực khung giờ này thì được chọn', () => {
    expect(
      run([slot('s1', { availableServicePointIds: ['sp-lan', 'sp-c302'] })], 'sp-lan')
    ).toEqual({ eligible: ['s1'], blocked: [] });
  });

  it('UTCID10 [A] Ngày làm việc sai định dạng: khung giờ bị khóa, không cho chọn', () => {
    expect(run([slot('s1', { workDate: '2026-13-40' })])).toEqual({
      eligible: [],
      blocked: ['s1'],
    });
  });

  it('UTCID11 [B] Còn đúng 2 giờ tới giờ hẹn (bằng min_lead_time) được chọn', () => {
    expect(run([slot('s1', { slotStart: '10:00:00' })]).eligible).toEqual(['s1']);
  });

  it('UTCID12 [B] Còn 1 giờ 59 phút 59 giây (dưới min_lead_time) bị khóa', () => {
    expect(run([slot('s1', { slotStart: '09:59:59' })])).toEqual({
      eligible: [],
      blocked: ['s1'],
    });
  });

  it('UTCID13 [B] min_lead_time = 0: khung giờ bắt đầu đúng lúc này được chọn', () => {
    expect(run([slot('s1', { slotStart: '08:00:00' })], null, 0).eligible).toEqual(['s1']);
  });

  it('UTCID14 [A] min_lead_time = 0: khung giờ đã bắt đầu 1 phút trước bị khóa', () => {
    expect(run([slot('s1', { slotStart: '07:59:00' })], null, 0).blocked).toEqual(['s1']);
  });

  it('UTCID15 [N] Giờ bắt đầu dạng "HH:mm" (không có giây) vẫn được đọc đúng', () => {
    expect(run([slot('s1', { slotStart: '14:00' })]).eligible).toEqual(['s1']);
  });

  it('UTCID16 [N] Danh sách hỗn hợp được phân loại đúng và giữ nguyên thứ tự', () => {
    const slots = [
      slot('som', { slotStart: '09:00:00' }),
      slot('kin', { availableCount: 0 }),
      slot('chieu-1', { slotStart: '13:00:00' }),
      slot('giu', { status: 'HOLDING' }),
      slot('chieu-2', { slotStart: '15:00:00' }),
    ];
    expect(run(slots)).toEqual({ eligible: ['chieu-1', 'chieu-2'], blocked: ['som'] });
  });
});
