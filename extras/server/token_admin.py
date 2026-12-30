#!/usr/bin/env python3
"""CarCloud 账号管理 CLI（与 relay.py 共用 token_store.py）。

账号使用“用户名 + 密码”登录；每次登录服务端签发设备会话令牌，退出登录只撤销当前设备会话。

示例：
  CARCLOUD_TOKEN_DB=/opt/carcloud/tokens.db python3 token_admin.py issue \
      --username driver --password '********' --name 车主车机 --subject 车主 --expires-days 365 \
      --ai-per-min 8 --tts-per-min 20 --asr-per-min 10 \
      --ai-daily 200 --tts-daily 400 --asr-daily 120
  python3 token_admin.py list
  python3 token_admin.py update --id <account_id> --username driver --password '********'
  python3 token_admin.py revoke-sessions --id <account_id>
  python3 token_admin.py revoke --id <account_id> --reason lost
  python3 token_admin.py restore --id <account_id>
  python3 token_admin.py usage --id <account_id>
"""
import argparse
import getpass
import json
import sys
import time

import token_store


def _fmt_ts(value):
    if value is None:
        return "-"
    return time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(int(value)))


def _print_records(records):
    if not records:
        print("（无账号）")
        return
    header = "%-10s %-16s %-16s %-10s %-8s %-8s %-8s %s" % (
        "ID", "用户名", "名称", "套餐", "状态", "会话", "创建", "最近使用"
    )
    print(header)
    for r in records:
        state = {"revoked": "已停用", "expired": "已过期"}.get(str(r.get("status")), "有效")
        print("%-10s %-16s %-16s %-10s %-8s %-8s %-8s %s" % (
            r["id"],
            str(r.get("username") or "-")[:16],
            str(r.get("name") or "-")[:16],
            str(r.get("plan") or "-")[:10],
            state,
            str(r.get("active_sessions", 0)),
            _fmt_ts(r.get("created_at"))[:10],
            _fmt_ts(r.get("last_seen_at")),
        ))


def _limits_args(args):
    return {
        "ai_per_min": args.ai_per_min,
        "tts_per_min": args.tts_per_min,
        "asr_per_min": args.asr_per_min,
        "ai_daily": args.ai_daily,
        "tts_daily": args.tts_daily,
        "asr_daily": args.asr_daily,
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description="CarCloud 多账号管理（用户名 + 密码）")
    parser.add_argument("--db", default="", help="SQLite 路径（默认读 CARCLOUD_TOKEN_DB 或 /opt/carcloud/tokens.db）")
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_issue = sub.add_parser("issue", help="创建新账号（不开放公开注册，仅管理员使用）")
    p_issue.add_argument("--username", required=True)
    p_issue.add_argument("--password", default="", help="登录密码（留空则交互输入）")
    p_issue.add_argument("--name", default="")
    p_issue.add_argument("--subject", default="")
    p_issue.add_argument("--plan", default="custom")
    p_issue.add_argument("--expires-days", type=int, default=None)
    p_issue.add_argument("--id", default=None)
    for key in ("ai-per-min", "tts-per-min", "asr-per-min", "ai-daily", "tts-daily", "asr-daily"):
        p_issue.add_argument("--" + key, type=int, default=-1, help="-1 表示不限")

    p_list = sub.add_parser("list", help="列出账号")
    p_list.add_argument("--json", action="store_true", help="输出 JSON")
    p_revoke = sub.add_parser("revoke", help="停用账号并撤销全部登录会话")
    p_revoke.add_argument("--id", required=True)
    p_revoke.add_argument("--reason", default="")
    p_logout = sub.add_parser("revoke-sessions", help="退出该账号所有设备（账号仍可重新登录）")
    p_logout.add_argument("--id", required=True)
    p_logout.add_argument("--reason", default="")
    p_limits = sub.add_parser("limits", help="修改账号限额")
    p_limits.add_argument("--id", required=True)
    for key in ("ai-per-min", "tts-per-min", "asr-per-min", "ai-daily", "tts-daily", "asr-daily"):
        p_limits.add_argument("--" + key, type=int, default=None)
    p_update = sub.add_parser("update", help="编辑用户名、密码、名称、主体、套餐、有效期与限额")
    p_update.add_argument("--id", required=True)
    p_update.add_argument("--username", default=None, help="登录用户名（2-32 位字母/数字/_.@-）")
    p_update.add_argument("--password", default=None, help="设置新登录密码（留空不修改）")
    p_update.add_argument("--name", default=None, help="显示名称")
    p_update.add_argument("--subject", default=None, help="账号主体／用户标识")
    p_update.add_argument("--plan", default=None, help="套餐标识，如 custom/free/friend/vip")
    p_update.add_argument("--expires-days", type=int, default=None, help="从当前时间起有效天数")
    p_update.add_argument("--expires-never", action="store_true", help="设为长期有效")
    for key in ("ai-per-min", "tts-per-min", "asr-per-min", "ai-daily", "tts-daily", "asr-daily"):
        p_update.add_argument("--" + key, type=int, default=None)
    p_restore = sub.add_parser("restore", help="恢复已停用的账号")
    p_restore.add_argument("--id", required=True)
    p_restore.add_argument("--reason", default="")
    p_usage = sub.add_parser("usage", help="查看当日用量")
    p_usage.add_argument("--id", required=True)
    p_audit = sub.add_parser("audit", help="查看审计日志")
    p_audit.add_argument("--id", default="")
    p_audit.add_argument("--limit", type=int, default=30)
    sub.add_parser("init", help="初始化数据库（如不存在）")

    args = parser.parse_args(argv)
    db_path = token_store.resolve_db_path(args.db or None)
    if not db_path:
        print("未指定数据库：请设置 CARCLOUD_TOKEN_DB 或传入 --db PATH", file=sys.stderr)
        return 2
    store = token_store.TokenStore(db_path)

    if args.cmd == "init":
        print("已初始化 %s" % db_path)
        return 0
    if args.cmd == "issue":
        password = args.password
        if not password:
            password = getpass.getpass("登录密码: ")
            if password != getpass.getpass("再次输入密码: "):
                print("两次输入的密码不一致", file=sys.stderr)
                return 2
        try:
            rec = store.create_account(
                username=args.username,
                password=password,
                name=args.name,
                subject=args.subject,
                plan=args.plan,
                expires_days=args.expires_days,
                limits=_limits_args(args),
                account_id=args.id,
            )
        except ValueError as exc:
            print("创建失败：%s" % exc, file=sys.stderr)
            return 2
        out = {k: v for k, v in rec.items()
               if k not in ("password_hash", "password_plain", "password")}
        print("账号已创建（用用户名和密码在车机登录；暂不开放公开注册）：")
        print(json.dumps(out, ensure_ascii=False, indent=2))
        return 0
    if args.cmd == "list":
        records = store.list_accounts()
        if args.json:
            print(json.dumps(records, ensure_ascii=False, indent=2))
        else:
            _print_records(records)
        return 0
    if args.cmd == "revoke":
        ok = store.revoke(args.id, args.reason)
        print("已停用 %s" % args.id if ok else "未找到有效账号 %s" % args.id)
        return 0 if ok else 1
    if args.cmd == "revoke-sessions":
        count = store.revoke_sessions(args.id, args.reason or "admin logout-all")
        print("已退出 %s 的所有设备（撤销 %d 个登录会话）" % (args.id, count))
        return 0
    if args.cmd == "limits":
        limits = {k: v for k, v in _limits_args(args).items() if v is not None}
        ok = store.set_limits(args.id, limits)
        print("已更新限额 %s" % args.id if ok else "未找到账号或未提供限额")
        return 0 if ok else 1
    if args.cmd == "update":
        if args.expires_never and args.expires_days is not None:
            print("--expires-never 与 --expires-days 不能同时使用", file=sys.stderr)
            return 2
        kwargs = {}
        if args.username is not None:
            kwargs["username"] = args.username
        if args.password is not None and args.password != "":
            kwargs["password"] = args.password
        if args.name is not None:
            kwargs["name"] = args.name
        if args.subject is not None:
            kwargs["subject"] = args.subject
        if args.plan is not None:
            kwargs["plan"] = args.plan
        if args.expires_never:
            kwargs["expires_at"] = None
        elif args.expires_days is not None:
            if args.expires_days <= 0:
                print("--expires-days 必须为正整数", file=sys.stderr)
                return 2
            kwargs["expires_at"] = int(time.time()) + args.expires_days * 86400
        limits = {k: v for k, v in _limits_args(args).items() if v is not None}
        if limits:
            kwargs["limits"] = limits
        try:
            ok = store.update_account(args.id, **kwargs)
        except ValueError as exc:
            print("更新失败：%s" % exc, file=sys.stderr)
            return 2
        if ok:
            account = store.get_account(args.id)
            print(json.dumps(account, ensure_ascii=False, indent=2))
            return 0
        print("未找到账号 %s 或没有提供可修改字段" % args.id, file=sys.stderr)
        return 1
    if args.cmd == "restore":
        ok = store.restore(args.id, args.reason)
        print("已恢复 %s" % args.id if ok else "未找到已停用账号 %s" % args.id)
        return 0 if ok else 1
    if args.cmd == "usage":
        rec = store.get_record(args.id)
        if not rec:
            print("未找到账号 %s" % args.id, file=sys.stderr)
            return 1
        principal = token_store.TokenStore._principal_from_row(rec)
        print(json.dumps({
            "id": principal.id,
            "username": principal.username,
            "name": principal.name,
            "subject": principal.subject,
            "limits": principal.limits,
            "usage": store.usage(principal),
        }, ensure_ascii=False, indent=2))
        return 0
    if args.cmd == "audit":
        rows = store.audit_log(args.id, args.limit)
        for r in rows:
            print("%s account=%s action=%s ok=%s ip=%s detail=%s" % (
                _fmt_ts(r["ts"]), r["token_id"] or "-", r["action"],
                "yes" if r["ok"] else "no", r["ip"] or "-", r["detail"] or "",
            ))
        return 0
    return 2


if __name__ == "__main__":
    sys.exit(main())