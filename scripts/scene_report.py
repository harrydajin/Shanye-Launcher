"""Compare two SceneProbe output folders locally. Nothing is uploaded or copied."""
import argparse
from html import escape
import json
import os
from pathlib import Path
from urllib.parse import quote

def load(root):
    records = json.loads((root / "report.json").read_text(encoding="utf-8"))
    return {r["sample"]: r for r in records if not r.get("video")}

def report(before, after, dest, original=None):
    native = load(original) if original else {}
    reference = load(before)
    current = load(after)
    def frames(root, record):
        result = []
        for name in record.get("frames", []):
            path = (root / name).resolve()
            if path.parent != root.resolve() or not path.is_file() or path.suffix != ".png":
                raise ValueError("Invalid frame path")
            result.append(quote(Path(os.path.relpath(path, dest.parent)).as_posix()))
        return result

    rows = []
    failures = []
    for key, updated in current.items():
        base = reference.get(key, {})
        if updated.get("error") or base.get("error") or not base:
            failures.append(key)
            continue
        old = frames(before, base)
        new = frames(after, updated)
        times = updated.get("timesMs", [])
        expected = len(times) if times else 5
        if (times != base.get("timesMs", []) or len(old) != expected or len(new) != expected or
                not isinstance(times, list) or any(type(ms) is not int for ms in times)):
            failures.append(key)
            continue
        prior = native.get(key, {})
        original_frames = frames(original, prior) if original else []
        rows.append(dict(name=key, old=old, new=new, passes=updated.get("passes"),
                         times=times, native=original_frames if not times and len(original_frames) == 5 else [],
                         gl=prior.get("renderError"), gpu=updated.get("device"), clock=updated.get("clockMs"),
                         matched=base.get("clockMs")==updated.get("clockMs"),
                         p95=updated.get("p95Ms"), median=updated.get("medianMs"),
                         count=updated.get("measuredFrames"), labels=updated.get("labels"),
                         skipped=updated.get("skipped"), bars=updated.get("bars"),
                         memory=round(updated.get("fbo720", 0)/1048576, 2)))
    if not rows:
        raise ValueError("No paired frames")
    rows.sort(key=lambda row: (not row["bars"], -(row["bars"] or 0), row["name"]))
    warning = escape("未配对或失败  " + "、".join(failures)) if failures else ""
    dest.write_text(TEMPLATE.replace("@WARN@",warning).replace("@ROWS@",
                    json.dumps(rows,ensure_ascii=False).replace("<",r"\u003c")),encoding="utf-8")

TEMPLATE = """<!doctype html><html lang="zh-CN"><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>山野场景引擎 · 取帧对照</title>
<style>
*{box-sizing:border-box}body{margin:0 auto;padding:4vw;max-width:1510px;background:#10141d;color:#f6f8ff;font:16px/1.7 system-ui}
h1{font-size:clamp(23px,3vw,38px);margin:0}p,footer{color:#aab8d1}
nav{display:flex;gap:8px;flex-wrap:wrap;margin:1.5em 0}
select,button{border:1px solid #46536c;background:#20293a;color:inherit;font:inherit;border-radius:10px;padding:8px 15px;cursor:pointer}
button.on{background:#9dc8ff;color:#10141d;border-color:#9dc8ff}
section{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(460px,100%),1fr));gap:16px}
img{width:100%;display:block;aspect-ratio:16/9;border-radius:12px;margin:.6em 0}
aside{border-top:1px solid #343f52;padding:16px 0;margin-top:20px;color:#cddff9}
footer{font-size:14px}strong{color:#bcd6ff}
</style>
<h1>山野场景引擎 · 取帧对照</h1>
<p id="intro"></p>
<nav><select id="sample" aria-label="场景"></select></nav>
<nav id="times" style="margin-top:0"></nav>
<section><div><select id="baseline" aria-label="左侧画面"><option value="old">改动前 · 山野自研版</option>
<option id="original" value="native">原内核 · 对照</option></select><img id="old" alt="改动前"></div>
<div><strong style="display:inline-block;padding:9px 0">本轮 · 山野自研版</strong><img id="fresh" alt="本轮"></div></section>
<aside id="metrics"></aside>
<p id="timing"></p><footer><div id="note"></div>离屏抓帧为 640 × 360，额外缓冲区按 1280 × 720 统计。频谱测试使用模拟输入。<br>
跳过项只统计已解析图层中的部分特效，不能用于推算整体兼容率。@WARN@</footer>
<script>
const rows=@ROWS@, $=id=>document.getElementById(id), picker=$("sample");
$("intro").textContent=rows.length+" 组场景 · 左右方向键逐帧对照 · 点击图片可查看原尺寸";
for(const [i,r] of rows.entries())picker.add(new Option(r.name,i));
let current=0, buttons=[], timer=0;
const play=document.createElement("button");
play.textContent="轮播取帧";
function stop(){
 clearInterval(timer);timer=0;play.textContent="轮播取帧";
}
function advance(dir){
 current=(current+dir+buttons.length)%buttons.length;
 show();
}
play.onclick=()=>{
 if(timer){stop();return}
 timer=setInterval(()=>advance(1),450);play.textContent="暂停轮播";
};
document.addEventListener("keydown",event=>{
 if(event.target.tagName==="SELECT")return;
 if(event.key==="ArrowLeft" || event.key==="ArrowRight"){
  event.preventDefault();stop();advance(event.key==="ArrowLeft"?-1:1);
 }
});
function selectScene(){
 stop();
 const r=rows[Number(picker.value)];
 const steps=r.times.length?r.times.map(ms=>Number((ms/1000).toFixed(3))+" 秒"):
  r.clock?["首帧","动画","黄昏请求","夜间请求","触摸与频谱"]:["正午 A","正午 B","傍晚","夜晚","夜晚 · 触摸与频谱"];
 current=r.times.length?0:(r.bars?4:0);
 $("times").replaceChildren(play);
 buttons=steps.map((name,i)=>{
  const b=document.createElement("button");b.textContent=name;b.onclick=()=>{stop();current=i;show()};
  $("times").append(b);return b;
 });
 show();
}
function show(){
 const r=rows[Number(picker.value)];
 $("original").disabled=!r.native.length;
 if(!r.native.length)$("baseline").value="old";
 const native=$("baseline").value==="native";
 const info=r.clock?("本轮固定时钟 "+new Date(r.clock).toLocaleString("zh-CN",{timeZone:"Asia/Shanghai"})+"（北京时间）。仅显式支持车机时间的场景响应时段请求。"):"";
 const nativeNote="原内核按台架实际时间运行，动画相位可能不同。"+(r.gl?"原内核返回 GL 错误 "+r.gl+"，此组仅供参考。":"");
 $("note").textContent=(r.times.length?"按选定时间取帧。轮播仅作对比，速度与实际播放不同。":"")+info+(native?nativeNote:r.matched?"两次自研取帧采用相同时间设置。":"改动前使用模拟时段，两侧时钟和光照可能不同。");
 $("timing").textContent=r.count?((r.gpu||"")+" · 本轮 "+r.count+" 帧 · 中位数 "+r.median.toFixed(1)+" ms · P95 "+r.p95.toFixed(1)+" ms"):"";
 for(const [el,src] of [[$("old"),(native?r.native:r.old)[current]],[$("fresh"),r.new[current]]]){
   el.src=src;el.onclick=()=>window.open(src,"_blank","noopener");el.style.cursor="zoom-in";
 }
 buttons.forEach((b,i)=>b.classList.toggle("on",i===current));
 $("metrics").textContent="本组峰值  ·  离屏步骤 "+r.passes+"    /    频谱柱 "+r.bars+"    /    跳过项 "+r.skipped+"    /    720p 额外缓冲区 "+r.memory+" MiB";
}
picker.onchange=selectScene;$("baseline").onchange=show;
if(rows[0].native.length)$("baseline").value="native";
selectScene();
</script></html>"""

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    for arg in ("before", "after", "output"):
        parser.add_argument(arg, type=Path)
    parser.add_argument("--original", type=Path)
    args = parser.parse_args()
    report(args.before, args.after, args.output, args.original)
