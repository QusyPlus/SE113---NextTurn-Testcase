/**
 * U83 – Giữ chỗ chuyên viên cho lịch hẹn sắp đến và vé hẹn đang xử lý (REQ-QC-02, REQ-CHECK-IN-01).
 * Mã được kiểm thử: src/features/counter/counter-appointment-reservation.ts#evaluateCounterReservations
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet "FE Quầy - Báo cáo", bảng U83.
 * Hàm thuần; thời điểm hiện tại truyền qua nowMs. Cửa sổ giữ chỗ: [giờ hẹn − max(15, T + 1) phút, giờ hẹn + 10 phút).
 */
import {
  evaluateCounterReservations,
  type CounterReservationEvaluationInput,
} from '@/features/counter/counter-appointment-reservation';
import {
  counterAppointmentSchema,
  counterServiceSchema,
  counterTicketSchema,
} from '@/features/counter/counter-snapshot.schema';

const MINUTE = 60_000;
const SLOT_START = Date.UTC(2026, 11, 20, 9, 0, 0);

const appointment = (overrides: Record<string, unknown> = {}) =>
  counterAppointmentSchema.parse({
    id: 'apt-1',
    appointmentCode: 'APT-0001',
    serviceId: 'svc-1',
    workDate: '2026-12-20',
    slotStart: '09:00:00',
    requestedProviderId: 'sp-lan',
    status: 'CONFIRMED',
    ...overrides,
  });

const ticket = (overrides: Record<string, unknown> = {}) =>
  counterTicketSchema.parse({
    id: 'tkt-1',
    ticketCode: 'A-001',
    status: 'WAITING',
    customerType: 'APPOINTMENT',
    ...overrides,
  });

const service = (standardDuration: number | null) =>
  counterServiceSchema.parse({
    id: 'svc-1',
    serviceCode: 'SVC-0001',
    serviceName: 'Khám tổng quát',
    standardDuration,
    status: 'ACTIVE',
  });

function evaluate(overrides: Partial<CounterReservationEvaluationInput> = {}) {
  return evaluateCounterReservations({
    appointments: [appointment()],
    services: [service(30)],
    tickets: [],
    nowMs: SLOT_START - 15 * MINUTE,
    ...overrides,
  });
}

describe('U83 - evaluateCounterReservations(input)', () => {
  it('UTCID01 [N] Lịch hẹn 09:00 đã xác nhận, hiện tại 08:45 → giữ chỗ chuyên viên', () => {
    const lock = evaluate().reservationsByProviderId['sp-lan'];
    expect(lock).toMatchObject({
      appointmentId: 'apt-1',
      slotStartLabel: '09:00',
    });
    expect(lock.windowStartMs).toBe(SLOT_START - 31 * MINUTE);
    expect(lock.windowEndMs).toBe(SLOT_START + 10 * MINUTE);
  });

  it('UTCID02 [B] Đúng 31 phút trước giờ hẹn (T = 30) → bắt đầu giữ chỗ', () => {
    const result = evaluate({ nowMs: SLOT_START - 31 * MINUTE });
    expect(Object.keys(result.reservationsByProviderId)).toEqual(['sp-lan']);
  });

  it('UTCID03 [B] Sớm hơn 31 phút 1 ms → chưa giữ chỗ', () => {
    expect(evaluate({ nowMs: SLOT_START - 31 * MINUTE - 1 }).reservationsByProviderId).toEqual({});
  });

  it('UTCID04 [B] Trễ 10 phút trừ 1 ms → vẫn giữ chỗ', () => {
    const result = evaluate({ nowMs: SLOT_START + 10 * MINUTE - 1 });
    expect(result.reservationsByProviderId['sp-lan']).toBeDefined();
  });

  it('UTCID05 [B] Trễ đúng 10 phút → nhả chỗ', () => {
    expect(evaluate({ nowMs: SLOT_START + 10 * MINUTE }).reservationsByProviderId).toEqual({});
  });

  it('UTCID06 [B] Dịch vụ ngắn (T = 10) → giữ chỗ tối thiểu 15 phút', () => {
    const lock = evaluate({ services: [service(10)] }).reservationsByProviderId['sp-lan'];
    expect(lock.windowStartMs).toBe(SLOT_START - 15 * MINUTE);
  });

  it('UTCID07 [A] Dịch vụ không có thời lượng chuẩn → dùng mặc định 15 phút', () => {
    const lock = evaluate({ services: [service(null)] }).reservationsByProviderId['sp-lan'];
    expect(lock.windowStartMs).toBe(SLOT_START - 16 * MINUTE);
  });

  it('UTCID08 [A] Lịch hẹn chưa xác nhận (PENDING) → không giữ chỗ', () => {
    const result = evaluate({
      appointments: [appointment({ status: 'PENDING' })],
    });
    expect(result.reservationsByProviderId).toEqual({});
  });

  it('UTCID09 [A] Lịch hẹn ngày khác → không giữ chỗ', () => {
    const result = evaluate({
      appointments: [appointment({ workDate: '2026-12-21' })],
    });
    expect(result.reservationsByProviderId).toEqual({});
  });

  it('UTCID10 [A] Lịch hẹn không chỉ định chuyên viên → không giữ chỗ', () => {
    const result = evaluate({
      appointments: [appointment({ requestedProviderId: null })],
    });
    expect(result.reservationsByProviderId).toEqual({});
  });

  it('UTCID11 [A] Giờ hẹn sai định dạng "9h00" → bỏ qua, không ném lỗi', () => {
    const result = evaluate({
      appointments: [appointment({ slotStart: '9h00' })],
    });
    expect(result.reservationsByProviderId).toEqual({});
  });

  it('UTCID12 [N] Vé của lịch hẹn đã được gọi (CALLING) → nhả giữ chỗ', () => {
    const result = evaluate({
      tickets: [ticket({ appointmentId: 'apt-1', status: 'CALLING' })],
    });
    expect(result.reservationsByProviderId).toEqual({});
  });

  it('UTCID13 [B] Khách đã check-in nhưng vé còn WAITING → vẫn giữ chỗ', () => {
    const result = evaluate({
      tickets: [ticket({ appointmentId: 'apt-1', status: 'WAITING' })],
    });
    expect(result.reservationsByProviderId['sp-lan']).toBeDefined();
  });

  it('UTCID14 [A] Vé chỉ khớp theo mã lịch hẹn, đã COMPLETED → nhả giữ chỗ', () => {
    const result = evaluate({
      tickets: [ticket({ appointmentCode: 'APT-0001', status: 'COMPLETED' })],
    });
    expect(result.reservationsByProviderId).toEqual({});
  });

  it('UTCID15 [N] Hai lịch hẹn cùng chuyên viên → giữ theo lịch sớm hơn', () => {
    const result = evaluate({
      appointments: [
        appointment({ id: 'apt-muon', slotStart: '09:10' }),
        appointment({ id: 'apt-som', slotStart: '08:50' }),
        appointment({ id: 'apt-giua', slotStart: '09:00' }),
      ],
    });
    expect(result.reservationsByProviderId['sp-lan']).toMatchObject({
      appointmentId: 'apt-som',
      slotStartLabel: '08:50',
    });
  });

  it('UTCID16 [B] Hai lịch hẹn cùng giờ → chọn mã nhỏ hơn để kết quả ổn định', () => {
    const result = evaluate({
      appointments: [appointment({ id: 'apt-2' }), appointment({ id: 'apt-1' })],
    });
    expect(result.reservationsByProviderId['sp-lan'].appointmentId).toBe('apt-1');
  });

  it('UTCID17 [N] Vé hẹn CALLING có chuyên viên → chuyên viên bị giữ cho vé đó', () => {
    const result = evaluate({
      appointments: [],
      tickets: [ticket({ status: 'CALLING', providerId: 'sp-lan' })],
    });
    expect(result.commitmentsByProviderId).toEqual({
      'sp-lan': { ticketId: 'tkt-1', providerId: 'sp-lan', status: 'CALLING' },
    });
  });

  it('UTCID18 [A] Vé vãng lai đang phục vụ → không tạo cam kết giữ chỗ', () => {
    const result = evaluate({
      appointments: [],
      tickets: [
        ticket({
          status: 'SERVING',
          providerId: 'sp-lan',
          customerType: 'WALK_IN',
        }),
      ],
    });
    expect(result.commitmentsByProviderId).toEqual({});
  });

  it('UTCID19 [A] Vé hẹn không có chuyên viên hoặc đã NO_SHOW → không tạo cam kết', () => {
    const result = evaluate({
      appointments: [],
      tickets: [
        ticket({ id: 't1', status: 'CALLING', providerId: null }),
        ticket({ id: 't2', status: 'NO_SHOW', providerId: 'sp-lan' }),
      ],
    });
    expect(result.commitmentsByProviderId).toEqual({});
  });

  it('UTCID20 [N] Hai vé hẹn cùng chuyên viên → giữ vé đứng trước', () => {
    const result = evaluate({
      appointments: [],
      tickets: [
        ticket({ id: 't1', status: 'SERVING', providerId: 'sp-lan' }),
        ticket({ id: 't2', status: 'CALLING', providerId: 'sp-lan' }),
      ],
    });
    expect(result.commitmentsByProviderId['sp-lan']).toMatchObject({
      ticketId: 't1',
      status: 'SERVING',
    });
  });

  it('UTCID21 [B] Không có lịch hẹn và vé → kết quả rỗng, ngày lấy từ nowMs', () => {
    expect(evaluate({ appointments: [] })).toEqual({
      todayWorkDate: '2026-12-20',
      reservationsByProviderId: {},
      commitmentsByProviderId: {},
    });
  });
});
