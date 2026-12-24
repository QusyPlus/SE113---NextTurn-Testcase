#!/usr/bin/env bash
# Chạy bộ test tự động (JUnit 5) trên repo backend NextTurn, branch main (macOS, Linux, Git Bash).
# Mặc định: chép tạm các lớp test vào <backend>/src/test/java/com/nextturn/lab3 (và lab4), chạy mvnw,
# lấy báo cáo Surefire về thư mục results/ rồi xóa các lớp đã chép (repo backend không bị thay đổi).
#
#   ./run-tests.sh                      chạy bộ Lab 3 (unit test, không cần Docker)
#   ./run-tests.sh --suite lab4         chạy bộ Lab 4 (test hệ thống mức API, cần Docker đang chạy)
#   ./run-tests.sh --suite all          chạy cả hai bộ
#   ./run-tests.sh --backend ~/backend  chỉ rõ thư mục backend
#   ./run-tests.sh --copy-only          chỉ chép test vào backend để chạy bằng IDE
#   ./run-tests.sh --remove             xóa thư mục test đã chép bằng --copy-only
#
# Thư mục backend được tìm theo thứ tự: --backend, biến môi trường NEXTTURN_BACKEND,
# rồi thư mục "backend" nằm cạnh thư mục này hoặc ở các thư mục cha. Yêu cầu: JDK 25.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
BACKEND="${NEXTTURN_BACKEND:-}"
MODE=run
SUITE=lab3

while [ $# -gt 0 ]; do
  case "$1" in
    --backend) BACKEND="$2"; shift 2 ;;
    --suite) SUITE="$2"; shift 2 ;;
    --copy-only) MODE=copy; shift ;;
    --remove) MODE=remove; shift ;;
    -h|--help) sed -n '2,14p' "$0"; exit 0 ;;
    *) echo "Tham số không hợp lệ: $1" >&2; exit 2 ;;
  esac
done
case "$SUITE" in
  lab3|lab4) SUITES="$SUITE" ;;
  all) SUITES="lab3 lab4" ;;
  *) echo "--suite phải là lab3, lab4 hoặc all" >&2; exit 2 ;;
esac

if [ -z "$BACKEND" ]; then
  dir="$SCRIPT_DIR"
  while [ "$dir" != "/" ] && [ ! -f "$dir/backend/mvnw" ]; do dir="$(dirname "$dir")"; done
  if [ ! -f "$dir/backend/mvnw" ]; then
    echo "Không tìm thấy thư mục backend. Đặt repo backend cạnh thư mục này, hoặc chạy với --backend <đường dẫn>." >&2
    exit 1
  fi
  BACKEND="$dir/backend"
fi
BACKEND="$(cd "$BACKEND" && pwd)"
[ -f "$BACKEND/mvnw" ] || { echo "$BACKEND không phải thư mục backend (không có mvnw)." >&2; exit 1; }
BASE="$BACKEND/src/test/java/com/nextturn"
REPORTS="$BACKEND/target/surefire-reports"
RESULTS="$SCRIPT_DIR/results"
echo "Backend: $BACKEND"
echo "Bộ test: $SUITES"

if [ "$MODE" = remove ]; then
  for s in lab3 lab4; do
    if [ -d "$BASE/$s" ]; then rm -rf "$BASE/$s"; echo "Đã xóa $BASE/$s"; fi
  done
  exit 0
fi
for s in $SUITES; do
  if [ -e "$BASE/$s" ]; then
    echo "Thư mục $BASE/$s đã tồn tại (có thể do --copy-only), chạy lại với --remove trước." >&2
    exit 1
  fi
done
for s in $SUITES; do cp -R "$SCRIPT_DIR/$s" "$BASE/$s"; done
if [ "$MODE" = copy ]; then
  echo "Đã chép test vào backend. Mở thư mục backend bằng IDE để chạy; xong thì chạy lại script với --remove."
  exit 0
fi

cleanup() { for s in $SUITES; do rm -rf "$BASE/$s"; done; }
trap cleanup EXIT
PATTERN=""
for s in $SUITES; do
  PATTERN="${PATTERN:+$PATTERN,}com.nextturn.$s.*Test"
  # Xóa báo cáo của lần chạy trước để không lấy nhầm kết quả cũ khi Maven lỗi.
  rm -f "$REPORTS"/*com.nextturn.$s.* 2>/dev/null || true
done
(cd "$BACKEND" && sh ./mvnw -q test "-Dtest=$PATTERN" \
  -Dsurefire.failIfNoSpecifiedTests=false -Dmaven.test.failure.ignore=true 2>&1) |
  grep -E 'Tests run:|ERROR|BUILD FAILURE' || true

if ! ls "$REPORTS"/*com.nextturn.* >/dev/null 2>&1; then
  echo "Maven không tạo báo cáo test, xem lỗi ở trên (thường do chưa cài JDK 25)." >&2
  exit 1
fi
mkdir -p "$RESULTS"
for s in $SUITES; do
  rm -f "$RESULTS"/*com.nextturn.$s.* 2>/dev/null || true
  cp "$REPORTS"/*com.nextturn.$s.* "$RESULTS"/ 2>/dev/null || true
done
echo
echo "Tóm tắt (báo cáo chi tiết trong thư mục results):"
for s in $SUITES; do grep -h 'Tests run' "$RESULTS"/com.nextturn.$s.*.txt 2>/dev/null || true; done
