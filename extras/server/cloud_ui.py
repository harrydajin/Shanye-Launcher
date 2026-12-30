"""Local graphical frontend. No background server, browser storage or secret logs."""
from __future__ import annotations

import queue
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
        fields = cloud.KEYS + cloud.EXTRAS + ("domain", "login", "key", "port")
        self.fields = {key: tk.StringVar(window) for key in fields}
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
        (self.connect_page, self.key_page, self.review_page, self.result_page)[step]()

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
        return {k: self.fields[k].get().strip() for k in ("domain",) + cloud.KEYS + cloud.EXTRAS}

    def connection(self):
        return {k: self.fields[k].get().strip() for k in ("login", "port", "key")}

    def preflight(self):
        request = {"domain": self.fields["domain"].get(), "action": "preflight"}
        ssh = self.connection()
        self.task("正在验证 SSH、服务器环境、DNS 和端口…", lambda: cloud.run_remote(request, ssh), self.connected)

    def connected(self, result):
        self.checked = result
        self.show(1)

    def review(self):
        try:
            self.plan = cloud.configure(self.values()) if not self.checked["existing"] else None
            if not self.plan:
                for key, val in self.values().items():
                    if key != "domain":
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
        self.header("确认部署", "确认后才会发送密钥、构建镜像并启动容器。向导不会调用付费 AI 或合成接口。")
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
        for line in ("配置 Caddy HTTPS 网关与设备登录鉴权",
                     "安装语音中继和地理查询，检查服务能否启动",
                     "初始化五个应用的更新清单和空壁纸目录，不覆盖已有发布" if cloud.has_apps() else "建立资源目录，应用、模型和壁纸由管理员自行发布",
                     "首次部署会生成一次性展示的车机账号密码，请妥善保存"):
            label(card, "•   " + line, 14, SUB, wraplength=563).pack(fill="x", pady=4)
        self.action("返回修改", lambda: self.show(1))
        self.action("更新部署" if self.checked["existing"] else "开始部署", self.install, True)

    def install(self):
        request = dict(self.values(), action="install")
        ssh = self.connection()
        self.task("正在上传并启动服务。首次构建可能需要几分钟，请保持连接。",
                  lambda: cloud.run_remote(request, ssh), self.installed)

    def installed(self, result):
        self.result = result
        for field in cloud.KEYS + cloud.EXTRAS + ("key",):
            self.fields[field].set("")
        self.show(3)
        self.check()

    def result_page(self):
        self.header("服务已启动", "请先确认 HTTPS 检查通过，再把账号填入车机。")
        box = self.card()
        self.copyfield(box, "车机地址", "https://" + self.result["host"])
        if self.result.get("password"):
            self.copyfield(box, "账号", "driver")
            self.copyfield(box, "初始密码", self.result["password"], True)
            label(box, "密码仅本次展示，请在关闭前安全保存。", 13, WARN).pack(anchor="w", pady=4)
        else:
            label(box, "使用现有的车机账号登录，原密码保持不变。", 14, SUB).pack(anchor="w", pady=5)
        card = self.card()
        label(card, "   ·   ".join(self.result["enabled"]), 14, GREEN, True, wraplength=565).pack(fill="x", pady=4)
        label(card, "1    桌面 → 设置 → 账号 → 自建服务配置\n2    填入上方地址，选择「将语音地址用于全部服务」并保存\n3    登录账号，按需测试语音、导航和资源下载",
              14, SUB, wraplength=565).pack(fill="x", pady=7)
        label(card, "这里只验证连接和访问限制。供应商权限及余额需通过实际调用确认。", 12, MUTE,
              wraplength=566).pack(fill="x")
        self.action("重新检查 HTTPS", self.check)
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

    def check(self):
        raw = self.fields["domain"].get()
        self.task("正在检查 TLS 与匿名访问限制…",
                  lambda: cloud.verify_public(cloud.domain_name(raw)), self.report)

    def report(self, state):
        self.public_status = state
        self.status.configure(text=cloud.CHECK_TEXT[state], fg=GREEN if state == "ready" else WARN)

    def task(self, desc, fn, finish):
        if self.busy:
            return
        self.busy = True
        self.status.configure(text=desc, fg=BLUE)
        for button_ in self.actions.winfo_children():
            button_.configure(state="disabled")
        for entry in self.descendants(self.body):
            if isinstance(entry, (tk.Entry, tk.Button)) and entry["state"] == "normal":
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
            for entry in self.descendants(self.body):
                if isinstance(entry, (tk.Entry, tk.Button)) and entry["state"] == "disabled":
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
