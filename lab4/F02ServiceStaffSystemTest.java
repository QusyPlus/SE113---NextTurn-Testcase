package com.nextturn.lab4;

import com.fasterxml.jackson.databind.JsonNode;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
import com.nextturn.enums.ServiceStatus;
import com.nextturn.enums.StaffRole;
import com.nextturn.enums.StaffStatus;
import com.nextturn.enums.TenantStatus;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Lab 4 – Thực thi test hộp đen F02 Dịch vụ và nhân viên (REQ-SVC-01 … 04, REQ-STAFF-01 … 03) ở mức API trên hệ thống thật.
 * Repo NextTurn (backend), branch main, commit 5a9c615; MySQL 8.4 + Valkey 8.0 (Testcontainers), Keycloak giả lập.
 * Nguồn ca kiểm thử: "01_NextTurn_BlackBoxTest.xlsx", sheet F02. Mỗi phương thức ứng với một ca F02-xxx.
 */
@DisplayName("F02 - Dịch vụ và nhân viên (System Test, mức API)")
class F02ServiceStaffSystemTest extends Lab4SystemTestSupport {

    private static final String SERVICES = "/api/v1/services";
    private static final String STAFF = "/api/v1/staff";

    private String admin;
    private TenantService khamTongQuat;
    private TenantService xetNghiemMau;
    private TenantService tuVanKetQua;
    private TenantService tiemPhong;
    private TenantStaff hong;
    private TenantStaff minh;

    @BeforeEach
    void seedF02() {
        seedTenant(PK_ALPHA, "Phòng khám Alpha", TenantStatus.ACTIVE, 20);
        seedSettings(PK_ALPHA, 0, 30, 2);
        khamTongQuat = seedService(PK_ALPHA, "SVC-0001", "Khám tổng quát", 15, 150000, ServiceStatus.ACTIVE);
        xetNghiemMau = seedService(PK_ALPHA, "SVC-0002", "Xét nghiệm máu", 10, 90000, ServiceStatus.ACTIVE);
        tuVanKetQua = seedService(PK_ALPHA, "SVC-0003", "Tư vấn kết quả", 20, 100000, ServiceStatus.ACTIVE);
        tiemPhong = seedService(PK_ALPHA, "SVC-0004", "Tiêm phòng", 10, 200000, ServiceStatus.ACTIVE);
        seedService(PK_ALPHA, "SVC-0005", "Xét nghiệm nước tiểu", 10, 80000, ServiceStatus.INACTIVE);
        seedStaff(PK_ALPHA, "STAFF-0001", "Quản Trị Alpha", "admin@pkalpha.vn", "0900000001",
                StaffRole.ADMIN, StaffStatus.ACTIVE, "kc-admin");
        hong = seedStaff(PK_ALPHA, "STAFF-0002", "Nguyễn Thị Hồng", "hong@pkalpha.vn", "0901111111",
                StaffRole.SPECIALIST, StaffStatus.ACTIVE, null);
        minh = seedStaff(PK_ALPHA, "STAFF-0003", "Vũ Quốc Minh", "minh@pkalpha.vn", "0902222222",
                StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-minh");
        assign(PK_ALPHA, hong, khamTongQuat);
        admin = tenantAdmin(PK_ALPHA);
    }

    /** "Nguyễn Thị Hồng" có 3 cuộc hẹn sắp tới của dịch vụ "Khám tổng quát" (ngày mai 08:00–08:45). */
    private void seedHongWithThreeAppointments() throws Exception {
        LocalDate tomorrow = LocalDate.now().plusDays(1);
        MvcResult shift = createShift(admin, hong.getId(), khamTongQuat.getId(), tomorrow, "08:00:00", "09:00:00");
        assertThat(status(shift)).as(describe(shift)).isEqualTo(201);
        JsonNode slots = adminSlots(admin, khamTongQuat.getId(), tomorrow);
        holdAndBook(PK_ALPHA, findSlot(slots, "08:00").path("id").asText(), "Khách Một", "0981000001");
        holdAndBook(PK_ALPHA, findSlot(slots, "08:15").path("id").asText(), "Khách Hai", "0981000002");
        holdAndBook(PK_ALPHA, findSlot(slots, "08:30").path("id").asText(), "Khách Ba", "0981000003");
    }

    private Map<String, Object> serviceBody(String name, Object duration, Object price) {
        return map("serviceName", name, "standardDuration", duration, "price", price);
    }

    private Map<String, Object> staffBody(String name, String email, String phone, String role) {
        return map("fullName", name, "email", email, "phoneNumber", phone, "role", role);
    }

    private boolean serviceExists(String name) {
        return executeInTenant(PK_ALPHA, () -> serviceRepository.existsByServiceNameIgnoreCaseAndIsDeletedFalse(name));
    }

    // ================================================================
    // Kiểm tra dữ liệu nhập (Validation)
    // ================================================================

    @Test
    @DisplayName("F02-005 Tên dịch vụ tại biên độ dài 2 / 3 / 255 / 256 ký tự")
    void f02_005_tenDichVuTaiBienDoDai() throws Exception {
        MvcResult r2 = post(SERVICES, admin, null, serviceBody("Ab", 15, 100000));
        MvcResult r3 = post(SERVICES, admin, null, serviceBody("Abc", 15, 100000));
        MvcResult r255 = post(SERVICES, admin, null, serviceBody("D".repeat(255), 15, 100000));
        MvcResult r256 = post(SERVICES, admin, null, serviceBody("E".repeat(256), 15, 100000));

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(r2)).as("2 ký tự: %s", describe(r2)).isEqualTo(400);
        soft.assertThat(status(r3)).as("3 ký tự: %s", describe(r3)).isEqualTo(201);
        soft.assertThat(status(r255)).as("255 ký tự (SRS REQ-SVC-01: 3–255): %s", describe(r255)).isEqualTo(201);
        soft.assertThat(status(r256)).as("256 ký tự: %s", describe(r256)).isEqualTo(400);
        soft.assertAll();
    }

    @Test
    @DisplayName("F02-006 Tên dịch vụ trùng \"Khám tổng quát\" (khác hoa thường, thừa khoảng trắng) bị từ chối HTTP 409")
    void f02_006_tenDichVuTrung() throws Exception {
        MvcResult same = post(SERVICES, admin, null, serviceBody("Khám tổng quát", 15, 150000));
        MvcResult upper = post(SERVICES, admin, null, serviceBody("  KHÁM TỔNG QUÁT  ", 15, 150000));

        SoftAssertions soft = new SoftAssertions();
        for (MvcResult r : List.of(same, upper)) {
            soft.assertThat(status(r)).as(describe(r)).isEqualTo(409);
            soft.assertThat(message(r)).contains("đã tồn tại trong danh mục này. Vui lòng nhập tên khác.");
        }
        soft.assertThat(executeInTenant(PK_ALPHA, () -> serviceRepository.countByIsDeletedFalse())).isEqualTo(5L);
        soft.assertAll();
    }

    @Test
    @DisplayName("F02-007 T_standard 0 và -5 bị từ chối, T_standard = 1 lưu được")
    void f02_007_tStandardTaiBienDuoi() throws Exception {
        MvcResult r0 = post(SERVICES, admin, null, serviceBody("Dịch vụ T không", 0, 100000));
        MvcResult rNeg = post(SERVICES, admin, null, serviceBody("Dịch vụ T âm", -5, 100000));
        MvcResult r1 = post(SERVICES, admin, null, serviceBody("Dịch vụ T một phút", 1, 100000));

        assertThat(status(r0)).as(describe(r0)).isEqualTo(400);
        assertThat(status(rNeg)).as(describe(rNeg)).isEqualTo(400);
        assertThat(status(r1)).as(describe(r1)).isEqualTo(201);
        assertThat(data(r1).path("standardDuration").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("F02-008 Đơn giá âm bị từ chối, đơn giá 0 (miễn phí) lưu được")
    void f02_008_donGiaAmVaMienPhi() throws Exception {
        MvcResult neg = post(SERVICES, admin, null, serviceBody("Dịch vụ giá âm", 15, -1000));
        MvcResult free = post(SERVICES, admin, null, serviceBody("Dịch vụ miễn phí", 15, 0));

        assertThat(status(neg)).as(describe(neg)).isEqualTo(400);
        assertThat(serviceExists("Dịch vụ giá âm")).isFalse();
        assertThat(status(free)).as(describe(free)).isEqualTo(201);
        assertThat(data(free).path("price").decimalValue()).isZero();
    }

    @Test
    @DisplayName("F02-009 Họ tên nhân sự: 1 / 2 / 100 / 101 ký tự, có chữ số, có ký tự đặc biệt")
    void f02_009_hoTenNhanSuTaiBienVaKyTuKhongHopLe() throws Exception {
        MvcResult r1 = post(STAFF, admin, null, staffBody("A", "f9a@pkalpha.vn", "0903000001", "COUNTER"));
        MvcResult r2 = post(STAFF, admin, null, staffBody("An", "f9b@pkalpha.vn", "0903000002", "COUNTER"));
        MvcResult r100 = post(STAFF, admin, null, staffBody("A".repeat(100), "f9c@pkalpha.vn", "0903000003", "COUNTER"));
        MvcResult r101 = post(STAFF, admin, null, staffBody("A".repeat(101), "f9d@pkalpha.vn", "0903000004", "COUNTER"));
        MvcResult digit = post(STAFF, admin, null, staffBody("Nguyen Van 2", "f9e@pkalpha.vn", "0903000005", "COUNTER"));
        MvcResult special = post(STAFF, admin, null, staffBody("An@123", "f9f@pkalpha.vn", "0903000006", "COUNTER"));

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(r1)).as("1 ký tự: %s", describe(r1)).isEqualTo(400);
        soft.assertThat(status(r2)).as("2 ký tự: %s", describe(r2)).isEqualTo(201);
        soft.assertThat(status(r100)).as("100 ký tự: %s", describe(r100)).isEqualTo(201);
        soft.assertThat(status(r101)).as("101 ký tự: %s", describe(r101)).isEqualTo(400);
        soft.assertThat(status(digit)).as("\"Nguyen Van 2\": %s", describe(digit)).isEqualTo(400);
        soft.assertThat(status(special)).as("\"An@123\": %s", describe(special)).isEqualTo(400);
        soft.assertAll();
    }

    @Test
    @DisplayName("F02-010 SĐT nhân sự: 9 chữ số, 10 chữ số, có chữ cái, 11 chữ số")
    void f02_010_sdtNhanSu() throws Exception {
        MvcResult r9 = post(STAFF, admin, null, staffBody("Lê Văn Chín", "f10a@pkalpha.vn", "090123456", "COUNTER"));
        MvcResult r10 = post(STAFF, admin, null, staffBody("Lê Văn Mười", "f10b@pkalpha.vn", "0901234567", "COUNTER"));
        MvcResult rChar = post(STAFF, admin, null, staffBody("Lê Văn Chữ", "f10c@pkalpha.vn", "09012345ab", "COUNTER"));
        MvcResult r11 = post(STAFF, admin, null, staffBody("Lê Văn Mười Một", "f10d@pkalpha.vn", "09012345678", "COUNTER"));

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(r9)).as("9 chữ số: %s", describe(r9)).isEqualTo(400);
        soft.assertThat(status(r10)).as("10 chữ số: %s", describe(r10)).isEqualTo(201);
        soft.assertThat(data(r10).path("phoneNumber").asText()).isEqualTo("0901234567");
        soft.assertThat(status(rChar)).as("Có chữ cái: %s", describe(rChar)).isEqualTo(400);
        soft.assertThat(status(r11)).as("11 chữ số: %s", describe(r11)).isEqualTo(400);
        soft.assertAll();
    }

    @Test
    @DisplayName("F02-011 Email hoặc SĐT trùng với \"Nguyễn Thị Hồng\" bị từ chối HTTP 409")
    void f02_011_emailHoacSdtNhanSuBiTrung() throws Exception {
        String expected = "Email hoặc số điện thoại này đã được đăng ký bởi một nhân viên khác trong hệ thống.";
        MvcResult dupEmail = post(STAFF, admin, null, staffBody("Trần Văn Trùng", "hong@pkalpha.vn", "0904000001", "COUNTER"));
        MvcResult dupPhone = post(STAFF, admin, null, staffBody("Trần Văn Trùng", "trung@pkalpha.vn", "0901111111", "COUNTER"));

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(dupEmail)).as(describe(dupEmail)).isEqualTo(409);
        soft.assertThat(message(dupEmail)).isEqualTo(expected);
        soft.assertThat(status(dupPhone)).as(describe(dupPhone)).isEqualTo(409);
        soft.assertThat(message(dupPhone)).isEqualTo(expected);
        soft.assertAll();
    }

    @Test
    @DisplayName("F02-012 Phân công chuyên viên với danh sách dịch vụ rỗng bị từ chối")
    void f02_012_chuyenVienChuaChonDichVu() throws Exception {
        MvcResult r = put(STAFF + "/" + hong.getId() + "/services", admin, null, map("serviceIds", List.of()));

        assertThat(status(r)).as(describe(r)).isEqualTo(400);
        assertThat(data(get(STAFF + "/" + hong.getId() + "/services", admin, null)).findValuesAsText("serviceName"))
                .as("Phân công cũ phải giữ nguyên").containsExactly("Khám tổng quát");
    }

    // ================================================================
    // Chức năng
    // ================================================================

    @Test
    @DisplayName("F02-013 Thêm dịch vụ \"Khám mắt QA\" thành công: mã SVC-0006, HOẠT ĐỘNG, 20 phút, 150.000 đ, HTTP 201")
    void f02_013_themDichVuThanhCong() throws Exception {
        MvcResult r = post(SERVICES, admin, null, serviceBody("Khám mắt QA", 20, 150000));

        assertThat(status(r)).as(describe(r)).isEqualTo(201);
        JsonNode d = data(r);
        assertThat(d.path("serviceCode").asText()).isEqualTo("SVC-0006");
        assertThat(d.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(d.path("standardDuration").asInt()).isEqualTo(20);
        assertThat(d.path("price").decimalValue()).isEqualByComparingTo("150000");
    }

    @Test
    @DisplayName("F02-014 Đổi T_standard \"Tư vấn kết quả\" 20 → 30: lịch hẹn đã xác nhận giữ nguyên, khung giờ trống chia lại 30 phút")
    void f02_014_suaThoiLuongChuanCuaDichVu() throws Exception {
        TenantStaff spec = seedStaff(PK_ALPHA, "STAFF-0010", "Trần Tư Vấn", "tuvan@pkalpha.vn", "0905000001",
                StaffRole.SPECIALIST, StaffStatus.ACTIVE, null);
        assign(PK_ALPHA, spec, tuVanKetQua);
        LocalDate d = LocalDate.now().plusDays(2);
        assertThat(status(createShift(admin, spec.getId(), tuVanKetQua.getId(), d, "08:00:00", "10:00:00"))).isEqualTo(201);
        JsonNode booked = holdAndBook(PK_ALPHA, findSlot(adminSlots(admin, tuVanKetQua.getId(), d), "08:00").path("id").asText(),
                "Khách Tư Vấn", "0981000010");

        MvcResult r = put(SERVICES + "/" + tuVanKetQua.getId(), admin, null, serviceBody("Tư vấn kết quả", 30, 100000));
        assertThat(status(r)).as(describe(r)).isEqualTo(200);
        assertThat(data(r).path("standardDuration").asInt()).isEqualTo(30);

        SoftAssertions soft = new SoftAssertions();
        JsonNode slots = adminSlots(admin, tuVanKetQua.getId(), d);
        JsonNode bookedSlot = findSlot(slots, "08:00");
        soft.assertThat(bookedSlot).as("Khung giờ của lịch hẹn đã xác nhận phải giữ nguyên").isNotNull();
        if (bookedSlot != null) {
            soft.assertThat(bookedSlot.path("slotEnd").asText()).startsWith("08:20");
        }
        JsonNode after = data(get("/api/v1/public/appointments/lookup?appointmentCode=" + booked.path("appointmentCode").asText()
                + "&customerPhone=0981000010", null, PK_ALPHA));
        soft.assertThat(after.path("status").asText()).as("Lịch hẹn đã xác nhận giữ nguyên trạng thái").isEqualTo("CONFIRMED");
        soft.assertThat(after.path("slotStart").asText()).as("Lịch hẹn đã xác nhận giữ nguyên giờ bắt đầu").startsWith("08:00");
        soft.assertThat(after.path("slotEnd").asText()).as("Lịch hẹn đã xác nhận giữ nguyên giờ kết thúc").startsWith("08:20");
        for (JsonNode s : slots) {
            if ("AVAILABLE".equals(s.path("status").asText())) {
                long minutes = Duration.between(LocalTime.parse(s.path("slotStart").asText()), LocalTime.parse(s.path("slotEnd").asText())).toMinutes();
                soft.assertThat(minutes).as("Khung giờ trống %s–%s phải được chia lại theo T = 30 phút",
                        s.path("slotStart").asText(), s.path("slotEnd").asText()).isEqualTo(30L);
            }
        }
        soft.assertAll();
    }

    @Test
    @DisplayName("F02-015 Xóa dịch vụ \"Khám tổng quát\" còn lịch hẹn đang chờ bị chặn")
    void f02_015_xoaDichVuConLichHenDangCho() throws Exception {
        seedHongWithThreeAppointments();

        MvcResult r = delete(SERVICES + "/" + khamTongQuat.getId(), admin, null);

        assertThat(status(r)).as(describe(r)).isEqualTo(409);
        assertThat(message(r)).startsWith("Dịch vụ này hiện đang có lịch hẹn hoặc vé chờ chưa hoàn tất");
        assertThat(serviceExists("Khám tổng quát")).isTrue();
    }

    @Test
    @DisplayName("F02-016 Chuyển \"Khám tổng quát\" sang TẠM NGƯNG: hiện ở bộ lọc Tạm ngưng, widget đặt lịch không còn hiển thị")
    void f02_016_chuyenDichVuSangTamNgung() throws Exception {
        MvcResult r = put(SERVICES + "/" + khamTongQuat.getId(), admin, null,
                map("serviceName", "Khám tổng quát", "standardDuration", 15, "price", 150000, "status", "INACTIVE"));

        assertThat(status(r)).as(describe(r)).isEqualTo(200);
        assertThat(data(r).path("status").asText()).isEqualTo("INACTIVE");
        assertThat(data(get(SERVICES + "?status=INACTIVE", admin, null)).findValuesAsText("serviceName")).contains("Khám tổng quát");
        assertThat(data(get("/api/v1/public/services", null, PK_ALPHA)).findValuesAsText("serviceName")).doesNotContain("Khám tổng quát");
    }

    @Test
    @DisplayName("F02-017 Xóa dịch vụ \"Tư vấn kết quả\" không có lịch hẹn: HTTP 200, xóa logic")
    void f02_017_xoaDichVuKhongCoLichHen() throws Exception {
        MvcResult r = delete(SERVICES + "/" + tuVanKetQua.getId(), admin, null);

        assertThat(status(r)).as(describe(r)).isEqualTo(200);
        assertThat(data(get(SERVICES, admin, null)).findValuesAsText("serviceName")).doesNotContain("Tư vấn kết quả");
        TenantService row = executeInTenant(PK_ALPHA, () -> serviceRepository.findById(tuVanKetQua.getId()).orElse(null));
        assertThat(row).as("Dữ liệu lịch sử vẫn còn (xóa logic)").isNotNull();
        assertThat(row.getIsDeleted()).isTrue();
    }

    @Test
    @DisplayName("F02-018 Tìm \"SVC-0002\", tìm \"xét nghiệm\", lọc Tạm ngưng trả đúng danh sách và tổng số")
    void f02_018_timKiemVaLocDichVu() throws Exception {
        MvcResult byCode = get(SERVICES + "?keyword=SVC-0002", admin, null);
        MvcResult byName = get(SERVICES + "?keyword=xét nghiệm", admin, null);
        MvcResult byStatus = get(SERVICES + "?status=INACTIVE", admin, null);

        assertThat(data(byCode).findValuesAsText("serviceCode")).containsExactly("SVC-0002");
        assertThat(json(byCode).path("pagination").path("totalElements").asLong()).isEqualTo(1);
        assertThat(data(byName).findValuesAsText("serviceName")).containsExactlyInAnyOrder("Xét nghiệm máu", "Xét nghiệm nước tiểu");
        assertThat(json(byName).path("pagination").path("totalElements").asLong()).isEqualTo(2);
        assertThat(data(byStatus).findValuesAsText("serviceName")).containsExactly("Xét nghiệm nước tiểu");
        assertThat(json(byStatus).path("pagination").path("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    @DisplayName("F02-019 Thêm nhân viên quầy \"Trần QA\": mã STAFF-xxxx, HOẠT ĐỘNG, tạo tài khoản Keycloak và gửi email kích hoạt")
    void f02_019_themNhanVienQuayThanhCong() throws Exception {
        when(keycloakTokenService.createStaffUser(eq(PK_ALPHA), eq("tranqa@pkalpha.vn"), eq("Trần QA"), any(), eq(StaffRole.COUNTER)))
                .thenReturn("kc-tran-qa");

        MvcResult r = post(STAFF, admin, null, staffBody("Trần QA", "tranqa@pkalpha.vn", "0906000001", "COUNTER"));

        assertThat(status(r)).as(describe(r)).isEqualTo(201);
        JsonNode d = data(r);
        assertThat(d.path("staffCode").asText()).matches("STAFF-\\d{4}");
        assertThat(d.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(d.path("role").asText()).isEqualTo("COUNTER");
        assertThat(d.path("keycloakUserId").asText()).isEqualTo("kc-tran-qa");
        verify(keycloakTokenService).addMemberToOrganization("org-pk-alpha", "kc-tran-qa");
        verify(emailService).sendStaffActivationEmail(eq("tranqa@pkalpha.vn"), eq("Trần QA"), any(), anyString());
    }

    @Test
    @DisplayName("F02-020 Thêm chuyên viên và phân công \"Tiêm phòng\", \"Xét nghiệm máu\": không tạo tài khoản đăng nhập, không gửi email kích hoạt")
    void f02_020_themChuyenVienVaPhanCongDichVu() throws Exception {
        MvcResult created = post(STAFF, admin, null, staffBody("Lê Thị Chuyên", "chuyen@pkalpha.vn", "0907000001", "SPECIALIST"));
        assertThat(status(created)).as(describe(created)).isEqualTo(201);
        String id = data(created).path("id").asText();

        MvcResult assigned = put(STAFF + "/" + id + "/services", admin, null,
                map("serviceIds", List.of(tiemPhong.getId(), xetNghiemMau.getId())));

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(assigned)).as(describe(assigned)).isEqualTo(200);
        soft.assertThat(data(assigned).path("assignedServices").size()).isEqualTo(2);
        soft.assertThat(data(created).path("keycloakUserId").isNull() || data(created).path("keycloakUserId").isMissingNode())
                .as("Chuyên viên không có tài khoản đăng nhập").isTrue();
        soft.assertThatCode(() -> verify(keycloakTokenService, never()).createStaffUser(any(), eq("chuyen@pkalpha.vn"), any(), any(), any()))
                .doesNotThrowAnyException();
        soft.assertThatCode(() -> verify(emailService, never()).sendStaffActivationEmail(eq("chuyen@pkalpha.vn"), any(), any(), any()))
                .as("Chuyên viên không đăng nhập nên không được nhận email kích hoạt / đặt mật khẩu").doesNotThrowAnyException();
        soft.assertAll();
    }

    @Test
    @DisplayName("F02-021 Vô hiệu hóa \"Vũ Quốc Minh\" (không có lịch hẹn): VÔ HIỆU HÓA, khóa tài khoản và đăng xuất phiên Keycloak")
    void f02_021_voHieuHoaNhanSuKhongCoLichHen() throws Exception {
        MvcResult r = put(STAFF + "/" + minh.getId(), admin, null, map("status", "INACTIVE"));

        assertThat(status(r)).as(describe(r)).isEqualTo(200);
        assertThat(data(r).path("status").asText()).isEqualTo("INACTIVE");
        verify(keycloakTokenService).updateUserStatusInKeycloak("kc-minh", false);
        verify(keycloakTokenService).logoutUserInKeycloak("kc-minh");
    }

    @Test
    @DisplayName("F02-022 Vô hiệu hóa \"Nguyễn Thị Hồng\" còn 3 cuộc hẹn tương lai bị chặn kèm cảnh báo số cuộc hẹn")
    void f02_022_voHieuHoaNhanSuConLichHenTuongLai() throws Exception {
        seedHongWithThreeAppointments();

        MvcResult r = put(STAFF + "/" + hong.getId(), admin, null, map("status", "INACTIVE"));

        assertThat(status(r)).as(describe(r)).isEqualTo(409);
        assertThat(message(r)).contains("3 cuộc hẹn");
        assertThat(executeInTenant(PK_ALPHA, () -> staffRepository.findById(hong.getId()).orElseThrow().getStatus()))
                .isEqualTo(StaffStatus.ACTIVE);
    }

    @Test
    @DisplayName("F02-024 Đổi vai trò nhân sự từ Nhân viên quầy sang Quản trị viên: cập nhật vai trò trên Keycloak")
    void f02_024_doiVaiTroNhanSu() throws Exception {
        TenantStaff pham = seedStaff(PK_ALPHA, "STAFF-0011", "Phạm Văn Quầy", "pham@pkalpha.vn", "0908000001",
                StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-pham");

        MvcResult r = put(STAFF + "/" + pham.getId(), admin, null, map("role", "ADMIN"));

        assertThat(status(r)).as(describe(r)).isEqualTo(200);
        assertThat(data(r).path("role").asText()).isEqualTo("ADMIN");
        assertThat(org.mockito.Mockito.mockingDetails(keycloakTokenService).getInvocations().stream()
                .anyMatch(inv -> inv.getMethod().getName().equals("assignClientRoleToUser")
                        && List.of(inv.getArguments()).contains("kc-pham")
                        && List.of(inv.getArguments()).contains("TENANT_ADMIN")))
                .as("Vai trò client TENANT_ADMIN phải được gán cho tài khoản Keycloak kc-pham để lần đăng nhập sau có quyền Quản trị viên")
                .isTrue();
    }
}
