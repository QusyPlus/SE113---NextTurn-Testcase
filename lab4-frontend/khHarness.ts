/**
 * Hỗ trợ chung cho các file F04, F05, F06, F08, F10 (nhóm Khách hàng) – không chứa ca kiểm thử.
 * Dùng lại e2e/support/e2e-harness.ts của repo frontend (backend giả lập + Next.js thật) và bổ sung:
 *  - onBackend(method, path, handler): thay câu trả lời của backend giả lập cho một API trong một ca
 *    (ví dụ trả đúng lỗi TICKET_012 như backend thật) mà không sửa mã của repo;
 *  - backendDown / backendUp: mô phỏng máy chủ mất kết nối, kể cả các luồng SSE đang mở.
 */
import http, { type IncomingMessage, type ServerResponse } from 'node:http';

import { expect, type Page } from '@playwright/test';

import {
  type E2eServerHandle,
  type MockAppointmentRecord,
  type MockPublicTicketRecord,
  startE2eServers,
  type StartE2eServersOptions,
} from '../support/e2e-harness';

export interface BackendCall {
  method: string;
  path: string;
  query: URLSearchParams;
  body: Record<string, unknown>;
}

export interface BackendReply {
  status: number;
  body: unknown;
}

type Handler = (call: BackendCall) => BackendReply;

export interface KhServers extends E2eServerHandle {
  /** Các lời gọi đã được handler của ca kiểm thử xử lý. */
  calls: BackendCall[];
  onBackend: (method: string, path: string | RegExp, handler: Handler) => void;
  backendDown: () => void;
  /** Cắt các luồng SSE đang mở nhưng máy chủ vẫn hoạt động. */
  cutStreams: () => void;
  backendUp: () => void;
  reset: () => void;
}

async function readBody(request: IncomingMessage): Promise<Record<string, unknown>> {
  const chunks: Buffer[] = [];
  for await (const chunk of request) chunks.push(chunk as Buffer);
  try {
    return JSON.parse(Buffer.concat(chunks).toString('utf8')) as Record<string, unknown>;
  } catch {
    return {};
  }
}

export async function startKhServers(options: StartE2eServersOptions = {}): Promise<KhServers> {
  const overrides: Array<{ method: string; path: string | RegExp; handler: Handler }> = [];
  const calls: BackendCall[] = [];
  const openResponses = new Set<ServerResponse>();
  let isDown = false;

  // http.createServer đầu tiên do harness gọi chính là backend giả lập: bọc thêm lớp ghi đè.
  const originalCreateServer = http.createServer;
  let wrapped = false;
  const patched = ((listener: (req: IncomingMessage, res: ServerResponse) => void) => {
    if (wrapped) {
      // Máy chủ thứ hai là cổng trung gian (reverse proxy): ghi nhớ kết nối để cắt luồng SSE khi cần.
      return originalCreateServer((request, response) => {
        if (request.url?.startsWith('/api/v1/')) {
          openResponses.add(response);
          response.on('close', () => openResponses.delete(response));
        }
        listener(request, response);
      });
    }
    wrapped = true;
    return originalCreateServer(async (request, response) => {
      const url = new URL(request.url ?? '/', 'http://localhost');
      if (isDown) {
        request.socket.destroy();
        return;
      }
      openResponses.add(response);
      response.on('close', () => openResponses.delete(response));
      const match = overrides.find(
        (item) =>
          item.method === request.method &&
          (typeof item.path === 'string'
            ? item.path === url.pathname
            : item.path.test(url.pathname))
      );
      if (!match) {
        listener(request, response);
        return;
      }
      const call: BackendCall = {
        method: request.method ?? 'GET',
        path: url.pathname,
        query: url.searchParams,
        body: await readBody(request),
      };
      calls.push(call);
      const reply = match.handler(call);
      response.writeHead(reply.status, { 'Content-Type': 'application/json' });
      response.end(JSON.stringify(reply.body));
    });
  }) as typeof http.createServer;

  http.createServer = patched;
  let servers: E2eServerHandle;
  try {
    servers = await startE2eServers(options);
  } finally {
    http.createServer = originalCreateServer;
  }

  return {
    ...servers,
    calls,
    onBackend: (method, path, handler) => {
      overrides.unshift({ method, path, handler });
    },
    backendDown: () => {
      isDown = true;
      for (const response of openResponses) response.destroy();
    },
    cutStreams: () => {
      for (const response of openResponses) response.destroy();
    },
    backendUp: () => {
      isDown = false;
    },
    reset: () => {
      isDown = false;
      overrides.length = 0;
      calls.length = 0;
      servers.resetState();
    },
  };
}

export const ok = (data: unknown, status = 200): BackendReply => ({
  status,
  body: { status, success: true, data },
});

/** Đúng dạng BaseResponse.error(status, message, errorCode) của backend: không có data. */
export const fail = (status: number, errorCode: string, message: string): BackendReply => ({
  status,
  body: { status, success: false, errorCode, message },
});

export function isoDay(offsetDays: number): string {
  return new Date(Date.now() + offsetDays * 86_400_000).toISOString().slice(0, 10);
}

export function appointment(overrides: Partial<MockAppointmentRecord> = {}): MockAppointmentRecord {
  const workDate = isoDay(1);
  return {
    id: 'appt-1',
    appointmentCode: 'APT-20261225-0001',
    tenantCode: 'pk-alpha',
    tenantName: 'Phòng khám Alpha',
    serviceId: 'svc-1',
    serviceCode: 'SVC-0001',
    serviceName: 'Khám tổng quát',
    slotId: `slot-${workDate}-0900`,
    workDate,
    slotStart: '09:00:00',
    slotEnd: '09:30:00',
    customerName: 'Nguyễn Thị Hồng',
    customerPhone: '0912345678',
    customerEmail: 'hong@example.vn',
    requestedProviderId: null,
    requestedProviderName: null,
    qrToken: 'qr-bi-mat',
    status: 'CONFIRMED',
    canModify: true,
    createdAt: new Date().toISOString(),
    ...overrides,
  };
}

export function ticket(
  ticketCode: string,
  overrides: Partial<MockPublicTicketRecord> = {}
): MockPublicTicketRecord {
  return {
    ticketCode,
    sequenceNumber: Number(ticketCode.replace(/\D/g, '')),
    workDate: localDay(),
    serviceId: 'svc-1',
    serviceCode: 'SVC-0001',
    serviceName: 'Khám tổng quát',
    serviceStandardDuration: 15,
    appointmentCode: null,
    receptionPointId: 'rp-main',
    receptionPointName: 'Quầy tiếp đón sảnh chính',
    counterLabel: null,
    recallCount: 0,
    version: 1,
    autoCompleted: false,
    actualDuration: null,
    customerType: 'WALK_IN',
    status: 'WAITING',
    currentServingNumber: 'A-001',
    queuePosition: 3,
    peopleAheadCount: 2,
    estimatedWaitMinutes: 30,
    approachingTurnAlert: false,
    feedbackToken: null,
    feedbackExpiresAt: null,
    issuedAt: new Date().toISOString(),
    calledAt: null,
    servedAt: null,
    completedAt: null,
    customerName: 'Nguyễn Thị Hồng',
    customerPhone: '0912345678',
    providerName: 'Bác sĩ Lan',
    ...overrides,
  };
}

/** Ngày theo giờ máy (giống formatLocalWorkDate của ứng dụng). */
export function localDay(): string {
  const now = new Date();
  return [now.getFullYear(), now.getMonth() + 1, now.getDate()]
    .map((part) => String(part).padStart(2, '0'))
    .join('-');
}

/** Màu nền thực tế của phần tử, đọc qua canvas để có dạng RGBA thống nhất. */
export async function backgroundRgb(page: Page, selector: string): Promise<number[]> {
  return page
    .locator(selector)
    .first()
    .evaluate((element) => {
      const canvas = document.createElement('canvas');
      const context = canvas.getContext('2d')!;
      context.fillStyle = getComputedStyle(element).backgroundColor;
      context.fillRect(0, 0, 1, 1);
      return Array.from(context.getImageData(0, 0, 1, 1).data);
    });
}

/** Trả về các nút / liên kết hiển thị có vùng chạm nhỏ hơn 44×44 px. */
export async function smallTouchTargets(page: Page): Promise<string[]> {
  return page.evaluate(() =>
    Array.from(document.querySelectorAll('main a, main button, main input, main textarea'))
      .map((element) => ({ element, box: element.getBoundingClientRect() }))
      .filter(({ box }) => box.width > 0 && box.height > 0)
      .filter(({ box }) => Math.round(box.width) < 44 || Math.round(box.height) < 44)
      .map(
        ({ element, box }) =>
          `${element.textContent?.trim() || element.id}: ${Math.round(box.width)}×${Math.round(box.height)}`
      )
  );
}

export async function lookUpAppointment(
  page: Page,
  baseUrl: string,
  code = 'APT-20261225-0001',
  phone = '0912345678'
): Promise<void> {
  await page.goto(`${baseUrl}/pk-alpha/appointments/lookup`);
  await page.getByLabel('Mã lịch hẹn').fill(code);
  await page.getByLabel('Số điện thoại').fill(phone);
  await page.getByRole('button', { name: 'Tra cứu lịch hẹn' }).click();
}

/** Mở trang đặt lịch và đi tới bước 2 (lưới khung giờ) của ngày chỉ định. */
export async function openSlotGrid(page: Page, baseUrl: string, day = isoDay(1)): Promise<void> {
  await page.goto(`${baseUrl}/pk-alpha/book?serviceId=svc-1`);
  await pickDate(page, day);
  await expect(page.getByRole('switch', { name: 'Đặt cho người khác' })).toBeVisible();
}

export async function pickDate(page: Page, day: string): Promise<void> {
  const group = page.getByRole('radiogroup', { name: 'Chọn ngày hẹn' });
  await expect(group).toBeVisible({ timeout: 15_000 });
  await expect(page.getByText('Đang kiểm tra ngày còn khung giờ trống...')).toHaveCount(0, {
    timeout: 15_000,
  });
  const radio = group.getByRole('radio', { name: new RegExp(day) });
  if ((await radio.count()) === 0) {
    await page.getByRole('button', { name: 'Tháng sau' }).click();
  }
  await expect(radio).toBeEnabled({ timeout: 15_000 });
  await radio.click();
}

export async function verifyEmailOtp(page: Page, email = 'hong@example.vn'): Promise<void> {
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Email nhận mã').fill(email);
  await dialog.getByRole('button', { name: 'Gửi mã xác minh' }).click();
  await dialog.getByLabel('Mã xác minh (6 chữ số)').fill('123456');
  await dialog.getByRole('button', { name: 'Xác nhận mã' }).click();
}

/** Đi hết bước 1–2 và giữ chỗ khung 09:00, dừng ở biểu mẫu thông tin liên hệ (bước 3). */
export async function holdSlotAndOpenForm(page: Page, baseUrl: string): Promise<void> {
  await openSlotGrid(page, baseUrl);
  await page.getByRole('button', { name: /09:00 - 09:30/ }).click();
  await verifyEmailOtp(page);
  await expect(page.getByLabel('Họ và tên')).toBeVisible({ timeout: 15_000 });
}

export async function fillContact(page: Page, phone = '0912345678'): Promise<void> {
  await page.getByLabel('Họ và tên').fill('Nguyễn Thị Hồng');
  await page.getByLabel('Số điện thoại liên hệ').fill(phone);
  await page.getByLabel('Nhập lại số điện thoại').fill(phone);
  await page.getByRole('checkbox', { name: /Tôi xác nhận số điện thoại này/ }).check();
}
