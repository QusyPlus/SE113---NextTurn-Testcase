package com.nextturn.lab4;

import com.fasterxml.jackson.databind.JsonNode;
import com.nextturn.entity.CentralTenant;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantShift;
import com.nextturn.entity.TenantStaff;
import com.nextturn.entity.TenantTimeSlot;
import com.nextturn.enums.ServiceStatus;
import com.nextturn.enums.ShiftStatus;
import com.nextturn.enums.StaffRole;
import com.nextturn.enums.StaffStatus;
import com.nextturn.enums.TenantStatus;
import com.nextturn.enums.TimeSlotStatus;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Lab 4 – Thực thi test hộp đen F01 Tổ chức (REQ-TNT-01 … REQ-TNT-06) ở mức API trên hệ thống thật.
 * Repo NextTurn (backend), branch main, commit 5a9c615; MySQL 8.4 + Valkey 8.0 (Testcontainers), Keycloak giả lập.
 * Nguồn ca kiểm thử: "01_NextTurn_BlackBoxTest.xlsx", sheet F01. Mỗi phương thức ứng với một ca F01-xxx.
 */
@DisplayName("F01 - Tổ chức (System Test, mức API)")
class F01TenantSystemTest extends Lab4SystemTestSupport {

    private static final String TENANTS = "/api/v1/central/tenants";
    private static final String REGISTER = "/api/v1/public/tenants/register";
    private static final String VERIFY = "/api/v1/auth/tenant/verify";

    private CentralTenant pkAlpha;

    @BeforeEach
    void seedF01() {
        pkAlpha = seedTenant(PK_ALPHA, "Phòng khám Alpha", TenantStatus.ACTIVE, 10);
        seedTenant(BV_TAM_DUC, "Bệnh viện Tâm Đức", TenantStatus.ACTIVE, 10);
        seedTenant(PK_SUSPENDED, "Phòng khám Tạm Khóa", TenantStatus.SUSPENDED, 10);
        // "pk-alpha" đang có 6 nhân viên hoạt động
        for (int i = 1; i <= 6; i++) {
            seedStaff(PK_ALPHA, String.format("STAFF-%04d", i), "Nhân Viên Số " + (char) ('A' + i),
                    "nv" + i + "@pkalpha.vn", String.format("09000000%02d", i),
                    i == 1 ? StaffRole.ADMIN : StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-nv-" + i);
        }
    }

    private Map<String, Object> tenantBody(String name, String code, String email, String phone) {
        return map("tenantName", name, "tenantCode", code, "adminEmail", email, "phoneNumber", phone);
    }

    private MvcResult createTenant(Map<String, Object> body) throws Exception {
        return post(TENANTS, superAdmin(), null, body);
    }

    private boolean tenantExists(String code) {
        return centralTenantRepository.findByTenantCodeIgnoreCaseAndIsDeletedFalse(code).isPresent();
    }

    private List<String> searchCodes(String query) throws Exception {
        JsonNode items = data(get(TENANTS + query, superAdmin(), null));
        List<String> codes = new ArrayList<>();
        items.forEach(n -> codes.add(n.path("tenantCode").asText()));
        return codes;
    }

    // ================================================================
    // Kiểm tra dữ liệu nhập (Validation)
    // ================================================================

    @Test
    @DisplayName("F01-006 Tên tổ chức tại biên độ dài 2 / 3 / 150 / 151 ký tự")
    void f01_006_tenToChucTaiBienDoDai() throws Exception {
        MvcResult r2 = createTenant(tenantBody("ab", "qa-f006-a", "f006a@qatest.vn", "0912000601"));
        MvcResult r3 = createTenant(tenantBody("Abc", "qa-f006-b", "f006b@qatest.vn", "0912000602"));
        MvcResult r150 = createTenant(tenantBody("P".repeat(150), "qa-f006-c", "f006c@qatest.vn", "0912000603"));
        MvcResult r151 = createTenant(tenantBody("P".repeat(151), "qa-f006-d", "f006d@qatest.vn", "0912000604"));

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(r2)).as("Tên 2 ký tự phải bị từ chối: %s", describe(r2)).isEqualTo(400);
        soft.assertThat(status(r3)).as("Tên 3 ký tự phải được chấp nhận: %s", describe(r3)).isEqualTo(201);
        soft.assertThat(status(r150)).as("Tên 150 ký tự phải được chấp nhận: %s", describe(r150)).isEqualTo(201);
        soft.assertThat(status(r151)).as("Tên 151 ký tự phải bị từ chối: %s", describe(r151)).isEqualTo(400);
        soft.assertThat(tenantExists("qa-f006-a")).isFalse();
        soft.assertThat(tenantExists("qa-f006-d")).isFalse();
        soft.assertAll();
    }

    @Test
    @DisplayName("F01-007 Tên tổ chức chứa ký tự nguy hiểm <script> bị từ chối HTTP 400")
    void f01_007_tenToChucChuaKyTuNguyHiem() throws Exception {
        MvcResult r = createTenant(tenantBody("<script>alert(1)</script>", "qa-f007", "f007@qatest.vn", "0912000701"));

        assertThat(status(r)).as(describe(r)).isEqualTo(400);
        assertThat(message(r)).contains("ký tự đặc biệt nguy hiểm");
        assertThat(tenantExists("qa-f007")).isFalse();
    }

    @Test
    @DisplayName("F01-009 Mã định danh tại biên độ dài 2 / 3 / 30 / 31 ký tự")
    void f01_009_maDinhDanhTaiBienDoDai() throws Exception {
        String code30 = "qa-f009-" + "x".repeat(22);
        String code31 = "qa-f009-" + "y".repeat(23);
        MvcResult r2 = createTenant(tenantBody("Phòng khám F009 hai", "q9", "f009a@qatest.vn", "0912000901"));
        MvcResult r3 = createTenant(tenantBody("Phòng khám F009 ba", "q9b", "f009b@qatest.vn", "0912000902"));
        MvcResult r30 = createTenant(tenantBody("Phòng khám F009 ba mươi", code30, "f009c@qatest.vn", "0912000903"));
        MvcResult r31 = createTenant(tenantBody("Phòng khám F009 ba mốt", code31, "f009d@qatest.vn", "0912000904"));

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(r2)).as("Mã 2 ký tự: %s", describe(r2)).isEqualTo(400);
        soft.assertThat(status(r3)).as("Mã 3 ký tự: %s", describe(r3)).isEqualTo(201);
        soft.assertThat(status(r30)).as("Mã 30 ký tự: %s", describe(r30)).isEqualTo(201);
        soft.assertThat(status(r31)).as("Mã 31 ký tự: %s", describe(r31)).isEqualTo(400);
        soft.assertAll();
    }

    @Test
    @DisplayName("F01-010 Email quản trị sai định dạng (admin@, admin.pkalpha.vn, admin@pkalpha) bị từ chối")
    void f01_010_emailQuanTriSaiDinhDang() throws Exception {
        String[] emails = {"admin@", "admin.pkalpha.vn", "admin@pkalpha"};
        SoftAssertions soft = new SoftAssertions();
        for (int i = 0; i < emails.length; i++) {
            MvcResult r = createTenant(tenantBody("Phòng khám F010", "qa-f010-" + i, emails[i], "0912001001"));
            soft.assertThat(status(r)).as("Email '%s': %s", emails[i], describe(r)).isEqualTo(400);
            soft.assertThat(tenantExists("qa-f010-" + i)).as("Không được tạo tổ chức với email '%s'", emails[i]).isFalse();
        }
        soft.assertAll();
    }

    @Test
    @DisplayName("F01-011 SĐT liên hệ tại biên: 9 chữ số, 10 chữ số, có chữ cái, 11 chữ số")
    void f01_011_sdtLienHeTaiBien10ChuSo() throws Exception {
        MvcResult r9 = createTenant(tenantBody("Phòng khám F011", "qa-f011-a", "f011a@qatest.vn", "091200110"));
        MvcResult r10 = createTenant(tenantBody("Phòng khám F011", "qa-f011-b", "f011b@qatest.vn", "0912001101"));
        MvcResult rChar = createTenant(tenantBody("Phòng khám F011", "qa-f011-c", "f011c@qatest.vn", "09120011ab"));
        MvcResult r11 = createTenant(tenantBody("Phòng khám F011", "qa-f011-d", "f011d@qatest.vn", "09120011012"));

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(r9)).as("9 chữ số: %s", describe(r9)).isEqualTo(400);
        soft.assertThat(status(r10)).as("10 chữ số: %s", describe(r10)).isEqualTo(201);
        soft.assertThat(status(rChar)).as("Có chữ cái: %s", describe(rChar)).isEqualTo(400);
        soft.assertThat(status(r11)).as("11 chữ số: %s", describe(r11)).isEqualTo(400);
        soft.assertAll();
    }

    @Test
    @DisplayName("F01-013 Đăng ký đối tác thiếu từng thông tin bắt buộc bị từ chối")
    void f01_013_dangKyThieuThongTinBatBuoc() throws Exception {
        String[] fields = {"tenantName", "tenantCode", "adminEmail", "phoneNumber"};
        SoftAssertions soft = new SoftAssertions();
        for (String missing : fields) {
            Map<String, Object> body = tenantBody("Phòng khám F013", "qa-f013", "f013@qatest.vn", "0912001301");
            body.remove(missing);
            MvcResult r = post(REGISTER, null, null, body);
            soft.assertThat(status(r)).as("Thiếu %s: %s", missing, describe(r)).isEqualTo(400);
            soft.assertThat(json(r).path("data").has(missing)).as("Lỗi phải chỉ ra ô %s", missing).isTrue();
        }
        soft.assertThat(tenantExists("qa-f013")).as("Yêu cầu không được gửi đi").isFalse();
        soft.assertAll();
    }

    @Test
    @DisplayName("F01-014 Hạn ngạch nhân sự 5 / 6 / 7 khi \"pk-alpha\" đang có 6 nhân viên")
    void f01_014_hanNgachNhanSuNhoHonSoNhanVienHienCo() throws Exception {
        String url = TENANTS + "/" + pkAlpha.getId() + "/quotas";
        MvcResult r5 = put(url, superAdmin(), null, map("maxStaffs", 5));
        MvcResult r6 = put(url, superAdmin(), null, map("maxStaffs", 6));
        MvcResult r7 = put(url, superAdmin(), null, map("maxStaffs", 7));

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(r5)).as("maxStaffs = 5: %s", describe(r5)).isEqualTo(400);
        soft.assertThat(message(r5)).isEqualTo("Hạn ngạch nhân sự mới không được nhỏ hơn số lượng nhân viên hiện có của cơ sở.");
        soft.assertThat(status(r6)).as("maxStaffs = 6: %s", describe(r6)).isEqualTo(200);
        soft.assertThat(status(r7)).as("maxStaffs = 7: %s", describe(r7)).isEqualTo(200);
        soft.assertThat(quotaRepository.findByTenantId(pkAlpha.getId()).orElseThrow().getMaxStaffs()).isEqualTo(7);
        soft.assertAll();
    }

    @Test
    @DisplayName("F01-015 Hạn ngạch vé/ngày 0 và số âm bị từ chối, -1 (Không giới hạn) được lưu")
    void f01_015_hanNgachBang0SoAmVaKhongGioiHan() throws Exception {
        String url = TENANTS + "/" + pkAlpha.getId() + "/quotas";
        MvcResult r0 = put(url, superAdmin(), null, map("dailyTicketQuota", 0));
        MvcResult rNeg = put(url, superAdmin(), null, map("dailyTicketQuota", -5));
        MvcResult rUnlimited = put(url, superAdmin(), null, map("dailyTicketQuota", -1));

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(r0)).as("0: %s", describe(r0)).isEqualTo(400);
        soft.assertThat(status(rNeg)).as("-5: %s", describe(rNeg)).isEqualTo(400);
        soft.assertThat(status(rUnlimited)).as("-1: %s", describe(rUnlimited)).isEqualTo(200);
        soft.assertThat(data(rUnlimited).path("quotas").path("dailyTicketQuota").asInt()).isEqualTo(-1);
        soft.assertThat(quotaRepository.findByTenantId(pkAlpha.getId()).orElseThrow().getDailyTicketQuota()).isEqualTo(-1);
        soft.assertAll();
    }

    // ================================================================
    // Chức năng
    // ================================================================

    @Test
    @DisplayName("F01-016 Khởi tạo tổ chức \"qa-test-a\" thành công: HTTP 201, ĐANG HOẠT ĐỘNG, gửi email kích hoạt")
    void f01_016_khoiTaoToChucThanhCong() throws Exception {
        MvcResult r = createTenant(tenantBody("Phòng khám QA Test A", "qa-test-a", "admin@qatesta.vn", "0912001601"));

        assertThat(status(r)).as(describe(r)).isEqualTo(201);
        assertThat(data(r).path("status").asText()).isEqualTo("ACTIVE");
        assertThat(searchCodes("?keyword=qa-test-a")).containsExactly("qa-test-a");
        assertThat(tenantProvisioningService.tenantDatabaseExists("qa-test-a"))
                .as("CSDL riêng của tổ chức phải được khởi tạo").isTrue();
        verify(emailService, timeout(3000)).sendTenantAdminActivationEmail(eq("admin@qatesta.vn"), eq("Phòng khám QA Test A"), anyString());
    }

    @Test
    @DisplayName("F01-017 Khởi tạo tổ chức trùng mã hoặc trùng email quản trị bị từ chối HTTP 409")
    void f01_017_khoiTaoToChucTrungMaHoacEmail() throws Exception {
        String expected = "Mã định danh tổ chức hoặc email quản trị này đã được đăng ký trong hệ thống. Vui lòng kiểm tra lại.";
        MvcResult dupCode = createTenant(tenantBody("Phòng khám Trùng Mã", PK_ALPHA, "moi@qatest.vn", "0912001701"));
        MvcResult dupEmail = createTenant(tenantBody("Phòng khám Trùng Email", "qa-f017", pkAlpha.getAdminEmail(), "0912001702"));

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(dupCode)).as(describe(dupCode)).isEqualTo(409);
        soft.assertThat(message(dupCode)).isEqualTo(expected);
        soft.assertThat(status(dupEmail)).as(describe(dupEmail)).isEqualTo(409);
        soft.assertThat(message(dupEmail)).isEqualTo(expected);
        soft.assertThat(tenantExists("qa-f017")).isFalse();
        soft.assertAll();
    }

    @Test
    @DisplayName("F01-019 Gửi yêu cầu đăng ký đối tác \"qa-test-b\": CHỜ PHÊ DUYỆT, gửi email và báo superadmin")
    void f01_019_guiYeuCauDangKyDoiTac() throws Exception {
        MvcResult r = post(REGISTER, null, null, tenantBody("Phòng khám QA Test B", "qa-test-b", "admin@qatestb.vn", "0912001901"));

        assertThat(status(r)).as(describe(r)).isEqualTo(201);
        assertThat(data(r).path("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(searchCodes("?status=PENDING_APPROVAL")).contains("qa-test-b");
        verify(keycloakTokenService).createStaffUser(eq("qa-test-b"), eq("admin@qatestb.vn"), any(), any(), eq(StaffRole.ADMIN), eq(false));
        verify(emailService, timeout(3000)).sendTenantRegistrationReceivedEmail(eq("admin@qatestb.vn"), any(), eq("qa-test-b"));
        verify(emailService, timeout(3000)).sendTenantRegistrationInternalNotification(any(), any(), eq("qa-test-b"), eq("admin@qatestb.vn"));
    }

    @Test
    @DisplayName("F01-020 Tổ chức chờ duyệt nhập mã ở trang đăng nhập bị từ chối HTTP 403")
    void f01_020_toChucChoDuyetChuaDangNhapDuoc() throws Exception {
        seedTenant("qa-test-b", "Phòng khám QA Test B", TenantStatus.PENDING_APPROVAL, 5);

        MvcResult r = post(VERIFY, null, null, map("tenantCode", "qa-test-b"));

        assertThat(status(r)).as(describe(r)).isEqualTo(403);
        assertThat(errorCode(r)).isEqualTo("AUTH_004");
    }

    @Test
    @DisplayName("F01-021 Phê duyệt hồ sơ: tổ chức ĐANG HOẠT ĐỘNG, rời danh sách chờ, gửi email chúc mừng, đăng nhập được")
    void f01_021_pheDuyetHoSoDangKy() throws Exception {
        CentralTenant pending = seedTenant("qa-test-b", "Phòng khám QA Test B", TenantStatus.PENDING_APPROVAL, 5);

        MvcResult r = post(TENANTS + "/" + pending.getId() + "/approve", superAdmin(), null, null);

        assertThat(status(r)).as(describe(r)).isEqualTo(200);
        assertThat(data(r).path("status").asText()).isEqualTo("ACTIVE");
        assertThat(searchCodes("?status=PENDING_APPROVAL")).doesNotContain("qa-test-b");
        verify(keycloakTokenService).setOrganizationAndMembersActive("org-qa-test-b", true);
        verify(emailService, timeout(3000)).sendTenantRegistrationApprovedEmail(eq(pending.getAdminEmail()), any(), eq("qa-test-b"), any());
        assertThat(tenantProvisioningService.tenantDatabaseExists("qa-test-b")).as("CSDL riêng phải được tạo khi phê duyệt").isTrue();
        MvcResult login = post(VERIFY, null, null, map("tenantCode", "qa-test-b"));
        assertThat(status(login)).as("Nhập mã cơ sở sau khi phê duyệt: %s", describe(login)).isEqualTo(200);
    }

    @Test
    @DisplayName("F01-022 Từ chối hồ sơ khi chưa nhập lý do bị chặn")
    void f01_022_tuChoiHoSoKhiChuaNhapLyDo() throws Exception {
        CentralTenant pending = seedTenant("qa-f022", "Phòng khám F022", TenantStatus.PENDING_APPROVAL, 5);

        MvcResult blank = post(TENANTS + "/" + pending.getId() + "/reject", superAdmin(), null, map("reason", "   "));
        MvcResult missing = post(TENANTS + "/" + pending.getId() + "/reject", superAdmin(), null, map());

        assertThat(status(blank)).as(describe(blank)).isEqualTo(400);
        assertThat(status(missing)).as(describe(missing)).isEqualTo(400);
        assertThat(centralTenantRepository.findById(pending.getId()).orElseThrow().getStatus()).isEqualTo(TenantStatus.PENDING_APPROVAL);
    }

    @Test
    @DisplayName("F01-023 Từ chối hồ sơ: REJECTED, gửi email kèm lý do, xóa Admin tạm trên Keycloak, email đăng ký lại được")
    void f01_023_tuChoiHoSoDangKy() throws Exception {
        when(keycloakTokenService.createOrganization(eq("qa-test-d"), any(), eq(false))).thenReturn("org-qa-test-d");
        when(keycloakTokenService.createStaffUser(eq("qa-test-d"), eq("admin@qatestd.vn"), any(), any(), eq(StaffRole.ADMIN), eq(false)))
                .thenReturn("kc-admin-qa-test-d");
        MvcResult reg = post(REGISTER, null, null, tenantBody("Phòng khám QA Test D", "qa-test-d", "admin@qatestd.vn", "0912002301"));
        assertThat(status(reg)).as(describe(reg)).isEqualTo(201);
        String tenantId = data(reg).path("id").asText();

        MvcResult r = post(TENANTS + "/" + tenantId + "/reject", superAdmin(), null, map("reason", "Thông tin chưa đầy đủ"));
        MvcResult again = post(REGISTER, null, null, tenantBody("Phòng khám QA Test D lần 2", "qa-test-d2", "admin@qatestd.vn", "0912002302"));

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(r)).as(describe(r)).isEqualTo(200);
        soft.assertThat(data(r).path("status").asText()).isEqualTo("REJECTED");
        soft.assertThat(searchCodes("?status=PENDING_APPROVAL")).doesNotContain("qa-test-d");
        verify(emailService, timeout(3000)).sendTenantRegistrationRejectedEmail(eq("admin@qatestd.vn"), any(), eq("qa-test-d"), eq("Thông tin chưa đầy đủ"));
        soft.assertThatCode(() -> verify(keycloakTokenService).deleteStaffUserInKeycloak(any(), eq("kc-admin-qa-test-d")))
                .as("Tài khoản Admin tạm trên Keycloak phải bị xóa (REQ-TNT-06)").doesNotThrowAnyException();
        soft.assertThat(status(again)).as("Dùng lại email của hồ sơ đã bị từ chối để đăng ký mới: %s", describe(again)).isEqualTo(201);
        soft.assertAll();
    }

    @Test
    @DisplayName("F01-024 Tạm ngừng tổ chức: ĐANG TẠM KHÓA, khóa tài khoản Keycloak, chặn đăng nhập và cổng đặt lịch công cộng")
    void f01_024_tamNgungToChuc() throws Exception {
        CentralTenant t = seedTenant("qa-test-e", "Phòng khám QA Test E", TenantStatus.ACTIVE, 5);
        seedSettings("qa-test-e", 0, 30, 2);
        TenantService svc = seedService("qa-test-e", "SVC-0001", "Khám tổng quát", 15, 150000, ServiceStatus.ACTIVE);
        String slotId = seedSlot("qa-test-e", svc, LocalDate.now().plusDays(2), LocalTime.of(9, 0), 1);

        MvcResult r = post(TENANTS + "/" + t.getId() + "/suspend", superAdmin(), null, null);
        MvcResult login = post(VERIFY, null, null, map("tenantCode", "qa-test-e"));
        MvcResult publicHold = holdSlot("qa-test-e", slotId);

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(r)).as(describe(r)).isEqualTo(200);
        soft.assertThat(data(r).path("status").asText()).isEqualTo("SUSPENDED");
        soft.assertThatCode(() -> verify(keycloakTokenService).setOrganizationAndMembersActive("org-qa-test-e", false))
                .as("Toàn bộ tài khoản phải bị vô hiệu hóa trên Keycloak").doesNotThrowAnyException();
        soft.assertThat(status(login)).as("Nhập mã cơ sở đang tạm khóa: %s", describe(login)).isEqualTo(403);
        soft.assertThat(status(publicHold)).as("Cổng đặt lịch công cộng phải ngừng nhận lượt: %s", describe(publicHold))
                .isBetween(400, 499);
        soft.assertAll();
    }

    @Test
    @DisplayName("F01-026 Kích hoạt lại tổ chức: ĐANG HOẠT ĐỘNG, mở lại tài khoản, dữ liệu cũ còn nguyên")
    void f01_026_kichHoatLaiToChuc() throws Exception {
        ensureTenantSchemaProvisioned("qa-test-e");
        CentralTenant t = seedTenant("qa-test-e", "Phòng khám QA Test E", TenantStatus.SUSPENDED, 5);
        seedService("qa-test-e", "SVC-0001", "Khám tổng quát", 15, 150000, ServiceStatus.ACTIVE);

        MvcResult r = post(TENANTS + "/" + t.getId() + "/activate", superAdmin(), null, null);

        assertThat(status(r)).as(describe(r)).isEqualTo(200);
        assertThat(data(r).path("status").asText()).isEqualTo("ACTIVE");
        verify(keycloakTokenService).setOrganizationAndMembersActive("org-qa-test-e", true);
        assertThat(status(post(VERIFY, null, null, map("tenantCode", "qa-test-e")))).isEqualTo(200);
        JsonNode services = data(get("/api/v1/services", tenantAdmin("qa-test-e"), null));
        assertThat(services.findValuesAsText("serviceName")).containsExactly("Khám tổng quát");
    }

    @Test
    @DisplayName("F01-027 Không cho xóa vật lý \"pk-alpha\" đã có dữ liệu lịch sử (HTTP 409)")
    void f01_027_khongXoaVatLyToChucCoDuLieuLichSu() throws Exception {
        seedSettings(PK_ALPHA, 0, 30, 2);
        TenantService svc = seedService(PK_ALPHA, "SVC-0001", "Khám tổng quát", 15, 150000, ServiceStatus.ACTIVE);
        String slotId = seedSlot(PK_ALPHA, svc, LocalDate.now().plusDays(2), LocalTime.of(9, 0), 1);
        holdAndBook(PK_ALPHA, slotId, "Nguyễn Văn Khách", "0987650001");

        MvcResult r = delete(TENANTS + "/" + pkAlpha.getId(), superAdmin(), null);

        assertThat(status(r)).as(describe(r)).isEqualTo(409);
        assertThat(errorCode(r)).isEqualTo("TENANT_016");
        assertThat(tenantExists(PK_ALPHA)).isTrue();
    }

    @Test
    @DisplayName("F01-028 Tìm kiếm \"alpha\" và lọc \"Đang tạm khóa\" trả đúng danh sách và tổng số")
    void f01_028_timKiemVaLocToChuc() throws Exception {
        MvcResult byKeyword = get(TENANTS + "?keyword=alpha", superAdmin(), null);
        MvcResult byStatus = get(TENANTS + "?status=SUSPENDED", superAdmin(), null);

        assertThat(data(byKeyword).findValuesAsText("tenantCode")).containsExactly(PK_ALPHA);
        assertThat(json(byKeyword).path("pagination").path("totalElements").asLong()).isEqualTo(1);
        assertThat(data(byStatus).findValuesAsText("tenantCode")).containsExactly(PK_SUSPENDED);
        assertThat(json(byStatus).path("pagination").path("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    @DisplayName("F01-029 Lưu hạn ngạch 10 nhân viên / 500 vé; thêm nhân viên thứ 11 bị từ chối")
    void f01_029_luuHanNgachHopLe() throws Exception {
        MvcResult r = put(TENANTS + "/" + pkAlpha.getId() + "/quotas", superAdmin(), null,
                map("maxStaffs", 10, "dailyTicketQuota", 500));
        assertThat(status(r)).as(describe(r)).isEqualTo(200);
        JsonNode quota = data(get(TENANTS + "/" + pkAlpha.getId() + "/quotas", superAdmin(), null));
        assertThat(quota.path("maxStaffs").asInt()).isEqualTo(10);
        assertThat(quota.path("dailyTicketQuota").asInt()).isEqualTo(500);

        // pk-alpha đã có 6 nhân viên, thêm 4 người nữa cho đủ 10
        for (int i = 7; i <= 10; i++) {
            seedStaff(PK_ALPHA, String.format("STAFF-%04d", i), "Nhân Viên Bổ Sung", "nv" + i + "@pkalpha.vn",
                    String.format("09000000%02d", i), StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-nv-" + i);
        }
        MvcResult eleventh = post("/api/v1/staff", tenantAdmin(PK_ALPHA), null, map(
                "fullName", "Nhân Viên Thứ Mười Một",
                "email", "nv11@pkalpha.vn",
                "phoneNumber", "0987001111",
                "role", "COUNTER"));

        assertThat(status(eleventh))
                .as("Thêm nhân viên thứ 11 khi hạn ngạch là 10 phải bị từ chối: %s", describe(eleventh))
                .isBetween(400, 499);
        assertThat(executeInTenant(PK_ALPHA, () -> staffRepository.countByStatusAndIsDeletedFalse(StaffStatus.ACTIVE)))
                .as("Số nhân viên hoạt động không được vượt hạn ngạch").isLessThanOrEqualTo(10);
    }

    // ================================================================
    // Hỗ trợ
    // ================================================================

    private String seedSlot(String code, TenantService svc, LocalDate date, LocalTime start, int capacity) {
        return executeInTenant(code, () -> {
            TenantStaff spec = staffRepository.save(TenantStaff.builder()
                    .id(UUID.randomUUID().toString()).staffCode("STAFF-0900").fullName("BS. Chuyên Viên")
                    .email("bs" + UUID.randomUUID().toString().substring(0, 6) + "@" + code + ".vn")
                    .phoneNumber("0977" + String.valueOf(System.nanoTime()).substring(0, 6))
                    .role(StaffRole.SPECIALIST).status(StaffStatus.ACTIVE).isDeleted(false).build());
            shiftRepository.save(TenantShift.builder().id(UUID.randomUUID().toString()).staff(spec).service(svc)
                    .workDate(date).shiftStart(start).shiftEnd(start.plusMinutes(svc.getStandardDuration()))
                    .status(ShiftStatus.SCHEDULED).build());
            return timeSlotRepository.save(TenantTimeSlot.builder().id(UUID.randomUUID().toString()).service(svc)
                    .workDate(date).slotStart(start).slotEnd(start.plusMinutes(svc.getStandardDuration()))
                    .capacityPerSlot(capacity).bookedCount(0).status(TimeSlotStatus.AVAILABLE).build()).getId();
        });
    }
}
