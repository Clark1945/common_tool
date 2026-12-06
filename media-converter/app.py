"""MEDIA FORGE — 影音工坊後端 (FastAPI + ffmpeg + SQLite)。"""
import json
import mimetypes
import re
import shutil
import sqlite3
import threading
import uuid
from datetime import datetime
from pathlib import Path

import uvicorn
from fastapi import FastAPI, File, HTTPException, UploadFile
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

import engine
import transcribe

BASE = Path(__file__).parent
DATA = BASE / "data"
UPLOADS, OUTPUTS, WORK = DATA / "uploads", DATA / "outputs", DATA / "work"
for d in (UPLOADS, OUTPUTS, WORK):
    d.mkdir(parents=True, exist_ok=True)
DB = DATA / "forge.db"

app = FastAPI(title="Media Forge")
JOBS: dict[str, dict] = {}  # 進行中任務：progress / proc / cancelled

TASK_LABEL = {
    "cut_mp4": "擷取 MP4", "to_mp3": "轉 MP3", "cut_mp3": "擷取轉 MP3",
    "img_mp4": "圖片轉 MP4", "caption": "字幕 MP4",
}


# ------------------------------------------------------------------ db
def db() -> sqlite3.Connection:
    c = sqlite3.connect(DB)
    c.row_factory = sqlite3.Row
    return c


def init_db():
    with db() as c:
        c.executescript("""
        CREATE TABLE IF NOT EXISTS uploads(
            id TEXT PRIMARY KEY, name TEXT, path TEXT, kind TEXT, duration REAL,
            has_video INT, width INT, height INT, size INT, created TEXT);
        CREATE TABLE IF NOT EXISTS records(
            id TEXT PRIMARY KEY, title TEXT, src_name TEXT, task TEXT, fmt TEXT,
            file TEXT, size INT, duration REAL, status TEXT, progress REAL, error TEXT,
            params TEXT, created TEXT);
        """)
        c.execute("UPDATE records SET status='error', error='服務重啟，任務中斷' "
                  "WHERE status='running'")


init_db()


def now() -> str:
    return datetime.now().strftime("%Y-%m-%d %H:%M:%S")


def row(r):
    return dict(r) if r else None


# ------------------------------------------------------------------ upload
@app.post("/api/upload")
async def upload(file: UploadFile = File(...)):
    uid = uuid.uuid4().hex[:12]
    ext = Path(file.filename or "").suffix.lower() or ".bin"
    folder = UPLOADS / uid
    folder.mkdir()
    dest = folder / f"original{ext}"
    size = 0
    with open(dest, "wb") as f:
        while chunk := await file.read(1024 * 1024):
            f.write(chunk)
            size += len(chunk)
    info = engine.probe(dest)
    if not info:
        shutil.rmtree(folder, ignore_errors=True)
        raise HTTPException(
            400, f"無法辨識「{file.filename}」（{size / 1024:.1f} KB）：檔案可能損毀、下載不完整，"
                 "或根本不是影音檔（例如下載失敗存成了網頁）。請確認檔案能在播放器正常播放。")
    rec = dict(id=uid, name=file.filename, path=str(dest), kind=info["kind"],
               duration=info["duration"], has_video=int(info["has_video"]),
               width=info["width"], height=info["height"], size=size, created=now())
    with db() as c:
        c.execute("INSERT INTO uploads VALUES(:id,:name,:path,:kind,:duration,"
                  ":has_video,:width,:height,:size,:created)", rec)
    rec.pop("path")
    return rec


def get_upload(uid: str | None):
    if not uid:
        return None
    with db() as c:
        r = c.execute("SELECT * FROM uploads WHERE id=?", (uid,)).fetchone()
    if not r:
        raise HTTPException(404, "找不到上傳的素材，請重新上傳")
    return dict(r)


@app.get("/files/uploads/{uid}")
def serve_upload(uid: str):
    u = get_upload(uid)
    return FileResponse(u["path"], media_type=mimetypes.guess_type(u["path"])[0])


# ------------------------------------------------------------------ process
class Subtitle(BaseModel):
    start: float
    end: float
    text: str


class ProcessReq(BaseModel):
    task: str
    upload_id: str
    image_id: str | None = None
    start: float | None = None
    end: float | None = None
    subtitles: list[Subtitle] = []
    karaoke: bool = False
    sub_pos: str = "bottom"
    sub_size: str = "m"
    fade_out: float = 0.0       # 淡出秒數，0 = 不淡出
    fade_video: bool = False    # MP4 輸出時，畫面是否一起淡出到黑
    title: str | None = None


def safe_name(s: str) -> str:
    return re.sub(r'[\\/:*?"<>|\r\n]+', "_", s).strip() or "output"


@app.post("/api/process")
def process(req: ProcessReq):
    if req.task not in TASK_LABEL:
        raise HTTPException(400, "未知的任務類型")
    src = get_upload(req.upload_id)
    image = get_upload(req.image_id)
    if image and image["kind"] != "image":
        raise HTTPException(400, "圖片欄位必須是圖片檔")
    if req.task == "img_mp4" and not image:
        raise HTTPException(400, "請先選擇一張圖片")
    if req.task in ("cut_mp4", "caption", "img_mp4") and src["kind"] == "image":
        raise HTTPException(400, "主素材必須是 mp3 / mp4")
    if req.task == "caption" and not req.subtitles and not image:
        raise HTTPException(400, "請至少加入字幕或圖片")

    fmt = "mp3" if req.task in ("to_mp3", "cut_mp3") else "mp4"
    rid = uuid.uuid4().hex[:12]
    title = (req.title or "").strip() or f"{Path(src['name']).stem}・{TASK_LABEL[req.task]}"
    params = req.model_dump()
    params["fmt"] = fmt
    if req.task == "to_mp3":
        params["start"] = params["end"] = None
    out = OUTPUTS / f"{rid}.{fmt}"
    with db() as c:
        c.execute("INSERT INTO records(id,title,src_name,task,fmt,file,status,progress,"
                  "params,created) VALUES(?,?,?,?,?,?,?,?,?,?)",
                  (rid, title, src["name"], req.task, fmt, out.name, "running", 0,
                   json.dumps(params, ensure_ascii=False), now()))
    JOBS[rid] = {"progress": 0.0, "cancelled": False}
    threading.Thread(target=run_job, args=(rid, src, image, params, out), daemon=True).start()
    return {"id": rid}


def run_job(rid: str, src: dict, image: dict | None, params: dict, out: Path):
    work = WORK / rid
    work.mkdir(parents=True, exist_ok=True)
    job = JOBS[rid]
    status, error = "done", None
    try:
        info = {"duration": src["duration"], "has_video": bool(src["has_video"]),
                "width": src["width"], "height": src["height"]}
        cmd, total = engine.build_command(
            Path(src["path"]), info, Path(image["path"]) if image else None,
            params, work, out)
        code = engine.execute(cmd, work, total,
                              lambda p: job.__setitem__("progress", p), job)
        if job["cancelled"]:
            status = "cancelled"
        elif code != 0 or not out.exists():
            status, error = "error", engine.log_tail(work) or f"ffmpeg 結束碼 {code}"
    except Exception as e:  # noqa: BLE001
        status, error = "error", str(e)
    finally:
        size = out.stat().st_size if out.exists() else 0
        dur = 0.0
        if status == "done":
            dur = (engine.probe(out) or {}).get("duration", 0)
        elif out.exists():
            out.unlink(missing_ok=True)
        with db() as c:
            c.execute("UPDATE records SET status=?, progress=?, error=?, size=?, duration=? "
                      "WHERE id=?", (status, 1 if status == "done" else 0, error, size, dur, rid))
        shutil.rmtree(work, ignore_errors=True)
        JOBS.pop(rid, None)


# ------------------------------------------------------------------ whisper
ASR: dict[str, dict] = {}  # 辨識任務（暫存於記憶體）


class AsrReq(BaseModel):
    upload_id: str
    start: float | None = None
    end: float | None = None
    lang: str = "zh"


@app.get("/api/capabilities")
def capabilities():
    return {"whisper": transcribe.available(), "model": transcribe.MODEL_NAME}


@app.post("/api/transcribe")
def start_transcribe(req: AsrReq):
    if not transcribe.available():
        raise HTTPException(501, "尚未安裝 faster-whisper（pip install faster-whisper）")
    src = get_upload(req.upload_id)
    if src["kind"] == "image":
        raise HTTPException(400, "圖片無法辨識")
    tid = uuid.uuid4().hex[:12]
    ASR[tid] = {"status": "running", "progress": 0.0, "segments": [], "error": None}
    threading.Thread(target=run_asr, args=(tid, src, req), daemon=True).start()
    return {"id": tid}


def run_asr(tid: str, src: dict, req: AsrReq):
    job, work = ASR[tid], WORK / f"asr_{tid}"
    work.mkdir(parents=True, exist_ok=True)
    try:
        start = max(0.0, req.start or 0)
        end = min(req.end, src["duration"]) if req.end else None
        job["segments"] = transcribe.transcribe(
            Path(src["path"]), start, end, req.lang, work,
            lambda p: job.__setitem__("progress", p))
        job["status"] = "done"
    except Exception as e:  # noqa: BLE001
        job["status"], job["error"] = "error", str(e)
    finally:
        shutil.rmtree(work, ignore_errors=True)


@app.get("/api/transcribe/{tid}")
def poll_transcribe(tid: str):
    if tid not in ASR:
        raise HTTPException(404, "找不到辨識任務")
    return ASR[tid]


# ------------------------------------------------------------------ records
def public(r: dict) -> dict:
    r = dict(r)
    r.pop("params", None)
    if r["id"] in JOBS:
        r["progress"] = JOBS[r["id"]]["progress"]
    return r


@app.get("/api/records")
def list_records(q: str = "", fmt: str = ""):
    sql, args = "SELECT * FROM records WHERE status!='cancelled'", []
    if q:
        sql += " AND (title LIKE ? OR src_name LIKE ?)"
        args += [f"%{q}%"] * 2
    if fmt in ("mp3", "mp4"):
        sql += " AND fmt=?"
        args.append(fmt)
    with db() as c:
        rows = c.execute(sql + " ORDER BY created DESC", args).fetchall()
    return [public(r) for r in rows]


def get_record(rid: str) -> dict:
    with db() as c:
        r = c.execute("SELECT * FROM records WHERE id=?", (rid,)).fetchone()
    if not r:
        raise HTTPException(404, "找不到紀錄")
    return dict(r)


@app.get("/api/records/{rid}")
def one_record(rid: str):
    return public(get_record(rid))


class Rename(BaseModel):
    title: str


@app.patch("/api/records/{rid}")
def rename(rid: str, body: Rename):
    get_record(rid)
    with db() as c:
        c.execute("UPDATE records SET title=? WHERE id=?", (body.title.strip()[:120], rid))
    return {"ok": True}


@app.delete("/api/records/{rid}")
def delete(rid: str):
    r = get_record(rid)
    (OUTPUTS / r["file"]).unlink(missing_ok=True)
    with db() as c:
        c.execute("DELETE FROM records WHERE id=?", (rid,))
    return {"ok": True}


@app.post("/api/records/{rid}/cancel")
def cancel(rid: str):
    job = JOBS.get(rid)
    if job:
        job["cancelled"] = True
        if p := job.get("proc"):
            p.kill()
    return {"ok": True}


@app.get("/files/outputs/{rid}")
def serve_output(rid: str, download: int = 0):
    r = get_record(rid)
    path = OUTPUTS / r["file"]
    if not path.exists():
        raise HTTPException(404, "檔案已不存在")
    kw = {"filename": f"{safe_name(r['title'])}.{r['fmt']}"} if download else {}
    return FileResponse(path, media_type="video/mp4" if r["fmt"] == "mp4" else "audio/mpeg", **kw)


# ------------------------------------------------------------------ pages
@app.get("/")
def index():
    return FileResponse(BASE / "static" / "index.html")


@app.get("/history")
def history():
    return FileResponse(BASE / "static" / "history.html")


app.mount("/static", StaticFiles(directory=BASE / "static"), name="static")

if __name__ == "__main__":
    import os
    uvicorn.run(app, host=os.environ.get("HOST", "127.0.0.1"),
                port=int(os.environ.get("PORT", 8800)))
