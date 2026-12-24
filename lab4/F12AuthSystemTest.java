package com.nextturn.lab4;

import com.fasterxml.jackson.databind.JsonNode;
import com.nextturn.constant.ValkeyKeyConstant;
import com.nextturn.dto.auth.AuthTokenResponse;
import com.nextturn.entity.CentralTenant;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
import com.nextturn.enums.ServiceStatus;
import com.nextturn.enums.StaffRole;
import com.nextturn.enums.StaffStatus;
import com.nextturn.enums.TenantStatus;
import com.nextturn.service.auth.OtpService;
import com.nextturn.service.auth.impl.CustomerAuthServiceImpl;
import com.nextturn.service.auth.impl.OtpServiceImpl;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Lab 4 – Thực thi test hộp đen F12 Xác thực (REQ-AUTH-01 … REQ-AUTH-09) ở mức API trên hệ thống thật.
 * Repo NextTurn (backend), branch main, commit 5a9c615; MySQL 8.4 + Valkey 8.0 (Testcontainers).
 * Keycloak giả lập (KeycloakTokenService, JwtDecoder là mock) nên các ca đăng nhập bằng mật khẩu / SSO / khóa tài khoản
 * không thực thi ở mức này. Nguồn ca kiểm thử: "01_NextTurn_BlackBoxTest.xlsx", sheet F12. Mỗi phương thức ứng với một ca F12-xxx.
 */
@DisplayName("F12 - Xác thực (System Test, mức API)")
class F12AuthSystemTest extends Lab4SystemTestSupport {

    private static final String VERIFY = "/api/v1/auth/tenant/verify";
    private static final String OTP_SEND = "/api/v1/auth/customer/otp/send";
    private static final String OTP_VERIFY = "/api/v1/auth/customer/otp/verify";
    private static final String WIDGET_SSO = "/api/v1/auth/customer/widget/sso";

    @Autowired
    private OtpService otpService;

    private CentralTenant pkAlpha;
    private TenantStaff counter;
    private TenantService kham;

    @BeforeEach
    void seedF12() {
        pkAlpha = seedTenant(PK_ALPHA, "Phòng khám Alpha", TenantStatus.ACTIVE, 20);
        seedAllowedDomain(pkAlpha, "booking.pkalpha.vn");
        seedAllowedDomain(pkAlpha, "*.pkalpha.vn");
        seedTenant(BV_TAM_DUC, "Bệnh viện Tâm Đức", TenantStatus.ACTIVE, 20);
        seedTenant(PK_SUSPENDED, "Phòng khám Tạm Khóa", TenantStatus.SUSPENDED, 20);
        seedSettings(PK_ALPHA, 0, 30, 2);
        kham = seedService(PK_ALPHA, "SVC-0001", "Khám tổng quát", 15, 150000, ServiceStatus.ACTIVE);
        seedStaff(PK_ALPHA, "STAFF-0001", "Quản Trị Alpha", "admin@pkalpha.vn", "0900000001",
                StaffRole.ADMIN, StaffStatus.ACTIVE, "kc-admin");
        counter = seedStaff(PK_ALPHA, "STAFF-0002", "Nhân Viên Quầy", "quay@pkalpha.vn", "0900000002",
                StaffRole.COUNTER, StaffStatus.ACTIVE, "kc-counter");
        seedStaff(BV_TAM_DUC, "STAFF-0001", "Bác Sĩ Tâm Đức", "bs@tamduc.vn", "0900000009",
                StaffRole.ADMIN, StaffStatus.ACTIVE, "kc-tamduc");
    }

    private String newEmail() {
        return "khach." + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    }

    private MvcResult sendOtp(String email) throws Exception {
        return post(OTP_SEND, null, null, map("email", email));
    }

    private MvcResult verifyOtp(String email, String otp) throws Exception {
        return post(OTP_VERIFY, null, null, map("email", email, "otp", otp));
    }

    private String currentOtp(String email) {
        return redisTemplate.opsForValue().get(ValkeyKeyConstant.otpCodeKey(email));
    }

    private OtpServiceImpl otpImpl() {
        return AopTestUtils.getTargetObject(otpService);
    }

    private void stubCustomerTokens() {
        when(keycloakTokenService.issueCustomerTokens(anyString(), anyString())).thenAnswer(inv -> AuthTokenResponse.builder()
                .accessToken("cust-access-" + UUID.randomUUID())
                .refreshToken("cust-refresh")
                .expiresIn(300L)
                .refreshExpiresIn(2_592_000L)
                .userId(inv.getArgument(1))
                .email(inv.getArgument(0))
                .roles(List.of("END_USER"))
                .build());
    }

    // ================================================================
    // Kiểm tra dữ liệu nhập (Validation)
    // ================================================================

    @Test
    @DisplayName("F12-006 Mã cơ sở đúng định dạng \"pk-alpha\" được chấp nhận và trả đường dẫn đăng nhập của cơ sở")
    void f12_006_maCoSoDungDinhDang() throws Exception {
        MvcResult r = post(VERIFY, null, null, map("tenantCode", PK_ALPHA));

        assertThat(status(r)).as(describe(r)).isEqualTo(200);
        assertThat(data(r).path("tenantCode").asText()).isEqualTo(PK_ALPHA);
        assertThat(data(r).path("tenantName").asText()).isEqualTo("Phòng khám Alpha");
        assertThat(data(r).path("loginUrl").asText()).isNotBlank();
    }

    @Test
    @DisplayName("F12-007 Mã cơ sở để trống và \"ab\" (2 ký tự) bị từ chối")
    void f12_007_maCoSoSaiDinhDang() throws Exception {
        MvcResult blank = post(VERIFY, null, null, map("tenantCode", ""));
        MvcResult two = post(VERIFY, null, null, map("tenantCode", "ab"));

        assertThat(status(blank)).as(describe(blank)).isEqualTo(400);
        assertThat(status(two)).as(describe(two)).isEqualTo(400);
    }

    @Test
    @DisplayName("F12-009 Mã cơ sở không tồn tại \"khong-ton-tai\" trả HTTP 404")
    void f12_009_maCoSoKhongTonTai() throws Exception {
        MvcResult r = post(VERIFY, null, null, map("tenantCode", "khong-ton-tai"));

        assertThat(status(r)).as(describe(r)).isEqualTo(404);
        assertThat(errorCode(r)).isEqualTo("AUTH_003");
    }

    @Test
    @DisplayName("F12-012 Liên hệ nhận OTP sai định dạng (\"khach@\", SĐT 9 chữ số) bị từ chối, không cấp mã")
    void f12_012_sdtEmailNhanOtpSaiDinhDang() throws Exception {
        MvcResult badEmail = post(OTP_SEND, null, null, map("email", "khach@"));
        MvcResult badPhone = post(OTP_SEND, null, null, map("phoneNumber", "090123456"));

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(badEmail)).as("\"khach@\": %s", describe(badEmail)).isEqualTo(400);
        soft.assertThat(status(badPhone)).as("SĐT 9 chữ số \"090123456\": %s", describe(badPhone)).isEqualTo(400);
        soft.assertThat(currentOtp("090123456")).as("Không được cấp mã cho SĐT 9 chữ số").isNull();
        soft.assertAll();
    }

    @Test
    @DisplayName("F12-014 Mã OTP 5 chữ số bị từ chối, không tính là một lần nhập sai")
    void f12_014_nhapMaOtpChuaDu6ChuSo() throws Exception {
        String email = newEmail();
        assertThat(status(sendOtp(email))).isEqualTo(200);
        stubCustomerTokens();

        MvcResult r = verifyOtp(email, "12345");

        assertThat(status(r)).as(describe(r)).isEqualTo(400);
        assertThat(errorCode(r)).isEqualTo("SYS_002");
        assertThat(status(verifyOtp(email, currentOtp(email)))).as("Mã đúng vẫn dùng được sau lần gửi thiếu chữ số").isEqualTo(200);
    }

    @Test
    @DisplayName("F12-016 Mã OTP chứa ký tự không phải chữ số bị từ chối")
    void f12_016_nhapMaOtpKhongPhaiChuSo() throws Exception {
        String email = newEmail();
        assertThat(status(sendOtp(email))).isEqualTo(200);

        MvcResult r = verifyOtp(email, "1a#4 6");

        assertThat(status(r)).as(describe(r)).isEqualTo(400);
        assertThat(errorCode(r)).isEqualTo("SYS_002");
    }

    // ================================================================
    // Chức năng
    // ================================================================

    @Test
    @DisplayName("F12-020 Superadmin dùng đường dẫn riêng, không cần mã cơ sở, có quyền quản lý tổ chức")
    void f12_020_superadminDangNhapQuaDuongDanRieng() throws Exception {
        MvcResult url = get("/api/v1/auth/superadmin/login-url", null, null);
        MvcResult tenants = get("/api/v1/central/tenants", superAdmin(), null);

        assertThat(status(url)).as(describe(url)).isEqualTo(200);
        assertThat(data(url).path("tenantCode").isNull() || data(url).path("tenantCode").isMissingNode()).as("Không cần mã cơ sở").isTrue();
        assertThat(data(url).path("allowedRoles").toString()).contains("SUPERADMIN");
        assertThat(data(url).path("loginUrl").asText()).isNotBlank();
        assertThat(status(tenants)).as(describe(tenants)).isEqualTo(200);
        assertThat(data(tenants).findValuesAsText("tenantCode")).contains(PK_ALPHA, BV_TAM_DUC, PK_SUSPENDED);
    }

    @Test
    @DisplayName("F12-026 Admin vô hiệu hóa nhân viên quầy: tài khoản Keycloak bị khóa và phiên bị đăng xuất")
    void f12_026_taiKhoanDaBiVoHieuHoa() throws Exception {
        MvcResult r = put("/api/v1/staff/" + counter.getId(), tenantAdmin(PK_ALPHA), null, map("status", "INACTIVE"));

        assertThat(status(r)).as(describe(r)).isEqualTo(200);
        assertThat(data(r).path("status").asText()).isEqualTo("INACTIVE");
        verify(keycloakTokenService).updateUserStatusInKeycloak("kc-counter", false);
        verify(keycloakTokenService).logoutUserInKeycloak("kc-counter");
    }

    @Test
    @DisplayName("F12-027 Nhập mã cơ sở đang bị khóa \"pk-suspended\" bị từ chối HTTP 403")
    void f12_027_nhapMaCoSoDangBiKhoa() throws Exception {
        MvcResult r = post(VERIFY, null, null, map("tenantCode", PK_SUSPENDED));

        assertThat(status(r)).as(describe(r)).isEqualTo(403);
        assertThat(errorCode(r)).isEqualTo("AUTH_004");
    }

    @Test
    @DisplayName("F12-028 Tổ chức bị tạm ngừng sau khi nhân sự đã đăng nhập: thao tác tiếp theo bị từ chối HTTP 403")
    void f12_028_toChucBiKhoaSauKhiNhanSuDaDangNhap() throws Exception {
        String admin = tenantAdmin(PK_ALPHA);
        assertThat(status(get("/api/v1/services", admin, null))).as("Trước khi tạm ngừng").isEqualTo(200);

        MvcResult suspend = post("/api/v1/central/tenants/" + pkAlpha.getId() + "/suspend", superAdmin(), null, null);
        assertThat(status(suspend)).as(describe(suspend)).isEqualTo(200);
        verify(keycloakTokenService).setOrganizationAndMembersActive("org-pk-alpha", false);

        MvcResult after = get("/api/v1/services", admin, null);
        assertThat(status(after)).as("Thao tác bằng phiên đã đăng nhập của tổ chức bị tạm ngừng: %s", describe(after)).isEqualTo(403);
    }

    @Test
    @DisplayName("F12-032 Gửi lại OTP trong vòng 60 giây bị từ chối HTTP 429")
    void f12_032_guiLaiOtpTrongVong60Giay() throws Exception {
        String email = newEmail();
        MvcResult first = sendOtp(email);
        MvcResult again = sendOtp(email);

        assertThat(status(first)).as(describe(first)).isEqualTo(200);
        assertThat(data(first).path("resendCooldownSeconds").asLong()).isEqualTo(60);
        assertThat(status(again)).as(describe(again)).isEqualTo(429);
        assertThat(errorCode(again)).isEqualTo("AUTH_017");
    }

    @Test
    @DisplayName("F12-033 Gửi lại OTP sau 60 giây: sinh mã mới và bắt đầu lại thời gian chờ")
    void f12_033_guiLaiOtpSau60Giay() throws Exception {
        String email = newEmail();
        assertThat(status(sendOtp(email))).isEqualTo(200);
        String firstCode = currentOtp(email);
        // Giả lập đã qua 60 giây: xóa khóa chờ gửi lại
        otpImpl().clearCooldown(email);

        MvcResult again = sendOtp(email);

        assertThat(status(again)).as(describe(again)).isEqualTo(200);
        verify(emailService, org.mockito.Mockito.times(2)).sendOtpEmail(org.mockito.ArgumentMatchers.eq(email), anyString(), anyLong());
        assertThat(currentOtp(email)).isNotNull().matches("\\d{6}");
        assertThat(redisTemplate.getExpire(ValkeyKeyConstant.otpCooldownKey(email))).as("Đồng hồ chờ bắt đầu lại").isBetween(55L, 60L);
        assertThat(status(sendOtp(email))).as("Ngay sau khi gửi lại phải chờ tiếp 60 giây").isEqualTo(429);
        assertThat(firstCode).isNotNull();
    }

    @Test
    @DisplayName("F12-034 Yêu cầu OTP lần thứ 6 trong 24 giờ bị từ chối HTTP 429")
    void f12_034_vuot5LanYeuCauOtpTrong24Gio() throws Exception {
        String email = newEmail();
        for (int i = 1; i <= 5; i++) {
            MvcResult r = sendOtp(email);
            assertThat(status(r)).as("Lần %d: %s", i, describe(r)).isEqualTo(200);
            otpImpl().clearCooldown(email);
        }

        MvcResult sixth = sendOtp(email);

        assertThat(status(sixth)).as(describe(sixth)).isEqualTo(429);
        assertThat(errorCode(sixth)).isEqualTo("AUTH_018");
        assertThat(message(sixth)).contains("24");
    }

    @Test
    @DisplayName("F12-035 Nhập sai OTP 3 lần: báo số lượt còn lại, lần 3 hủy mã; nhập đúng sau đó cũng bị từ chối")
    void f12_035_nhapOtpSai3Lan() throws Exception {
        String email = newEmail();
        assertThat(status(sendOtp(email))).isEqualTo(200);
        String code = currentOtp(email);
        String wrong = code.equals("000000") ? "111111" : "000000";
        stubCustomerTokens();

        MvcResult w1 = verifyOtp(email, wrong);
        MvcResult w2 = verifyOtp(email, wrong);
        MvcResult w3 = verifyOtp(email, wrong);
        MvcResult right = verifyOtp(email, code);

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(w1)).as(describe(w1)).isEqualTo(400);
        soft.assertThat(message(w1)).as("Lần 1 báo số lượt còn lại").contains("2");
        soft.assertThat(status(w2)).as(describe(w2)).isEqualTo(400);
        soft.assertThat(message(w2)).as("Lần 2 báo số lượt còn lại").contains("1");
        soft.assertThat(status(w3)).as(describe(w3)).isBetween(400, 499);
        soft.assertThat(message(w3)).as("Thông báo lần sai thứ 3")
                .isEqualTo("Mã xác thực không chính xác. Bạn đã nhập sai quá số lần quy định, vui lòng yêu cầu mã mới.");
        soft.assertThat(status(right)).as("Nhập đúng sau khi mã đã bị hủy: %s", describe(right)).isBetween(400, 499);
        soft.assertAll();
    }

    @Test
    @DisplayName("F12-036 Nhập OTP sau 300 giây bị từ chối: \"Mã xác thực đã hết hạn...\", HTTP 410")
    void f12_036_otpHetHanSau5Phut() throws Exception {
        String email = newEmail();
        assertThat(status(sendOtp(email))).isEqualTo(200);
        String code = currentOtp(email);
        // Giả lập đã qua 300 giây: khóa Valkey hết TTL và bản ghi dự phòng trong bộ nhớ đã quá hạn
        redisTemplate.delete(List.of(ValkeyKeyConstant.otpCodeKey(email), ValkeyKeyConstant.otpAttemptsKey(email)));
        @SuppressWarnings("unchecked")
        Map<String, OtpServiceImpl.OtpRecord> store = (Map<String, OtpServiceImpl.OtpRecord>) ReflectionTestUtils.getField(otpImpl(), "otpStore");
        store.put(email, new OtpServiceImpl.OtpRecord(code, Instant.now().minusSeconds(1), 0));
        stubCustomerTokens();

        MvcResult r = verifyOtp(email, code);

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(errorCode(r)).as(describe(r)).isEqualTo("AUTH_014");
        soft.assertThat(status(r)).as("Mã HTTP").isEqualTo(410);
        soft.assertThat(message(r)).isEqualTo("Mã xác thực đã hết hạn. Vui lòng bấm gửi lại mã mới.");
        soft.assertAll();
    }

    @Test
    @DisplayName("F12-037 Dùng lại mã OTP đã xác thực thành công bị từ chối như mã sai")
    void f12_037_dungLaiMaOtpBiTuChoi() throws Exception {
        String email = newEmail();
        assertThat(status(sendOtp(email))).isEqualTo(200);
        String code = currentOtp(email);
        stubCustomerTokens();

        MvcResult first = verifyOtp(email, code);
        MvcResult reuse = verifyOtp(email, code);

        assertThat(status(first)).as(describe(first)).isEqualTo(200);
        assertThat(status(reuse)).as(describe(reuse)).isEqualTo(400);
        assertThat(errorCode(reuse)).isEqualTo("AUTH_013");
    }

    @Test
    @DisplayName("F12-038 OTP đúng tạo phiên làm việc 30 ngày và hồ sơ khách hàng")
    void f12_038_otpDungTaoPhienLamViec() throws Exception {
        String email = newEmail();
        assertThat(status(sendOtp(email))).isEqualTo(200);
        stubCustomerTokens();

        MvcResult r = verifyOtp(email, currentOtp(email));

        assertThat(status(r)).as(describe(r)).isEqualTo(200);
        assertThat(data(r).path("accessToken").asText()).isNotBlank();
        assertThat(data(r).path("refreshExpiresIn").asLong()).isEqualTo(2_592_000L);
        assertThat(centralUserRepository.findByEmailIgnoreCaseAndIsDeletedFalse(email)).as("Hồ sơ khách hàng mới được tạo").isPresent();
        assertThat(currentOtp(email)).as("Mã đã dùng bị xóa khỏi bộ nhớ đệm").isNull();
    }

    @Test
    @DisplayName("F12-041 Widget gọi gửi OTP từ tên miền chưa đăng ký \"evil.com\" bị từ chối HTTP 403")
    void f12_041_widgetGoiTuTenMienChuaDangKy() throws Exception {
        String email = newEmail();
        MvcResult r = post(OTP_SEND, null, null, map("email", email, "widgetApiKey", pkAlpha.getWidgetApiKey(), "originDomain", "https://evil.com"));

        assertThat(status(r)).as(describe(r)).isEqualTo(403);
        assertThat(errorCode(r)).isEqualTo("AUTH_020");
        assertThat(currentOtp(email)).isNull();
    }

    @Test
    @DisplayName("F12-042 Tên miền giả mạo \"evilpkalpha.vn\" (đuôi trùng *.pkalpha.vn) bị từ chối HTTP 403")
    void f12_042_tenMienGiaMaoCoDuoiTrungTenMienDangKy() throws Exception {
        String email = newEmail();
        MvcResult fake = post(OTP_SEND, null, null, map("email", email, "widgetApiKey", pkAlpha.getWidgetApiKey(), "originDomain", "https://evilpkalpha.vn"));
        MvcResult real = post(OTP_SEND, null, null, map("email", newEmail(), "widgetApiKey", pkAlpha.getWidgetApiKey(), "originDomain", "https://app.pkalpha.vn"));

        assertThat(status(fake)).as(describe(fake)).isEqualTo(403);
        assertThat(errorCode(fake)).isEqualTo("AUTH_020");
        assertThat(status(real)).as("Đối chứng: tên miền con hợp lệ app.pkalpha.vn: %s", describe(real)).isEqualTo(200);
    }

    @Test
    @DisplayName("F12-043 Kế thừa định danh bằng chữ ký hợp lệ: cấp phiên không cần OTP và đặt lịch thành công")
    void f12_043_keThuaDinhDanhBangChuKyHopLe() throws Exception {
        stubCustomerTokens();
        long ts = Instant.now().getEpochSecond();
        String email = newEmail();
        String payload = CustomerAuthServiceImpl.buildCanonicalWidgetPayload(pkAlpha.getWidgetApiKey(), "MEM-001", email, "0912345678", "Nguyễn Văn Thành Viên", ts);
        String signature = CustomerAuthServiceImpl.computeHmacSha256Hex(payload, pkAlpha.getWidgetSecretKey());

        MvcResult sso = post(WIDGET_SSO, null, null, map(
                "widgetApiKey", pkAlpha.getWidgetApiKey(), "externalMemberId", "MEM-001", "fullName", "Nguyễn Văn Thành Viên",
                "email", email, "phoneNumber", "0912345678", "timestamp", ts, "signature", signature,
                "originDomain", "https://booking.pkalpha.vn"));

        assertThat(status(sso)).as(describe(sso)).isEqualTo(200);
        assertThat(data(sso).path("accessToken").asText()).isNotBlank();
        verify(emailService, never()).sendOtpEmail(anyString(), anyString(), anyLong());
        assertThat(centralUserRepository.findByEmailIgnoreCaseAndIsDeletedFalse(email)).isPresent();

        LocalDate day = LocalDate.now().plusDays(2);
        String slotId = seedSlot(day);
        JsonNode appt = holdAndBook(PK_ALPHA, slotId, "Nguyễn Văn Thành Viên", "0912345678");
        assertThat(appt.path("status").asText()).isEqualTo("CONFIRMED");
    }

    @Test
    @DisplayName("F12-044 Mốc thời gian chữ ký lệch quá 5 phút bị từ chối")
    void f12_044_mocThoiGianChuKyLechQua5Phut() throws Exception {
        long ts = Instant.now().getEpochSecond() - 301;
        String email = newEmail();
        String payload = CustomerAuthServiceImpl.buildCanonicalWidgetPayload(pkAlpha.getWidgetApiKey(), "MEM-002", email, "", "Khách Cũ", ts);
        String signature = CustomerAuthServiceImpl.computeHmacSha256Hex(payload, pkAlpha.getWidgetSecretKey());

        MvcResult r = post(WIDGET_SSO, null, null, map(
                "widgetApiKey", pkAlpha.getWidgetApiKey(), "externalMemberId", "MEM-002", "fullName", "Khách Cũ",
                "email", email, "timestamp", ts, "signature", signature));

        assertThat(status(r)).as(describe(r)).isEqualTo(401);
        assertThat(errorCode(r)).isEqualTo("AUTH_022");
        verify(keycloakTokenService, never()).issueCustomerTokens(any(), any());
    }

    @Test
    @DisplayName("F12-045 Đăng xuất: refresh token bị thu hồi trên máy chủ định danh")
    void f12_045_dangXuat() throws Exception {
        String admin = tenantAdmin(PK_ALPHA);

        MvcResult r = post("/api/v1/auth/logout", admin, null, map("refreshToken", "refresh-token-pk-alpha"));

        assertThat(status(r)).as(describe(r)).isEqualTo(200);
        verify(keycloakTokenService).logout("refresh-token-pk-alpha");
    }

    @Test
    @DisplayName("F12-046 Nhân viên quầy gọi API quản trị dịch vụ POST /api/v1/services bị từ chối HTTP 403")
    void f12_046_phanQuyenTheoVaiTroRbac() throws Exception {
        String counterAuth = counterStaff(PK_ALPHA);

        MvcResult create = post("/api/v1/services", counterAuth, null, map("serviceName", "Dịch vụ lén", "standardDuration", 15, "price", 0));
        MvcResult list = get("/api/v1/services", counterAuth, null);

        assertThat(status(create)).as(describe(create)).isEqualTo(403);
        assertThat(status(list)).as(describe(list)).isEqualTo(403);
        assertThat(executeInTenant(PK_ALPHA, () -> serviceRepository.existsByServiceNameIgnoreCaseAndIsDeletedFalse("Dịch vụ lén"))).isFalse();
    }

    @Test
    @DisplayName("F12-047 Token admin \"pk-alpha\" đọc danh sách nhân viên của \"bv-tam-duc\" bị từ chối HTTP 403")
    void f12_047_coLapDuLieuGiuaCacToChuc() throws Exception {
        MvcResult r = get("/api/v1/staff", tenantAdmin(PK_ALPHA), BV_TAM_DUC);

        assertThat(status(r)).as(describe(r)).isEqualTo(403);
        assertThat(errorCode(r)).isEqualTo("ADMIN_002");
        assertThat(r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).doesNotContain("Bác Sĩ Tâm Đức");
    }

    @Test
    @DisplayName("F12-075 API công khai với mã cơ sở không tồn tại → 404 TENANT_001, gọi lặp lại không làm cạn kết nối")
    void f12_075_maCoSoKhongTonTaiOApiCongKhai() throws Exception {
        for (int i = 0; i < 30; i++) {
            MvcResult r = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .get("/api/v1/public/services").header("X-Tenant-Code", "khong-ton-tai-" + i)).andReturn();
            assertThat(status(r)).as("Lần " + (i + 1) + ": " + describe(r)).isEqualTo(404);
            assertThat(errorCode(r)).isEqualTo("TENANT_001");
        }
        MvcResult ok = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/v1/public/services").header("X-Tenant-Code", PK_ALPHA)).andReturn();
        assertThat(status(ok)).as("Cơ sở hợp lệ sau 30 lần gọi sai: " + describe(ok)).isEqualTo(200);
    }

    private String seedSlot(LocalDate day) {
        TenantStaff spec = seedStaff(PK_ALPHA, "STAFF-0050", "Bác Sĩ Chuyên Viên", "bscv@pkalpha.vn", "0900000050",
                StaffRole.SPECIALIST, StaffStatus.ACTIVE, null);
        assign(PK_ALPHA, spec, kham);
        try {
            MvcResult r = createShift(tenantAdmin(PK_ALPHA), spec.getId(), kham.getId(), day, "09:00:00", "09:15:00");
            return findSlot(adminSlots(tenantAdmin(PK_ALPHA), kham.getId(), day), "09:00").path("id").asText();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
