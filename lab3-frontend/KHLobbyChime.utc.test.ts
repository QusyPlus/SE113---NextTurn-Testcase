/**
 * U74 – Quyết định phát chuông gọi số trên màn hình sảnh (UI-03, REQ-NOTI-03).
 * Mã được kiểm thử: src/features/lobby/lobby-chime.ts#LobbyChimeController.handleStreamEvent
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet FE Khách hàng, bảng U74.
 * Web Audio và đồng hồ được giả lập qua options của lớp.
 */
import { LobbyChimeController, type WebAudioContextLike } from '@/features/lobby/lobby-chime';

function setup({ failing = false } = {}) {
  let nowMs = 10_000;
  const startTone = jest.fn();
  const context: WebAudioContextLike = {
    state: 'running',
    currentTime: 0,
    destination: {},
    resume: async () => undefined,
    createOscillator: () => {
      if (failing) throw new Error('audio device lost');
      return {
        type: 'sine',
        frequency: { setValueAtTime: jest.fn() },
        connect: jest.fn(),
        start: startTone,
        stop: jest.fn(),
      };
    },
    createGain: () => ({
      gain: { setValueAtTime: jest.fn(), exponentialRampToValueAtTime: jest.fn() },
      connect: jest.fn(),
    }),
  };
  const controller = new LobbyChimeController({
    createAudioContext: () => context,
    now: () => nowMs,
  });
  return {
    controller,
    startTone,
    advance: (ms: number) => {
      nowMs += ms;
    },
  };
}

const event = (eventName: string, lastEventId: string, isReset = false) => ({
  eventName,
  lastEventId,
  isReset,
});

describe('U74 - LobbyChimeController.handleStreamEvent(event)', () => {
  it('UTCID01 [N] Gọi số mới phát chuông "called" gồm 2 nốt', async () => {
    const { controller, startTone } = setup();
    await controller.unlock();
    expect(controller.handleStreamEvent(event('TICKET_CALLED', 'b.1'))).toBe('called');
    expect(startTone).toHaveBeenCalledTimes(2);
  });

  it('UTCID02 [N] Gọi lại phát chuông "recalled" gồm 3 nốt, khác chuông gọi mới', async () => {
    const { controller, startTone } = setup();
    await controller.unlock();
    expect(controller.handleStreamEvent(event('TICKET_RECALLED', 'b.1'))).toBe('recalled');
    expect(startTone).toHaveBeenCalledTimes(3);
  });

  it('UTCID03 [N] Khung khởi tạo (reset) không phát chuông', async () => {
    const { controller, startTone } = setup();
    await controller.unlock();
    expect(controller.handleStreamEvent(event('INITIAL_DISPLAY', 'b.1', true))).toBeNull();
    expect(startTone).not.toHaveBeenCalled();
  });

  it('UTCID04 [N] Sự kiện hoàn tất lượt phục vụ không phát chuông', async () => {
    const { controller, startTone } = setup();
    await controller.unlock();
    expect(controller.handleStreamEvent(event('TICKET_COMPLETED', 'b.1'))).toBeNull();
    expect(startTone).not.toHaveBeenCalled();
  });

  it('UTCID05 [A] Sự kiện phát lại cùng mã (sau khi nối lại) không phát chuông lần hai', async () => {
    const { controller, advance } = setup();
    await controller.unlock();
    controller.handleStreamEvent(event('TICKET_CALLED', 'b.1'));
    advance(5_000);
    expect(controller.handleStreamEvent(event('TICKET_CALLED', 'b.1'))).toBeNull();
  });

  it('UTCID06 [N] Sau khi reset, mã sự kiện đã gặp được chấp nhận lại', async () => {
    const { controller, advance } = setup();
    await controller.unlock();
    controller.handleStreamEvent(event('TICKET_CALLED', 'b.1'));
    controller.handleStreamEvent(event('INITIAL_DISPLAY', 'b.2', true));
    advance(5_000);
    expect(controller.handleStreamEvent(event('TICKET_CALLED', 'b.1'))).toBe('called');
  });

  it('UTCID07 [A] Chưa bấm "Bật âm thanh" thì không phát chuông', () => {
    const { controller, startTone } = setup();
    expect(controller.handleStreamEvent(event('TICKET_CALLED', 'b.1'))).toBeNull();
    expect(startTone).not.toHaveBeenCalled();
  });

  it('UTCID08 [N] Đã tắt tiếng (mute) thì không phát chuông', async () => {
    const { controller } = setup();
    await controller.unlock();
    controller.mute();
    expect(controller.handleStreamEvent(event('TICKET_CALLED', 'b.1'))).toBeNull();
  });

  it('UTCID09 [B] Lượt gọi thứ hai sau 1499 ms bị gộp, không phát chuông', async () => {
    const { controller, advance } = setup();
    await controller.unlock();
    controller.handleStreamEvent(event('TICKET_CALLED', 'b.1'));
    advance(1_499);
    expect(controller.handleStreamEvent(event('TICKET_CALLED', 'b.2'))).toBeNull();
  });

  it('UTCID10 [B] Lượt gọi thứ hai sau đúng 1500 ms được phát chuông', async () => {
    const { controller, advance } = setup();
    await controller.unlock();
    controller.handleStreamEvent(event('TICKET_CALLED', 'b.1'));
    advance(1_500);
    expect(controller.handleStreamEvent(event('TICKET_CALLED', 'b.2'))).toBe('called');
  });

  it('UTCID11 [B] Sự kiện không có mã vẫn phát chuông và không bị coi là trùng', async () => {
    const { controller, advance } = setup();
    await controller.unlock();
    expect(controller.handleStreamEvent(event('TICKET_CALLED', ''))).toBe('called');
    advance(2_000);
    expect(controller.handleStreamEvent(event('TICKET_CALLED', ''))).toBe('called');
  });

  it('UTCID12 [A] Thiết bị âm thanh lỗi: trả null, không làm treo màn hình sảnh', async () => {
    const { controller } = setup({ failing: true });
    await controller.unlock();
    expect(controller.handleStreamEvent(event('TICKET_CALLED', 'b.1'))).toBeNull();
  });

  it('UTCID13 [B] Mã thứ 501 đẩy mã cũ nhất ra khỏi sổ, mã thứ 2 vẫn được nhớ', async () => {
    const { controller, advance } = setup();
    await controller.unlock();
    for (let index = 1; index <= 501; index += 1) {
      controller.handleStreamEvent(event('TICKET_CALLED', `b.${index}`));
    }
    advance(5_000);
    expect(controller.handleStreamEvent(event('TICKET_CALLED', 'b.2'))).toBeNull();
    expect(controller.handleStreamEvent(event('TICKET_CALLED', 'b.1'))).toBe('called');
  });
});
