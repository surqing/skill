#!/usr/bin/env bash
set -euo pipefail

# Purchase burst test script.
#
# Usage:
#   bash scripts/seckill_purchase_burst.sh [goodsId] [requests] [concurrency] [baseUrl] [startUserId] [apiVersion]
#
# Examples:
#   bash scripts/seckill_purchase_burst.sh 3001 300 60
#   bash scripts/seckill_purchase_burst.sh 3001 300 60 http://localhost:8080 900000
#   bash scripts/seckill_purchase_burst.sh 3002 300 60 http://192.168.1.94:8080 900000
#   bash scripts/seckill_purchase_burst.sh 3001 300 60 http://localhost:8080 900000 v2
#
# Scenarios:
#   BURST_SCENARIO=unique          each request uses a unique userId and clientRequestId
#   BURST_SCENARIO=same-request    all requests use the same userId and same clientRequestId
#   BURST_SCENARIO=repeat-purchase all requests use the same userId but different clientRequestId

GOODS_ID="${1:-3001}"
REQUESTS="${2:-300}"
CONCURRENCY="${3:-60}"
BASE_URL="${4:-http://localhost:8080}"
DEFAULT_START_USER_ID=$(( ($(date +%s) % 1000000) + 900000 ))
START_USER_ID="${5:-${DEFAULT_START_USER_ID}}"
API_VERSION="${6:-${API_VERSION:-v1}}"

SCENARIO="${BURST_SCENARIO:-unique}"
PURCHASE_QUANTITY="${PURCHASE_QUANTITY:-1}"
CLIENT_REQUEST_PREFIX="${CLIENT_REQUEST_PREFIX:-burst-$(date +%Y%m%d%H%M%S)}"
CONNECT_TIMEOUT="${CONNECT_TIMEOUT:-2}"
REQUEST_TIMEOUT="${REQUEST_TIMEOUT:-8}"
DETAIL_SNAPSHOT="${DETAIL_SNAPSHOT:-1}"
WARMUP="${WARMUP:-1}"

ENDPOINT="${BASE_URL}/api/${API_VERSION}/seckill/goods/${GOODS_ID}/purchase"
DETAIL_ENDPOINT="${BASE_URL}/api/${API_VERSION}/seckill/goods/${GOODS_ID}/detail"
WARMUP_ENDPOINT="${BASE_URL}/api/${API_VERSION}/seckill/goods/${GOODS_ID}/warmup"

now_ms() {
  local ts=""
  ts="$(date +%s%3N 2>/dev/null || true)"
  if [[ -n "${ts}" && "${ts}" =~ ^[0-9]+$ ]]; then
    echo "${ts}"
    return
  fi

  python3 - <<'PY'
import time
print(int(time.time() * 1000))
PY
}

if ! command -v curl >/dev/null 2>&1; then
  echo "curl is required." >&2
  exit 1
fi

if ! command -v python3 >/dev/null 2>&1; then
  echo "python3 is required." >&2
  exit 1
fi

if [[ "${SCENARIO}" != "unique" && "${SCENARIO}" != "same-request" && "${SCENARIO}" != "repeat-purchase" ]]; then
  echo "Unsupported BURST_SCENARIO: ${SCENARIO}" >&2
  echo "Allowed values: unique / same-request / repeat-purchase" >&2
  exit 1
fi

if [[ "${API_VERSION}" != "v1" && "${API_VERSION}" != "v2" ]]; then
  echo "Unsupported API_VERSION: ${API_VERSION}" >&2
  echo "Allowed values: v1 / v2" >&2
  exit 1
fi

WARMUP_ENABLED="false"
if [[ "${API_VERSION}" == "v2" && "${WARMUP}" == "1" ]]; then
  WARMUP_ENABLED="true"
fi

print_detail_snapshot() {
  local label="$1"
  local file="$2"

  if [[ "${DETAIL_SNAPSHOT}" != "1" ]]; then
    return
  fi

  if ! curl -sS --connect-timeout "${CONNECT_TIMEOUT}" --max-time "${REQUEST_TIMEOUT}" "${DETAIL_ENDPOINT}" > "${file}"; then
    echo "${label}: failed to fetch detail snapshot from ${DETAIL_ENDPOINT}" >&2
    echo "Hint: if the server runs on another machine, pass baseUrl explicitly, for example:" >&2
    echo "  bash scripts/seckill_purchase_burst.sh ${GOODS_ID} ${REQUESTS} ${CONCURRENCY} http://192.168.1.94:8080 ${START_USER_ID}" >&2
    return 1
  fi

  python3 - "${label}" "${file}" <<'PY'
import json
import pathlib
import sys

label = sys.argv[1]
path = pathlib.Path(sys.argv[2])

try:
    obj = json.loads(path.read_text(encoding="utf-8"))
except json.JSONDecodeError:
    print(f"{label}: malformed detail response")
    sys.exit(0)

data = obj.get("data") if isinstance(obj, dict) else None
if not isinstance(data, dict):
    print(f"{label}: code={obj.get('code')} message={obj.get('message')}")
    sys.exit(0)

print(
    f"{label}: "
    f"goodsId={data.get('seckillGoodsId')} "
    f"availableStock={data.get('availableStock')} "
    f"seckillStock={data.get('seckillStock')} "
    f"canPurchase={data.get('canPurchase')} "
    f"reason={data.get('purchaseDisabledReason')}"
)
PY
}

warmup_if_needed() {
  if [[ "${API_VERSION}" != "v2" || "${WARMUP}" != "1" ]]; then
    return 0
  fi

  local file="$1"
  if ! curl -sS \
    --connect-timeout "${CONNECT_TIMEOUT}" \
    --max-time "${REQUEST_TIMEOUT}" \
    -X POST "${WARMUP_ENDPOINT}" > "${file}"; then
    echo "warmup: failed to call ${WARMUP_ENDPOINT}" >&2
    return 1
  fi

  python3 - "${file}" <<'PY'
import json
import pathlib
import sys

path = pathlib.Path(sys.argv[1])
try:
    obj = json.loads(path.read_text(encoding="utf-8"))
except json.JSONDecodeError:
    print("warmup: malformed response")
    sys.exit(1)

if obj.get("code") != 0:
    print(f"warmup: code={obj.get('code')} message={obj.get('message')}")
    sys.exit(1)

data = obj.get("data") if isinstance(obj, dict) else None
stock = data.get("availableStock") if isinstance(data, dict) else None
print(f"warmup: ok availableStock={stock}")
PY
}

echo "=== purchase burst parameters ==="
echo "apiVersion=${API_VERSION} goodsId=${GOODS_ID} requests=${REQUESTS} concurrency=${CONCURRENCY}"
echo "baseUrl=${BASE_URL}"
echo "endpoint=${ENDPOINT}"
echo "scenario=${SCENARIO} purchaseQuantity=${PURCHASE_QUANTITY}"
echo "startUserId=${START_USER_ID} clientRequestPrefix=${CLIENT_REQUEST_PREFIX}"
echo "connectTimeout=${CONNECT_TIMEOUT}s requestTimeout=${REQUEST_TIMEOUT}s warmup=${WARMUP_ENABLED}"
echo

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "${TMP_DIR}"' EXIT

if ! warmup_if_needed "${TMP_DIR}/warmup.json"; then
  exit 1
fi

if ! print_detail_snapshot "before" "${TMP_DIR}/before-detail.json"; then
  exit 1
fi

START_MS="$(now_ms)"

seq 1 "${REQUESTS}" | xargs -I{} -P "${CONCURRENCY}" \
  bash -c '
    idx="$1"
    endpoint="$2"
    goods_id="$3"
    start_user_id="$4"
    purchase_quantity="$5"
    prefix="$6"
    scenario="$7"
    connect_timeout="$8"
    request_timeout="$9"
    tmp_dir="${10}"

    case "${scenario}" in
      unique)
        user_id=$((start_user_id + idx))
        client_request_id="${prefix}-${goods_id}-${user_id}-${idx}"
        ;;
      same-request)
        user_id="${start_user_id}"
        client_request_id="${prefix}-${goods_id}-same"
        ;;
      repeat-purchase)
        user_id="${start_user_id}"
        client_request_id="${prefix}-${goods_id}-${idx}"
        ;;
    esac

    body=$(printf "{\"userId\":%s,\"purchaseQuantity\":%s,\"clientRequestId\":\"%s\"}" \
      "${user_id}" "${purchase_quantity}" "${client_request_id}")

    curl -s \
      --connect-timeout "${connect_timeout}" \
      --max-time "${request_timeout}" \
      -w "\n__META__ %{http_code} %{time_total}\n" \
      -X POST "${endpoint}" \
      -H "Content-Type: application/json" \
      --data-raw "${body}" \
      > "${tmp_dir}/${idx}.resp" || true
  ' _ "{}" "${ENDPOINT}" "${GOODS_ID}" "${START_USER_ID}" "${PURCHASE_QUANTITY}" \
    "${CLIENT_REQUEST_PREFIX}" "${SCENARIO}" "${CONNECT_TIMEOUT}" "${REQUEST_TIMEOUT}" "${TMP_DIR}"

END_MS="$(now_ms)"

python3 - "${TMP_DIR}" "${REQUESTS}" "${START_MS}" "${END_MS}" "${SCENARIO}" <<'PY'
import json
import math
import pathlib
import sys


def percentile(values, p):
    if not values:
        return 0.0
    index = max(0, math.ceil(p / 100 * len(values)) - 1)
    return values[index]


resp_dir = pathlib.Path(sys.argv[1])
expected = int(sys.argv[2])
start_ms = int(sys.argv[3])
end_ms = int(sys.argv[4])
scenario = sys.argv[5]

latencies_ms = []
http_status_count = {}
api_code_count = {}
api_message_count = {}
success_count = 0
failure_count = 0
malformed_count = 0
order_ids = set()
order_nos = set()

for path in sorted(resp_dir.glob("*.resp"), key=lambda p: int(p.stem)):
    content = path.read_text(encoding="utf-8")
    marker = "\n__META__ "
    if marker not in content:
        malformed_count += 1
        continue

    body, meta = content.rsplit(marker, 1)
    meta_parts = meta.strip().split()
    if len(meta_parts) != 2:
        malformed_count += 1
        continue

    status_code = meta_parts[0]
    elapsed_ms = float(meta_parts[1]) * 1000
    latencies_ms.append(elapsed_ms)
    http_status_count[status_code] = http_status_count.get(status_code, 0) + 1

    try:
        obj = json.loads(body.strip())
    except json.JSONDecodeError:
        malformed_count += 1
        continue

    code = obj.get("code")
    message = obj.get("message")
    api_code_count[str(code)] = api_code_count.get(str(code), 0) + 1
    api_message_count[str(message)] = api_message_count.get(str(message), 0) + 1

    if code == 0:
        success_count += 1
        data = obj.get("data")
        if isinstance(data, dict):
            if data.get("orderId") is not None:
                order_ids.add(str(data.get("orderId")))
            if data.get("orderNo") is not None:
                order_nos.add(str(data.get("orderNo")))
    else:
        failure_count += 1

latencies_ms.sort()
actual = len(latencies_ms)
duration_ms = max(1, end_ms - start_ms)
rps = actual * 1000 / duration_ms

print()
print(f"=== purchase burst summary ({scenario}) ===")
print(f"expected requests: {expected}")
print(f"collected responses: {actual}")
print(f"api success count(code=0): {success_count}")
print(f"api failure count(code!=0): {failure_count}")
print(f"malformed/unfinished count: {malformed_count}")
print(f"unique orderId count: {len(order_ids)}")
print(f"unique orderNo count: {len(order_nos)}")
print(f"duration(ms): {duration_ms}")
print(f"throughput(req/s): {rps:.2f}")

if actual > 0:
    print(f"latency p50(ms): {percentile(latencies_ms, 50):.2f}")
    print(f"latency p95(ms): {percentile(latencies_ms, 95):.2f}")
    print(f"latency p99(ms): {percentile(latencies_ms, 99):.2f}")
    print(f"latency max(ms): {latencies_ms[-1]:.2f}")

if http_status_count:
    print("http status count:")
    for code in sorted(http_status_count):
        print(f"  {code}: {http_status_count[code]}")

if api_code_count:
    print("api code count:")
    for code in sorted(api_code_count, key=lambda v: int(v) if v and v.lstrip('-').isdigit() else v):
        print(f"  {code}: {api_code_count[code]}")

if api_message_count:
    print("api message count:")
    for message in sorted(api_message_count):
        print(f"  {message}: {api_message_count[message]}")

print("=== summary end ===")
PY

echo
print_detail_snapshot "after" "${TMP_DIR}/after-detail.json" || true
