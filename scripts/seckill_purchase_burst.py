#!/usr/bin/env python3
"""
Cross-platform burst test for:
POST /api/{version}/seckill/goods/{id}/purchase

No third-party dependency is required.
"""

from __future__ import annotations

import argparse
import json
import math
import os
import statistics
import sys
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed
from dataclasses import dataclass
from typing import Any


@dataclass(frozen=True)
class Result:
    index: int
    user_id: int
    client_request_id: str
    http_status: str
    elapsed_ms: float
    body: str
    error: str | None


def percentile(values: list[float], p: int) -> float:
    if not values:
        return 0.0
    index = max(0, math.ceil(p / 100 * len(values)) - 1)
    return values[index]


def count_by(values: list[Any]) -> dict[str, int]:
    result: dict[str, int] = {}
    for value in values:
        key = str(value)
        result[key] = result.get(key, 0) + 1
    return result


def print_count(title: str, counts: dict[str, int]) -> None:
    if not counts:
        return
    print(f"{title}:")

    def sort_key(item: tuple[str, int]) -> tuple[int, Any]:
        key = item[0]
        if key.lstrip("-").isdigit():
            return (0, int(key))
        return (1, key)

    for key, value in sorted(counts.items(), key=sort_key):
        print(f"  {key}: {value}")


def build_identity(index: int, args: argparse.Namespace) -> tuple[int, str]:
    if args.scenario == "unique":
        user_id = args.start_user_id + index
        client_request_id = f"{args.client_request_prefix}-{args.goods_id}-{user_id}-{index}"
        return user_id, client_request_id

    if args.scenario == "same-request":
        user_id = args.start_user_id
        client_request_id = f"{args.client_request_prefix}-{args.goods_id}-same"
        return user_id, client_request_id

    if args.scenario == "repeat-purchase":
        user_id = args.start_user_id
        client_request_id = f"{args.client_request_prefix}-{args.goods_id}-{index}"
        return user_id, client_request_id

    raise ValueError(f"unsupported scenario: {args.scenario}")


def fetch_json(url: str, timeout: float) -> tuple[int, dict[str, Any] | None, str]:
    request = urllib.request.Request(url, method="GET")
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            body = response.read().decode("utf-8", errors="replace")
            return response.status, json.loads(body), body
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")
        try:
            parsed = json.loads(body)
        except json.JSONDecodeError:
            parsed = None
        return exc.code, parsed, body
    except Exception as exc:
        return 0, None, str(exc)


def post_json(url: str, timeout: float) -> tuple[int, dict[str, Any] | None, str]:
    request = urllib.request.Request(
        url,
        data=b"",
        method="POST",
        headers={
            "Content-Type": "application/json",
            "Accept": "application/json",
        },
    )
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            body = response.read().decode("utf-8", errors="replace")
            return response.status, json.loads(body), body
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")
        try:
            parsed = json.loads(body)
        except json.JSONDecodeError:
            parsed = None
        return exc.code, parsed, body
    except Exception as exc:
        return 0, None, str(exc)


def warmup_if_needed(args: argparse.Namespace) -> bool:
    if args.api_version != "v2" or not args.warmup:
        return True

    status, obj, raw = post_json(args.warmup_url, args.timeout)
    if status == 0:
        print(f"warmup: failed to call {args.warmup_url}")
        print(f"warmup: {raw}")
        return False

    if not isinstance(obj, dict):
        print(f"warmup: malformed response: {raw[:200]}")
        return False

    if status >= 500 or obj.get("code") != 0:
        print(f"warmup: http={status} code={obj.get('code')} message={obj.get('message')}")
        return False

    data = obj.get("data")
    stock = data.get("availableStock") if isinstance(data, dict) else None
    print(f"warmup: ok goodsId={args.goods_id} availableStock={stock}")
    return True


def print_detail_snapshot(label: str, args: argparse.Namespace) -> bool:
    if not args.detail_snapshot:
        return True

    status, obj, raw = fetch_json(args.detail_url, args.timeout)
    if status == 0:
        print(f"{label}: failed to fetch detail snapshot from {args.detail_url}")
        print(f"{label}: {raw}")
        print("Hint: if the server runs on another machine, pass --base-url explicitly.")
        print("Example: python scripts/seckill_purchase_burst.py --goods-id 3002 --base-url http://192.168.1.94:8080")
        return False

    if not isinstance(obj, dict):
        print(f"{label}: malformed detail response: {raw[:200]}")
        return False

    data = obj.get("data")
    if not isinstance(data, dict):
        print(f"{label}: http={status} code={obj.get('code')} message={obj.get('message')}")
        return status < 500

    print(
        f"{label}: "
        f"goodsId={data.get('seckillGoodsId')} "
        f"availableStock={data.get('availableStock')} "
        f"seckillStock={data.get('seckillStock')} "
        f"canPurchase={data.get('canPurchase')} "
        f"reason={data.get('purchaseDisabledReason')}"
    )
    return True


def send_purchase(index: int, args: argparse.Namespace) -> Result:
    user_id, client_request_id = build_identity(index, args)
    payload = {
        "userId": user_id,
        "purchaseQuantity": args.purchase_quantity,
        "clientRequestId": client_request_id,
    }
    data = json.dumps(payload, separators=(",", ":")).encode("utf-8")
    request = urllib.request.Request(
        args.purchase_url,
        data=data,
        method="POST",
        headers={
            "Content-Type": "application/json",
            "Accept": "application/json",
        },
    )

    start = time.perf_counter()
    try:
        with urllib.request.urlopen(request, timeout=args.timeout) as response:
            body = response.read().decode("utf-8", errors="replace")
            elapsed_ms = (time.perf_counter() - start) * 1000
            return Result(index, user_id, client_request_id, str(response.status), elapsed_ms, body, None)
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")
        elapsed_ms = (time.perf_counter() - start) * 1000
        return Result(index, user_id, client_request_id, str(exc.code), elapsed_ms, body, None)
    except Exception as exc:
        elapsed_ms = (time.perf_counter() - start) * 1000
        return Result(index, user_id, client_request_id, "000", elapsed_ms, "", str(exc))


def parse_response(result: Result) -> tuple[int | None, str | None, dict[str, Any] | None]:
    if not result.body:
        return None, None, None
    try:
        obj = json.loads(result.body)
    except json.JSONDecodeError:
        return None, None, None
    if not isinstance(obj, dict):
        return None, None, None
    code = obj.get("code")
    message = obj.get("message")
    data = obj.get("data")
    return code if isinstance(code, int) else None, str(message), data if isinstance(data, dict) else None


def run(args: argparse.Namespace) -> int:
    args.base_url = args.base_url.rstrip("/")
    args.api_version = args.api_version.strip().lower()
    args.purchase_url = f"{args.base_url}/api/{args.api_version}/seckill/goods/{args.goods_id}/purchase"
    args.detail_url = f"{args.base_url}/api/{args.api_version}/seckill/goods/{args.goods_id}/detail"
    args.warmup_url = f"{args.base_url}/api/{args.api_version}/seckill/goods/{args.goods_id}/warmup"

    print("=== purchase burst parameters ===")
    print(f"apiVersion={args.api_version} goodsId={args.goods_id} requests={args.requests} concurrency={args.concurrency}")
    print(f"baseUrl={args.base_url}")
    print(f"endpoint={args.purchase_url}")
    print(f"scenario={args.scenario} purchaseQuantity={args.purchase_quantity}")
    print(f"startUserId={args.start_user_id} clientRequestPrefix={args.client_request_prefix}")
    print(f"timeout={args.timeout}s warmup={args.warmup and args.api_version == 'v2'}")
    print()

    if not warmup_if_needed(args):
        return 1

    if args.preflight and not print_detail_snapshot("before", args):
        return 1

    started = time.perf_counter()
    results: list[Result] = []
    with ThreadPoolExecutor(max_workers=args.concurrency) as executor:
        futures = [executor.submit(send_purchase, index, args) for index in range(1, args.requests + 1)]
        for future in as_completed(futures):
            results.append(future.result())
    ended = time.perf_counter()

    results.sort(key=lambda item: item.index)
    latencies_ms = sorted(result.elapsed_ms for result in results)
    http_counts = count_by([result.http_status for result in results])
    network_errors = [result.error for result in results if result.error]

    api_codes: list[int | None] = []
    api_messages: list[str | None] = []
    order_ids: set[str] = set()
    order_nos: set[str] = set()
    malformed_count = 0

    for result in results:
        code, message, data = parse_response(result)
        if code is None and result.http_status != "000":
            malformed_count += 1
        api_codes.append(code)
        api_messages.append(message)
        if code == 0 and data:
            if data.get("orderId") is not None:
                order_ids.add(str(data.get("orderId")))
            if data.get("orderNo") is not None:
                order_nos.add(str(data.get("orderNo")))

    success_count = sum(1 for code in api_codes if code == 0)
    failure_count = sum(1 for code in api_codes if code is not None and code != 0)
    duration_ms = max(1.0, (ended - started) * 1000)
    rps = len(results) * 1000 / duration_ms

    print()
    print(f"=== purchase burst summary ({args.scenario}) ===")
    print(f"expected requests: {args.requests}")
    print(f"collected responses: {len(results)}")
    print(f"api success count(code=0): {success_count}")
    print(f"api failure count(code!=0): {failure_count}")
    print(f"network error count: {len(network_errors)}")
    print(f"malformed response count: {malformed_count}")
    print(f"unique orderId count: {len(order_ids)}")
    print(f"unique orderNo count: {len(order_nos)}")
    print(f"duration(ms): {duration_ms:.0f}")
    print(f"throughput(req/s): {rps:.2f}")

    if latencies_ms:
        print(f"latency avg(ms): {statistics.fmean(latencies_ms):.2f}")
        print(f"latency p50(ms): {percentile(latencies_ms, 50):.2f}")
        print(f"latency p95(ms): {percentile(latencies_ms, 95):.2f}")
        print(f"latency p99(ms): {percentile(latencies_ms, 99):.2f}")
        print(f"latency max(ms): {latencies_ms[-1]:.2f}")

    print_count("http status count", http_counts)
    print_count("api code count", count_by([code for code in api_codes if code is not None]))
    print_count("api message count", count_by([message for message in api_messages if message is not None]))

    if network_errors:
        print("network error samples:")
        for error in network_errors[:5]:
            print(f"  {error}")

    print("=== summary end ===")
    print()
    print_detail_snapshot("after", args)
    return 0


def build_parser() -> argparse.ArgumentParser:
    default_start_user_id = int(time.time()) % 1_000_000 + 900_000
    default_prefix = time.strftime("burst-%Y%m%d%H%M%S")

    parser = argparse.ArgumentParser(description="Burst test seckill purchase API.")
    parser.add_argument("--goods-id", type=int, default=3001, help="seckill goods id")
    parser.add_argument("--requests", type=int, default=300, help="total request count")
    parser.add_argument("--concurrency", type=int, default=60, help="worker thread count")
    parser.add_argument("--base-url", default="http://localhost:8080", help="server base URL")
    parser.add_argument("--api-version", choices=["v1", "v2"], default=os.getenv("API_VERSION", "v1"), help="API version")
    parser.add_argument("--start-user-id", type=int, default=default_start_user_id, help="start user id")
    parser.add_argument(
        "--scenario",
        choices=["unique", "same-request", "repeat-purchase"],
        default=os.getenv("BURST_SCENARIO", "unique"),
        help="burst scenario",
    )
    parser.add_argument("--purchase-quantity", type=int, default=int(os.getenv("PURCHASE_QUANTITY", "1")))
    parser.add_argument("--client-request-prefix", default=os.getenv("CLIENT_REQUEST_PREFIX", default_prefix))
    parser.add_argument("--timeout", type=float, default=float(os.getenv("REQUEST_TIMEOUT", "8")))
    parser.add_argument("--no-warmup", dest="warmup", action="store_false", help="skip v2 Redis warmup")
    parser.add_argument("--no-preflight", dest="preflight", action="store_false", help="skip before detail check")
    parser.add_argument("--no-detail-snapshot", dest="detail_snapshot", action="store_false", help="skip detail snapshots")
    parser.set_defaults(preflight=True, detail_snapshot=True, warmup=True)
    return parser


def main() -> int:
    parser = build_parser()
    args = parser.parse_args()

    if args.requests <= 0:
        parser.error("--requests must be greater than 0")
    if args.concurrency <= 0:
        parser.error("--concurrency must be greater than 0")

    return run(args)


if __name__ == "__main__":
    sys.exit(main())
