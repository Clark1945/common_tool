"""Whisper 自動辨識（faster-whisper，CPU int8，模型第一次使用時才載入）。"""
import os
import subprocess
import threading
from pathlib import Path

import engine

MODEL_NAME = os.environ.get("WHISPER_MODEL", "small")
MODEL_DIR = os.environ.get("WHISPER_CACHE", None)
_model = None
_lock = threading.Lock()

# 繁體中文提示：避免 Whisper 輸出簡體
PROMPTS = {"zh": "以下是繁體中文的句子。", "auto": "以下是繁體中文的句子。"}


def available() -> bool:
    try:
        import faster_whisper  # noqa: F401
        return True
    except ImportError:
        return False


def _get_model():
    global _model
    with _lock:
        if _model is None:
            from faster_whisper import WhisperModel
            _model = WhisperModel(MODEL_NAME, device="cpu", compute_type="int8",
                                  download_root=MODEL_DIR)
        return _model


def transcribe(src: Path, start: float, end: float | None, lang: str,
               work: Path, on_progress) -> list[dict]:
    """回傳 [{start,end,text}]，時間為原始素材的時間軸。"""
    wav = work / "asr.wav"
    cmd = ["ffmpeg", "-y", "-loglevel", "error", "-ss", f"{start:.3f}", "-i", str(src)]
    if end:
        cmd += ["-t", f"{end - start:.3f}"]
    cmd += ["-vn", "-ac", "1", "-ar", "16000", str(wav)]
    r = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8",
                       errors="replace", creationflags=engine.NOWIN)
    if r.returncode != 0 or not wav.exists():
        raise RuntimeError("抽取音訊失敗：" + r.stderr[-300:])
    total = (end - start) if end else 0
    import wave
    import numpy as np
    with wave.open(str(wav), "rb") as w:  # 自行解碼，避開 PyAV 版本相容問題
        audio = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float32) / 32768.0
    model = _get_model()
    segs, info = model.transcribe(
        audio, language=None if lang == "auto" else lang, vad_filter=True,
        initial_prompt=PROMPTS.get(lang), beam_size=5)
    total = total or info.duration or 1
    out = []
    for s in segs:  # generator：邊辨識邊回報進度
        text = s.text.strip()
        if text:
            out.append({"start": round(start + s.start, 2), "end": round(start + s.end, 2),
                        "text": text})
        on_progress(min(0.99, s.end / total))
    return out
