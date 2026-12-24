/**
 * U64 – Trang callback OIDC: đổi mã xác thực và điều hướng theo vai trò (REQ-AUTH-03, REQ-AUTH-09).
 * Mã được kiểm thử: src/features/auth/oidc-callback-client.tsx#OidcCallbackClient
 * (repo NextTurn frontend, branch main, commit 1c7035c).
 * Mỗi `it` ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F12 Frontend, bảng U64.
 * next/navigation được giả lập; BFF /api/auth/token và /api/auth/logout qua jest.spyOn(global.fetch).
 */
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { StrictMode } from 'react';

import { OidcCallbackClient } from '@/features/auth/oidc-callback-client';

const mockReplace = jest.fn();
let mockSearchParams = new URLSearchParams();

jest.mock('next/navigation', () => ({
  useRouter: () => ({ replace: mockReplace }),
  useSearchParams: () => mockSearchParams,
}));

function jsonResponse(status: number, payload: unknown): Response {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { 'content-type': 'application/json' },
  });
}

function successPayload(
  redirectPath: string,
  user: { primaryRole?: string; roles?: string[]; tenantCode?: string | null } = {}
) {
  return {
    success: true,
    data: {
      user: {
        userId: 'user-ta-1',
        email: 'admin@pk-alpha.vn',
        fullName: 'Nguyễn Văn An',
        primaryRole: 'TENANT_ADMIN',
        roles: ['TENANT_ADMIN'],
        tenantCode: 'pk-alpha',
        ...user,
      },
      redirectPath,
    },
  };
}

function tokenCalls(fetchSpy: jest.SpyInstance) {
  return fetchSpy.mock.calls.filter(([url]) => url === '/api/auth/token');
}

function logoutCalls(fetchSpy: jest.SpyInstance) {
  return fetchSpy.mock.calls.filter(([url]) => url === '/api/auth/logout');
}

async function expectRecoveryAlert(title: string) {
  const alert = await screen.findByRole('alert');
  expect(alert).toHaveTextContent(title);
  expect(screen.getByRole('link', { name: 'Quay lại chọn cơ sở' })).toHaveAttribute(
    'href',
    '/login'
  );
  return alert;
}

describe('U64 - OidcCallbackClient() (oidc-callback-client.tsx)', () => {
  beforeEach(() => {
    mockReplace.mockReset();
    mockSearchParams = new URLSearchParams();
  });

  afterEach(() => {
    jest.restoreAllMocks();
  });

  it('UTCID01 [N] Mã hợp lệ, BFF trả redirectPath "/pk-alpha/tenant" → router.replace tới cổng quản trị cơ sở', async () => {
    mockSearchParams = new URLSearchParams('code=code-tenant-admin');
    const fetchSpy = jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(jsonResponse(200, successPayload('/pk-alpha/tenant')));

    render(<OidcCallbackClient />);

    await waitFor(() => expect(mockReplace).toHaveBeenCalledWith('/pk-alpha/tenant'));
    const init = tokenCalls(fetchSpy)[0]?.[1];
    expect(init?.method).toBe('POST');
    expect(init?.body).toBe(
      JSON.stringify({
        code: 'code-tenant-admin',
        redirectUri: `${window.location.origin}/auth/callback`,
      })
    );
  });

  it('UTCID02 [N] SUPERADMIN (không gắn cơ sở) → router.replace("/admin")', async () => {
    mockSearchParams = new URLSearchParams('code=code-superadmin');
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(
        200,
        successPayload('/admin', { primaryRole: 'SUPERADMIN', roles: ['SUPERADMIN'], tenantCode: null })
      )
    );

    render(<OidcCallbackClient />);

    await waitFor(() => expect(mockReplace).toHaveBeenCalledWith('/admin'));
  });

  it('UTCID03 [N] StrictMode gắn effect hai lần nhưng chỉ đổi mã một lần', async () => {
    mockSearchParams = new URLSearchParams('code=code-tenant-admin');
    const fetchSpy = jest
      .spyOn(global, 'fetch')
      .mockResolvedValue(jsonResponse(200, successPayload('/pk-alpha/tenant')));

    render(
      <StrictMode>
        <OidcCallbackClient />
      </StrictMode>
    );

    await waitFor(() => expect(mockReplace).toHaveBeenCalledWith('/pk-alpha/tenant'));
    expect(tokenCalls(fetchSpy)).toHaveLength(1);
  });

  it('UTCID04 [A] ?error=access_denied → "Bạn đã hủy đăng nhập", gọi đăng xuất phiên cũ, không đổi mã', async () => {
    mockSearchParams = new URLSearchParams('error=access_denied');
    const fetchSpy = jest.spyOn(global, 'fetch').mockResolvedValue(jsonResponse(200, { success: true }));

    render(<OidcCallbackClient />);

    await expectRecoveryAlert('Bạn đã hủy đăng nhập');
    await waitFor(() => expect(logoutCalls(fetchSpy)).toHaveLength(1));
    expect(tokenCalls(fetchSpy)).toHaveLength(0);
    expect(mockReplace).not.toHaveBeenCalled();
  });

  it('UTCID05 [A] Có cả ?error=access_denied và ?code → ưu tiên lỗi, không đổi mã', async () => {
    mockSearchParams = new URLSearchParams('error=access_denied&code=code-tenant-admin');
    const fetchSpy = jest.spyOn(global, 'fetch').mockResolvedValue(jsonResponse(200, { success: true }));

    render(<OidcCallbackClient />);

    await expectRecoveryAlert('Bạn đã hủy đăng nhập');
    expect(tokenCalls(fetchSpy)).toHaveLength(0);
  });

  it('UTCID06 [A] ?error=server_error → "Đăng nhập chưa hoàn tất"', async () => {
    mockSearchParams = new URLSearchParams('error=server_error');
    jest.spyOn(global, 'fetch').mockResolvedValue(jsonResponse(200, { success: true }));

    render(<OidcCallbackClient />);

    await expectRecoveryAlert('Đăng nhập chưa hoàn tất');
  });

  it('UTCID07 [B] ?error chỉ gồm khoảng trắng được bỏ qua, vẫn đổi mã', async () => {
    mockSearchParams = new URLSearchParams('error=%20%20&code=code-tenant-admin');
    const fetchSpy = jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(jsonResponse(200, successPayload('/pk-alpha/tenant')));

    render(<OidcCallbackClient />);

    await waitFor(() => expect(mockReplace).toHaveBeenCalledWith('/pk-alpha/tenant'));
    expect(tokenCalls(fetchSpy)).toHaveLength(1);
  });

  it('UTCID08 [A] Thiếu ?code → "Thiếu mã xác thực" và xóa phiên cũ', async () => {
    const fetchSpy = jest.spyOn(global, 'fetch').mockResolvedValue(jsonResponse(200, { success: true }));

    render(<OidcCallbackClient />);

    await expectRecoveryAlert('Thiếu mã xác thực');
    await waitFor(() => expect(logoutCalls(fetchSpy)).toHaveLength(1));
    expect(tokenCalls(fetchSpy)).toHaveLength(0);
  });

  it('UTCID09 [B] ?code chỉ gồm khoảng trắng → "Thiếu mã xác thực"', async () => {
    mockSearchParams = new URLSearchParams('code=%20%20%20');
    const fetchSpy = jest.spyOn(global, 'fetch').mockResolvedValue(jsonResponse(200, { success: true }));

    render(<OidcCallbackClient />);

    await expectRecoveryAlert('Thiếu mã xác thực');
    expect(tokenCalls(fetchSpy)).toHaveLength(0);
  });

  it('UTCID10 [A] Lỗi mạng khi gọi BFF → "Lỗi kết nối xác thực"', async () => {
    mockSearchParams = new URLSearchParams('code=code-tenant-admin');
    jest.spyOn(global, 'fetch').mockRejectedValueOnce(new TypeError('Failed to fetch'));

    render(<OidcCallbackClient />);

    await expectRecoveryAlert('Lỗi kết nối xác thực');
    expect(mockReplace).not.toHaveBeenCalled();
  });

  it('UTCID11 [A] Tài khoản khách END_USER (403 AUTH_010) → "Tài khoản không có quyền truy cập"', async () => {
    mockSearchParams = new URLSearchParams('code=code-end-user');
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(403, { success: false, errorCode: 'AUTH_010', message: 'END_USER' })
    );

    render(<OidcCallbackClient />);

    const alert = await expectRecoveryAlert('Tài khoản không có quyền truy cập');
    expect(alert).toHaveTextContent('Tài khoản khách hàng không thể đăng nhập vào cổng quản lý nhân sự');
    expect(mockReplace).not.toHaveBeenCalled();
  });

  it('UTCID12 [A] Mã hết hạn (401 AUTH_005) → "Mã xác thực đã hết hạn", hướng dẫn đăng nhập lại', async () => {
    mockSearchParams = new URLSearchParams('code=code-expired');
    jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(jsonResponse(401, { success: false, errorCode: 'AUTH_005', message: 'x' }));

    render(<OidcCallbackClient />);

    const alert = await expectRecoveryAlert('Mã xác thực đã hết hạn');
    expect(alert).toHaveTextContent('Vui lòng quay lại và đăng nhập lại.');
    expect(screen.queryByRole('button', { name: 'Thử lại' })).toBeNull();
  });

  it('UTCID13 [A] BFF trả 502 dạng HTML → "Xác thực thất bại" với thông báo mặc định', async () => {
    mockSearchParams = new URLSearchParams('code=code-tenant-admin');
    jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(new Response('<html>Bad gateway</html>', { status: 502 }));

    render(<OidcCallbackClient />);

    const alert = await expectRecoveryAlert('Xác thực thất bại');
    expect(alert).toHaveTextContent('Không thể hoàn tất đăng nhập. Vui lòng quay lại và thử lại.');
  });

  it('UTCID14 [A] Thông báo lỗi từ máy chủ (chứa HTML) không được đưa lên màn hình', async () => {
    mockSearchParams = new URLSearchParams('code=code-tenant-admin');
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(
      jsonResponse(400, {
        success: false,
        errorCode: 'AUTH_007',
        message: '<img src=x onerror="window.__xss=1">',
      })
    );

    const { container } = render(<OidcCallbackClient />);

    const alert = await expectRecoveryAlert('Phiên xác thực không hợp lệ');
    expect(alert).not.toHaveTextContent('onerror');
    expect(container.querySelector('img')).toBeNull();
  });

  it('UTCID15 [A] redirectPath "//evil.example" bị bỏ qua, chỉ điều hướng theo vai trò', async () => {
    mockSearchParams = new URLSearchParams('code=code-tenant-admin');
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(jsonResponse(200, successPayload('//evil.example')));

    render(<OidcCallbackClient />);

    await waitFor(() => expect(mockReplace).toHaveBeenCalled());
    expect(mockReplace.mock.calls).toEqual([['/pk-alpha/tenant']]);
  });

  it('UTCID16 [A] redirectPath tuyệt đối "https://evil.example/…" bị bỏ qua, chỉ điều hướng theo vai trò', async () => {
    mockSearchParams = new URLSearchParams('code=code-tenant-admin');
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(jsonResponse(200, successPayload('https://evil.example/pk-alpha')));

    render(<OidcCallbackClient />);

    await waitFor(() => expect(mockReplace).toHaveBeenCalled());
    expect(mockReplace.mock.calls).toEqual([['/pk-alpha/tenant']]);
  });

  it('UTCID17 [A] redirectPath "/\\evil.example" (trình duyệt hiểu là //evil.example) bị bỏ qua, chỉ điều hướng theo vai trò', async () => {
    mockSearchParams = new URLSearchParams('code=code-tenant-admin');
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(jsonResponse(200, successPayload('/\\evil.example')));

    render(<OidcCallbackClient />);

    await waitFor(() => expect(mockReplace).toHaveBeenCalled());
    expect(mockReplace.mock.calls).toEqual([['/pk-alpha/tenant']]);
  });

  it('UTCID18 [A] BFF 200 nhưng thiếu thông tin người dùng → "Không thể xác định cổng làm việc phù hợp"', async () => {
    mockSearchParams = new URLSearchParams('code=code-tenant-admin');
    jest.spyOn(global, 'fetch').mockResolvedValueOnce(jsonResponse(200, { success: true, data: {} }));

    render(<OidcCallbackClient />);

    const alert = await expectRecoveryAlert('Xác thực thất bại');
    expect(alert).toHaveTextContent('Không thể xác định cổng làm việc phù hợp cho tài khoản này.');
  });

  it('UTCID19 [A] TENANT_ADMIN không có mã cơ sở → không điều hướng, báo không xác định được cổng', async () => {
    mockSearchParams = new URLSearchParams('code=code-tenant-admin');
    jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(jsonResponse(200, successPayload('/pk-alpha/tenant', { tenantCode: null })));

    render(<OidcCallbackClient />);

    await expectRecoveryAlert('Xác thực thất bại');
    expect(mockReplace).not.toHaveBeenCalled();
  });

  it('UTCID20 [N] Keycloak gián đoạn (503 AUTH_011) → bấm "Thử lại" đổi mã lần nữa và vào được cổng', async () => {
    mockSearchParams = new URLSearchParams('code=code-tenant-admin');
    const fetchSpy = jest
      .spyOn(global, 'fetch')
      .mockResolvedValueOnce(jsonResponse(503, { success: false, errorCode: 'AUTH_011', message: 'x' }))
      .mockResolvedValueOnce(jsonResponse(200, successPayload('/pk-alpha/tenant')));

    render(<OidcCallbackClient />);

    await expectRecoveryAlert('Dịch vụ đăng nhập tạm gián đoạn');
    fireEvent.click(screen.getByRole('button', { name: 'Thử lại' }));
    await waitFor(() => expect(mockReplace).toHaveBeenCalledWith('/pk-alpha/tenant'));
    expect(tokenCalls(fetchSpy)).toHaveLength(2);
  });
});
