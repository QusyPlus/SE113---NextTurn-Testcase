# Hướng dẫn chi tiết

## 1. Bộ test này làm gì?

Mỗi hàm được kiểm thử có một bảng Unit Test Case (UTCID01, UTCID02, …) thiết kế bằng kỹ thuật hộp trắng (CFG, độ phức tạp V(G), tập đường độc lập) kết hợp phân hoạch tương đương và giá trị biên. Mỗi UTC được viết thành đúng một phương thức `@Test` để máy tự chạy và so kết quả. Bảng UTC nằm trong "02_NextTurn_WhiteBoxTest.xlsx": mỗi module một sheet, mã hàm U01…U59, U65, U66 (backend) và U60–U64, U67, U70–U87 (frontend, sheet "F12 Frontend", "FE Khách hàng", "FE Quản trị", "FE Quầy - Báo cáo").

Lab 4 bổ sung bộ **System Test** (`lab4/`): mỗi ca hộp đen của "01_NextTurn_BlackBoxTest.xlsx" chạy được ở mức API là một phương thức `@Test` (tên bắt đầu bằng mã ca, ví dụ `f04_028_…` = ca F04-028), chạy trên Spring Boot đầy đủ với MySQL 8.4 và Valkey 8 thật (Testcontainers); Keycloak và gửi thư được giả lập. Ca giao diện chạy bằng Playwright trên frontend thật (`lab4-frontend/`).

Backend NextTurn viết bằng Java nên bộ test dùng **JUnit 5**, công cụ tương đương NUnit trong Java, cộng **Mockito** để giả lập những thứ bên ngoài như database, Valkey, Keycloak, email. Nhờ vậy test chạy được mà không cần bật server hay database.

| NUnit (C#) | JUnit 5 (NextTurn) |
|---|---|
| `[TestFixture]` class | class `...Test` |
| `[Test]` | `@Test` |
| `Assert.AreEqual(a, b)` | `assertEquals(a, b)` |
| Test Explorer trong Visual Studio | Testing trong VS Code / IntelliJ, hoặc `mvnw test` |

## 2. Các file

| File | Công dụng |
|---|---|
| `run-tests.ps1` | Script chạy test trên Windows (PowerShell). |
| `run-tests.sh` | Script chạy test trên macOS, Linux hoặc Git Bash. |
| `lab3/Tenant*UtcTest.java` (6 lớp) | F01 – tạo tổ chức, cập nhật hạn ngạch, tạm ngừng, tự đăng ký, phê duyệt, từ chối (U01–U06). |
| `lab3/Service*UtcTest.java` (3 lớp) | F02 – tạo, sửa, xóa dịch vụ (U07–U09). |
| `lab3/Staff*UtcTest.java` (4 lớp) | F02 – tạo, sửa, xóa nhân sự và phân công dịch vụ (U10–U13). |
| `lab3/Calendar*UtcTest.java` (6 lớp) | F03 – tạo ca, sinh khung giờ, giữ chỗ, xác nhận đặt chỗ, điều chỉnh ca, chính sách đặt hẹn (U14–U19). |
| `lab3/TenantAuthServiceUtcTest.java`, `Otp*UtcTest.java`, `DomainWhitelistUtcTest.java` | F12 – nhận diện cơ sở, OTP, tên miền nhúng widget (U20–U23). |
| `lab3/TenantAuthRequestSrsConformanceTest.java` | 10 test kiểm tra quy tắc mã cơ sở (3–30 ký tự, `a-z 0-9 -`, ca F12-006, F12-007 hộp đen). |
| `lab3/Appointment*UtcTest.java` (5 lớp) | F04 – tạo, hủy, đổi lịch hẹn, phiên giữ chỗ, quyền truy cập lịch hẹn (U24–U28). |
| `lab3/Ticket*UtcTest.java` (4 lớp) | F05 – cấp vé, sinh số thứ tự, vị trí hàng đợi, khôi phục vé (U30–U33). |
| `lab3/CheckIn*UtcTest.java` (4 lớp) | F06 – check-in lịch hẹn, khách vãng lai, QR điểm tiếp đón (U34–U37). |
| `lab3/QueueCalling*UtcTest.java` (5 lớp) | F07 – gọi số, tiếp nhận, tự hoàn tất, vắng mặt, chọn chuyên viên (U38–U42). |
| `lab3/Lobby*UtcTest.java` (3 lớp) | F08 – phát lại SSE theo Last-Event-ID, giới hạn kết nối, phát sự kiện màn hình sảnh (U43–U45). |
| `lab3/Notification*UtcTest.java` (4 lớp) | F09 – nhắc lịch, cảnh báo sắp đến lượt, mẫu thông báo (U46–U49). |
| `lab3/Feedback*UtcTest.java` (4 lớp) | F10 – gửi khảo sát, ghi nhận đánh giá, tổng hợp chỉ số (U50–U53). |
| `lab3/Dashboard*UtcTest.java` (5 lớp) | F11 – tổng quan, tỷ lệ hủy/vắng mặt, hiệu suất, xuất báo cáo, giám sát hạn ngạch (U54–U58). |
| `lab3-frontend/*.utc.test.ts(x)` (5 tệp) | F12 frontend – điều hướng cổng theo vai trò, BFF xác thực mã cơ sở, đổi token, đăng xuất, trang callback (U60–U64). |
| `lab3/TicketLockAcquireUtcTest.java`, `TenantRoutingConnectionUtcTest.java`, `TransactionErrorMappingUtcTest.java` | Khóa cấp vé (U59), kết nối đúng schema tổ chức (U65), đổi lỗi giao dịch thành lỗi nghiệp vụ (U66). |
| `lab3-frontend/KH*`, `QT*`, `QB*` | Frontend cổng khách hàng (U70–U75), quản trị (U76–U81), quầy và báo cáo (U82–U87). |
| `lab4/F01…F12*SystemTest.java` (12 lớp) + `Lab4SystemTestSupport.java` | Lab 4 – thực thi ca hộp đen ở mức API (cần Docker). |
| `lab4-frontend/F*.spec.ts` (14 tệp) + `khHarness.ts` | Lab 4 – thực thi ca hộp đen F01–F12 trên giao diện thật (Playwright). `khHarness.ts` là phần dùng chung, phải chép kèm. |
| `results/` | Sinh ra sau khi chạy (không đưa lên repo). `*.txt`: tóm tắt từng lớp và lý do test Failed; `TEST-*.xml`: cùng kết quả dạng XML. |

Tên phương thức bắt đầu bằng mã UTC; `@DisplayName` của lớp ghi mã hàm. Ví dụ `utcid10_…` trong `CalendarShiftUpdateUtcTest` là UTCID10 của bảng U18 (sheet "F03 Ca trực - Khung giờ").

## 3. Chuẩn bị

1. **JDK 25.** Backend dùng Java 25, JDK 21 trở xuống không biên dịch được. Kiểm tra bằng `java -version`.
   - Windows: nếu đã có JDK 25 trong `%USERPROFILE%\.jdks` (IntelliJ hoặc VS Code tải về) thì script tự dùng. Nếu không, truyền `-JavaHome <thư mục JDK 25>`.
   - macOS / Linux: đặt `JAVA_HOME` trỏ tới JDK 25 trước khi chạy.
2. **Repo backend NextTurn, branch `main` (commit `c62c6f7`).** Các test này gọi thẳng mã của backend nên cần có mã nguồn backend trên máy.
3. **Không cần cài Maven:** backend có sẵn `mvnw`. Lần chạy đầu sẽ tải thư viện nên mất vài phút.

Cách đặt thư mục được khuyên dùng (script tự tìm thư mục `backend` nằm cạnh):

```
<thư mục bất kỳ>/
├── backend/                     repo backend, branch main
└── nextturn-automation-test/    repo này
```

Nếu backend nằm chỗ khác, chỉ đường dẫn bằng `-BackendDir` (Windows), `--backend` (macOS/Linux) hoặc biến môi trường `NEXTTURN_BACKEND`.

## 4. Cách 1: tự chép thư mục lab3 vào backend (khuyên dùng)

Cách này bạn nhìn thấy và kiểm soát được file test nằm ở đâu.

1. Chép **cả thư mục `lab3`** của repo này vào `backend/src/test/java/com/nextturn/`, để có `backend/src/test/java/com/nextturn/lab3/*.java`.
2. Chạy test, chọn một trong hai:
   - **IDE (giống Test Explorer của NUnit):** mở thư mục `backend` bằng VS Code (cài Extension Pack for Java) hoặc IntelliJ IDEA, chờ tải xong dự án Maven. VS Code: bấm biểu tượng **bình thí nghiệm (Testing)** ở thanh bên trái, mở `com.nextturn.lab3`, bấm ▶. IntelliJ: chuột phải thư mục `lab3` → Run Tests. Test đạt có dấu tick xanh, test Failed có dấu X đỏ; bấm vào test đỏ để xem thông báo `expected: ... but was: ...` hoặc câu mô tả lỗi.
   - **Terminal:** tại thư mục `backend`, chạy `.\mvnw.cmd test "-Dtest=com.nextturn.lab3.*Test"` (Windows) hoặc `./mvnw test "-Dtest=com.nextturn.lab3.*Test"`. Báo cáo nằm ở `backend/target/surefire-reports`.
3. **Xong thì xóa thư mục `backend/src/test/java/com/nextturn/lab3`** để repo backend sạch. Kiểm tra bằng `git status` trong thư mục backend: không còn dòng `?? src/test/java/com/nextturn/lab3/` là được.

Nếu VS Code báo lỗi phiên bản Java, mở Settings, tìm `java.configuration.runtimes` và thêm đường dẫn JDK 25.

## 5. Cách 2: chạy bằng script

Windows (PowerShell, tại thư mục repo này):

```powershell
.\run-tests.ps1
```

Nếu PowerShell chặn chạy script: `powershell -ExecutionPolicy Bypass -File .\run-tests.ps1`.

macOS / Linux / Git Bash:

```bash
chmod +x run-tests.sh   # chỉ cần một lần
./run-tests.sh
```

Script tự chép tạm thư mục `lab3` vào `backend/src/test/java/com/nextturn/lab3`, chạy `mvnw test -Dtest=com.nextturn.lab3.*Test`, lấy báo cáo về `results/` rồi xóa bản chép, nên repo backend không bị thay đổi. Màn hình in các dòng `[ERROR] ...` cho test bị Failed (kèm lý do), rồi một dòng tổng `Tests run: 367, Failures: 19, Errors: 0, Skipped: 0` và một dòng tóm tắt cho mỗi lớp.

Chữ `[ERROR]` ở đây chỉ có nghĩa là có test Failed, script không bị hỏng.

## 6. Cách 3: script chép giúp rồi chạy trong IDE

Giống Cách 1 nhưng để script chép và xóa giúp: `.\run-tests.ps1 -CopyOnly` (hoặc `./run-tests.sh --copy-only`), chạy trong IDE, xong thì `.\run-tests.ps1 -Remove` (hoặc `./run-tests.sh --remove`). Script dừng lại nếu trong backend đã có thư mục `lab3`, để không ghi đè lên bản bạn đang chép tay.

## 7. Kết quả mong đợi (backend `c62c6f7`, frontend `1c7035c`, chạy ngày 24/12/2026)

Lab 3 backend: **945 test, 30 Failed**. Lab 3 frontend: **413 test, 9 Failed**. Lab 4: **286 test mức API, 38 Failed** và **195 test Playwright, 50 Failed**.

| Lớp / tệp test | Hàm | Kết quả |
|---|---|---|
| `TenantProvisionCreateUtcTest` | U01 TenantProvisioningServiceImpl.createTenant(request) | 25/26 – UTCID26 (DF-TNT-04) |
| `TenantQuotaUpdateUtcTest` | U02 TenantServiceImpl.updateTenant(tenantIdentifier, request) | 24/25 – UTCID25 (DF-TNT-03) |
| `TenantSuspendUtcTest` | U03 TenantLifecycleServiceImpl.suspendTenant(tenant) | 8/8 Passed |
| `TenantSelfRegisterUtcTest` | U04 TenantProvisioningServiceImpl.registerTenant(request) | 17/17 Passed |
| `TenantApproveUtcTest` | U05 TenantLifecycleServiceImpl.approveTenantRegistration(tenant) | 8/9 – UTCID09 (DF-TNT-02) |
| `TenantRejectUtcTest` | U06 TenantLifecycleServiceImpl.rejectTenantRegistration(tenant, request) | 11/12 – UTCID12 (DF-TNT-01) |
| `ServiceCreateUtcTest` | U07 TenantServiceServiceImpl.createService(request) | 11/13 – UTCID12 (DF-SVC-01), UTCID13 (DF-SVC-02) |
| `ServiceUpdateUtcTest` | U08 TenantServiceServiceImpl.updateService(serviceId, request) | 9/10 – UTCID10 (DF-SVC-01) |
| `ServiceDeleteUtcTest` | U09 TenantServiceServiceImpl.deleteService(serviceId) | 7/7 Passed |
| `StaffCreateUtcTest` | U10 TenantStaffServiceImpl.createStaff(request) | 18/19 – UTCID19 (DF-AUTH-07) |
| `StaffUpdateUtcTest` | U11 TenantStaffServiceImpl.updateStaff(staffId, request) | 17/22 – UTCID07 (DF-STAFF-03), UTCID11 (DF-AUTH-09), UTCID12 (DF-AUTH-06), UTCID13 (DF-STAFF-01), UTCID22 (DF-STAFF-02) |
| `StaffDeleteUtcTest` | U12 TenantStaffServiceImpl.deleteStaff(staffId, hardDelete) | 14/15 – UTCID14 (DF-AUTH-06) |
| `StaffAssignServicesUtcTest` | U13 TenantStaffAssignmentServiceImpl.assignServices(staffId, request) | 9/10 – UTCID10 (DF-STAFF-04) |
| `CalendarShiftCreateUtcTest` | U14 TenantCalendarServiceImpl.createShifts(request) | 28/28 Passed |
| `CalendarSlotGenerateUtcTest` | U15 TenantTimeSlotGeneratorServiceImpl.generateTimeSlotsForShift(shift) | 17/17 Passed |
| `CalendarSlotHoldUtcTest` | U16 TenantTimeSlotHoldingServiceImpl.holdSlot(slotId, holdingMinutes) | 18/18 Passed |
| `CalendarSlotConfirmUtcTest` | U17 TenantTimeSlotHoldingServiceImpl.confirmSlot(slotId, holdingToken) | 11/12 – UTCID12 (DF-CAL-03) |
| `CalendarShiftUpdateUtcTest` | U18 TenantCalendarServiceImpl.updateShift(shiftId, request) | 14/17 – UTCID09 (DF-CAL-02), UTCID10 (DF-CAL-01), UTCID11 (DF-CAL-01) |
| `CalendarSettingsUpdateUtcTest` | U19 TenantCalendarSettingsServiceImpl.updateSettings(request) | 8/8 Passed |
| `AppointmentCreateUtcTest` | U24 TenantAppointmentServiceImpl.createAppointment(request, authenticatedUserId) | 21/21 Passed |
| `AppointmentCancelUtcTest` | U25 TenantAppointmentServiceImpl.cancelAppointment(appointmentIdentifier, request, authenticatedUserId, isAdminOrStaff) | 16/16 Passed |
| `AppointmentRescheduleUtcTest` | U26 TenantAppointmentServiceImpl.rescheduleAppointment(appointmentIdentifier, request, authenticatedUserId, isAdminOrStaff) | 18/20 – UTCID19 (DF-APT-01), UTCID20 (DF-APT-02) |
| `AppointmentHoldingSessionUtcTest` | U27 TenantAppointmentValidatorImpl.validateHoldingSession(slot, providedHoldingToken, now) | 13/13 Passed |
| `AppointmentAuthorizeUtcTest` | U28 TenantAppointmentValidatorImpl.resolveAndAuthorizeAppointment(appointmentIdentifier, customerPhone, authenticatedUserId, isAdminOrStaff) | 13/13 Passed |
| `TicketIssueUtcTest` | U30 TenantTicketServiceImpl.issueTicket(request) | 20/20 Passed |
| `TicketSequenceNextUtcTest` | U31 TenantTicketSequenceGeneratorImpl.nextTicketNumber(tenantCode, service, workDate) | 14/15 – UTCID15 (DF-TKT-03) |
| `TicketQueueMetricsUtcTest` | U32 TenantTicketQueryServiceImpl.enrichWithQueueMetrics(ticket) | 13/13 Passed |
| `TicketRecoverUtcTest` | U33 TenantTicketQueryServiceImpl.recoverTicketsByPhoneToday(customerPhone) | 9/9 Passed |
| `TicketLockAcquireUtcTest` | U59 TenantTicketSequenceGeneratorImpl.acquireTicketLock(tenantCode, serviceId, workDate) | 13/13 Passed |
| `CheckInAppointmentValidateUtcTest` | U34 TenantTicketValidatorImpl.validateAppointmentForCheckIn(request, today) | 17/17 Passed |
| `CheckInWalkInEligibilityUtcTest` | U35 TenantTicketValidatorImpl.validateWalkInEligibility(service, customerPhone, today) | 19/19 Passed |
| `CheckInReceptionQrValidateUtcTest` | U36 TenantReceptionQrTokenServiceImpl.validateAndResolveToken(rawToken) | 22/22 Passed |
| `CheckInReceptionQrGenerateUtcTest` | U37 TenantReceptionQrTokenServiceImpl.generateQrPayload(point, tenantCode) | 17/17 Passed |
| `QueueCallingCallNextUtcTest` | U38 TenantQueueCallingServiceImpl.callNextTicket(request, caller) | 15/16 – UTCID13 (DF-QC-01) |
| `QueueCallingServeUtcTest` | U39 TenantQueueCallingServiceImpl.serveTicket(ticketId, request, caller) | 16/16 Passed |
| `QueueCallingAutoCompleteUtcTest` | U40 TenantQueueCallingServiceImpl.autoCompleteOverdueTickets() | 14/14 Passed |
| `QueueCallingNoShowUtcTest` | U41 TenantQueueCallingServiceImpl.markNoShow(ticketId, request, caller) | 16/16 Passed |
| `QueueCallingSpecialistSelectUtcTest` | U42 TenantSpecialistDispatchServiceImpl.selectOrValidateSpecialist(serviceId, requestedProviderId, workDate, currentTime) | 14/14 Passed |
| `LobbyReplayPlanUtcTest` | U43 SseEventReplayBuffer.planSubscription(channelKey, rawCursor) | 18/18 Passed |
| `LobbyConnectionLimiterUtcTest` | U44 TenantSseConnectionLimiter.acquireTenantSlot(tenantCode) | 11/11 Passed |
| `LobbyBroadcastUtcTest` | U45 TenantLobbySseBroadcasterImpl.broadcastLobbyEvent(tenantCode, eventType, changedTicket) | 15/15 Passed |
| `NotificationReminderDispatchUtcTest` | U46 TenantAppointmentReminderServiceImpl.dispatchUpcomingReminders() | 19/19 Passed |
| `NotificationReminderSendUtcTest` | U47 TenantAppointmentReminderServiceImpl.sendMilestoneReminder(apt, tenantName, isOneHour) | 13/13 Passed |
| `NotificationQueueAlertUtcTest` | U48 TenantQueueAlertServiceImpl.processWaitingTurnAlerts(serviceId, workDate) | 15/15 Passed |
| `NotificationTemplateUpsertUtcTest` | U49 TenantNotificationTemplateServiceImpl.upsertTemplate(templateCode, request) | 12/14 – UTCID07 (DF-NOTI-01), UTCID14 (DF-NOTI-01) |
| `FeedbackSurveyDispatchUtcTest` | U50 TenantFeedbackServiceImpl.dispatchFeedbackSurvey(tenantCode, ticket) | 13/13 Passed |
| `FeedbackSubmitUtcTest` | U51 TenantFeedbackServiceImpl.submitFeedback(feedbackToken, request) | 24/25 – UTCID25 (DF-FB-01) |
| `FeedbackSummaryUtcTest` | U52 TenantFeedbackServiceImpl.getFeedbackSummary(ratingScore, negativeOnly, serviceId, providerId, fromDate, toDate) | 14/14 Passed |
| `FeedbackComputeSummaryUtcTest` | U53 TenantFeedbackAnalyticsServiceImpl.computeSummary(feedbacks) | 14/14 Passed |
| `DashboardOverviewUtcTest` | U54 TenantDashboardServiceImpl.getOverview() | 15/15 Passed |
| `DashboardCancellationNoShowUtcTest` | U55 TenantDashboardServiceImpl.getCancellationAndNoShowAnalytics(preset, fromDate, toDate, serviceId, staffId) | 17/17 Passed |
| `DashboardServicePerformanceUtcTest` | U56 TenantDashboardServiceImpl.getServicePerformanceAnalytics(preset, fromDate, toDate, serviceId, staffId) | 16/17 – UTCID12 (DF-DASH-01) |
| `DashboardExportUtcTest` | U57 DashboardExportServiceImpl.exportOperationalReport(format, preset, fromDate, toDate, serviceId, staffId) | 13/14 – UTCID14 (DF-DASH-03) |
| `DashboardQuotaMonitoringUtcTest` | U58 PlatformDashboardServiceImpl.getTenantQuotaMonitoring(filter) | 17/19 – UTCID06 (DF-DASH-02), UTCID07 (DF-DASH-02) |
| `TenantAuthServiceUtcTest` | U20 TenantAuthServiceImpl.authenticateTenant(request) | 11/11 Passed |
| `OtpServiceVerifyOtpUtcTest` | U21 OtpServiceImpl.verifyOtp(contact, rawOtp) | 15/15 Passed |
| `OtpServiceSendOtpUtcTest` | U22 OtpServiceImpl.generateAndSendOtp(contact, isExistingUser) | 12/12 Passed |
| `DomainWhitelistUtcTest` | U23 CustomerAuthServiceImpl.isDomainWhitelisted(candidateDomain, allowedDomains) | 28/28 Passed |
| `TenantRoutingConnectionUtcTest` | U65 TenantRoutingDataSource.getConnection() | 12/12 Passed |
| `TransactionErrorMappingUtcTest` | U66 GlobalExceptionHandler.handleTransactionException(ex, request, response) | 7/7 Passed |
| `PortalDestination.utc.test.ts` | U60 computePortalDestination(primaryRole, tenantCode) | 17/17 Passed |
| `TenantVerifyRoute.utc.test.ts` | U61 POST /api/auth/tenant/verify – POST(request) | 22/22 Passed |
| `AuthTokenProxy.utc.test.ts` | U62 proxyAuthTokenExchange({ endpointPath, requestBody, clearCookiesPolicy }) | 20/20 Passed |
| `LogoutRoute.utc.test.ts` | U63 POST /api/auth/logout – POST() | 10/10 Passed |
| `OidcCallbackClient.utc.test.tsx` | U64 OidcCallbackClient() – trang /auth/callback | 20/20 Passed |
| `WidgetSsoSignature.utc.test.ts` | U67 verifyWidgetSsoRequestPayload(input) | 24/24 Passed |
| `QTQuotaValidation.utc.test.ts` | U76 validateQuotaInputs(raw) | 14/14 Passed |
| `QTTenantApproveRoute.utc.test.ts` | U77 POST(request, { params }) – /api/admin/tenants/[tenantId]/approve | 14/14 Passed |
| `QTTenantRegisterRoute.utc.test.ts` | U78 POST(request) – /api/register | 21/21 Passed |
| `QTServiceCreateRoute.utc.test.ts` | U79 POST(request) – /api/tenant/services | 15/17 – UTCID04 (DF-FE-36), UTCID11 (DF-FE-37) |
| `QTShiftRecurrence.utc.test.ts` | U80 resolveRecurrenceDates({ workDate, repeatUntil, repeatDays }) | 12/12 Passed |
| `QTShiftCreateRoute.utc.test.ts` | U81 POST(request) – /api/tenant/calendar/shifts | 11/15 – UTCID11 (DF-FE-39), UTCID12 (DF-FE-38), UTCID13 (DF-FE-40), UTCID14 (DF-FE-40) |
| `KHSlotFiltering.utc.test.ts` | U70 filterEligibleTimeSlots(slots, options) | 16/16 Passed |
| `KHSlotHoldRoute.utc.test.ts` | U71 POST /api/public/[tenantSlug]/slots/[slotId]/hold | 21/21 Passed |
| `KHTicketLedger.utc.test.ts` | U72 recordTicketLedgerEntry(entry, options) | 14/14 Passed |
| `KHAppointmentCheckInRoute.utc.test.ts` | U73 POST /api/public/[tenantSlug]/check-in/appointment | 18/19 – UTCID13 (DF-FE-19) |
| `KHLobbyChime.utc.test.ts` | U74 LobbyChimeController.handleStreamEvent(event) | 13/13 Passed |
| `KHFeedbackSubmitRoute.utc.test.ts` | U75 POST /api/public/[tenantSlug]/feedback/[token] | 18/18 Passed |
| `QBCounterShortcut.utc.test.ts` | U82 resolveCounterShortcut(event, activeElement) | 18/19 – UTCID06 (DF-FE-53) |
| `QBCounterReservation.utc.test.ts` | U83 evaluateCounterReservations(input) | 21/21 Passed |
| `QBTicketTransitionRoute.utc.test.ts` | U84 handleTicketTransitionRequest(request, context, action) | 19/19 Passed |
| `QBTemplateRoute.utc.test.ts` | U85 PUT(request, { params: { templateCode } }) | 18/19 – UTCID13 (DF-FE-57) |
| `QBAnalyticsQuery.utc.test.ts` | U86 parseAnalyticsQuery(params) | 15/15 Passed |
| `QBStaffLeaderboard.utc.test.ts` | U87 sortStaffLeaderboard(rows) | 13/13 Passed |

| Lớp / tệp Lab 4 | Kết quả |
|---|---|
| `F01TenantSystemTest` | 16/20 Passed |
| `F02ServiceStaffSystemTest` | 15/19 Passed |
| `F03CalendarSystemTest` | 17/20 Passed |
| `F04AppointmentSystemTest` | 22/26 Passed |
| `F05TicketSystemTest` | 26/28 Passed |
| `F06CheckInSystemTest` | 26/28 Passed |
| `F07QueueCallingSystemTest` | 22/25 Passed |
| `F08LobbyDisplaySystemTest` | 17/19 Passed |
| `F09NotificationSystemTest` | 21/24 Passed |
| `F10FeedbackSystemTest` | 22/25 Passed |
| `F11DashboardSystemTest` | 23/27 Passed |
| `F12AuthSystemTest` | 21/25 Passed |
| `F01PlatformTenants.spec.ts` | 11/16 Passed |
| `F02ServiceStaff.spec.ts` | 10/12 Passed |
| `F03ScheduleSlots.spec.ts` | 8/14 Passed |
| `F04BookingGui.spec.ts` | 11/15 Passed |
| `F05TicketGui.spec.ts` | 9/13 Passed |
| `F06CheckInGui.spec.ts` | 10/12 Passed |
| `F07CounterConsole.spec.ts` | 6/15 Passed |
| `F08LobbyGui.spec.ts` | 4/12 Passed |
| `F09Notifications.spec.ts` | 9/13 Passed |
| `F10FeedbackGui.spec.ts` | 11/12 Passed |
| `F11Dashboards.spec.ts` | 11/13 Passed |
| `F12CustomerIdentity.spec.ts` | 10/11 Passed |
| `F12SessionPortal.spec.ts` | 19/21 Passed |
| `F12TenantEntry.spec.ts` | 16/16 Passed |

**Test Failed ở đây là kết quả đúng của việc kiểm thử:** test viết theo hành vi mong đợi, còn mã nguồn đang sai hoặc khác SRS. Mô tả từng lỗi nằm trong "04c_NextTurn_BugReport.xlsx"; danh sách theo template Lab 4 ở "04a_NextTurn_UnitTestDefectLog.xls" và "04b_NextTurn_SystemTestDefectLog.xls".

- Ca F07-026 (DF-QC-03) và F05-025 (DF-TKT-02) **không ổn định**: chỉ Fail khi thao tác rơi vào cùng một giây với bước trước (MySQL làm tròn DATETIME).
- Nếu một test đang xanh bỗng thành đỏ sau khi có commit mới: mã có lỗi hồi quy hoặc thiết kế đã đổi – cần đối chiếu SRS.
- Nếu không biên dịch được, tên lớp, hàm hoặc tham số đã đổi; cần cập nhật test cho khớp.

## 8. Lỗi thường gặp

| Thông báo | Cách xử lý |
|---|---|
| `Không tìm thấy thư mục backend` | Đặt repo backend cạnh repo này, hoặc chạy với `-BackendDir` / `--backend`. |
| `Maven không tạo báo cáo test` hoặc `release version 25 not supported` | Máy đang dùng JDK cũ hơn 25. Cài JDK 25 rồi truyền `-JavaHome` hoặc đặt `JAVA_HOME`. |
| `Thư mục .../lab3 đã tồn tại` | Lần trước đã chạy `-CopyOnly` / `--copy-only`. Chạy `-Remove` / `--remove` rồi chạy lại. |
| `running scripts is disabled on this system` | Chạy `powershell -ExecutionPolicy Bypass -File .\run-tests.ps1`. |
| `Permission denied` khi chạy `./run-tests.sh` | Chạy `chmod +x run-tests.sh` hoặc `bash run-tests.sh`. |
| `COMPILATION ERROR` với `TenantStaffService`, `TenantStatus.BLOCKED` | Backend đang ở branch `auth-module` cũ. Chuyển backend sang `main` (`git checkout main` rồi `git pull`). |
| Lab 4: mọi test báo `skipped` hoặc `Could not find a valid Docker environment` | Docker Desktop chưa chạy (hoặc bị tắt giữa chừng). Bật Docker Desktop, chờ biểu tượng chuyển xanh rồi chạy lại. Không tắt Docker trong lúc test đang chạy. |

## 9. Lab 4 – System Test

### Backend (mức API)

1. Bật **Docker Desktop** (Testcontainers tự tải ảnh `mysql:8.4` và Valkey ở lần chạy đầu).
2. Chạy `.\run-tests.ps1 -Suite lab4` (hoặc `./run-tests.sh --suite lab4`). Mỗi test làm sạch toàn bộ schema trước khi chạy nên mất 15–90 giây; cả bộ khoảng 2–3 giờ. Muốn nhanh gần gấp đôi, thêm `.withCommand("--innodb-flush-log-at-trx-commit=0", "--sync-binlog=0", "--skip-log-bin")` vào `MYSQL_CONTAINER` trong `BaseIntegrationTest` của bản backend dùng để test (đừng commit). Có thể chạy một lớp: chép `lab4/Lab4SystemTestSupport.java` và lớp cần chạy vào `backend/src/test/java/com/nextturn/lab4/` rồi `.\mvnw.cmd test "-Dtest=com.nextturn.lab4.F04*SystemTest"`.
3. Kết quả từng ca (Pass / Fail, ngày chạy, mã lỗi) đã được ghi vào cột Result / Test date / Note của "01_NextTurn_BlackBoxTest.xlsx". Ca không tự động được (giao diện chưa có, cần Keycloak / SSO / email thật, cần chờ thời gian thực) để Untested, lý do ghi ở cột Note.

### Frontend (Jest + Playwright)

1. Clone repo frontend, cài phụ thuộc: `npx pnpm install --frozen-lockfile`; cài trình duyệt: `npx playwright install chromium`.
2. Lab 3: chép `lab3-frontend/*` vào `src/__lab3__/` của frontend, chạy `npx jest src/__lab3__`.
3. Lab 4: chạy `npx next build --webpack` **cho tới khi xong hẳn** (có thư mục `.next/standalone`), chép `lab4-frontend/*` vào `e2e/lab4/`, chạy `npx playwright test e2e/lab4 --project=desktop-chromium --workers=2`. Bản build bị ngắt giữa chừng làm các trang `/widget` trả nội dung rỗng. Backend và Keycloak được giả lập bằng `e2e/support` của repo.
4. Xong thì xóa hai thư mục vừa chép. Kết quả lần chạy ngày 24/12/2026: `results/frontend/` (Playwright chia nhiều phần; F03-005 và F09-003 lấy ở phần 6 và 7).
