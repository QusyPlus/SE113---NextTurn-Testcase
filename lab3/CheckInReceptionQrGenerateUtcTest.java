package com.nextturn.lab3;

import com.nextturn.constant.ValkeyKeyConstant;
import com.nextturn.dto.checkin.ReceptionQrResponse;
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
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * U37 – Sinh mã QR điểm tiếp đón: token động HMAC xoay vòng 60 giây hoặc token tĩnh để in (REQ-CHECK-IN-03).
 * Mã được kiểm thử: com.nextturn.service.checkin.impl.TenantReceptionQrTokenServiceImpl#generateQrPayload (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F06 Check-in, bảng U37.
 */
@DisplayName("U37 - TenantReceptionQrTokenServiceImpl.generateQrPayload(point, tenantCode)")
class CheckInReceptionQrGenerateUtcTest {

    private static final String TENANT = "pk-alpha";
    /** Bắt đầu một chu kỳ 60 giây (chia hết cho 60). */
    private static final long WINDOW_START = 4_000_000_020L;
    private static final long BUCKET = WINDOW_START / 60;

    private TenantReceptionPointRepository repo;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> ops;
    private TenantReceptionPoint point;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        repo = mock(TenantReceptionPointRepository.class);
        redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        TenantService svc = TenantService.builder().id("svc-001").serviceCode("SVC-0001").serviceName("Khám tổng quát").build();
        point = TenantReceptionPoint.builder().id("rp-001").pointCode("REC-01").pointName("Quầy tiếp đón sảnh A")
                .locationLabel("Tầng 1").service(svc).qrMode(ReceptionQrMode.DYNAMIC).qrSecret("secret-rp-001")
                .rotationSeconds(60).status(ReceptionPointStatus.ACTIVE).isDeleted(false).build();
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    private TenantReceptionQrTokenServiceImpl at(long epochSecond, StringRedisTemplate r) {
        return new TenantReceptionQrTokenServiceImpl(repo, r, Clock.fixed(Instant.ofEpochSecond(epochSecond), ZoneOffset.UTC));
    }

    private static String payloadOf(String token) {
        return new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    @Test
    @DisplayName("UTCID01 [N] Điểm DYNAMIC, giây thứ 15 của chu kỳ → token NTRD, còn 45 giây, cửa sổ [start, start+60)")
    void utcid01_diemDynamicGiayThu15() {
        ReceptionQrResponse r = at(WINDOW_START + 15, redis).generateQrPayload(point, TENANT);
        assertEquals(ReceptionQrMode.DYNAMIC, r.getQrMode());
        assertTrue(r.getQrToken().startsWith("NTRD."));
        assertEquals(TENANT + "|rp-001|" + BUCKET, payloadOf(r.getQrToken()));
        assertEquals(60, r.getRotationSeconds());
        assertEquals(45L, r.getRemainingSeconds());
        assertEquals(Instant.ofEpochSecond(WINDOW_START), r.getIssuedAt());
        assertEquals(Instant.ofEpochSecond(WINDOW_START + 60), r.getExpiresAt());
        assertEquals("svc-001", r.getServiceId());
        assertEquals("/check-in?tenantCode=" + TENANT + "&token=" + r.getQrToken() + "&serviceId=svc-001", r.getCheckInUrl());
    }

    @Test
    @DisplayName("UTCID02 [N] Token sinh ra được chính dịch vụ xác thực thành công trong cùng chu kỳ")
    void utcid02_tokenSinhRaXacThucDuoc() {
        when(repo.findByIdWithServiceAndIsDeletedFalse("rp-001")).thenReturn(Optional.of(point));
        TenantReceptionQrTokenServiceImpl qr = at(WINDOW_START + 15, null);
        String token = qr.generateQrPayload(point, TENANT).getQrToken();
        TenantContextHolder.setTenantCode(TENANT);
        assertSame(point, qr.validateAndResolveToken(token));
    }

    @Test
    @DisplayName("UTCID03 [N] Ghi token vào Valkey với khóa theo chu kỳ và TTL = số giây còn lại")
    void utcid03_ghiTokenVaoValkey() {
        ReceptionQrResponse r = at(WINDOW_START + 15, redis).generateQrPayload(point, TENANT);
        verify(ops).set(ValkeyKeyConstant.receptionQrKey(TENANT, "rp-001", BUCKET), r.getQrToken(), Duration.ofSeconds(45));
    }

    @Test
    @DisplayName("UTCID04 [B] Đúng giây đầu chu kỳ → còn 60 giây")
    void utcid04_giayDauChuKy() {
        assertEquals(60L, at(WINDOW_START, redis).generateQrPayload(point, TENANT).getRemainingSeconds());
    }

    @Test
    @DisplayName("UTCID05 [B] Giây cuối chu kỳ (59) → còn 1 giây")
    void utcid05_giayCuoiChuKy() {
        assertEquals(1L, at(WINDOW_START + 59, redis).generateQrPayload(point, TENANT).getRemainingSeconds());
    }

    @Test
    @DisplayName("UTCID06 [B] Hai thời điểm khác chu kỳ (59 và 60) → hai token khác nhau (mã tự đổi sau 60 giây)")
    void utcid06_haiChuKyKhacToken() {
        String t1 = at(WINDOW_START + 59, null).generateQrPayload(point, TENANT).getQrToken();
        String t2 = at(WINDOW_START + 60, null).generateQrPayload(point, TENANT).getQrToken();
        assertNotEquals(t1, t2);
        assertEquals(t1, at(WINDOW_START, null).generateQrPayload(point, TENANT).getQrToken());
    }

    @Test
    @DisplayName("UTCID07 [A] rotationSeconds = null → mặc định 60 giây")
    void utcid07_rotationNull() {
        point.setRotationSeconds(null);
        assertEquals(60, at(WINDOW_START, null).generateQrPayload(point, TENANT).getRotationSeconds());
    }

    @Test
    @DisplayName("UTCID08 [N] rotationSeconds = 30 → bucket theo 30 giây")
    void utcid08_rotation30() {
        point.setRotationSeconds(30);
        ReceptionQrResponse r = at(WINDOW_START + 40, null).generateQrPayload(point, TENANT);
        assertEquals(TENANT + "|rp-001|" + ((WINDOW_START + 40) / 30), payloadOf(r.getQrToken()));
        assertEquals(20L, r.getRemainingSeconds());
    }

    @Test
    @DisplayName("UTCID09 [B] Mã cơ sở \"  PK-Alpha \" → chuẩn hóa chữ thường, bỏ khoảng trắng")
    void utcid09_maCoSoChuanHoa() {
        ReceptionQrResponse r = at(WINDOW_START, null).generateQrPayload(point, "  PK-Alpha ");
        assertEquals(TENANT, r.getTenantCode());
        assertTrue(payloadOf(r.getQrToken()).startsWith(TENANT + "|"));
    }

    @Test
    @DisplayName("UTCID10 [A] Ghi Valkey lỗi → vẫn trả mã QR (chỉ ghi log DEGRADED)")
    void utcid10_ghiValkeyLoi() {
        doThrow(new RuntimeException("valkey down")).when(ops).set(anyString(), anyString(), any(Duration.class));
        assertNotNull(assertDoesNotThrow(() -> at(WINDOW_START, redis).generateQrPayload(point, TENANT)).getQrToken());
    }

    @Test
    @DisplayName("UTCID11 [A] Không cấu hình Valkey → không ghi cache, vẫn trả token")
    void utcid11_khongCoValkey() {
        assertTrue(at(WINDOW_START, null).generateQrPayload(point, TENANT).getQrToken().startsWith("NTRD."));
        verifyNoInteractions(redis);
    }

    @Test
    @DisplayName("UTCID12 [N] Điểm tiếp đón chung (không gắn dịch vụ) → URL không có serviceId")
    void utcid12_diemKhongGanDichVu() {
        point.setService(null);
        ReceptionQrResponse r = at(WINDOW_START, null).generateQrPayload(point, TENANT);
        assertNull(r.getServiceId());
        assertFalse(r.getCheckInUrl().contains("serviceId="));
    }

    @Test
    @DisplayName("UTCID13 [N] Điểm STATIC → trả token tĩnh đã lưu, không có thời hạn, không ghi Valkey")
    void utcid13_diemStatic() {
        point.setQrMode(ReceptionQrMode.STATIC);
        point.setStaticToken("NTRS.cGstYWxwaGE.abcdef0123456789");
        ReceptionQrResponse r = at(WINDOW_START, redis).generateQrPayload(point, TENANT);
        assertEquals(ReceptionQrMode.STATIC, r.getQrMode());
        assertEquals("NTRS.cGstYWxwaGE.abcdef0123456789", r.getQrToken());
        assertNull(r.getExpiresAt());
        verifyNoInteractions(redis);
    }

    @Test
    @DisplayName("UTCID14 [A] Điểm STATIC nhưng chưa có token tĩnh → CHECKIN_004")
    void utcid14_diemStaticChuaCoToken() {
        point.setQrMode(ReceptionQrMode.STATIC);
        point.setStaticToken("  ");
        assertError(CheckInErrorCode.RECEPTION_QR_INVALID, () -> at(WINDOW_START, null).generateQrPayload(point, TENANT));
    }

    @Test
    @DisplayName("UTCID15 [A] point = null → CHECKIN_001")
    void utcid15_pointNull() {
        assertError(CheckInErrorCode.RECEPTION_POINT_NOT_FOUND, () -> at(WINDOW_START, null).generateQrPayload(null, TENANT));
    }

    @Test
    @DisplayName("UTCID16 [A] Điểm INACTIVE → CHECKIN_003")
    void utcid16_diemInactive() {
        point.setStatus(ReceptionPointStatus.INACTIVE);
        assertError(CheckInErrorCode.RECEPTION_POINT_INACTIVE, () -> at(WINDOW_START, null).generateQrPayload(point, TENANT));
    }

    @Test
    @DisplayName("UTCID17 [A] Điểm đã xóa mềm (isDeleted = true) → CHECKIN_003")
    void utcid17_diemDaXoaMem() {
        point.setIsDeleted(true);
        assertError(CheckInErrorCode.RECEPTION_POINT_INACTIVE, () -> at(WINDOW_START, null).generateQrPayload(point, TENANT));
    }
}
