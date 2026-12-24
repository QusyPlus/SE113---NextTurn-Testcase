package com.nextturn.lab3;

import com.nextturn.entity.TenantFeedback;
import com.nextturn.entity.TenantQueueTicket;
import com.nextturn.entity.TenantService;
import com.nextturn.entity.TenantStaff;
import com.nextturn.enums.DashboardDatePreset;
import com.nextturn.enums.DashboardExportFormat;
import com.nextturn.enums.TicketCustomerType;
import com.nextturn.enums.TicketStatus;
import com.nextturn.exception.BaseErrorCode;
import com.nextturn.exception.BaseException;
import com.nextturn.exception.dashboard.DashboardErrorCode;
import com.nextturn.exception.tenant.TenantErrorCode;
import com.nextturn.infrastructure.multitenancy.TenantContextHolder;
import com.nextturn.repository.feedback.TenantFeedbackRepository;
import com.nextturn.repository.ticket.TenantQueueTicketRepository;
import com.nextturn.service.dashboard.DashboardExportService.ExportedReportFile;
import com.nextturn.service.dashboard.impl.DashboardExportServiceImpl;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.MockedConstruction;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * U57 – Xuất báo cáo vận hành (danh sách vé, thời gian chờ / phục vụ, đánh giá) ra tệp CSV hoặc XLSX theo bộ lọc (REQ-DASHBOARD-04).
 * Mã được kiểm thử: com.nextturn.service.dashboard.impl.DashboardExportServiceImpl#exportOperationalReport (repo NextTurn, branch main, commit 5a9c615).
 * Mỗi phương thức ứng với một Unit Test Case trong "02_NextTurn_WhiteBoxTest.xlsx", sheet F11 Dashboard, bảng U57.
 */
@DisplayName("U57 - DashboardExportServiceImpl.exportOperationalReport(format, preset, fromDate, toDate, serviceId, staffId)")
class DashboardExportUtcTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final LocalDate D = LocalDate.of(2026, 12, 10);
    private static final String BASE = "nextturn-report-pk-alpha-2026-12-10_to_2026-12-10";

    private TenantQueueTicketRepository ticketRepository;
    private TenantFeedbackRepository feedbackRepository;
    private DashboardExportServiceImpl service;
    private TenantService kham;
    private TenantService xetNghiem;
    private TenantStaff bsNam;

    @BeforeEach
    void setUp() {
        ticketRepository = mock(TenantQueueTicketRepository.class);
        feedbackRepository = mock(TenantFeedbackRepository.class);
        when(ticketRepository.findByWorkDateBetweenWithDetails(any(), any())).thenReturn(List.of());
        when(feedbackRepository.findAllForSummary(any(), any(), any(), any(), any(), any())).thenReturn(List.of());
        Clock clock = Clock.fixed(ZonedDateTime.of(D.atTime(17, 0), ZONE).toInstant(), ZONE);
        service = new DashboardExportServiceImpl(ticketRepository, feedbackRepository, clock);
        TenantContextHolder.setTenantCode("PK-Alpha");
        kham = TenantService.builder().id("svc-kham").serviceCode("KTQ").serviceName("Khám tổng quát").standardDuration(15).build();
        xetNghiem = TenantService.builder().id("svc-xn").serviceCode("XN").serviceName("Xét nghiệm máu").standardDuration(10).build();
        bsNam = TenantStaff.builder().id("staff-nam").staffCode("BS-02").fullName("BS. Trần Văn Nam").build();
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    /** Vé A-001 của Nguyễn Thị Hồng: cấp 08:00, phục vụ 08:05, hoàn tất 08:17 (chờ 5 phút, phục vụ 12 phút). */
    private TenantQueueTicket ticketA001() {
        return TenantQueueTicket.builder().id("t-001").ticketCode("A-001").workDate(D).service(kham)
                .customerType(TicketCustomerType.WALK_IN).customerName("Nguyễn Thị Hồng").customerPhone("0901234567")
                .status(TicketStatus.COMPLETED).counterLabel("Quầy 01").provider(bsNam)
                .issuedAt(D.atTime(8, 0)).servedAt(D.atTime(8, 5)).completedAt(D.atTime(8, 17)).build();
    }

    private TenantFeedback feedbackFor(TenantQueueTicket t, int score, String comment) {
        return TenantFeedback.builder().id("fb-" + t.getId()).ticket(t).service(t.getService()).provider(t.getProvider())
                .ratingScore(score).comment(comment).createdAt(D.atTime(9, 0)).build();
    }

    private static String csv(ExportedReportFile f) {
        return new String(f.bytes(), StandardCharsets.UTF_8);
    }

    private static String[] csvLines(ExportedReportFile f) {
        return csv(f).substring(1).split("\r\n");
    }

    private static BaseException assertError(BaseErrorCode expected, Executable call) {
        BaseException ex = assertThrows(BaseException.class, call);
        assertEquals(expected.code(), ex.getCode());
        assertEquals(expected.httpStatus(), ex.getHttpStatus());
        return ex;
    }

    @Test
    @DisplayName("UTCID01 [A] Không chọn định dạng (format = null) → DASH_002")
    void utcid01_khongChonDinhDangFormatNullDash002() {
        BaseException ex = assertError(DashboardErrorCode.UNSUPPORTED_EXPORT_FORMAT,
                () -> service.exportOperationalReport(null, DashboardDatePreset.TODAY, null, null, null, null));
        assertEquals("Định dạng xuất báo cáo không hợp lệ. Chỉ hỗ trợ CSV hoặc XLSX.", ex.getMessage());
        verifyNoInteractions(ticketRepository, feedbackRepository);
    }

    @Test
    @DisplayName("UTCID02 [A] Thiếu tenant context → TenantException TENANT_008")
    void utcid02_thieuTenantContextTenantexceptionTenant008() {
        TenantContextHolder.clear();
        assertError(TenantErrorCode.TENANT_CONTEXT_MISSING,
                () -> service.exportOperationalReport(DashboardExportFormat.CSV, DashboardDatePreset.TODAY, null, null, null, null));
        verifyNoInteractions(ticketRepository, feedbackRepository);
    }

    @Test
    @DisplayName("UTCID03 [A] Khoảng ngày đảo ngược (fromDate 10/12 > toDate 01/12) → DASH_001")
    void utcid03_khoangNgayDaoNguocFromdate1012Todate() {
        assertError(DashboardErrorCode.INVALID_DATE_RANGE, () -> service.exportOperationalReport(
                DashboardExportFormat.CSV, DashboardDatePreset.CUSTOM, D, LocalDate.of(2026, 12, 1), null, null));
        verifyNoInteractions(ticketRepository);
    }

    @Test
    @DisplayName("UTCID04 [N] Xuất CSV hôm nay: tên tệp, MIME, BOM UTF-8, dòng tiêu đề 18 cột, dòng dữ liệu vé A-001 kèm đánh giá")
    void utcid04_xuatCsvHomNayTenTepMime() {
        TenantQueueTicket t = ticketA001();
        when(ticketRepository.findByWorkDateBetweenWithDetails(D, D)).thenReturn(List.of(t));
        when(feedbackRepository.findAllForSummary(any(), any(), any(), any(), any(), any())).thenReturn(List.of(feedbackFor(t, 5, "Rất hài lòng")));

        ExportedReportFile f = service.exportOperationalReport(DashboardExportFormat.CSV, DashboardDatePreset.TODAY, null, null, null, null);

        assertEquals(BASE + ".csv", f.fileName());
        assertEquals("text/csv; charset=UTF-8", f.contentType());
        assertEquals('﻿', csv(f).charAt(0));
        String[] lines = csvLines(f);
        assertEquals(2, lines.length);
        assertEquals(18, lines[0].split(",").length);
        assertEquals("2026-12-10,A-001,WALK_IN,Nguyễn Thị Hồng,0901234567,KTQ,Khám tổng quát,COMPLETED,Quầy 01,BS. Trần Văn Nam,"
                + "2026-12-10T08:00,2026-12-10T08:05,2026-12-10T08:17,5,12,false,5,Rất hài lòng", lines[1]);
    }

    @Test
    @DisplayName("UTCID05 [N] Xuất XLSX: tên tệp .xlsx, MIME OOXML, sheet \"Operational Report\" có tiêu đề và 1 dòng dữ liệu")
    void utcid05_xuatXlsxTenTepXlsxMime() throws Exception {
        TenantQueueTicket t = ticketA001();
        when(ticketRepository.findByWorkDateBetweenWithDetails(D, D)).thenReturn(List.of(t));

        ExportedReportFile f = service.exportOperationalReport(DashboardExportFormat.XLSX, DashboardDatePreset.TODAY, null, null, null, null);

        assertEquals(BASE + ".xlsx", f.fileName());
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", f.contentType());
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(f.bytes()))) {
            Sheet sheet = wb.getSheet("Operational Report");
            assertNotNull(sheet);
            assertEquals(1, sheet.getLastRowNum());
            assertEquals("Ticket Code", sheet.getRow(0).getCell(1).getStringCellValue());
            Row row = sheet.getRow(1);
            assertEquals("A-001", row.getCell(1).getStringCellValue());
            assertEquals("Nguyễn Thị Hồng", row.getCell(3).getStringCellValue());
            assertEquals("12", row.getCell(14).getStringCellValue());
            assertEquals("", row.getCell(16).getStringCellValue());
        }
    }

    @Test
    @DisplayName("UTCID06 [A] Lỗi khi dựng workbook XLSX → DASH_003")
    void utcid06_loiKhiDungWorkbookXlsxDash003() {
        when(ticketRepository.findByWorkDateBetweenWithDetails(D, D)).thenReturn(List.of(ticketA001()));
        try (MockedConstruction<XSSFWorkbook> mocked = mockConstruction(XSSFWorkbook.class,
                (wb, ctx) -> when(wb.createSheet(anyString())).thenThrow(new IllegalStateException("Hết bộ nhớ")))) {
            assertError(DashboardErrorCode.EXPORT_GENERATION_FAILED, () -> service.exportOperationalReport(
                    DashboardExportFormat.XLSX, DashboardDatePreset.TODAY, null, null, null, null));
            assertEquals(1, mocked.constructed().size());
        }
    }

    @Test
    @DisplayName("UTCID07 [N] CSV: ô chứa dấu phẩy và ngoặc kép được bao ngoặc kép, ngoặc kép bên trong nhân đôi")
    void utcid07_csvOChuaDauPhayVaNgoac() {
        TenantQueueTicket t = ticketA001();
        t.setCustomerName("Hồng, \"VIP\"");
        when(ticketRepository.findByWorkDateBetweenWithDetails(D, D)).thenReturn(List.of(t));
        String line = csvLines(service.exportOperationalReport(DashboardExportFormat.CSV, DashboardDatePreset.TODAY, null, null, null, null))[1];
        assertTrue(line.contains(",\"Hồng, \"\"VIP\"\"\",0901234567,"), line);
    }

    @Test
    @DisplayName("UTCID08 [A] CSV: tên khách bắt đầu bằng \"=\" (chèn công thức) → thêm tiền tố nháy đơn")
    void utcid08_csvTenKhachBatDauBangChen() {
        TenantQueueTicket t = ticketA001();
        t.setCustomerName("=HYPERLINK(\"http://x\")");
        when(ticketRepository.findByWorkDateBetweenWithDetails(D, D)).thenReturn(List.of(t));
        String line = csvLines(service.exportOperationalReport(DashboardExportFormat.CSV, DashboardDatePreset.TODAY, null, null, null, null))[1];
        assertTrue(line.contains(",\"'=HYPERLINK(\"\"http://x\"\")\","), line);
    }

    @Test
    @DisplayName("UTCID09 [A] XLSX: nhận xét bắt đầu bằng \"@\" → ô được ghi dạng văn bản có tiền tố nháy đơn")
    void utcid09_xlsxNhanXetBatDauBangO() throws Exception {
        TenantQueueTicket t = ticketA001();
        when(ticketRepository.findByWorkDateBetweenWithDetails(D, D)).thenReturn(List.of(t));
        when(feedbackRepository.findAllForSummary(any(), any(), any(), any(), any(), any())).thenReturn(List.of(feedbackFor(t, 1, "@SUM(A1:A9)")));
        ExportedReportFile f = service.exportOperationalReport(DashboardExportFormat.XLSX, DashboardDatePreset.TODAY, null, null, null, null);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(f.bytes()))) {
            assertEquals("'@SUM(A1:A9)", wb.getSheetAt(0).getRow(1).getCell(17).getStringCellValue());
            assertEquals("1", wb.getSheetAt(0).getRow(1).getCell(16).getStringCellValue());
        }
    }

    @Test
    @DisplayName("UTCID10 [N] Lọc serviceId = svc-kham → chỉ xuất vé Khám tổng quát, truy vấn đánh giá theo dịch vụ")
    void utcid10_locServiceidSvckhamChiXuatVe() {
        TenantQueueTicket xn = ticketA001();
        xn.setId("t-002");
        xn.setTicketCode("B-001");
        xn.setService(xetNghiem);
        when(ticketRepository.findByWorkDateBetweenWithDetails(D, D)).thenReturn(List.of(ticketA001(), xn));
        String[] lines = csvLines(service.exportOperationalReport(DashboardExportFormat.CSV, DashboardDatePreset.TODAY, null, null, " svc-kham ", null));
        assertEquals(2, lines.length);
        assertTrue(lines[1].contains(",A-001,"));
        verify(feedbackRepository).findAllForSummary(isNull(), isNull(), eq("svc-kham"), isNull(),
                eq(D.atStartOfDay()), eq(D.atTime(LocalTime.MAX)));
    }

    @Test
    @DisplayName("UTCID11 [B] Kỳ không có vé → tệp CSV chỉ gồm BOM và dòng tiêu đề")
    void utcid11_kyKhongCoVeTepCsvChi() {
        ExportedReportFile f = service.exportOperationalReport(DashboardExportFormat.CSV, DashboardDatePreset.TODAY, null, null, null, null);
        String[] lines = csvLines(f);
        assertEquals(1, lines.length);
        assertTrue(lines[0].startsWith("Work Date,Ticket Code,"));
        assertTrue(csv(f).endsWith("\r\n"));
    }

    @Test
    @DisplayName("UTCID12 [N] Vé NO_SHOW chưa phục vụ, không có đánh giá → thời gian chờ / phục vụ 0, cột đánh giá trống")
    void utcid12_veNoshowChuaPhucVuKhongCo() {
        TenantQueueTicket t = ticketA001();
        t.setStatus(TicketStatus.NO_SHOW);
        t.setServedAt(null);
        t.setCompletedAt(null);
        t.setProvider(null);
        when(ticketRepository.findByWorkDateBetweenWithDetails(D, D)).thenReturn(List.of(t));
        String line = csvLines(service.exportOperationalReport(DashboardExportFormat.CSV, DashboardDatePreset.TODAY, null, null, null, null))[1];
        assertEquals("2026-12-10,A-001,WALK_IN,Nguyễn Thị Hồng,0901234567,KTQ,Khám tổng quát,NO_SHOW,Quầy 01,,2026-12-10T08:00,,,0,0,false,,", line);
    }

    @Test
    @DisplayName("UTCID13 [N] Xuất CSV khoảng tùy chọn 01/12–07/12 → tên tệp mang đúng khoảng ngày")
    void utcid13_xuatCsvKhoangTuyChon01120712() {
        ExportedReportFile f = service.exportOperationalReport(DashboardExportFormat.CSV, DashboardDatePreset.CUSTOM,
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 7), null, null);
        assertEquals("nextturn-report-pk-alpha-2026-12-01_to_2026-12-07.csv", f.fileName());
        verify(ticketRepository).findByWorkDateBetweenWithDetails(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 7));
    }

    @Test
    @DisplayName("UTCID14 [N] Tệp xuất phải có cột lý do vắng mặt (no-show) theo REQ-DASHBOARD-04")
    void utcid14_tepXuatPhaiCoCotLyDo() {
        String header = csvLines(service.exportOperationalReport(DashboardExportFormat.CSV, DashboardDatePreset.TODAY, null, null, null, null))[0];
        boolean hasReason = Arrays.stream(header.split(","))
                .map(h -> h.toLowerCase(Locale.ROOT))
                .anyMatch(h -> h.contains("reason") || h.contains("lý do"));
        assertTrue(hasReason, "REQ-DASHBOARD-04 yêu cầu tệp xuất chứa lý do no-show nhưng tiêu đề chỉ có: " + header);
    }
}
