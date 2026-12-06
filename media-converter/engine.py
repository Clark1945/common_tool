"""ffmpeg 引擎：探測媒體、產生 ASS 逐字字幕、組出轉檔指令並執行。"""
import json
import re
import subprocess
import sys
from pathlib import Path

IS_WIN = sys.platform == "win32"
FONT_NAME = "Microsoft JhengHei" if IS_WIN else "Noto Sans CJK TC"
FONTS_DIR = "C\\:/Windows/Fonts" if IS_WIN else "/usr/share/fonts"
NOWIN = subprocess.CREATE_NO_WINDOW if IS_WIN else 0

IMAGE_EXT = {".jpg", ".jpeg", ".png", ".webp", ".bmp", ".gif"}


# ---------------------------------------------------------------- probe
def probe(path: Path) -> dict | None:
    try:
        r = subprocess.run(
            ["ffprobe", "-v", "error", "-print_format", "json",
             "-show_format", "-show_streams", str(path)],
            capture_output=True, text=True, encoding="utf-8", errors="replace",
            creationflags=NOWIN, timeout=60)
        data = json.loads(r.stdout or "{}")
    except Exception:
        return None
    streams = data.get("streams", [])
    if path.suffix.lower() in IMAGE_EXT:  # 圖片在 ffprobe 裡也是 video stream，以副檔名判斷
        v = next((s for s in streams if s.get("codec_type") == "video"), None)
        return {"kind": "image", "duration": 0, "has_video": False,
                "width": v.get("width", 0) if v else 0,
                "height": v.get("height", 0) if v else 0} if v else None
    # 排除 mp3 內嵌封面
    vids = [s for s in streams
            if s.get("codec_type") == "video"
            and not s.get("disposition", {}).get("attached_pic")]
    auds = [s for s in streams if s.get("codec_type") == "audio"]
    if not vids and not auds:
        if any(s.get("codec_type") == "video" for s in streams):  # 純圖片
            v = next(s for s in streams if s.get("codec_type") == "video")
            return {"kind": "image", "duration": 0, "has_video": False,
                    "width": v.get("width", 0), "height": v.get("height", 0)}
        return None
    try:
        dur = float(data.get("format", {}).get("duration") or 0)
    except ValueError:
        dur = 0
    if vids:
        return {"kind": "video", "duration": dur, "has_video": True,
                "width": vids[0].get("width", 0), "height": vids[0].get("height", 0)}
    return {"kind": "audio", "duration": dur, "has_video": False, "width": 0, "height": 0}


# ---------------------------------------------------------------- ASS
_TOKEN = re.compile(r"[⺀-鿿豈-﫿＀-￯　-〿]|"
                    r"[^\s⺀-鿿豈-﫿＀-￯　-〿]+|\s+")


def _ts(sec: float) -> str:
    cs = max(0, int(round(sec * 100)))
    return f"{cs // 360000}:{cs // 6000 % 60:02d}:{cs // 100 % 60:02d}.{cs % 100:02d}"


def _esc(t: str) -> str:
    return t.replace("\\", "＼").replace("{", "（").replace("}", "）")


def _karaoke(text: str, dur: float) -> str:
    """把一行字依字元/單字切分，依權重分配時間，輸出 {\\kXX}字。"""
    out_lines = []
    for line in text.split("\n"):
        toks: list[list] = []  # [text, weight]
        for m in _TOKEN.finditer(line):
            t = m.group(0)
            if t.isspace():
                if toks:
                    toks[-1][0] += t
                continue
            w = 1.0 if len(t) == 1 else max(1.0, len(t) * 0.55)
            toks.append([t, w])
        out_lines.append(toks)
    total_w = sum(w for ln in out_lines for _, w in ln) or 1
    total_cs = max(1, int(round(dur * 100)))
    acc_w, acc_cs, parts = 0.0, 0, []
    for ln in out_lines:
        seg = ""
        for t, w in ln:
            acc_w += w
            target = int(round(total_cs * acc_w / total_w))
            seg += f"{{\\k{max(0, target - acc_cs)}}}{_esc(t)}"
            acc_cs = target
        parts.append(seg)
    return "\\N".join(parts)


def build_ass(subs: list[dict], w: int, h: int, karaoke: bool,
              pos: str, size: str) -> str:
    frac = {"s": 0.05, "m": 0.065, "l": 0.085}.get(size, 0.065)
    fs = int(h * frac)
    align = {"bottom": 2, "middle": 5, "top": 8}.get(pos, 2)
    mv = int(h * 0.06)
    primary = "&H0000E6FF" if karaoke else "&H00FFFFFF"  # 已唱：終末黃
    head = (
        "[Script Info]\nScriptType: v4.00+\nWrapStyle: 0\nScaledBorderAndShadow: yes\n"
        f"PlayResX: {w}\nPlayResY: {h}\n\n"
        "[V4+ Styles]\nFormat: Name,Fontname,Fontsize,PrimaryColour,SecondaryColour,"
        "OutlineColour,BackColour,Bold,Italic,Underline,StrikeOut,ScaleX,ScaleY,Spacing,"
        "Angle,BorderStyle,Outline,Shadow,Alignment,MarginL,MarginR,MarginV,Encoding\n"
        f"Style: Default,{FONT_NAME},{fs},{primary},&H00FFFFFF,&H00141414,&H80000000,"
        f"-1,0,0,0,100,100,1,0,1,{max(2, fs // 14)},0,{align},40,40,{mv},1\n\n"
        "[Events]\nFormat: Layer,Start,End,Style,Name,MarginL,MarginR,MarginV,Effect,Text\n")
    lines = []
    for s in subs:
        text = s["text"].strip()
        if not text:
            continue
        body = _karaoke(text, s["end"] - s["start"]) if karaoke \
            else "\\N".join(_esc(x) for x in text.split("\n"))
        lines.append(f"Dialogue: 0,{_ts(s['start'])},{_ts(s['end'])},Default,,0,0,0,,{body}")
    return head + "\n".join(lines) + "\n"


# ---------------------------------------------------------------- command
def _even(n: float) -> int:
    n = int(n)
    return n - n % 2


def build_command(src: Path, src_info: dict, image: Path | None, p: dict,
                  workdir: Path, out: Path) -> tuple[list[str], float]:
    dur = src_info["duration"]
    start = max(0.0, float(p.get("start") or 0))
    end = float(p.get("end") or dur or 0)
    if dur:
        end = min(end, dur)
    if end <= start:
        raise ValueError("結束時間必須大於開始時間")
    total = end - start
    base = ["ffmpeg", "-y", "-hide_banner", "-progress", "pipe:1", "-nostats"]
    fade = min(max(float(p.get("fade_out") or 0), 0.0), total)
    afade = ["-af", f"afade=t=out:st={total - fade:.3f}:d={fade:.3f}"] if fade > 0 else []

    if p["fmt"] == "mp3":
        return base + ["-ss", f"{start:.3f}", "-i", str(src), "-t", f"{total:.3f}",
                       "-vn", *afade, "-c:a", "libmp3lame", "-b:a", f"{p.get('bitrate', 192)}k",
                       str(out)], total

    # ---- mp4
    is_video = src_info["has_video"]
    if is_video:
        W = _even(src_info["width"] or 1280)
        H = _even(src_info["height"] or 720)
    else:
        W, H = 1280, 720
    cmd = base + ["-ss", f"{start:.3f}", "-i", str(src)]
    chains: list[str] = []
    if is_video:
        chains.append(f"[0:v]scale={W}:{H},setsar=1[v0]")
        cur = "v0"
        if image:
            cmd += ["-loop", "1", "-framerate", "25", "-i", str(image)]
            chains.append(f"[1:v]scale={_even(W * 0.18)}:-2[ov]")
            chains.append(f"[{cur}][ov]overlay=W-w-24:24:shortest=1[v1]")
            cur = "v1"
    else:
        if image:
            cmd += ["-loop", "1", "-framerate", "25", "-i", str(image)]
            chains.append(f"[1:v]scale={W}:{H}:force_original_aspect_ratio=decrease,"
                          f"pad={W}:{H}:(ow-iw)/2:(oh-ih)/2:color=0x141414,setsar=1,"
                          "format=yuv420p[v0]")
        else:
            cmd += ["-f", "lavfi", "-i", f"color=c=0x141414:s={W}x{H}:r=25"]
            chains.append("[1:v]format=yuv420p[v0]")
        cur = "v0"

    subs = _shift_subs(p.get("subtitles") or [], start, total)
    if subs:
        (workdir / "sub.ass").write_text(
            build_ass(subs, W, H, bool(p.get("karaoke")), p.get("sub_pos", "bottom"),
                      p.get("sub_size", "m")), encoding="utf-8")
        chains.append(f"[{cur}]ass=sub.ass:fontsdir='{FONTS_DIR}'[vs]")
    else:
        chains.append(f"[{cur}]null[vs]")
    if fade > 0 and p.get("fade_video"):
        chains.append(f"[vs]fade=t=out:st={total - fade:.3f}:d={fade:.3f}[vout]")
    else:
        chains.append("[vs]null[vout]")

    cmd += ["-filter_complex", ";".join(chains), "-map", "[vout]",
            "-map", "0:a:0" if not is_video else "0:a:0?",
            "-t", f"{total:.3f}", *afade,
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p"]
    if not is_video:
        cmd += ["-tune", "stillimage", "-r", "25"]
    cmd += ["-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", str(out)]
    return cmd, total


def _shift_subs(subs: list[dict], start: float, total: float) -> list[dict]:
    res = []
    for s in subs:
        try:
            a, b = float(s["start"]) - start, float(s["end"]) - start
        except (KeyError, TypeError, ValueError):
            continue
        a, b = max(0.0, a), min(total, b)
        if b - a > 0.05 and str(s.get("text", "")).strip():
            res.append({"start": a, "end": b, "text": str(s["text"])})
    return res


# ---------------------------------------------------------------- run
def execute(cmd: list[str], cwd: Path, total: float, on_progress, holder: dict) -> int:
    with open(cwd / "ffmpeg.log", "w", encoding="utf-8") as log:
        proc = subprocess.Popen(cmd, cwd=cwd, stdout=subprocess.PIPE, stderr=log,
                                text=True, encoding="utf-8", errors="replace",
                                creationflags=NOWIN)
        holder["proc"] = proc
        for line in proc.stdout:
            if line.startswith(("out_time_us=", "out_time_ms=")):
                try:
                    on_progress(min(0.99, int(line.split("=")[1]) / 1e6 / total))
                except (ValueError, ZeroDivisionError):
                    pass
        proc.wait()
    return proc.returncode


def log_tail(cwd: Path, n: int = 6) -> str:
    try:
        lines = (cwd / "ffmpeg.log").read_text(encoding="utf-8", errors="replace").splitlines()
        return "\n".join(lines[-n:])
    except OSError:
        return ""
