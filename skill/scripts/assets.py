#!/usr/bin/env python3
"""资产核对。preview 从标准输入读取 JSON，confirm 仅接受已经核对过的草稿。"""
import argparse
from datetime import date
import json
import os
from pathlib import Path
import sys
import tempfile

import api_client as api

STATE = Path(__file__).resolve().parents[2] / ".state" / "assets"


def call(method, path, data=None):
    result = api._request(method, "/api/assets/" + path, data=data)
    if result.get("code") != 0 or "data" not in result:
        raise ValueError(result.get("message") or result.get("msg") or "GouYe 请求失败")
    return result["data"]


def history(start, end, details=False):
    path = f"history?from={start}&to={end}&details={int(details)}&compare=1"
    return call("GET", path)


def activity(start, end):
    """Summarize confirmed evidence by actual date; do not sum overlapping counts."""
    if start > end:
        raise ValueError("起始日不能晚于结束日")
    lo, hi = start.isoformat(), end.isoformat()
    # A later snapshot may contain a verified closure for the requested week.
    rows = call("GET", f"history?from={lo}&details=1")
    accounts = call("GET", "config")["accounts"]
    result = {cfg["account_id"]: {"name": cfg["name"], "type": cfg["type"], "evidence": [], "checks": []}
              for cfg in accounts}
    for row in rows:
        by_name = {c["name"]: c.get("activity") for c in row["checks"]}
        for account in row["accounts"]:
            item = result.get(account["account_id"])
            if not item:
                continue
            report = by_name.get(account["name"])
            if report and row["date"] <= hi:
                item["checks"].append({"comparison_date": row["date"],
                                       "holdings_from": report["holdings_from"], "findings": report["findings"]})
            evidence = item["evidence"]
            for pos in account.get("positions", []):
                when = pos["closed_on"]
                if when and lo <= when <= hi:
                    evidence.append({"closed_on": when, "product": pos["product_name"], "code": pos["product_code"]})
            trades = account.get("trades")
            if trades and trades["from"] <= hi and trades["to"] >= lo and trades not in evidence:
                evidence.append(trades)
    for item in result.values():
        evidence = item["evidence"]
        positive = any("closed_on" in e or (e["count"] > 0 and lo <= e["from"] and e["to"] <= hi)
                       for e in evidence)
        zero = any(e.get("count") == 0 and e["from"] <= lo and hi <= e["to"] for e in evidence)
        hints = any(c["findings"] for c in item["checks"])
        if zero and (positive or hints):
            state = "成交为零但有其他变化，请核实统计范围"
        elif positive:
            state = "有成交或已确认清仓"
        elif zero:
            state = "该区间成交汇总为零"
        elif hints:
            state = "持仓有变化，须核对变化区间及原因"
        else:
            state = "暂无法核实区间内是否成交"
        item["result"] = state
    # A newly registered account can supply dated evidence for an earlier week.
    visible = [result[c["account_id"]] for c in accounts if result[c["account_id"]]["evidence"]
               or (c["start"] <= hi and (not c["end"] or c["end"] > lo))]
    return {"from":lo, "to":hi, "accounts":visible}


def preview():
    data = json.load(sys.stdin)
    plan = call("POST", "preview", data)
    review = plan.pop("review")
    if not plan["changes"] and not plan["category_changes"]:
        return {"message": "与已有记录一致，无需写入", **plan}
    STATE.mkdir(mode=0o700, parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile("w", dir=STATE, delete=False, encoding="utf8") as f:
        json.dump({"input": data, "review": review}, f, ensure_ascii=False)
    draft = review[:16]
    os.replace(f.name, STATE / (draft + ".json"))
    return {"draft": draft, **plan}


def confirm(draft):
    if len(draft) != 16 or any(c not in "0123456789abcdef" for c in draft):
        raise ValueError("草稿编号无效")
    file = STATE / (draft + ".json")
    if not file.exists():
        raise ValueError("草稿不存在或已处理，先查询当日记录")
    payload = json.loads(file.read_text(encoding="utf8"))
    result = call("POST", "confirm", {**payload, "confirmed": True})
    file.unlink(missing_ok=True)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    cmd = parser.add_subparsers(dest="command", required=True)
    cmd.add_parser("config", help="列出账户和分类")
    cmd.add_parser("preview", help="预览并保存本地草稿，不写账")
    save = cmd.add_parser("confirm", help="用户确认后写入")
    save.add_argument("draft")
    save.add_argument("--confirmed", required=True, action="store_true")
    show = cmd.add_parser("show", help="查看指定日期，含明细及与最近一期可比快照的变化")
    show.add_argument("day", type=date.fromisoformat)
    check = cmd.add_parser("activity", help="按实际区间核对成交、清仓证据和持仓变化")
    check.add_argument("start", type=date.fromisoformat)
    check.add_argument("end", type=date.fromisoformat)
    trend = cmd.add_parser("history", help="查看日期范围内的汇总")
    trend.add_argument("start", type=date.fromisoformat)
    trend.add_argument("end", type=date.fromisoformat)
    args = parser.parse_args()
    if args.command == "config":
        result = call("GET", "config")
    elif args.command == "preview":
        result = preview()
    elif args.command == "confirm":
        result = confirm(args.draft)
    elif args.command == "activity":
        result = activity(args.start, args.end)
    elif args.command == "history":
        result = history(args.start, args.end)
    else:
        rows = history(args.day, args.day, True)
        result = rows[0] if rows else {"message": "该日没有快照"}
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError) as error:
        sys.exit(str(error))
