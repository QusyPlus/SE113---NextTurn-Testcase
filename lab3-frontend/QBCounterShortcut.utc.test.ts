/**
 * U82 – Nhận diện phím tắt điều phối tại quầy (UI-02, REQ-QC-01, REQ-QC-02, REQ-QC-04).
 * Mã được kiểm thử: src/features/counter/counter-keyboard-shortcuts.ts#resolveCounterShortcut
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet "FE Quầy - Báo cáo", bảng U82.
 * Hàm thuần; phần tử đích dựng bằng jsdom.
 */
import { resolveCounterShortcut } from '@/features/counter/counter-keyboard-shortcuts';

function element(html: string, selector: string): Element {
  document.body.innerHTML = html;
  const found = document.body.querySelector(selector);
  if (!found) {
    throw new Error(`Không dựng được phần tử ${selector}`);
  }
  return found;
}

describe('U82 - resolveCounterShortcut(event, activeElement)', () => {
  afterEach(() => {
    document.body.innerHTML = '';
  });

  it('UTCID01 [N] Phím cách trên nền trang → gọi số tiếp theo', () => {
    expect(resolveCounterShortcut({ key: ' ', target: document.body }, document.body)).toBe(
      'call-next'
    );
  });

  it('UTCID02 [N] Phím r → gọi lại', () => {
    expect(resolveCounterShortcut({ key: 'r' })).toBe('recall');
  });

  it('UTCID03 [N] Phím s → tiếp nhận phục vụ (phím riêng của giao diện)', () => {
    expect(resolveCounterShortcut({ key: 's' })).toBe('serve');
  });

  it('UTCID04 [N] Phím c → hoàn thành', () => {
    expect(resolveCounterShortcut({ key: 'c' })).toBe('complete');
  });

  it('UTCID05 [N] Phím n → vắng mặt', () => {
    expect(resolveCounterShortcut({ key: 'n' })).toBe('no-show');
  });

  it('UTCID06 [N] Phím t → chuyển chuyên môn theo UI-02', () => {
    // UI-02 mục 4: "T (chuyển chuyên môn)".
    expect(resolveCounterShortcut({ key: 't' })).toBe('serve');
  });

  it('UTCID07 [B] Chữ hoa R khi bật Caps Lock → gọi lại', () => {
    expect(resolveCounterShortcut({ key: 'R' })).toBe('recall');
  });

  it('UTCID08 [A] Phím không thuộc danh sách (x) → null', () => {
    expect(resolveCounterShortcut({ key: 'x' })).toBeNull();
  });

  it('UTCID09 [A] Giữ phím cách (repeat) → null, không gọi số liên tục', () => {
    expect(resolveCounterShortcut({ key: ' ', repeat: true })).toBeNull();
  });

  it('UTCID10 [A] Đang gõ tiếng Việt qua bộ gõ (isComposing) → null', () => {
    expect(resolveCounterShortcut({ key: 'r', isComposing: true })).toBeNull();
  });

  it('UTCID11 [A] Ctrl+R (tải lại trang) → null', () => {
    expect(resolveCounterShortcut({ key: 'r', ctrlKey: true })).toBeNull();
  });

  it('UTCID12 [A] Shift+N → null', () => {
    expect(resolveCounterShortcut({ key: 'N', shiftKey: true })).toBeNull();
  });

  it('UTCID13 [A] Đang gõ trong ô nhập (target = input) → null', () => {
    const input = element('<input id="quay" />', '#quay');
    expect(resolveCounterShortcut({ key: 'n', target: input })).toBeNull();
  });

  it('UTCID14 [A] Con trỏ đang ở textarea (activeElement) → null', () => {
    const textarea = element('<textarea id="ghi-chu"></textarea>', '#ghi-chu');
    expect(resolveCounterShortcut({ key: 'c', target: document.body }, textarea)).toBeNull();
  });

  it('UTCID15 [A] Phần tử con của vùng contenteditable → null', () => {
    const child = element('<div contenteditable="true"><b id="chu">a</b></div>', '#chu');
    expect(resolveCounterShortcut({ key: 'r', target: child })).toBeNull();
  });

  it('UTCID16 [A] Phím cách khi đang chọn một nút → null, nhường cho nút', () => {
    const button = element('<button id="nut">Gọi lại</button>', '#nut');
    expect(resolveCounterShortcut({ key: ' ', target: button }, button)).toBeNull();
  });

  it('UTCID17 [B] Phím chữ r khi đang chọn một nút → vẫn gọi lại', () => {
    const button = element('<button id="nut">Làm mới</button>', '#nut');
    expect(resolveCounterShortcut({ key: 'r', target: button }, button)).toBe('recall');
  });

  it('UTCID18 [B] Trình duyệt chỉ báo code = "Space" → gọi số tiếp theo', () => {
    expect(resolveCounterShortcut({ key: 'Unidentified', code: 'Space' })).toBe('call-next');
  });

  it('UTCID19 [A] Phím cách trên phần tử con của liên kết → null', () => {
    const icon = element('<a href="/pk-alpha/counter/qr"><span id="icon"></span></a>', '#icon');
    expect(resolveCounterShortcut({ key: ' ', target: icon })).toBeNull();
  });
});
