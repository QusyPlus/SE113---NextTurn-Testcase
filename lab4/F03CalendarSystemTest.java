package com.nextturn.lab4;

import com.fasterxml.jackson.databind.JsonNode;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
import com.nextturn.entity.TenantTimeSlot;
import com.nextturn.enums.ServiceStatus;
import com.nextturn.enums.StaffRole;
import com.nextturn.enums.StaffStatus;
import com.nextturn.enums.TenantStatus;
import com.nextturn.service.calendar.TenantTimeSlotHoldingService;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lab 4 – Thực thi test hộp đen F03 Ca trực và khung giờ (REQ-CAL-01 … REQ-CAL-05) ở mức API trên hệ thống thật.
 * Repo NextTurn (backend), branch main, commit 5a9c615; MySQL 8.4 + Valkey 8.0 (Testcontainers), Keycloak giả lập.
 * Nguồn ca kiểm thử: "01_NextTurn_BlackBoxTest.xlsx", sheet F03. Mỗi phương thức ứng với một ca F03-xxx.
 * Ngày D = hôm nay + 3; "Nguyễn Thị Hồng" (SPECIALIST, ACTIVE) phụ trách "Khám tổng quát" (T = 15 phút) và có ca 10:00–14:00 ngày D.
 */
@DisplayName("F03 - Ca trực và khung giờ (System Test, mức API)")
class F03CalendarSystemTest extends Lab4SystemTestSupport {

    private static final String SHIFTS = "/api/v1/calendar/shifts";
    private static final String SETTINGS = "/api/v1/calendar/settings";

    @Autowired
    private TenantTimeSlotHoldingService holdingService;

    private String admin;
    private TenantService kham;
    private TenantStaff hong;
    private TenantStaff binh;
    private TenantStaff nghi;
    private LocalDate d;
    private String hongShiftId;

    @BeforeEach
    void seedF03() throws Exception {
        seedTenant(PK_ALPHA, "Phòng khám Alpha", TenantStatus.ACTIVE, 20);
        seedSettings(PK_ALPHA, 0, 30, 2);
        kham = seedService(PK_ALPHA, "SVC-0001", "Khám tổng quát", 15, 150000, ServiceStatus.ACTIVE);
        hong = seedStaff(PK_ALPHA, "STAFF-0002", "Nguyễn Thị Hồng", "hong@pkalpha.vn", "0901111111",
                StaffRole.SPECIALIST, StaffStatus.ACTIVE, null);
        binh = seedStaff(PK_ALPHA, "STAFF-0003", "Trần Văn Bình", "binh@pkalpha.vn", "0902222222",
                StaffRole.SPECIALIST, StaffStatus.ACTIVE, null);
        nghi = seedStaff(PK_ALPHA, "STAFF-0004", "Lê Văn Nghỉ", "nghi@pkalpha.vn", "0903333333",
                StaffRole.SPECIALIST, StaffStatus.INACTIVE, null);
        assign(PK_ALPHA, hong, kham);
        assign(PK_ALPHA, binh, kham);
        assign(PK_ALPHA, nghi, kham);
        admin = tenantAdmin(PK_ALPHA);
        d = LocalDate.now().plusDays(3);
        MvcResult r = createShift(admin, hong.getId(), kham.getId(), d, "10:00:00", "14:00:00");
        assertThat(status(r)).as("Chuẩn bị ca 10:00–14:00 ngày D: %s", describe(r)).isEqualTo(201);
        hongShiftId = data(r).get(0).path("id").asText();
    }

    private List<String> starts(JsonNode slots) {
        List<String> list = new ArrayList<>();
        slots.forEach(s -> list.add(s.path("slotStart").asText()));
        return list;
    }

    private int shiftCount(String staffId, LocalDate date) throws Exception {
        return data(get(SHIFTS + "?workDate=" + date + "&staffId=" + staffId + "&status=SCHEDULED", admin, null)).size();
    }

    // ================================================================
    // Kiểm tra dữ liệu nhập (Validation)
    // ================================================================

    @Test
    @DisplayName("F03-006 Ngày làm việc hôm qua bị từ chối HTTP 400, hôm nay (20:00–21:00) được chấp nhận")
    void f03_006_ngayLamViecTaiBienHomNay() throws Exception {
        MvcResult yesterday = createShift(admin, binh.getId(), kham.getId(), LocalDate.now().minusDays(1), "20:00:00", "21:00:00");
        MvcResult today = createShift(admin, binh.getId(), kham.getId(), LocalDate.now(), "20:00:00", "21:00:00");

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(yesterday)).as("Ngày hôm qua: %s", describe(yesterday)).isEqualTo(400);
        soft.assertThat(status(today)).as("Ngày hôm nay: %s", describe(today)).isEqualTo(201);
        soft.assertAll();
    }

    @Test
    @DisplayName("F03-007 Giờ bắt đầu bằng hoặc lớn hơn giờ kết thúc (08:00–08:00, 12:00–08:00) bị từ chối HTTP 400")
    void f03_007_gioBatDauKhongNhoHonGioKetThuc() throws Exception {
        LocalDate d1 = d.plusDays(1);
        MvcResult equal = createShift(admin, hong.getId(), kham.getId(), d1, "08:00:00", "08:00:00");
        MvcResult reversed = createShift(admin, hong.getId(), kham.getId(), d1, "12:00:00", "08:00:00");

        assertThat(status(equal)).as(describe(equal)).isEqualTo(400);
        assertThat(errorCode(equal)).isEqualTo("CAL_008");
        assertThat(status(reversed)).as(describe(reversed)).isEqualTo(400);
        assertThat(errorCode(reversed)).isEqualTo("CAL_008");
        assertThat(shiftCount(hong.getId(), d1)).isZero();
    }

    @Test
    @DisplayName("F03-008 Thời lượng ca bằng T_standard (08:00–08:15) sinh 1 khung giờ; thiếu 1 phút (08:00–08:14) bị từ chối")
    void f03_008_thoiLuongCaTaiBienTStandard() throws Exception {
        MvcResult exact = createShift(admin, hong.getId(), kham.getId(), d.plusDays(1), "08:00:00", "08:15:00");
        MvcResult shortBy1 = createShift(admin, hong.getId(), kham.getId(), d.plusDays(2), "08:00:00", "08:14:00");

        assertThat(status(exact)).as(describe(exact)).isEqualTo(201);
        assertThat(adminSlots(admin, kham.getId(), d.plusDays(1)).size()).isEqualTo(1);
        assertThat(status(shortBy1)).as(describe(shortBy1)).isEqualTo(400);
        assertThat(errorCode(shortBy1)).isEqualTo("CAL_009");
    }

    @Test
    @DisplayName("F03-009 Ca trực chồng lấn 13:00–16:00 lên ca 10:00–14:00 bị từ chối kèm thông báo \"Ca trực bị trùng\"")
    void f03_009_caTrucChongLan() throws Exception {
        MvcResult r = createShift(admin, hong.getId(), kham.getId(), d, "13:00:00", "16:00:00");

        assertThat(status(r)).as(describe(r)).isEqualTo(409);
        assertThat(message(r)).isEqualTo("Nhân viên đã được phân công ca trực khác từ 10:00 đến 14:00 trong ngày này. Vui lòng kiểm tra lại.");
        assertThat(shiftCount(hong.getId(), d)).isEqualTo(1);
    }

    @Test
    @DisplayName("F03-010 Ca liền kề 14:00–16:00 (bắt đầu đúng lúc ca cũ kết thúc) tạo được")
    void f03_010_caTrucLienKeKhongBiCoiLaChongLan() throws Exception {
        MvcResult r = createShift(admin, hong.getId(), kham.getId(), d, "14:00:00", "16:00:00");

        assertThat(status(r)).as(describe(r)).isEqualTo(201);
        assertThat(shiftCount(hong.getId(), d)).isEqualTo(2);
    }

    @Test
    @DisplayName("F03-011 Tạo ca cho nhân viên đang VÔ HIỆU HÓA bị từ chối HTTP 400; danh sách nhân viên hoạt động không có người này")
    void f03_011_nhanVienKhongHoatDong() throws Exception {
        MvcResult r = createShift(admin, nghi.getId(), kham.getId(), d.plusDays(1), "08:00:00", "09:00:00");
        JsonNode activeStaff = data(get("/api/v1/staff?status=ACTIVE&size=100", admin, null));

        assertThat(status(r)).as(describe(r)).isEqualTo(400);
        assertThat(errorCode(r)).isEqualTo("CAL_002");
        assertThat(activeStaff.findValuesAsText("fullName")).doesNotContain("Lê Văn Nghỉ");
    }

    @Test
    @DisplayName("F03-012 Chính sách đặt hẹn: số giờ âm và Mở lịch trước tối đa = 0 bị từ chối")
    void f03_012_oChinhSachDatHenKhongNhanSoAm() throws Exception {
        MvcResult negLead = put(SETTINGS, admin, null, map("minLeadTimeHours", -3, "maxAdvanceBookingDays", 5, "cancellationDeadlineHours", 2));
        MvcResult negCancel = put(SETTINGS, admin, null, map("minLeadTimeHours", 2, "maxAdvanceBookingDays", 5, "cancellationDeadlineHours", -3));
        MvcResult zeroDays = put(SETTINGS, admin, null, map("minLeadTimeHours", 2, "maxAdvanceBookingDays", 0, "cancellationDeadlineHours", 2));

        assertThat(status(negLead)).as(describe(negLead)).isEqualTo(400);
        assertThat(status(negCancel)).as(describe(negCancel)).isEqualTo(400);
        assertThat(status(zeroDays)).as(describe(zeroDays)).isEqualTo(400);
        assertThat(data(get(SETTINGS, admin, null)).path("maxAdvanceBookingDays").asInt()).isEqualTo(30);
    }

    // ================================================================
    // Chức năng
    // ================================================================

    @Test
    @DisplayName("F03-013 Tạo ca 08:00–09:00 ngày D+1 sinh đúng 4 khung giờ 15 phút, tất cả AVAILABLE")
    void f03_013_taoCaTrucVaSinhKhungGio() throws Exception {
        MvcResult r = createShift(admin, hong.getId(), kham.getId(), d.plusDays(1), "08:00:00", "09:00:00");

        assertThat(status(r)).as(describe(r)).isEqualTo(201);
        assertThat(shiftCount(hong.getId(), d.plusDays(1))).isEqualTo(1);
        JsonNode slots = adminSlots(admin, kham.getId(), d.plusDays(1));
        assertThat(starts(slots)).containsExactly("08:00:00", "08:15:00", "08:30:00", "08:45:00");
        assertThat(slots.findValuesAsText("slotEnd")).containsExactly("08:15:00", "08:30:00", "08:45:00", "09:00:00");
        assertThat(slots.findValuesAsText("status")).containsOnly("AVAILABLE");
    }

    @Test
    @DisplayName("F03-014 Ca 08:00–08:50 chỉ sinh 3 khung giờ, khoảng 08:45–08:50 không đủ T")
    void f03_014_khungGioCuoiKhongVuotQuaGioKetThucCa() throws Exception {
        MvcResult r = createShift(admin, hong.getId(), kham.getId(), d.plusDays(1), "08:00:00", "08:50:00");

        assertThat(status(r)).as(describe(r)).isEqualTo(201);
        assertThat(starts(adminSlots(admin, kham.getId(), d.plusDays(1)))).containsExactly("08:00:00", "08:15:00", "08:30:00");
    }

    @Test
    @DisplayName("F03-015 Hai nhân viên trùng ca 08:00–09:00: khung giờ có capacity = 2, nhận 2 lượt đặt rồi mới kín")
    void f03_015_sucChuaKhungGioTheoSoNhanVienTrungCa() throws Exception {
        LocalDate d2 = d.plusDays(2);
        assertThat(status(createShift(admin, hong.getId(), kham.getId(), d2, "08:00:00", "09:00:00"))).isEqualTo(201);
        assertThat(status(createShift(admin, binh.getId(), kham.getId(), d2, "08:00:00", "09:00:00"))).isEqualTo(201);

        JsonNode slot = findSlot(adminSlots(admin, kham.getId(), d2), "08:00");
        assertThat(slot.path("capacityPerSlot").asInt()).isEqualTo(2);
        String slotId = slot.path("id").asText();

        holdAndBook(PK_ALPHA, slotId, "Khách Thứ Nhất", "0981000101");
        assertThat(findSlot(adminSlots(admin, kham.getId(), d2), "08:00").path("status").asText())
                .as("Sau lượt đặt thứ nhất khung giờ vẫn còn chỗ").isEqualTo("AVAILABLE");
        holdAndBook(PK_ALPHA, slotId, "Khách Thứ Hai", "0981000102");
        JsonNode full = findSlot(adminSlots(admin, kham.getId(), d2), "08:00");
        assertThat(full.path("status").asText()).isEqualTo("BOOKED");
        assertThat(full.path("bookedCount").asInt()).isEqualTo(2);
    }

    @Test
    @DisplayName("F03-016 Chọn khung giờ \"Còn chỗ\": giữ chỗ tạm thời 10 phút, khung giờ chuyển HOLDING")
    void f03_016_giuChoTamThoi10Phut() throws Exception {
        String slotId = findSlot(adminSlots(admin, kham.getId(), d), "10:00").path("id").asText();
        LocalDateTime before = LocalDateTime.now();

        MvcResult r = holdSlot(PK_ALPHA, slotId);

        assertThat(status(r)).as(describe(r)).isEqualTo(200);
        assertThat(data(r).path("status").asText()).isEqualTo("HOLDING");
        assertThat(data(r).path("holdingToken").asText()).isNotBlank();
        LocalDateTime expires = LocalDateTime.parse(data(r).path("holdingExpiresAt").asText(), java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        assertThat(Duration.between(before, expires).toSeconds()).isBetween(595L, 605L);
        assertThat(findSlot(adminSlots(admin, kham.getId(), d), "10:00").path("status").asText()).isEqualTo("HOLDING");
    }

    @Test
    @DisplayName("F03-017 Hết 10 phút giữ chỗ: khung giờ trở lại AVAILABLE, xác nhận sau đó bị từ chối do hết hạn")
    void f03_017_hetThoiGianGiuCho() throws Exception {
        String slotId = findSlot(adminSlots(admin, kham.getId(), d), "10:00").path("id").asText();
        MvcResult hold = holdSlot(PK_ALPHA, slotId);
        assertThat(status(hold)).as(describe(hold)).isEqualTo(200);
        String token = data(hold).path("holdingToken").asText();
        // Giả lập đã qua 10 phút: lùi thời điểm hết hạn giữ chỗ về quá khứ
        executeInTenant(PK_ALPHA, () -> {
            TenantTimeSlot s = timeSlotRepository.findById(slotId).orElseThrow();
            s.setHoldingExpiresAt(LocalDateTime.now().minusMinutes(1));
            return timeSlotRepository.saveAndFlush(s);
        });

        MvcResult late = book(PK_ALPHA, slotId, token, "Khách Trễ Hạn", "0981000201");
        int released = executeInTenant(PK_ALPHA, () -> holdingService.releaseExpiredHoldingSlots());

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(late)).as("Xác nhận sau khi hết hạn: %s", describe(late)).isEqualTo(400);
        soft.assertThat(message(late)).contains("hết hạn");
        soft.assertThat(released).isGreaterThanOrEqualTo(1);
        soft.assertThat(findSlot(adminSlots(admin, kham.getId(), d), "10:00").path("status").asText()).isEqualTo("AVAILABLE");
        JsonNode publicSlots = data(get("/api/v1/public/appointments/slots?serviceId=" + kham.getId() + "&appointmentDate=" + d, null, PK_ALPHA));
        soft.assertThat(publicSlots.findValuesAsText("id")).as("Widget hiển thị lại khung giờ \"Còn chỗ\"").contains(slotId);
        soft.assertAll();
    }

    @Test
    @DisplayName("F03-018 Hai khách cùng lúc giữ một khung giờ capacity = 1: chỉ 1 người giữ được, người kia nhận thông báo")
    void f03_018_haiKhachCungChonMotKhungGio() throws Exception {
        String slotId = findSlot(adminSlots(admin, kham.getId(), d), "10:15").path("id").asText();
        CountDownLatch gate = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    gate.await(10, TimeUnit.SECONDS);
                    return holdSlot(PK_ALPHA, slotId);
                }));
            }
            gate.countDown();
            List<MvcResult> results = new ArrayList<>();
            for (Future<MvcResult> f : futures) {
                results.add(f.get(30, TimeUnit.SECONDS));
            }
            long ok = results.stream().filter(r -> status(r) == 200).count();
            assertThat(ok).as("Chỉ một khách giữ được chỗ").isEqualTo(1);
            MvcResult loser = results.stream().filter(r -> status(r) != 200).findFirst().orElseThrow();
            assertThat(status(loser)).isEqualTo(409);
            assertThat(message(loser)).isEqualTo("Khung giờ này vừa có người khác nhanh tay chọn trước. Vui lòng chọn một khung giờ khác.");
        }
    }

    @Test
    @DisplayName("F03-019 Khung giờ \"Đang giữ\" và \"Đã kín\" không cho giữ thêm")
    void f03_019_khungGioDangGiuVaDaKin() throws Exception {
        JsonNode slots = adminSlots(admin, kham.getId(), d);
        String holdingId = findSlot(slots, "10:30").path("id").asText();
        String bookedId = findSlot(slots, "10:45").path("id").asText();
        assertThat(status(holdSlot(PK_ALPHA, holdingId))).isEqualTo(200);
        holdAndBook(PK_ALPHA, bookedId, "Khách Đã Đặt", "0981000301");

        MvcResult onHolding = holdSlot(PK_ALPHA, holdingId);
        MvcResult onBooked = holdSlot(PK_ALPHA, bookedId);

        String msg = "Khung giờ này vừa có người khác nhanh tay chọn trước. Vui lòng chọn một khung giờ khác.";
        assertThat(status(onHolding)).as(describe(onHolding)).isEqualTo(409);
        assertThat(message(onHolding)).isEqualTo(msg);
        assertThat(status(onBooked)).as(describe(onBooked)).isEqualTo(409);
    }

    @Test
    @DisplayName("F03-020 Xác nhận đặt hẹn trong thời gian giữ chỗ: trả mã cuộc hẹn, khung giờ chuyển BOOKED")
    void f03_020_xacNhanDatHenTrongThoiGianGiuCho() throws Exception {
        String slotId = findSlot(adminSlots(admin, kham.getId(), d), "11:00").path("id").asText();
        MvcResult hold = holdSlot(PK_ALPHA, slotId);

        MvcResult r = book(PK_ALPHA, slotId, data(hold).path("holdingToken").asText(), "Phạm Thị Đặt Hẹn", "0981000401");

        assertThat(status(r)).as(describe(r)).isEqualTo(201);
        JsonNode a = data(r);
        assertThat(a.path("appointmentCode").asText()).isNotBlank();
        assertThat(a.path("serviceName").asText()).isEqualTo("Khám tổng quát");
        assertThat(a.path("workDate").asText()).isEqualTo(d.toString());
        assertThat(a.path("slotStart").asText()).startsWith("11:00");
        assertThat(a.path("customerName").asText()).isEqualTo("Phạm Thị Đặt Hẹn");
        assertThat(a.path("status").asText()).isEqualTo("CONFIRMED");
        assertThat(findSlot(adminSlots(admin, kham.getId(), d), "11:00").path("status").asText()).isEqualTo("BOOKED");
    }

    @Test
    @DisplayName("F03-021 Hủy ca chưa có lịch hẹn: ca bị hủy, khung giờ bị xóa và không còn trên widget")
    void f03_021_huyCaTrucChuaCoLichHen() throws Exception {
        LocalDate d1 = d.plusDays(1);
        MvcResult created = createShift(admin, hong.getId(), kham.getId(), d1, "08:00:00", "09:00:00");
        String shiftId = data(created).get(0).path("id").asText();

        MvcResult r = delete(SHIFTS + "/" + shiftId, admin, null);

        assertThat(status(r)).as(describe(r)).isEqualTo(200);
        assertThat(data(r).path("status").asText()).isEqualTo("CANCELLED");
        assertThat(shiftCount(hong.getId(), d1)).isZero();
        assertThat(adminSlots(admin, kham.getId(), d1).size()).isZero();
        MvcResult widget = get("/api/v1/public/appointments/slots?serviceId=" + kham.getId() + "&appointmentDate=" + d1, null, PK_ALPHA);
        assertThat(data(widget).isArray() ? data(widget).size() : 0).as(describe(widget)).isZero();
    }

    @Test
    @DisplayName("F03-022 Hủy ca đã có lịch hẹn bị chặn: \"Ca trực hiện có 1 lịch hẹn của khách hàng đã được xác nhận...\"")
    void f03_022_huyCaTrucDaCoLichHen() throws Exception {
        holdAndBook(PK_ALPHA, findSlot(adminSlots(admin, kham.getId(), d), "12:00").path("id").asText(), "Khách Có Hẹn", "0981000501");

        MvcResult r = delete(SHIFTS + "/" + hongShiftId, admin, null);

        assertThat(status(r)).as(describe(r)).isEqualTo(409);
        assertThat(message(r)).isEqualTo("Ca trực hiện có 1 lịch hẹn của khách hàng đã được xác nhận. Vui lòng hủy lịch hẹn hoặc điều chuyển nhân viên thay thế trước khi hủy ca trực này.");
        assertThat(shiftCount(hong.getId(), d)).isEqualTo(1);
    }

    @Test
    @DisplayName("F03-023 Rút ngắn ca 08:00–12:00 thành 08:00–11:45 cắt ngang khung 11:30–12:00 đã đặt bị chặn (1 lịch hẹn)")
    void f03_023_rutNganCaCatNgangKhungGioDaDat() throws Exception {
        TenantService tuVan = seedService(PK_ALPHA, "SVC-0002", "Tư vấn chuyên sâu", 30, 300000, ServiceStatus.ACTIVE);
        assign(PK_ALPHA, binh, tuVan);
        LocalDate d4 = d.plusDays(1);
        MvcResult created = createShift(admin, binh.getId(), tuVan.getId(), d4, "08:00:00", "12:00:00");
        assertThat(status(created)).as(describe(created)).isEqualTo(201);
        String shiftId = data(created).get(0).path("id").asText();
        holdAndBook(PK_ALPHA, findSlot(adminSlots(admin, tuVan.getId(), d4), "11:30").path("id").asText(), "Khách Cuối Ca", "0981000601");

        MvcResult r = put(SHIFTS + "/" + shiftId, admin, null, map("shiftStart", "08:00:00", "shiftEnd", "11:45:00"));

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(r)).as("Rút ngắn ca cắt ngang khung giờ đã đặt phải bị chặn: %s", describe(r)).isEqualTo(409);
        soft.assertThat(message(r)).contains("Ca trực hiện có 1 lịch hẹn");
        soft.assertThat(data(get(SHIFTS + "/" + shiftId, admin, null)).path("shiftEnd").asText()).isEqualTo("12:00:00");
        soft.assertAll();
    }

    @Test
    @DisplayName("F03-025 Lưu chính sách đặt hẹn 2 giờ / 5 ngày / 24 giờ")
    void f03_025_luuChinhSachDatHen() throws Exception {
        MvcResult r = put(SETTINGS, admin, null, map("minLeadTimeHours", 2, "maxAdvanceBookingDays", 5, "cancellationDeadlineHours", 24));

        assertThat(status(r)).as(describe(r)).isEqualTo(200);
        JsonNode s = data(get(SETTINGS, admin, null));
        assertThat(s.path("minLeadTimeHours").asInt()).isEqualTo(2);
        assertThat(s.path("maxAdvanceBookingDays").asInt()).isEqualTo(5);
        assertThat(s.path("cancellationDeadlineHours").asInt()).isEqualTo(24);
        JsonNode pub = data(get("/api/v1/public/calendar/settings", null, PK_ALPHA));
        assertThat(pub.path("maxAdvanceBookingDays").asInt()).as("Widget nhận chính sách mới").isEqualTo(5);
    }

    @Test
    @DisplayName("F03-026 Widget áp dụng ngay chính sách: ngày thứ 6 và khung giờ cách hiện tại dưới 2 giờ không chọn được")
    void f03_026_widgetApDungChinhSachDatHen() throws Exception {
        LocalDate day6 = LocalDate.now().plusDays(6);
        assertThat(status(createShift(admin, binh.getId(), kham.getId(), day6, "09:00:00", "09:15:00"))).isEqualTo(201);
        String day6Url = "/api/v1/public/appointments/slots?serviceId=" + kham.getId() + "&appointmentDate=" + day6;
        assertThat(data(get(day6Url, null, PK_ALPHA)).size()).as("Trước khi đổi chính sách (30 ngày) ngày thứ 6 vẫn đặt được").isEqualTo(1);

        LocalTime soon = LocalTime.now().plusMinutes(30).truncatedTo(ChronoUnit.MINUTES);
        boolean canTestToday = LocalTime.now().isBefore(LocalTime.of(23, 0));
        if (canTestToday) {
            assertThat(status(createShift(admin, binh.getId(), kham.getId(), LocalDate.now(),
                    soon.toString() + ":00", soon.plusMinutes(15).toString() + ":00"))).isEqualTo(201);
        }

        assertThat(status(put(SETTINGS, admin, null, map("minLeadTimeHours", 2, "maxAdvanceBookingDays", 5, "cancellationDeadlineHours", 24)))).isEqualTo(200);

        MvcResult afterDay6 = get(day6Url, null, PK_ALPHA);
        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(status(afterDay6) == 400 || data(afterDay6).size() == 0)
                .as("Ngày thứ 6 ngoài cửa sổ 5 ngày không chọn được: %s", describe(afterDay6)).isTrue();
        if (canTestToday) {
            MvcResult todayRes = get("/api/v1/public/appointments/slots?serviceId=" + kham.getId() + "&appointmentDate=" + LocalDate.now(), null, PK_ALPHA);
            soft.assertThat(data(todayRes).isArray() ? data(todayRes).findValuesAsText("slotStart") : List.of())
                    .as("Khung giờ cách hiện tại dưới 2 giờ không được hiển thị: %s", describe(todayRes))
                    .doesNotContain(soon + ":00");
        }
        soft.assertAll();
    }
}
