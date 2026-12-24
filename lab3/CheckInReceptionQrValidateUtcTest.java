package com.nextturn.lab3;

import com.nextturn.entity.TenantReceptionPoint;
import com.nextturn.entity.TenantService;
import com.nextturn.enums.ReceptionPointStatus;
import com.nextturn.enums.ReceptionQrMode;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.checkin.CheckInErrorCode;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.repository.checkin.TenantReceptionPointRepository;
import com.nextturn.service.checkin.impl.TenantReceptionQrTokenServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * U36 – Xác thực token QR điểm tiếp đón (động HMAC 60 giây / tĩnh) và trả về điểm tiếp đón (REQ-CHECK-IN-03).
 * Mã được kiểm thử: com.nextturn.service.checkin.impl.TenantReceptionQrTokenServiceImpl#validateAndResolveToken (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F06 Check-in, bảng U36.
 */
@DisplayName("U36 - TenantReceptionQrTokenServiceImpl.validateAndResolveToken(rawToken)")
class CheckInReceptionQrValidateUtcTest {

    private static final String TENANT = "pk-alpha";
    private static final String SECRET = "secret-rp-001";
    /** Thời điểm hệ thống: giây thứ 30 của chu kỳ 60 giây số BUCKET. */
    private static final long NOW = 4_000_000_050L;
    private static final long BUCKET = NOW / 60;

    private TenantReceptionPointRepository repo;
    private TenantReceptionQrTokenServiceImpl qr;
    private TenantReceptionPoint point;

    @BeforeEach
    void setUp() {
        repo = mock(TenantReceptionPointRepository.class);
        qr = serviceAt(NOW);
        TenantService svc = TenantService.builder().id("svc-001").serviceCode("SVC-0001").serviceName("Khám tổng quát").build();
        point = TenantReceptionPoint.builder().id("rp-001").pointCode("REC-01").pointName("Quầy tiếp đón sảnh A")
                .service(svc).qrMode(ReceptionQrMode.DYNAMIC).qrSecret(SECRET).rotationSeconds(60)
                .status(ReceptionPointStatus.ACTIVE).isDeleted(false).build();
        when(repo.findByIdWithServiceAndIsDeletedFalse("rp-001")).thenReturn(Optional.of(point));
        TenantContextHolder.setTenantCode(TENANT);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    private TenantReceptionQrTokenServiceImpl serviceAt(long epochSecond) {
        return new TenantReceptionQrTokenServiceImpl(repo, null, Clock.fixed(Instant.ofEpochSecond(epochSecond), ZoneOffset.UTC));
    }

    private static String b64(String s) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String hmac(String secret, String payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }

    /** Token động "NTRD.<base64(tenant|pointId|bucket)>.<HMAC>" được ký bằng secret. */
    private static String dynamicToken(String tenant, String pointId, String bucket, String secret) throws Exception {
        String payload = tenant + "|" + pointId + "|" + bucket;
        return "NTRD." + b64(payload) + "." + hmac(secret, payload);
    }

    private String validToken() throws Exception {
        return dynamicToken(TENANT, "rp-001", String.valueOf(BUCKET), SECRET);
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    @Test
    @DisplayName("UTCID01 [N] Token động hợp lệ của chu kỳ hiện tại → trả điểm tiếp đón rp-001")
    void utcid01_tokenDongHopLe() throws Exception {
        assertSame(point, qr.validateAndResolveToken(validToken()));
    }

    @Test
    @DisplayName("UTCID02 [N] Chưa có tenant trong ngữ cảnh → bỏ qua so khớp tenant, vẫn hợp lệ")
    void utcid02_chuaCoTenantNguCanh() throws Exception {
        TenantContextHolder.clear();
        assertSame(point, qr.validateAndResolveToken(validToken()));
    }

    @Test
    @DisplayName("UTCID03 [B] Tenant ngữ cảnh viết hoa \"PK-ALPHA\" → so khớp không phân biệt hoa thường")
    void utcid03_tenantVietHoa() throws Exception {
        TenantContextHolder.setTenantCode("PK-ALPHA");
        assertSame(point, qr.validateAndResolveToken(validToken()));
    }

    @Test
    @DisplayName("UTCID04 [A] Token null → CHECKIN_004")
    void utcid04_tokenNull() {
        assertError(CheckInErrorCode.RECEPTION_QR_INVALID, () -> qr.validateAndResolveToken(null));
    }

    @Test
    @DisplayName("UTCID05 [B] Token toàn khoảng trắng → CHECKIN_004")
    void utcid05_tokenToanKhoangTrang() {
        assertError(CheckInErrorCode.RECEPTION_QR_INVALID, () -> qr.validateAndResolveToken("   "));
    }

    @Test
    @DisplayName("UTCID06 [A] Token động thiếu phần chữ ký (2 phần) → CHECKIN_004")
    void utcid06_tokenDongThieuChuKy() {
        assertError(CheckInErrorCode.RECEPTION_QR_INVALID,
                () -> qr.validateAndResolveToken("NTRD." + b64(TENANT + "|rp-001|" + BUCKET)));
    }

    @Test
    @DisplayName("UTCID07 [A] Payload không phải Base64 URL-safe → CHECKIN_004")
    void utcid07_payloadKhongPhaiBase64() {
        assertError(CheckInErrorCode.RECEPTION_QR_INVALID, () -> qr.validateAndResolveToken("NTRD.@@@###.sig"));
    }

    @Test
    @DisplayName("UTCID08 [A] Payload chỉ có 2 trường (thiếu bucket) → CHECKIN_004")
    void utcid08_payloadThieuTruong() throws Exception {
        String payload = TENANT + "|rp-001";
        assertError(CheckInErrorCode.RECEPTION_QR_INVALID,
                () -> qr.validateAndResolveToken("NTRD." + b64(payload) + "." + hmac(SECRET, payload)));
    }

    @Test
    @DisplayName("UTCID09 [A] Bucket không phải số → CHECKIN_004")
    void utcid09_bucketKhongPhaiSo() throws Exception {
        String token = dynamicToken(TENANT, "rp-001", "abc", SECRET);
        assertError(CheckInErrorCode.RECEPTION_QR_INVALID, () -> qr.validateAndResolveToken(token));
    }

    @Test
    @DisplayName("UTCID10 [A] Token của cơ sở khác (bv-tam-duc) khi đang ở pk-alpha → CHECKIN_004, không tra DB")
    void utcid10_tokenCuaCoSoKhac() throws Exception {
        String token = dynamicToken("bv-tam-duc", "rp-001", String.valueOf(BUCKET), SECRET);
        assertError(CheckInErrorCode.RECEPTION_QR_INVALID, () -> qr.validateAndResolveToken(token));
        verify(repo, never()).findByIdWithServiceAndIsDeletedFalse(anyString());
    }

    @Test
    @DisplayName("UTCID11 [A] Điểm tiếp đón không tồn tại/đã xóa → CHECKIN_004")
    void utcid11_diemTiepDonKhongTonTai() throws Exception {
        String token = dynamicToken(TENANT, "rp-404", String.valueOf(BUCKET), SECRET);
        when(repo.findByIdWithServiceAndIsDeletedFalse("rp-404")).thenReturn(Optional.empty());
        assertError(CheckInErrorCode.RECEPTION_QR_INVALID, () -> qr.validateAndResolveToken(token));
    }

    @Test
    @DisplayName("UTCID12 [A] Điểm tiếp đón INACTIVE → CHECKIN_003")
    void utcid12_diemTiepDonInactive() throws Exception {
        point.setStatus(ReceptionPointStatus.INACTIVE);
        String token = validToken();
        assertError(CheckInErrorCode.RECEPTION_POINT_INACTIVE, () -> qr.validateAndResolveToken(token));
    }

    @Test
    @DisplayName("UTCID13 [A] Token động nhưng điểm cấu hình STATIC → CHECKIN_004")
    void utcid13_tokenDongChoDiemStatic() throws Exception {
        point.setQrMode(ReceptionQrMode.STATIC);
        String token = validToken();
        assertError(CheckInErrorCode.RECEPTION_QR_INVALID, () -> qr.validateAndResolveToken(token));
    }

    @Test
    @DisplayName("UTCID14 [A] Chữ ký HMAC giả mạo (ký bằng secret khác) → CHECKIN_004")
    void utcid14_chuKyGiaMao() throws Exception {
        String token = dynamicToken(TENANT, "rp-001", String.valueOf(BUCKET), "attacker-secret");
        assertError(CheckInErrorCode.RECEPTION_QR_INVALID, () -> qr.validateAndResolveToken(token));
    }

    @Test
    @DisplayName("UTCID15 [A] Bucket ở tương lai (chu kỳ kế tiếp) → CHECKIN_004")
    void utcid15_bucketTuongLai() throws Exception {
        String token = dynamicToken(TENANT, "rp-001", String.valueOf(BUCKET + 1), SECRET);
        assertError(CheckInErrorCode.RECEPTION_QR_INVALID, () -> qr.validateAndResolveToken(token));
    }

    @Test
    @DisplayName("UTCID16 [A] Token của chu kỳ trước (đã quá 60 giây) → CHECKIN_005 hết hạn")
    void utcid16_tokenChuKyTruoc() throws Exception {
        String token = dynamicToken(TENANT, "rp-001", String.valueOf(BUCKET - 1), SECRET);
        assertError(CheckInErrorCode.RECEPTION_QR_EXPIRED, () -> qr.validateAndResolveToken(token));
    }

    @Test
    @DisplayName("UTCID17 [B] Giây cuối cùng của chu kỳ (59/60) → token vẫn hợp lệ")
    void utcid17_giayCuoiCuaChuKy() throws Exception {
        String token = validToken();
        assertSame(point, serviceAt(BUCKET * 60 + 59).validateAndResolveToken(token));
    }

    @Test
    @DisplayName("UTCID18 [B] Giây đầu tiên của chu kỳ mới (60/60) → token chu kỳ cũ hết hạn CHECKIN_005")
    void utcid18_giayDauChuKyMoi() throws Exception {
        String token = validToken();
        assertError(CheckInErrorCode.RECEPTION_QR_EXPIRED, () -> serviceAt((BUCKET + 1) * 60).validateAndResolveToken(token));
    }

    @Test
    @DisplayName("UTCID19 [N] Chu kỳ xoay 30 giây → bucket tính theo 30 giây")
    void utcid19_chuKyXoay30Giay() throws Exception {
        point.setRotationSeconds(30);
        String token = dynamicToken(TENANT, "rp-001", String.valueOf(NOW / 30), SECRET);
        assertSame(point, qr.validateAndResolveToken(token));
    }

    @Test
    @DisplayName("UTCID20 [N] Token tĩnh hợp lệ (điểm ACTIVE) → trả điểm tiếp đón")
    void utcid20_tokenTinhHopLe() {
        point.setQrMode(ReceptionQrMode.STATIC);
        when(repo.findByStaticTokenAndIsDeletedFalse("NTRS.cGstYWxwaGE.abcdef0123456789")).thenReturn(Optional.of(point));
        assertSame(point, qr.validateAndResolveToken("  NTRS.cGstYWxwaGE.abcdef0123456789 "));
    }

    @Test
    @DisplayName("UTCID21 [A] Token tĩnh không tồn tại (đã bị cấp lại) → CHECKIN_004")
    void utcid21_tokenTinhKhongTonTai() {
        when(repo.findByStaticTokenAndIsDeletedFalse("NTRS.old.token")).thenReturn(Optional.empty());
        assertError(CheckInErrorCode.RECEPTION_QR_INVALID, () -> qr.validateAndResolveToken("NTRS.old.token"));
    }

    @Test
    @DisplayName("UTCID22 [A] Token tĩnh của điểm INACTIVE → CHECKIN_003")
    void utcid22_tokenTinhDiemInactive() {
        point.setQrMode(ReceptionQrMode.STATIC);
        point.setStatus(ReceptionPointStatus.INACTIVE);
        when(repo.findByStaticTokenAndIsDeletedFalse("NTRS.x.y")).thenReturn(Optional.of(point));
        assertError(CheckInErrorCode.RECEPTION_POINT_INACTIVE, () -> qr.validateAndResolveToken("NTRS.x.y"));
    }
}
