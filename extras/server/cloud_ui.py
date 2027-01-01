"""Local graphical frontend. No background server, browser storage or secret logs."""
from __future__ import annotations

import os
import queue
import re
import threading
import tkinter as tk
from tkinter import filedialog, messagebox, ttk

import cloud_builder as cloud

BG, RAIL, CARD, INPUT = "#111b29", "#0c1421", "#192739", "#101c2c"
WHITE, SUB, MUTE, BLUE, GREEN, WARN = "#f1f6fb", "#b8c9df", "#8da5c0", "#80bcff", "#69e0c0", "#ffca85"
FONT = "Microsoft YaHei UI"
STEPS = ("连接服务器", "配置云服务", "检查并部署", "连接车机")
HINTS = ("域名与 SSH 身份", "填写自己的 API 密钥", "核对目标与服务", "检查安全连接")


def frame(parent, color=None, **kw):
    return tk.Frame(parent, bg=color or parent["bg"], **kw)


def label(parent, text, size=14, color=WHITE, bold=False, **kw):
    return tk.Label(parent, text=text, font=(FONT, -size, "bold" if bold else "normal"),
                    fg=color, bg=parent["bg"], anchor="w", justify="left", **kw)


def button(parent, title, action, primary=False):
    color = BLUE if primary else "#293e56"
    return tk.Button(parent, text=title, command=action, bg=color, activebackground="#aad4ff",
                     fg=RAIL if primary else WHITE, activeforeground=RAIL, relief="flat",
                     bd=0, padx=18, pady=8, font=(FONT, -14, "bold"), cursor="hand2")


class Wizard:
    def __init__(self, window):
        self.root = window
        window.title("山野云端构建工具")
        window.geometry("966x670")
        window.minsize(910, 642)
        window.configure(bg=BG)
        window.protocol("WM_DELETE_WINDOW", self.close)
        self.panel = frame(window)
        self.panel.pack(fill="both", expand=True)
        fields = cloud.KEYS + cloud.EXTRAS + ("domain", "login", "key", "port", "username", "password", "confirm")
        self.fields = {key: tk.StringVar(window) for key in fields}
        self.fields["username"].set("driver")
        for field, suffix in (("domain", "DOMAIN"), ("login", "TARGET"), ("key", "IDENTITY")):
            self.fields[field].set(os.environ.pop("SHANOYE_BUILDER_" + suffix, ""))
        self.require_login = tk.BooleanVar(window, value=True)
        self.advanced = False
        self.busy = False
        self.events = queue.Queue()
        self.checked = self.result = None
        self.public_status = ""
        self.show(0)

    def close(self):
        if self.busy:
            messagebox.showinfo("任务进行中", "请等待当前操作完成，以免丢失部署结果。", parent=self.root)
            return
        if self.result and self.result.get("password") and not messagebox.askyesno(
                "保存账号", "初始密码只在本次窗口中显示。已妥善保存并关闭？", parent=self.root):
            return
        self.root.destroy()

    def show(self, step):
        self.step = step
        for child in self.panel.winfo_children():
            child.destroy()
        rail = frame(self.panel, RAIL, width=222)
        rail.pack(side="left", fill="y")
        rail.pack_propagate(False)
        label(rail, "山野云端", 24, WHITE, True).pack(anchor="w", padx=24, pady=(32, 0))
        label(rail, "自建服务向导   /   " + cloud.VERSION, 13, MUTE).pack(anchor="w", padx=24, pady=(3, 35))
        for i, title in enumerate(STEPS):
            item = frame(rail, "#1b3048" if i == step else RAIL)
            item.pack(fill="x", padx=12, pady=4)
            label(item, ("%02d    " % (i+1)) + title, 16,
                  GREEN if i < step else BLUE if i == step else SUB, True).pack(anchor="w", padx=12, pady=(10, 0))
            label(item, HINTS[i], 12, MUTE).pack(anchor="w", padx=(47, 4), pady=(1, 10))
        label(rail, "API 密钥仅写入目标服务器\nSSH 连接需要已验证的主机", 12, MUTE).pack(
            side="bottom", anchor="w", padx=23, pady=28)
        body = frame(self.panel)
        body.pack(side="left", fill="both", expand=True, padx=30, pady=22)
        self.actions = frame(body)
        self.actions.pack(side="bottom", fill="x")
        self.status = label(body, "", 13, WARN, wraplength=588)
        self.status.pack(side="bottom", fill="x", pady=(4, 10))
        self.bar = ttk.Progressbar(body, mode="indeterminate", length=180)
        self.body = frame(body)
        self.body.pack(fill="both", expand=True)
        (self.connect_page, self.key_page, self.review_page, self.result_page, self.accounts_page)[step]()

    def header(self, title, desc):
        label(self.body, title, 25, WHITE, True).pack(fill="x", pady=(3, 4))
        label(self.body, desc, 14, SUB, wraplength=610).pack(fill="x", pady=(0, 12))

    def card(self):
        card = frame(self.body, CARD, padx=15, pady=8)
        card.pack(fill="x", pady=(0, 8))
        return card

    def field(self, host, key, caption, secret=False, hint="", choose=False):
        row = frame(host)
        row.pack(fill="x", pady=3)
        label(row, caption, 14, SUB, width=17).pack(side="left", padx=(0, 8))
        if choose:
            button(row, "选择", self.pick_key).pack(side="right", padx=(8, 0))
        entry = tk.Entry(row, textvariable=self.fields[key], relief="flat", bg=INPUT, fg=WHITE,
                         insertbackground=WHITE, font=(FONT, -14), show="•" if secret else "",
                         highlightthickness=1, highlightbackground="#304861", highlightcolor=BLUE,
                         exportselection=False)
        entry.pack(side="left", fill="x", expand=True, ipady=3)
        if hint:
            label(host, hint, 12, MUTE).pack(anchor="w", padx=(3, 0), pady=(0, 3))
        return entry

    def pick_key(self):
        chosen = filedialog.askopenfilename(parent=self.root, title="选择用于 SSH 的本机私钥文件")
        if chosen:
            self.fields["key"].set(chosen)

    def action(self, title, func, primary=False):
        btn = button(self.actions, title, func, primary)
        btn.pack(side="right" if primary else "left", padx=(0, 7))
        return btn

    def connect_page(self):
        self.header("在哪里搭建云端？", "准备一台可通过 SSH 登录的 Linux 服务器，安装 Python 3.10+ 和 Docker Compose v2。")
        box = self.card()
        label(box, "车机连接地址", 16, BLUE, True).pack(anchor="w")
        self.field(box, "domain", "云端域名", hint="例如 cloud.example.com。请先解析至目标主机，开放 80、443 端口。").focus_set()
        box = self.card()
        label(box, "服务器登录方式", 16, BLUE, True).pack(anchor="w")
        self.field(box, "login", "SSH 目标", hint="默认使用上面的域名和本机 SSH 配置，也可填写 ubuntu@主机 或 SSH 别名。")
        self.field(box, "port", "端口（可选）")
        self.field(box, "key", "密钥文件（可选）", choose=True)
        label(box, "首次连接请先在终端确认 SSH 指纹。此处只选文件，不上传 SSH 私钥。", 12, MUTE).pack(anchor="w")
        self.action("只检查 HTTPS", self.check)
        self.action("管理车机账号", self.accounts)
        self.action("检查服务器并继续", self.preflight, True)

    def key_page(self):
        if self.advanced:
            self.header("高级设置", "通常可以全部留空。自定义地址会接收对应的 API Key，请核对服务商和域名。")
            box = self.card()
            self.field(box, "AI_API_URL", "AI 完整接口", hint="默认 " + cloud.AI_URL)
            self.field(box, "AI_MODEL", "AI 模型", hint="默认 " + cloud.AI_MODEL)
            box = self.card()
            self.field(box, "TTS_MODEL", "百炼模型", hint="默认 " + cloud.VOICE_MODEL)
            self.field(box, "TTS_VOICE", "百炼音色 ID", hint="默认 " + cloud.VOICE + "，也可填自己账号下与模型匹配的复刻音色 ID。")
            self.field(box, "TTS_REGION", "百炼地域", hint="默认 beijing。其他可选 " + " / ".join(cloud.REGIONS[1:]))
            self.field(box, "TTS_BASE_URL", "专属空间地址")
            self.action("返回密钥", self.toggle, True)
            return
        self.header("要开通哪些能力？", "未填密钥的项目" + ("沿用已有配置。更换地址或地域时须重填相应密钥。" if self.checked["existing"]
                    else "不启用。全部留空时只提供账号和静态资源服务。"))
        box = self.card()
        label(box, "对话与导航", 15, BLUE, True).pack(anchor="w")
        self.field(box, "AI_API_KEY", "DeepSeek Key", True)
        self.field(box, "AMAP_KEY", "高德 Web 服务 Key", True)
        box = self.card()
        label(box, "讯飞语音听写", 15, BLUE, True).pack(anchor="w")
        for field, title in zip(cloud.XF, ("AppID", "API Key", "API Secret")):
            self.field(box, field, title, True)
        box = self.card()
        self.field(box, "TTS_API_KEY", "百炼语音合成 Key", True,
                   "优先使用百炼。未填写时可通过已授权的讯飞账号播报。")
        self.action("上一步", lambda: self.show(0))
        self.action("模型与音色", self.toggle)
        self.action("查看部署计划", self.review, True)

    def toggle(self):
        self.advanced = not self.advanced
        self.show(1)

    def values(self):
        return dict({k: self.fields[k].get().strip() for k in ("domain",) + cloud.KEYS + cloud.EXTRAS},
                    require_login=self.require_login.get())

    def connection(self):
        return {k: self.fields[k].get().strip() for k in ("login", "port", "key")}

    def preflight(self):
        request = {"domain": self.fields["domain"].get(), "action": "preflight"}
        ssh = self.connection()
        self.task("正在验证 SSH、服务器环境、DNS 和端口…", lambda: cloud.run_remote(request, ssh), self.connected)

    def connected(self, result):
        if self.checked and self.checked.get("host") != result["host"]:
            for k in cloud.KEYS + cloud.EXTRAS + ("password", "confirm"):
                self.fields[k].set("")
            self.fields["username"].set("driver")
        self.checked = result
        self.require_login.set(result.get("require_login", True))
        self.show(1)

    def review(self):
        try:
            self.plan = cloud.configure(self.values()) if not self.checked["existing"] else None
            if not self.plan:
                for key, val in self.values().items():
                    if key not in ("domain", "require_login"):
                        cloud.checked_value(val)
                if any(self.values()[k] for k in cloud.XF) and not all(self.values()[k] for k in cloud.XF):
                    raise cloud.BuildError("讯飞的三项凭据需要同时填写。")
                for key in ("AI_API_URL", "TTS_BASE_URL"):
                    if self.values()[key]:
                        cloud.endpoint(self.values()[key])
        except cloud.BuildError as exc:
            self.status.configure(text=str(exc))
            return
        self.show(2)

    def review_page(self):
        self.header("确认部署", "确认后才会发送密钥并更新服务。向导不会调用付费 AI 或合成接口。")
        box = self.card()
        host = self.checked["host"]
        label(box, "https://" + host, 19, BLUE, True, wraplength=565).pack(fill="x")
        dest = self.connection()["login"] or host
        label(box, "SSH  " + dest + "    ·    ~/.shanoye-cloud", 14, SUB, wraplength=555).pack(fill="x", pady=(4, 10))
        if self.plan:
            services = "   /   ".join(cloud.enabled(self.plan))
        else:
            services = "本次更新保留原有账号、资源和未填写的参数。"
        label(box, services, 15, WHITE, True, wraplength=560).pack(fill="x", pady=5)
        vals = self.values()
        for title, key, fallback in (("AI", "AI_API_URL", cloud.AI_URL), ("百炼", "TTS_BASE_URL", "百炼标准地域接口")):
            if vals[key] or vals["AI_API_KEY" if title == "AI" else "TTS_API_KEY"]:
                target = vals[key] or (fallback if self.plan else "沿用服务器上的地址")
                label(box, title + "    " + target, 13, SUB, wraplength=560).pack(fill="x", pady=3)
        card = self.card()
        tk.Checkbutton(card, text="要求登录认证", variable=self.require_login, bg=CARD, fg=WHITE,
                       state="disabled" if self.checked.get("login_locked") else "normal", command=lambda: self.show(2),
                       activebackground=CARD, activeforeground=BLUE, selectcolor=INPUT, font=(FONT, 14, "bold"),
                       anchor="w").pack(fill="x")
        if not self.require_login.get():
            label(card, "车机只需填写地址。任何能连接的设备都可使用付费接口，请限制网络访问范围。",
                  14, WARN, wraplength=550).pack(fill="x", pady=6)
        elif not self.checked["existing"] or not self.checked.get("require_login", True):
            label(card, "首次建号使用下方信息。密码留空会自动生成，已有账号不会重置。", 13, SUB).pack(anchor="w")
            self.field(card, "username", "车机账号")
            self.field(card, "password", "密码（至少 6 位）", True)
            self.field(card, "confirm", "再次输入密码", True)
        else:
            label(card, "已保留原有账号。部署后可在「管理车机账号」中添加用户和重置密码。", 13, SUB,
                  wraplength=550).pack(fill="x", pady=6)
            if self.checked.get("login_locked"):
                label(card, "现有网关的下载保护依赖登录，必须保留认证。", 13, WARN).pack(anchor="w")
        self.action("返回修改", lambda: self.show(1))
        self.action("更新部署" if self.checked["existing"] else "开始部署", self.install, True)

    def install(self):
        request = dict(self.values(), action="install")
        if request["require_login"] and (not self.checked["existing"] or not self.checked.get("require_login", True)):
            name, pwd, confirm = (self.fields[k].get() for k in ("username", "password", "confirm"))
            try:
                if pwd or confirm:
                    request.update(cloud.account_input(name, pwd, confirm))
                else:
                    request["username"] = cloud.account_name(name)
            except cloud.BuildError as exc:
                self.status.configure(text=str(exc), fg=WARN)
                return
        if not request["require_login"] and not messagebox.askyesno(
                "允许免登录访问？", "所有能访问此地址的设备都可以调用已启用的业务接口。匿名请求不受账号日额度限制。\n\n确认部署为免登录模式？",
                default=messagebox.NO):
            return
        ssh = self.connection()
        self.task("正在上传并启动服务。首次构建可能需要几分钟，请保持连接。",
                  lambda: cloud.run_remote(request, ssh), self.installed)

    def installed(self, result):
        self.result = result
        for field in cloud.KEYS + cloud.EXTRAS + ("password", "confirm"):
            self.fields[field].set("")
        self.show(3)
        self.check()

    def result_page(self):
        required = self.result.get("require_login", True)
        self.header("服务已启动", "要求登录认证" if required else "免登录访问已开启，请确认服务器的网络访问范围。")
        box = self.card()
        self.copyfield(box, "车机地址", "https://" + self.result["host"])
        if self.result.get("username"):
            self.copyfield(box, "账号", self.result["username"])
        if self.result.get("password"):
            self.copyfield(box, "初始密码", self.result["password"], True)
            label(box, "密码仅本次展示，请在关闭前安全保存。", 13, WARN).pack(anchor="w", pady=4)
        elif required and not self.result.get("username"):
            label(box, "已有账号和密码保持不变。", 14, SUB).pack(anchor="w", pady=5)
        card = self.card()
        label(card, "   ·   ".join(self.result["enabled"]), 14, GREEN, True, wraplength=565).pack(fill="x", pady=4)
        label(card, "1    桌面 → 设置 → 云端服务\n2    输入上方域名，点「连接云端」\n3    " +
              ("用车机账号登录，也可用手机扫码并输入车机确认码" if required else "无需登录，连接成功即可使用"),
              14, SUB, wraplength=565).pack(fill="x", pady=7)
        label(card, "这里只验证连接和访问限制。供应商权限及余额需通过实际调用确认。", 12, MUTE,
              wraplength=566).pack(fill="x")
        self.action("重新检查 HTTPS", self.check)
        if required:
            self.action("管理车机账号", self.accounts)
        self.action("完成", self.close, True)

    def copyfield(self, box, title, value, hide=False):
        row = frame(box)
        row.pack(fill="x", pady=3)
        label(row, title, 14, SUB, width=12).pack(side="left")
        field = tk.Entry(row, font=(FONT, -15), relief="flat", bg=INPUT, fg=WHITE,
                         readonlybackground=INPUT, show="•" if hide else "", exportselection=False)
        field.insert(0, value)
        field.configure(state="readonly")
        field.pack(side="left", fill="x", expand=True, ipady=3)
        if hide:
            def reveal():
                masked = bool(field["show"])
                field.configure(show="" if masked else "•")
                toggle.configure(text="隐藏" if masked else "查看")
            toggle = button(row, "查看", reveal)
            toggle.pack(side="right", padx=5)

    def accounts(self, op="list", **values):
        if self.step != 4:
            self.return_step = self.step
        request = dict(values, domain=self.fields["domain"].get(), action="accounts", op=op)
        ssh = self.connection()

        def done(result):
            self.rows = result["accounts"]
            if op == "reset" and self.result and values.get("username") == self.result.get("username"):
                self.result["password"] = ""
            self.show(4)
            self.status.configure(text={"create":"账号已创建，可在车机登录。", "reset":"密码已更新，旧设备已退出。",
                                        "logout":"已退出该账号的所有设备。", "disable":"已停用账号，旧设备已退出。",
                                        "enable":"账号已恢复，请重新登录。"}.get(op, ""), fg=GREEN)
        self.task("正在通过 SSH 管理车机账号…", lambda: cloud.run_remote(request, ssh), done)

    def accounts_page(self):
        self.header("管理车机账号", self.fields["domain"].get() + "    ·    仅通过 SSH 管理，无需重新部署。")
        box = self.card()
        grid = ttk.Treeview(box, columns=("user","state","count"), show="headings", height=6, selectmode="browse")
        for k, title, size in (("user","车机账号",255),("state","状态",100),("count","有效登录",95)):
            grid.heading(k, text=title)
            grid.column(k, width=size, anchor="center")
        scroll = ttk.Scrollbar(box, orient="vertical", command=grid.yview)
        grid.configure(yscrollcommand=scroll.set)
        scroll.pack(side="right", fill="y")
        grid.pack(fill="x", expand=True)
        for i, row in enumerate(self.rows):
            state = {"active":"可用", "revoked":"已停用", "expired":"已过期"}.get(row["status"], "未知")
            grid.insert("", "end", iid=str(i), values=(row["username"], state, row["active_sessions"]))

        def selected():
            if not grid.selection():
                self.status.configure(text="请先选择列表里的账号。", fg=WARN)
                return None
            return self.rows[int(grid.selection()[0])]

        def operate(op):
            row = selected() if op != "create" else None
            if op != "create" and not row:
                return
            data = {"id":row["id"]} if row else {}
            if op in ("create", "reset"):
                try:
                    data.update(cloud.account_input(row["username"] if row else self.fields["username"].get(),
                                                    self.fields["password"].get(), self.fields["confirm"].get()))
                except cloud.BuildError as exc:
                    self.status.configure(text=str(exc), fg=WARN)
                    return
            if op == "toggle":
                op = "enable" if row["status"] == "revoked" else "disable"
            if row:
                action = {"reset":"重置密码并退出所有设备", "logout":"退出所有设备",
                          "disable":"停用并退出所有设备", "enable":"恢复使用"}[op]
                if not messagebox.askyesno("确认操作", row["username"] + "  ·  " + action + "？", default=messagebox.NO):
                    return
            self.accounts(op, **data)

        card = self.card()
        label(card, "新增时填写账号。重置时选中上方账号，只填写两次新密码。", 13, SUB).pack(anchor="w")
        for key, title in (("username","新账号"),("password","新密码"),("confirm","再次输入密码")):
            self.fields[key].set("")
            self.field(card, key, title, key != "username")
        row = frame(card)
        row.pack(fill="x", pady=(6,0))
        for op, title in (("create","新增账号"),("reset","重置密码"),("logout","退出设备"),("toggle","停用 / 恢复")):
            button(row, title, lambda o=op: operate(o), op == "create").pack(side="left", padx=(0,6))
        def back():
            self.fields["username"].set("driver")
            self.fields["password"].set("")
            self.fields["confirm"].set("")
            self.rows = []
            self.show(self.return_step)
        self.action("返回", back)
        self.action("刷新列表", self.accounts)

    def check(self):
        raw = self.fields["domain"].get()
        ssh = self.connection()
        required = self.result.get("require_login") if self.result else None
        def check():
            host = cloud.target_name(raw)
            if re.fullmatch(r"[0-9.]+", host):
                return cloud.run_remote(dict(domain=host, action="gateway_check"), ssh)["gateway_status"]
            return cloud.verify_public(host, required)
        self.task("正在检查 TLS 与匿名访问限制…", check, self.report)

    def report(self, state):
        self.public_status = state
        self.status.configure(text=cloud.CHECK_TEXT[state], fg=GREEN if state in ("ready", "direct") else WARN)

    def task(self, desc, fn, finish):
        if self.busy:
            return
        self.busy = True
        self.status.configure(text=desc, fg=BLUE)
        for button_ in self.actions.winfo_children():
            button_.configure(state="disabled")
        disabled = []
        for entry in self.descendants(self.body):
            if isinstance(entry, (tk.Entry, tk.Button, tk.Checkbutton)) and entry["state"] == "normal":
                disabled.append(entry)
                entry.configure(state="disabled")
        self.bar.pack(side="bottom", fill="x", pady=4)
        self.bar.start(14)

        def run():
            try:
                self.events.put((fn(), None))
            except cloud.BuildError as exc:
                self.events.put((None, str(exc)))
            except Exception:
                self.events.put((None, "执行失败，请检查 SSH、系统权限和工具包完整性。"))

        def poll():
            try:
                result, err = self.events.get_nowait()
            except queue.Empty:
                self.root.after(100, poll)
                return
            self.busy = False
            self.bar.stop()
            self.bar.pack_forget()
            for button_ in self.actions.winfo_children():
                button_.configure(state="normal")
            for entry in disabled:
                entry.configure(state="normal")
            self.status.configure(text=err or "", fg=WARN)
            if err is None:
                finish(result)
        threading.Thread(target=run, daemon=True).start()
        self.root.after(100, poll)

    @staticmethod
    def descendants(frame_):
        for child in frame_.winfo_children():
            yield child
            yield from Wizard.descendants(child)


def start():
    root = tk.Tk()
    Wizard(root)
    root.mainloop()
