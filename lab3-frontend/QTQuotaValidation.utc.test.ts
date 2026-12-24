/** @jest-environment node */
/**
 * U76 – Kiểm tra hợp lệ hạn ngạch tổ chức (REQ-TNT-02, UI-05).
 * Mã được kiểm thử: src/features/platform/quota-preset.ts#validateQuotaInputs
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet FE Quản trị, bảng U76.
 */
import { validateQuotaInputs } from '@/features/platform/quota-preset';

const VALID = { maxStaffs: 200, dailyTicketQuota: 10000, maxServices: 100, maxAppointments: 25000 };

function errorFields(raw: unknown): string[] {
  const result = validateQuotaInputs(raw);
  return result.ok ? [] : Object.keys(result.fieldErrors).sort();
}

describe('U76 - validateQuotaInputs (quota-preset.ts)', () => {
  it('UTCID01 [N] Bốn hạn ngạch hợp lệ 200/10000/100/25000 được chấp nhận', () => {
    expect(validateQuotaInputs(VALID)).toEqual({ ok: true, data: VALID });
  });

  it('UTCID02 [B] Cả bốn hạn ngạch bằng 1 (biên dưới) được chấp nhận', () => {
    const quotas = { maxStaffs: 1, dailyTicketQuota: 1, maxServices: 1, maxAppointments: 1 };
    expect(validateQuotaInputs(quotas)).toEqual({ ok: true, data: quotas });
  });

  it('UTCID03 [N] Vé, dịch vụ, lịch hẹn bằng -1 (không giới hạn) được chấp nhận', () => {
    const quotas = { maxStaffs: 5, dailyTicketQuota: -1, maxServices: -1, maxAppointments: -1 };
    expect(validateQuotaInputs(quotas)).toEqual({ ok: true, data: quotas });
  });

  it('UTCID04 [N] Trường lạ trong dữ liệu gửi lên bị loại khỏi kết quả', () => {
    expect(validateQuotaInputs({ ...VALID, status: 'ACTIVE' })).toEqual({ ok: true, data: VALID });
  });

  it('UTCID05 [B] Số nhân viên tối đa bằng 0 bị từ chối', () => {
    expect(errorFields({ ...VALID, maxStaffs: 0 })).toEqual(['maxStaffs']);
  });

  it('UTCID06 [A] Số nhân viên tối đa bằng -1 bị từ chối (không cho không giới hạn)', () => {
    expect(errorFields({ ...VALID, maxStaffs: -1 })).toEqual(['maxStaffs']);
  });

  it('UTCID07 [A] Số nhân viên tối đa là số lẻ 1.5 bị từ chối', () => {
    expect(errorFields({ ...VALID, maxStaffs: 1.5 })).toEqual(['maxStaffs']);
  });

  it('UTCID08 [A] Số nhân viên tối đa là chuỗi "5" bị từ chối', () => {
    expect(errorFields({ ...VALID, maxStaffs: '5' })).toEqual(['maxStaffs']);
  });

  it('UTCID09 [B] Hạn ngạch vé bằng 0 bị từ chối', () => {
    expect(errorFields({ ...VALID, dailyTicketQuota: 0 })).toEqual(['dailyTicketQuota']);
  });

  it('UTCID10 [B] Hạn ngạch vé bằng -2 bị từ chối', () => {
    expect(errorFields({ ...VALID, dailyTicketQuota: -2 })).toEqual(['dailyTicketQuota']);
  });

  it('UTCID11 [A] Số dịch vụ tối đa là NaN (ô nhập trống) bị từ chối', () => {
    expect(errorFields({ ...VALID, maxServices: Number.NaN })).toEqual(['maxServices']);
  });

  it('UTCID12 [B] Số cuộc hẹn tương lai tối đa bằng 0 bị từ chối', () => {
    expect(errorFields({ ...VALID, maxAppointments: 0 })).toEqual(['maxAppointments']);
  });

  it('UTCID13 [A] Sai đồng thời nhân viên và vé: báo lỗi riêng cho từng ô', () => {
    expect(errorFields({ ...VALID, maxStaffs: 0, dailyTicketQuota: 0 })).toEqual([
      'dailyTicketQuota',
      'maxStaffs',
    ]);
  });

  it('UTCID14 [A] Dữ liệu null: báo lỗi cả bốn ô, không ném ngoại lệ', () => {
    expect(errorFields(null)).toEqual([
      'dailyTicketQuota',
      'maxAppointments',
      'maxServices',
      'maxStaffs',
    ]);
  });
});
