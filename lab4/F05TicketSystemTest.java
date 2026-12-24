package com.nextturn.lab4;

import com.fasterxml.jackson.databind.JsonNode;
import com.nextturn.constant.QueueEndpointConstant;
import com.nextturn.constant.TenantHeaderConstant;
import com.nextturn.constant.TicketEndpointConstant;
import com.nextturn.dto.queue.CallNextTicketRequest;
import com.nextturn.dto.ticket.IssueTicketRequest;
import com.nextturn.entity.CentralTenantQuota;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantShift;
import com.nextturn.enums.ShiftStatus;
import java.time.LocalTime;
import com.nextturn.enums.ServiceStatus;
import com.nextturn.enums.TicketCustomerType;
import com.nextturn.enums.TicketStatus;
import com.nextturn.integration.BaseIntegrationTest;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Lab 4 – Thực thi test case hộp đen F05 Hàng đợi và cấp vé điện tử (REQ-TICKET-01 … 04) ở mức API
 * trên hệ thống thật (Spring Boot + MySQL 8.4 + Valkey 8 qua Testcontainers).
 * Mỗi phương thức ứng với một test case trong "01_NextTurn_BlackBoxTest.xlsx", sheet F05.
 * Dữ liệu nền: cơ sở clinic-alpha, dịch vụ SVC-001 "Khám Nội Tổng Quát" (15 phút, tiền tố A), ca trực 00:00–23:59:59 hôm nay.
 */
@DisplayName("F05 - Hàng đợi và cấp vé điện tử (System Test)")
class F05TicketSystemTest extends BaseIntegrationTest {

    @Autowired
    private TenantQueueTicketRepository ticketRepository;

    private ClinicFixture fx;

    @BeforeEach
    void seed() {
        fx = seedStandardClinicFixture(DEFAULT_TENANT_CODE);
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions issue(IssueTicketRequest req) throws Exception {
        return mockMvc.perform(post(TicketEndpointConstant.PUBLIC_TICKETS_BASE)
                .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)));
    }

    private ResultActions issueWalkIn(String phone, String name) throws Exception {
        return issue(IssueTicketRequest.builder().serviceId(fx.serviceId()).customerPhone(phone).customerName(name).build());
    }

    private JsonNode issueOk(String phone) throws Exception {
        MvcResult r = issueWalkIn(phone, "Khách " + phone).andExpect(status().isCreated()).andReturn();
        return parseJsonData(r.getResponse().getContentAsString());
    }

    private ResultActions getTicket(String idOrCode) throws Exception {
        return mockMvc.perform(get(TicketEndpointConstant.PUBLIC_TICKETS_BASE + "/" + idOrCode)
                .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode()));
    }

    private ResultActions recover(String phone) throws Exception {
        return mockMvc.perform(get(TicketEndpointConstant.PUBLIC_TICKETS_BASE + TicketEndpointConstant.TICKET_RECOVER)
                .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                .param("customerPhone", phone));
    }

    private void seedTicket(String serviceId, LocalDate workDate, String code, int seq, TicketStatus st, String phone) {
        executeInTenant(fx.tenantCode(), () -> {
            TenantService s = serviceRepository.findById(serviceId).orElseThrow();
            return ticketRepository.save(TenantQueueTicket.builder().id(UUID.randomUUID().toString())
                    .ticketCode(code).sequenceNumber(seq).workDate(workDate).service(s)
                    .customerType(TicketCustomerType.WALK_IN).status(st).customerPhone(phone)
                    .recallCount(0).autoCompleted(false).approachingAlertSent(false)
                    .issuedAt(workDate.atTime(7, 0)).build());
        });
    }

    /** Dịch vụ thứ hai đang hoạt động, có ca trực 00:00–23:59:59 hôm nay của chuyên viên trong dữ liệu nền. */
    private String createSecondService(String code, String name) {
        return executeInTenant(fx.tenantCode(), () -> {
            TenantService s = serviceRepository.save(TenantService.builder()
                    .id(UUID.randomUUID().toString()).serviceCode(code).serviceName(name).standardDuration(15)
                    .price(new BigDecimal("100000.00")).status(ServiceStatus.ACTIVE).isDeleted(false).build());
            shiftRepository.save(TenantShift.builder().id(UUID.randomUUID().toString())
                    .staff(staffRepository.findById(fx.specialistStaffId()).orElseThrow()).service(s)
                    .workDate(LocalDate.now()).shiftStart(LocalTime.of(0, 0)).shiftEnd(LocalTime.of(23, 59, 59))
                    .status(ShiftStatus.SCHEDULED).build());
            return s.getId();
        });
    }

    // ------------------------------------------------------------------ Validation

    @Test
    @DisplayName("F05-007 Cấp vé vãng lai với SĐT 9 chữ số bị từ chối")
    void f05_007_sdt9ChuSo() throws Exception {
        issueWalkIn("090123456", "Nguyễn Thị Hồng").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_002"));
    }

    @Test
    @DisplayName("F05-008 Cấp vé vãng lai với SĐT 11 chữ số bị từ chối")
    void f05_008_sdt11ChuSo() throws Exception {
        issueWalkIn("09012345678", "Nguyễn Thị Hồng").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_002"));
    }

    @Test
    @DisplayName("F05-009 Cấp vé vãng lai với SĐT chứa chữ cái bị từ chối")
    void f05_009_sdtChuaChuCai() throws Exception {
        issueWalkIn("09012abcde", "Nguyễn Thị Hồng").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_002"));
    }

    @Test
    @DisplayName("F05-010 Cấp vé vãng lai không nhập SĐT bị từ chối")
    void f05_010_khongNhapSdt() throws Exception {
        issueWalkIn(null, "Nguyễn Thị Hồng").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("TICKET_002"));
        executeInTenant(fx.tenantCode(), () -> {
            assertThat(ticketRepository.count()).isZero();
            return null;
        });
    }

    @Test
    @DisplayName("F05-011 Cấp vé không chọn dịch vụ bị từ chối")
    void f05_011_khongChonDichVu() throws Exception {
        issue(IssueTicketRequest.builder().customerPhone("0901234567").build())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("TICKET_010"));
    }

    @Test
    @DisplayName("F05-012 Cấp vé cho dịch vụ không tồn tại bị từ chối")
    void f05_012_dichVuKhongTonTai() throws Exception {
        issue(IssueTicketRequest.builder().serviceId(UUID.randomUUID().toString()).customerPhone("0901234567").build())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("TICKET_010"));
    }

    @Test
    @DisplayName("F05-013 Cấp vé cho dịch vụ đang tạm ngưng (INACTIVE) bị từ chối")
    void f05_013_dichVuTamNgung() throws Exception {
        executeInTenant(fx.tenantCode(), () -> {
            TenantService s = serviceRepository.findById(fx.serviceId()).orElseThrow();
            s.setStatus(ServiceStatus.INACTIVE);
            return serviceRepository.save(s);
        });
        issueWalkIn("0901234567", "Nguyễn Thị Hồng").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("TICKET_010"))
                .andExpect(jsonPath("$.message").value("Dịch vụ không tồn tại hoặc hiện đang tạm ngưng tiếp nhận."));
    }

    @Test
    @DisplayName("F05-014 Họ tên khách 151 ký tự bị từ chối")
    void f05_014_hoTen151KyTu() throws Exception {
        issueWalkIn("0901234567", "A".repeat(151)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_002"));
    }

    @Test
    @DisplayName("F05-015 Họ tên khách đúng 150 ký tự được chấp nhận")
    void f05_015_hoTen150KyTu() throws Exception {
        String name = "H".repeat(150);
        issueWalkIn("0901234567", name).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.customerName").value(name));
    }

    @Test
    @DisplayName("F05-016 Tra cứu vé với SĐT để trống")
    void f05_016_traCuuSdtTrong() throws Exception {
        recover("").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("TICKET_009"));
    }

    @Test
    @DisplayName("F05-017 Xem vé với mã vé không tồn tại")
    void f05_017_xemVeMaKhongTonTai() throws Exception {
        getTicket("Z-999").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("TICKET_001"));
    }

    // ------------------------------------------------------------------ Chức năng

    @Test
    @DisplayName("F05-018 Cấp vé vãng lai đầu tiên trong ngày")
    void f05_018_capVeDauTienTrongNgay() throws Exception {
        JsonNode t = issueOk("0901234567");
        assertThat(t.get("ticketCode").asText()).isEqualTo("A-001");
        assertThat(t.get("sequenceNumber").asInt()).isEqualTo(1);
        assertThat(t.get("status").asText()).isEqualTo("WAITING");
        assertThat(t.get("customerType").asText()).isEqualTo("WALK_IN");
        assertThat(t.get("serviceName").asText()).isEqualTo("Khám Nội Tổng Quát");
        assertThat(t.hasNonNull("issuedAt")).isTrue();
        executeInTenant(fx.tenantCode(), () -> {
            TenantQueueTicket db = ticketRepository.findById(t.get("id").asText()).orElseThrow();
            assertThat(db.getStatus()).isEqualTo(TicketStatus.WAITING);
            assertThat(db.getWorkDate()).isEqualTo(LocalDate.now());
            assertThat(db.getCustomerPhone()).isEqualTo("0901234567");
            return null;
        });
    }

    @Test
    @DisplayName("F05-019 Cấp 3 vé liên tiếp: số thứ tự tăng dần, liên tục")
    void f05_019_cap3VeLienTiep() throws Exception {
        List<String> codes = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            codes.add(issueOk("090123456" + i).get("ticketCode").asText());
        }
        assertThat(codes).containsExactly("A-001", "A-002", "A-003");
    }

    @Test
    @DisplayName("F05-020 10 khách lấy số đồng thời: không trùng số, dãy số liên tục")
    void f05_020_10KhachLaySoDongThoi() throws Exception {
        int n = 10;
        CountDownLatch gate = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(n)) {
            for (int i = 0; i < n; i++) {
                String phone = String.format("09800000%02d", i);
                futures.add(pool.submit(() -> {
                    gate.await(10, TimeUnit.SECONDS);
                    return issueWalkIn(phone, "Khách đồng thời").andReturn();
                }));
            }
            gate.countDown();
            Set<Integer> seqs = new HashSet<>();
            Set<String> codes = new HashSet<>();
            int ok = 0;
            for (Future<MvcResult> f : futures) {
                MvcResult r = f.get(60, TimeUnit.SECONDS);
                int st = r.getResponse().getStatus();
                if (st == 201) {
                    ok++;
                    JsonNode d = parseJsonData(r.getResponse().getContentAsString());
                    seqs.add(d.get("sequenceNumber").asInt());
                    codes.add(d.get("ticketCode").asText());
                } else {
                    // Chỉ chấp nhận từ chối "đang xử lý đồng thời, thử lại" – không được lỗi 500/trùng khóa
                    assertThat(st).as("Mã HTTP của yêu cầu bị từ chối").isEqualTo(409);
                    assertThat(r.getResponse().getContentAsString()).contains("TICKET_016");
                }
            }
            assertThat(ok).as("Số vé cấp thành công").isGreaterThan(0);
            assertThat(codes).as("Mã vé không trùng").hasSize(ok);
            assertThat(seqs).as("Dãy số liên tục 1..n").containsExactlyInAnyOrderElementsOf(
                    IntStream.rangeClosed(1, ok).boxed().toList());
        }
    }

    @Test
    @DisplayName("F05-021 Dãy số tự reset về 001 khi sang ngày làm việc mới")
    void f05_021_resetSangNgayMoi() throws Exception {
        seedTicket(fx.serviceId(), LocalDate.now().minusDays(1), "A-015", 15, TicketStatus.COMPLETED, "0911111111");
        assertThat(issueOk("0901234567").get("ticketCode").asText()).isEqualTo("A-001");
    }

    @Test
    @DisplayName("F05-022 Bộ đếm Valkey bị mất: số tiếp theo nối tiếp số lớn nhất trong MySQL")
    void f05_022_khoiPhucSauKhiMatValkey() throws Exception {
        seedTicket(fx.serviceId(), LocalDate.now(), "A-005", 5, TicketStatus.WAITING, "0911111111");
        flushValkey();
        JsonNode t = issueOk("0901234567");
        assertThat(t.get("ticketCode").asText()).isEqualTo("A-006");
        assertThat(t.get("sequenceNumber").asInt()).isEqualTo(6);
    }

    @Test
    @DisplayName("F05-023 Mỗi dịch vụ có dãy số và tiền tố riêng")
    void f05_023_moiDichVuDaySoRieng() throws Exception {
        String svc2 = createSecondService("SVC-002", "Xét nghiệm máu");
        issueOk("0901234567");
        issueOk("0901234568");
        MvcResult r = issue(IssueTicketRequest.builder().serviceId(svc2).customerPhone("0901234569").build())
                .andExpect(status().isCreated()).andReturn();
        assertThat(parseJsonData(r.getResponse().getContentAsString()).get("ticketCode").asText()).isEqualTo("B-001");
    }

    @Test
    @DisplayName("F05-024 Xem vé ảo: vị trí, số người chờ phía trước, thời gian chờ ước tính")
    void f05_024_xemVeAoViTriVaThoiGianCho() throws Exception {
        issueOk("0901234561");
        issueOk("0901234562");
        JsonNode third = issueOk("0901234563");
        getTicket(third.get("ticketCode").asText()).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ticketCode").value("A-003"))
                .andExpect(jsonPath("$.data.serviceName").value("Khám Nội Tổng Quát"))
                .andExpect(jsonPath("$.data.queuePosition").value(3))
                .andExpect(jsonPath("$.data.peopleAheadCount").value(2))
                .andExpect(jsonPath("$.data.estimatedWaitMinutes").value(30))
                .andExpect(jsonPath("$.data.approachingTurnAlert").value(true));
    }

    @Test
    @DisplayName("F05-025 Phiếu vé trả về ngay khi cấp hiển thị đúng vị trí hàng đợi")
    void f05_025_veTraVeNgayKhiCapDungViTri() throws Exception {
        for (int i = 0; i < 5; i++) {
            JsonNode t = issueOk("090765432" + i);
            assertThat(t.get("peopleAheadCount").asLong())
                    .as("Vé %s vừa cấp: số người chờ phía trước", t.get("ticketCode").asText()).isEqualTo(i);
            assertThat(t.get("queuePosition").asLong())
                    .as("Vé %s vừa cấp: vị trí hàng đợi", t.get("ticketCode").asText()).isEqualTo(i + 1);
        }
    }

    @Test
    @DisplayName("F05-026 Sau khi quầy gọi số: vé kế tiếp thấy số đang phục vụ và vị trí 1")
    void f05_026_sauKhiGoiSoCapNhatViTri() throws Exception {
        issueOk("0901234561");
        JsonNode second = issueOk("0901234562");
        String counterAuth = registerStaffBearerToken("COUNTER_STAFF", fx.counterSub(),
                "counter@" + fx.tenantCode() + ".internal", fx.tenantCode());
        mockMvc.perform(post(QueueEndpointConstant.QUEUE_BASE + QueueEndpointConstant.CALL_NEXT)
                        .header(TenantHeaderConstant.X_TENANT_CODE_HEADER, fx.tenantCode())
                        .header("Authorization", counterAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(CallNextTicketRequest.builder()
                                .serviceId(fx.serviceId()).counterLabel("Quầy 01").build())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ticketCode").value("A-001"));
        getTicket(second.get("id").asText()).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentServingNumber").value("A-001"))
                .andExpect(jsonPath("$.data.peopleAheadCount").value(0))
                .andExpect(jsonPath("$.data.queuePosition").value(1));
    }

    @Test
    @DisplayName("F05-027 Tìm vé của tôi bằng SĐT đang có vé chờ")
    void f05_027_timVeBangSdtDangCoVe() throws Exception {
        issueOk("0901234561");
        JsonNode mine = issueOk("0912345678");
        recover("0912345678").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(mine.get("id").asText()))
                .andExpect(jsonPath("$.data[0].ticketCode").value("A-002"))
                .andExpect(jsonPath("$.data[0].queuePosition").value(2));
    }

    @Test
    @DisplayName("F05-028 Tìm vé bằng SĐT không có vé nào trong hôm nay")
    void f05_028_timVeSdtKhongCoVe() throws Exception {
        issueOk("0901234561");
        recover("0999999999").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("TICKET_009"))
                .andExpect(jsonPath("$.message").value(
                        "Không tìm thấy vé hàng đợi nào đang chờ phục vụ với số điện thoại này trong hôm nay."));
    }

    @Test
    @DisplayName("F05-029 Tìm vé bằng SĐT chỉ có vé đã hoàn tất")
    void f05_029_timVeChiCoVeDaHoanTat() throws Exception {
        JsonNode t = issueOk("0912345678");
        executeInTenant(fx.tenantCode(), () -> {
            TenantQueueTicket db = ticketRepository.findById(t.get("id").asText()).orElseThrow();
            db.setStatus(TicketStatus.COMPLETED);
            return ticketRepository.save(db);
        });
        recover("0912345678").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("TICKET_009"));
    }

    @Test
    @DisplayName("F05-030 Cùng SĐT lấy thêm vé khi vé cũ của cùng dịch vụ còn đang chờ")
    void f05_030_cungSdtLayVeLanHai() throws Exception {
        issueOk("0912345678");
        issueWalkIn("0912345678", "Nguyễn Thị Hồng").andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("TICKET_015"));
        executeInTenant(fx.tenantCode(), () -> {
            assertThat(ticketRepository.count()).isEqualTo(1);
            return null;
        });
    }

    @Test
    @DisplayName("F05-031 Cơ sở đã đạt hạn ngạch vé trong ngày theo gói thuê bao")
    void f05_031_datHanNgachVeTrongNgay() throws Exception {
        CentralTenantQuota q = quotaRepository.findByTenantId(fx.tenantId()).orElseThrow();
        q.setDailyTicketQuota(2);
        quotaRepository.save(q);
        issueOk("0901234561");
        issueOk("0901234562");
        issueWalkIn("0901234563", "Khách thứ ba").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("TICKET_017"));
    }

    @Test
    @DisplayName("F05-032 Xem vé công khai bằng mã vé không làm lộ SĐT và họ tên khách")
    void f05_032_xemVeCongKhaiKhongLoThongTinCaNhan() throws Exception {
        issueWalkIn("0912345678", "Nguyễn Thị Hồng").andExpect(status().isCreated());
        // Người lạ (không đăng nhập) đoán mã vé tuần tự A-001
        MvcResult r = getTicket("A-001").andExpect(status().isOk()).andReturn();
        String body = r.getResponse().getContentAsString();
        assertThat(body).as("API công khai trả về nguyên văn SĐT khách hàng").doesNotContain("0912345678");
        assertThat(body).as("API công khai trả về nguyên văn họ tên khách hàng").doesNotContain("Nguyễn Thị Hồng");
    }

    @Test
    @DisplayName("F05-033 Thời gian phản hồi xem vé ảo dưới 300 ms")
    void f05_033_thoiGianPhanHoiXemVe() throws Exception {
        JsonNode t = issueOk("0901234561");
        for (int i = 0; i < 3; i++) {
            getTicket(t.get("id").asText()).andExpect(status().isOk());
        }
        int rounds = 20;
        long start = System.nanoTime();
        for (int i = 0; i < rounds; i++) {
            getTicket(t.get("id").asText()).andExpect(status().isOk());
        }
        long avgMs = (System.nanoTime() - start) / rounds / 1_000_000;
        assertThat(avgMs).as("Thời gian phản hồi trung bình (ms)").isLessThan(300);
    }

    @Test
    @DisplayName("F05-034 15 khách lấy số cùng lúc: cả 15 đều được cấp vé, số liên tục 1–15")
    void f05_034_15KhachLaySoDongThoiDeuThanhCong() throws Exception {
        int n = 15;
        CountDownLatch gate = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(n)) {
            for (int i = 0; i < n; i++) {
                String phone = String.format("09810000%02d", i);
                futures.add(pool.submit(() -> {
                    gate.await(10, TimeUnit.SECONDS);
                    return issueWalkIn(phone, "Khách đồng thời").andReturn();
                }));
            }
            gate.countDown();
            List<Integer> seqs = new ArrayList<>();
            for (Future<MvcResult> f : futures) {
                MvcResult r = f.get(60, TimeUnit.SECONDS);
                assertThat(r.getResponse().getStatus()).as("Khách bị từ chối khi lấy số đồng thời").isEqualTo(201);
                seqs.add(parseJsonData(r.getResponse().getContentAsString()).get("sequenceNumber").asInt());
            }
            assertThat(seqs).containsExactlyInAnyOrderElementsOf(IntStream.rangeClosed(1, n).boxed().toList());
        }
    }
}
