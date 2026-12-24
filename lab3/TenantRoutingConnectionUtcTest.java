package com.nextturn.lab3;

import com.nextturn.exception.tenant.TenantErrorCode;
import com.nextturn.exception.tenant.TenantException;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.infrastructure.multitenancy.TenantRoutingDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U65 – Cấp kết nối CSDL đúng schema của tổ chức; tổ chức không có schema → 404 và trả kết nối về pool (REQ-AUTH-01, cô lập dữ liệu).
 * Mã được kiểm thử: com.nextturn.infrastructure.multitenancy.TenantRoutingDataSource#getConnection (repo NextTurn, branch main, commit c62c6f7).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F12 Xác thực, bảng U65.
 */
@DisplayName("U65 - TenantRoutingDataSource.getConnection()")
class TenantRoutingConnectionUtcTest {

    private Connection connection;
    private DataSource pool;
    private TenantRoutingDataSource routing;

    @BeforeEach
    void setUp() throws SQLException {
        connection = mock(Connection.class);
        pool = mock(DataSource.class);
        when(pool.getConnection()).thenReturn(connection);
        when(pool.getConnection("app", "app-pass")).thenReturn(connection);
        routing = new TenantRoutingDataSource(pool);
        TenantContextHolder.clear();
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    private void switchFails(SQLException e) throws SQLException {
        doThrow(e).when(connection).setCatalog(anyString());
    }

    private void assertTenantNotFound(String code) throws SQLException {
        TenantException ex = assertThrows(TenantException.class, () -> routing.getConnection());
        assertEquals(TenantErrorCode.TENANT_NOT_FOUND.code(), ex.getCode());
        assertEquals(404, ex.getHttpStatus().value());
        assertTrue(ex.getMessage().contains(code), ex.getMessage());
        verify(connection).close();
    }

    @Test
    @DisplayName("UTCID01 [N] Có tổ chức pk-alpha → chuyển sang schema tenant_pk-alpha, giữ kết nối mở")
    void utcid01_schemaCuaToChuc() throws SQLException {
        TenantContextHolder.setTenantCode("pk-alpha");
        assertSame(connection, routing.getConnection());
        verify(connection).setCatalog("tenant_pk-alpha");
        verify(connection, never()).close();
    }

    @Test
    @DisplayName("UTCID02 [N] Không có tổ chức → schema trung tâm nextturn_master")
    void utcid02_schemaTrungTam() throws SQLException {
        assertSame(connection, routing.getConnection());
        verify(connection).setCatalog("nextturn_master");
    }

    @Test
    @DisplayName("UTCID03 [B] Mã tổ chức chỉ có khoảng trắng → schema trung tâm")
    void utcid03_maToanKhoangTrang() throws SQLException {
        TenantContextHolder.setTenantCode("   ");
        routing.getConnection();
        verify(connection).setCatalog("nextturn_master");
    }

    @Test
    @DisplayName("UTCID04 [B] Mã có khoảng trắng và chữ hoa được chuẩn hóa")
    void utcid04_chuanHoaMa() throws SQLException {
        TenantContextHolder.setTenantCode("  PK-Alpha ");
        routing.getConnection();
        verify(connection).setCatalog("tenant_pk-alpha");
    }

    @Test
    @DisplayName("UTCID05 [B] Máy chủ dùng locale Thổ Nhĩ Kỳ: \"CLINIC\" vẫn thành clinic")
    void utcid05_localeThoNhiKy() throws SQLException {
        Locale old = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            TenantContextHolder.setTenantCode("CLINIC");
            routing.getConnection();
        } finally {
            Locale.setDefault(old);
        }
        verify(connection).setCatalog("tenant_clinic");
    }

    @Test
    @DisplayName("UTCID06 [A] Schema không tồn tại (MySQL 1049) → TENANT_001 404, đóng kết nối")
    void utcid06_schemaKhongTonTai() throws SQLException {
        TenantContextHolder.setTenantCode("khong-ton-tai");
        switchFails(new SQLException("Unknown database", "42000", 1049));
        assertTenantNotFound("khong-ton-tai");
    }

    @Test
    @DisplayName("UTCID07 [A] Driver không trả mã 1049 nhưng thông báo \"Unknown database\" → vẫn là TENANT_001")
    void utcid07_nhanBietQuaThongBao() throws SQLException {
        TenantContextHolder.setTenantCode("khong-ton-tai");
        switchFails(new SQLException("UNKNOWN DATABASE 'tenant_khong-ton-tai'"));
        assertTenantNotFound("khong-ton-tai");
    }

    @Test
    @DisplayName("UTCID08 [A] Lỗi SQL khác (1044 từ chối quyền) → IllegalStateException, đóng kết nối")
    void utcid08_loiSqlKhac() throws SQLException {
        TenantContextHolder.setTenantCode("pk-alpha");
        SQLException sql = new SQLException("Access denied for user", "42000", 1044);
        switchFails(sql);
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> routing.getConnection());
        assertSame(sql, ex.getCause());
        verify(connection).close();
    }

    @Test
    @DisplayName("UTCID09 [B] Lỗi SQL không có thông báo (null) → không NullPointerException")
    void utcid09_thongBaoNull() throws SQLException {
        TenantContextHolder.setTenantCode("pk-alpha");
        switchFails(new SQLException((String) null));
        assertThrows(IllegalStateException.class, () -> routing.getConnection());
        verify(connection).close();
    }

    @Test
    @DisplayName("UTCID10 [A] Thiếu schema trung tâm → lỗi hệ thống, không báo nhầm \"không tìm thấy tổ chức\"")
    void utcid10_thieuSchemaTrungTam() throws SQLException {
        switchFails(new SQLException("Unknown database 'nextturn_master'", "42000", 1049));
        assertThrows(IllegalStateException.class, () -> routing.getConnection());
        verify(connection).close();
    }

    @Test
    @DisplayName("UTCID11 [A] Đóng kết nối cũng lỗi → vẫn trả TENANT_001, lỗi đóng nằm trong suppressed")
    void utcid11_dongKetNoiLoi() throws SQLException {
        TenantContextHolder.setTenantCode("khong-ton-tai");
        switchFails(new SQLException("Unknown database", "42000", 1049));
        SQLException closeEx = new SQLException("close failed");
        doThrow(closeEx).when(connection).close();
        TenantException ex = assertThrows(TenantException.class, () -> routing.getConnection());
        assertArrayEquals(new Throwable[]{closeEx}, ex.getSuppressed());
    }

    @Test
    @DisplayName("UTCID12 [A] getConnection(user, password) cũng đóng kết nối khi schema không tồn tại")
    void utcid12_bienTheCoTaiKhoan() throws SQLException {
        TenantContextHolder.setTenantCode("khong-ton-tai");
        switchFails(new SQLException("Unknown database", "42000", 1049));
        assertThrows(TenantException.class, () -> routing.getConnection("app", "app-pass"));
        verify(connection).close();
    }
}
