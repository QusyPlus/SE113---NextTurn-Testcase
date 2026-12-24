# 03_NextTurn_AutomationTest

Bộ test tự động cho NextTurn – backend (branch `main`, commit `c62c6f7`, Java 25, Spring Boot 4.1.1) và frontend (commit `1c7035c`, Next.js 16).

| Thư mục | Lab | Công cụ | Nội dung |
|---|---|---|---|
| `lab3/` | Lab 3 | JUnit 5 + Mockito | 945 test: 935 Unit Test Case của 60 hàm backend + 10 test quy tắc mã cơ sở |
| `lab3-frontend/` | Lab 3 | Jest (jsdom / node) | 413 Unit Test Case của 24 hàm frontend |
| `lab4/` | Lab 4 – System Test | JUnit 5 + MockMvc + Testcontainers (MySQL 8.4, Valkey 8) | 286 ca hộp đen F01–F12 chạy ở mức API |
| `lab4-frontend/` | Lab 4 – System Test | Playwright (Chromium) | 195 ca hộp đen F01–F12 chạy trên giao diện thật, backend giả lập |

Bảng Unit Test Case nằm trong "02_NextTurn_WhiteBoxTest.xlsx", ca hộp đen trong "01_NextTurn_BlackBoxTest.xlsx", lỗi trong "04c_NextTurn_BugReport.xlsx", "04a_NextTurn_UnitTestDefectLog.xls" và "04b_NextTurn_SystemTestDefectLog.xls".

## Chạy nhanh

Cần **JDK 25** và mã nguồn **backend NextTurn (branch `main`)** đặt cạnh thư mục này (hoặc chỉ đường dẫn bằng `-BackendDir` / `--backend`).

```powershell
.\run-tests.ps1               # Lab 3 (không cần Docker)
.\run-tests.ps1 -Suite lab4   # Lab 4 – cần Docker Desktop đang chạy, mất khoảng 2–3 giờ
.\run-tests.ps1 -Suite all    # cả hai
```

macOS / Linux / Git Bash: `./run-tests.sh`, `./run-tests.sh --suite lab4`, `./run-tests.sh --suite all`.

Script chép tạm `lab3` / `lab4` vào `backend/src/test/java/com/nextturn/`, chạy `mvnw`, lấy báo cáo Surefire về `results/` rồi xóa bản chép. Frontend chạy tay: xem `docs/HUONG-DAN.md`, mục 9.

## Kết quả ngày 24/12/2026

| Bộ | Kết quả |
|---|---|
| Lab 3 backend (`lab3`) | 945 test: 915 Passed, 30 Failed |
| Lab 3 frontend (`lab3-frontend`) | 413 test: 404 Passed, 9 Failed |
| Lab 4 backend (`lab4`) | 286 test: 248 Passed, 38 Failed |
| Lab 4 frontend (`lab4-frontend`) | 195 test: 145 Passed, 50 Failed |

Mọi test Failed là lỗi của mã nguồn mà bộ test bắt được (test viết theo hành vi mong đợi), không phải lỗi của test. Bảng chi tiết theo lớp: `docs/HUONG-DAN.md`, mục 7.

## Cấu trúc

```
├── lab3/              61 lớp JUnit (Lab 3)
├── lab3-frontend/     24 tệp Jest (Lab 3, frontend)
├── lab4/              12 lớp System Test + Lab4SystemTestSupport (Lab 4)
├── lab4-frontend/     14 tệp Playwright + khHarness.ts (Lab 4, frontend)
├── run-tests.ps1 / run-tests.sh
├── docs/HUONG-DAN.md  hướng dẫn chi tiết, kết quả mong đợi, lỗi thường gặp
└── results/           báo cáo Surefire (TEST-*.xml, *.txt) và results/frontend (Jest, Playwright JSON)
```
