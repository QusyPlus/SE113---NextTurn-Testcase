package com.nextturn.lab3;

import com.nextturn.entity.CentralAllowedDomain;
import com.nextturn.service.auth.impl.CustomerAuthServiceImpl;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * U23 – Kiểm tra tên miền được phép nhúng widget (REQ-AUTH-06).
 * Mã được kiểm thử: com.nextturn.service.auth.impl.CustomerAuthServiceImpl#isDomainWhitelisted (repo NextTurn, branch main, commit 01ea0f6).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F12 Xác thực, bảng U23.
 */
@DisplayName("U23 - CustomerAuthServiceImpl.isDomainWhitelisted(candidateDomain, allowedDomains)")
class DomainWhitelistUtcTest {

    private static CentralAllowedDomain domain(String name) {
        return CentralAllowedDomain.builder().tenantId("tenant-001").domainName(name).build();
    }

    private static List<CentralAllowedDomain> domains(String... names) {
        List<CentralAllowedDomain> list = new ArrayList<>();
        for (String name : names) {
            list.add(domain(name));
        }
        return list;
    }

    @Test
    @DisplayName("UTCID01 [A] Tên miền null")
    void utcid01_tenMienNull() {
        assertFalse(CustomerAuthServiceImpl.isDomainWhitelisted(null, domains("booking.pkalpha.vn")));
    }

    @Test
    @DisplayName("UTCID02 [B] Tên miền rỗng")
    void utcid02_tenMienRong() {
        assertFalse(CustomerAuthServiceImpl.isDomainWhitelisted("", domains("booking.pkalpha.vn")));
    }

    @Test
    @DisplayName("UTCID03 [B] Tên miền chỉ có khoảng trắng")
    void utcid03_tenMienChiCoKhoangTrang() {
        assertFalse(CustomerAuthServiceImpl.isDomainWhitelisted("   ", domains("booking.pkalpha.vn")));
    }

    @Test
    @DisplayName("UTCID04 [B] Cơ sở chưa đăng ký tên miền nào (danh sách rỗng)")
    void utcid04_coSoChuaDangKyTenMienNao() {
        assertFalse(CustomerAuthServiceImpl.isDomainWhitelisted("booking.pkalpha.vn", domains()));
    }

    @Test
    @DisplayName("UTCID05 [A] Danh sách tên miền null")
    void utcid05_danhSachTenMienNull() {
        assertFalse(CustomerAuthServiceImpl.isDomainWhitelisted("booking.pkalpha.vn", (List<?>) null));
    }

    @Test
    @DisplayName("UTCID06 [N] Khớp chính xác")
    void utcid06_khopChinhXac() {
        assertTrue(CustomerAuthServiceImpl.isDomainWhitelisted("booking.pkalpha.vn", domains("booking.pkalpha.vn")));
    }

    @Test
    @DisplayName("UTCID07 [B] Khác hoa thường và có khoảng trắng hai đầu")
    void utcid07_khacHoaThuongVaCoKhoangTrangHai() {
        assertTrue(CustomerAuthServiceImpl.isDomainWhitelisted("  Booking.PKAlpha.vn ", domains(" booking.pkalpha.vn ")));
    }

    @Test
    @DisplayName("UTCID08 [B] Bỏ qua số cổng của trang gọi")
    void utcid08_boQuaSoCongCuaTrangGoi() {
        assertTrue(CustomerAuthServiceImpl.isDomainWhitelisted("localhost:3000", domains("localhost")));
    }

    @Test
    @DisplayName("UTCID09 [B] Mục đăng ký có cổng khác cổng trang gọi vẫn khớp (bỏ cổng cả hai phía)")
    void utcid09_mucDangKyCoCongKhacCongTrang() {
        assertTrue(CustomerAuthServiceImpl.isDomainWhitelisted("localhost:3000", domains("localhost:8080")));
    }

    @Test
    @DisplayName("UTCID10 [N] Tên miền có scheme https://")
    void utcid10_tenMienCoSchemeHttps() {
        assertTrue(CustomerAuthServiceImpl.isDomainWhitelisted("https://booking.pkalpha.vn", domains("booking.pkalpha.vn")));
    }

    @Test
    @DisplayName("UTCID11 [N] Tên miền có đường dẫn và query")
    void utcid11_tenMienCoDuongDanVaQuery() {
        assertTrue(CustomerAuthServiceImpl.isDomainWhitelisted("booking.pkalpha.vn/dat-lich?ma=1", domains("booking.pkalpha.vn")));
    }

    @Test
    @DisplayName("UTCID12 [B] URL đầy đủ: scheme viết hoa, cổng và đường dẫn")
    void utcid12_urlDayDuSchemeVietHoaCongVa() {
        assertTrue(CustomerAuthServiceImpl.isDomainWhitelisted("HTTPS://Booking.PKAlpha.vn:8443/widget/embed", domains("booking.pkalpha.vn")));
    }

    @Test
    @DisplayName("UTCID13 [A] Danh sách chỉ có phần tử null")
    void utcid13_danhSachChiCoPhanTuNull() {
        assertFalse(CustomerAuthServiceImpl.isDomainWhitelisted("booking.pkalpha.vn", Arrays.asList((Object) null)));
    }

    @Test
    @DisplayName("UTCID14 [B] Phần tử null đứng trước mục khớp")
    void utcid14_phanTuNullDungTruocMucKhop() {
        assertTrue(CustomerAuthServiceImpl.isDomainWhitelisted("booking.pkalpha.vn", Arrays.asList(null, domain("booking.pkalpha.vn"))));
    }

    @Test
    @DisplayName("UTCID15 [N] Danh sách kiểu String")
    void utcid15_danhSachKieuString() {
        assertTrue(CustomerAuthServiceImpl.isDomainWhitelisted("booking.pkalpha.vn", List.of("booking.pkalpha.vn")));
    }

    @Test
    @DisplayName("UTCID16 [A] Phần tử kiểu khác (StringBuilder) được so bằng toString()")
    void utcid16_phanTuKieuKhacStringbuilderDuocSoBang() {
        assertTrue(CustomerAuthServiceImpl.isDomainWhitelisted("booking.pkalpha.vn", List.of(new StringBuilder("booking.pkalpha.vn"))));
    }

    @Test
    @DisplayName("UTCID17 [A] Mục đăng ký có domainName null")
    void utcid17_mucDangKyCoDomainnameNull() {
        assertFalse(CustomerAuthServiceImpl.isDomainWhitelisted("booking.pkalpha.vn", domains((String) null)));
    }

    @Test
    @DisplayName("UTCID18 [B] Mục đăng ký có domainName chỉ là khoảng trắng")
    void utcid18_mucDangKyCoDomainnameChiLaKhoang() {
        assertFalse(CustomerAuthServiceImpl.isDomainWhitelisted("booking.pkalpha.vn", domains("   ")));
    }

    @Test
    @DisplayName("UTCID19 [N] Cơ sở cho phép mọi tên miền \"*\"")
    void utcid19_coSoChoPhepMoiTenMien() {
        assertTrue(CustomerAuthServiceImpl.isDomainWhitelisted("anything.com", domains("*")));
    }

    @Test
    @DisplayName("UTCID20 [N] Tên miền lạ")
    void utcid20_tenMienLa() {
        assertFalse(CustomerAuthServiceImpl.isDomainWhitelisted("evil.com", domains("booking.pkalpha.vn")));
    }

    @Test
    @DisplayName("UTCID21 [A] Tên miền con khi chỉ đăng ký tên miền gốc (không wildcard)")
    void utcid21_tenMienConKhiChiDangKyTen() {
        assertFalse(CustomerAuthServiceImpl.isDomainWhitelisted("shop.pkalpha.vn", domains("pkalpha.vn")));
    }

    @Test
    @DisplayName("UTCID22 [N] Tên miền con khớp *.pkalpha.vn")
    void utcid22_tenMienConKhopPkalphaVn() {
        assertTrue(CustomerAuthServiceImpl.isDomainWhitelisted("shop.pkalpha.vn", domains("*.pkalpha.vn")));
    }

    @Test
    @DisplayName("UTCID23 [B] Tên miền con nhiều cấp khớp *.pkalpha.vn")
    void utcid23_tenMienConNhieuCapKhopPkalphaVn() {
        assertTrue(CustomerAuthServiceImpl.isDomainWhitelisted("a.b.pkalpha.vn", domains("*.pkalpha.vn")));
    }

    @Test
    @DisplayName("UTCID24 [B] Wildcard có cổng, trang gọi có scheme, cổng và đường dẫn")
    void utcid24_wildcardCoCongTrangGoiCoSchemeCong() {
        assertTrue(CustomerAuthServiceImpl.isDomainWhitelisted("https://shop.pkalpha.vn:443/dat-lich", domains("*.pkalpha.vn:443")));
    }

    @Test
    @DisplayName("UTCID25 [B] Tên miền gốc không khớp *.pkalpha.vn")
    void utcid25_tenMienGocKhongKhopPkalphaVn() {
        assertFalse(CustomerAuthServiceImpl.isDomainWhitelisted("pkalpha.vn", domains("*.pkalpha.vn")));
    }

    @Test
    @DisplayName("UTCID26 [A] Tên miền giả mạo có đuôi trùng (evilpkalpha.vn) bị từ chối")
    void utcid26_tenMienGiaMaoCoDuoiTrungEvilpkalpha() {
        assertFalse(CustomerAuthServiceImpl.isDomainWhitelisted("evilpkalpha.vn", domains("*.pkalpha.vn")));
    }

    @Test
    @DisplayName("UTCID27 [A] Giả mạo đuôi trùng kèm scheme, cổng và đường dẫn")
    void utcid27_giaMaoDuoiTrungKemSchemeCongVa() {
        assertFalse(CustomerAuthServiceImpl.isDomainWhitelisted("https://evilpkalpha.vn:8080/x", domains("*.pkalpha.vn")));
    }

    @Test
    @DisplayName("UTCID28 [B] Chỉ có dấu chấm trước tên miền gốc (\".pkalpha.vn\")")
    void utcid28_chiCoDauChamTruocTenMienGoc() {
        assertFalse(CustomerAuthServiceImpl.isDomainWhitelisted(".pkalpha.vn", domains("*.pkalpha.vn")));
    }
}
