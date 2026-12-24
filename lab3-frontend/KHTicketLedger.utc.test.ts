/**
 * U72 – Lưu vé trong ngày trên thiết bị để khách mở lại (REQ-TICKET-04).
 * Mã được kiểm thử: src/lib/ledger/ticket-ledger.ts#recordTicketLedgerEntry
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet FE Khách hàng, bảng U72.
 */
import { recordTicketLedgerEntry, TICKET_LEDGER_STORAGE_KEY } from '@/lib/ledger/ticket-ledger';

const TODAY = '2026-12-24';

function entry(ticketCode: string, minute = 0, overrides: Record<string, unknown> = {}) {
  return {
    ticketCode,
    tenantCode: 'pk-alpha',
    workDate: TODAY,
    serviceName: 'Khám tổng quát',
    customerType: 'WALK_IN' as const,
    recordedAt: `2026-12-24T08:${String(minute).padStart(2, '0')}:00.000Z`,
    ...overrides,
  };
}

function seed(partitions: Record<string, unknown[]>) {
  localStorage.setItem(TICKET_LEDGER_STORAGE_KEY, JSON.stringify({ v: 1, partitions }));
}

function stored(): Record<string, Array<Record<string, unknown>>> {
  return JSON.parse(localStorage.getItem(TICKET_LEDGER_STORAGE_KEY) ?? '{"partitions":{}}')
    .partitions;
}

const codes = (list: Array<{ ticketCode: string }>) => list.map((item) => item.ticketCode);

describe('U72 - recordTicketLedgerEntry(entry, options)', () => {
  beforeEach(() => localStorage.clear());
  afterEach(() => jest.restoreAllMocks());

  it('UTCID01 [N] Vé đầu tiên trong ngày được lưu vào phân vùng cơ sở + ngày', () => {
    expect(codes(recordTicketLedgerEntry(entry('A-001')))).toEqual(['A-001']);
    expect(codes(stored()['pk-alpha::2026-12-24'] as never)).toEqual(['A-001']);
  });

  it('UTCID02 [A] Mã vé rỗng không được lưu', () => {
    expect(recordTicketLedgerEntry(entry('   '))).toEqual([]);
    expect(localStorage.getItem(TICKET_LEDGER_STORAGE_KEY)).toBeNull();
  });

  it('UTCID03 [A] Ngày làm việc sai định dạng "24/12/2026" không được lưu', () => {
    expect(recordTicketLedgerEntry(entry('A-001', 0, { workDate: '24/12/2026' }))).toEqual([]);
    expect(localStorage.getItem(TICKET_LEDGER_STORAGE_KEY)).toBeNull();
  });

  it('UTCID04 [A] Trình duyệt chặn localStorage: trả danh sách rỗng, không làm hỏng trang', () => {
    jest.spyOn(window, 'localStorage', 'get').mockImplementation(() => {
      throw new DOMException('blocked', 'SecurityError');
    });
    expect(recordTicketLedgerEntry(entry('A-001'))).toEqual([]);
  });

  it('UTCID05 [N] Vé mới nhất đứng đầu danh sách', () => {
    recordTicketLedgerEntry(entry('A-001', 1));
    expect(codes(recordTicketLedgerEntry(entry('B-002', 5)))).toEqual(['B-002', 'A-001']);
  });

  it('UTCID06 [N] Ghi lại cùng mã vé không tạo bản ghi trùng, giữ thời điểm mới nhất', () => {
    recordTicketLedgerEntry(entry('A-001', 1));
    const result = recordTicketLedgerEntry(entry('A-001', 9));
    expect(result).toHaveLength(1);
    expect(result[0].recordedAt).toBe('2026-12-24T08:09:00.000Z');
  });

  it('UTCID07 [N] Vé của ngày hôm trước cùng cơ sở bị xóa khi ghi vé hôm nay', () => {
    seed({ 'pk-alpha::2026-12-23': [entry('A-099', 0, { workDate: '2026-12-23' })] });
    recordTicketLedgerEntry(entry('A-001'));
    expect(Object.keys(stored())).toEqual(['pk-alpha::2026-12-24']);
  });

  it('UTCID08 [N] Vé của cơ sở khác được giữ nguyên, không lẫn vào kết quả', () => {
    seed({ 'bv-tam-duc::2026-12-24': [entry('C-007', 0, { tenantCode: 'bv-tam-duc' })] });
    expect(codes(recordTicketLedgerEntry(entry('A-001')))).toEqual(['A-001']);
    expect(codes(stored()['bv-tam-duc::2026-12-24'] as never)).toEqual(['C-007']);
  });

  it('UTCID09 [B] Đúng 10 vé trong ngày: giữ đủ 10', () => {
    for (let index = 1; index <= 9; index += 1) recordTicketLedgerEntry(entry(`A-${index}`, index));
    expect(recordTicketLedgerEntry(entry('A-10', 10))).toHaveLength(10);
  });

  it('UTCID10 [B] Vé thứ 11: chỉ giữ 10 vé mới nhất, bỏ vé cũ nhất', () => {
    for (let index = 1; index <= 10; index += 1) recordTicketLedgerEntry(entry(`A-${index}`, index));
    const result = codes(recordTicketLedgerEntry(entry('A-11', 11)));
    expect(result).toHaveLength(10);
    expect(result[0]).toBe('A-11');
    expect(result).not.toContain('A-1');
  });

  it('UTCID11 [A] Dữ liệu đã lưu bị hỏng (không phải JSON): khởi tạo lại và lưu vé mới', () => {
    localStorage.setItem(TICKET_LEDGER_STORAGE_KEY, '{hong');
    expect(codes(recordTicketLedgerEntry(entry('A-001')))).toEqual(['A-001']);
    expect(Object.keys(stored())).toEqual(['pk-alpha::2026-12-24']);
  });

  it('UTCID12 [A] Bộ nhớ trình duyệt đầy (QuotaExceededError): vẫn trả danh sách, không ném lỗi', () => {
    jest.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('full', 'QuotaExceededError');
    });
    expect(codes(recordTicketLedgerEntry(entry('A-001')))).toEqual(['A-001']);
  });

  it('UTCID13 [N] Không lưu feedbackToken, họ tên, SĐT dù được truyền kèm', () => {
    recordTicketLedgerEntry(
      entry('A-001', 0, {
        feedbackToken: 'fb-bi-mat',
        customerName: 'Nguyễn Thị Hồng',
        customerPhone: '0912345678',
      })
    );
    const raw = localStorage.getItem(TICKET_LEDGER_STORAGE_KEY) ?? '';
    expect(raw).toContain('A-001');
    expect(raw).not.toMatch(/fb-bi-mat|Nguyễn Thị Hồng|0912345678/);
  });

  it('UTCID14 [N] Không truyền recordedAt thì lấy thời điểm hiện tại', () => {
    jest.useFakeTimers({ now: new Date('2026-12-24T10:15:00.000Z') });
    try {
      const [saved] = recordTicketLedgerEntry(entry('A-001', 0, { recordedAt: undefined }));
      expect(saved.recordedAt).toBe('2026-12-24T10:15:00.000Z');
    } finally {
      jest.useRealTimers();
    }
  });
});
