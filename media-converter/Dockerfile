FROM python:3.12-slim

# ffmpeg + 繁中字型（燒錄字幕用）
RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg fonts-noto-cjk fontconfig \
    && rm -rf /var/lib/apt/lists/* \
    && fc-cache -f

WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY app.py engine.py transcribe.py ./
COPY static ./static

ENV HOST=0.0.0.0 PORT=8800 \
    WHISPER_MODEL=small WHISPER_CACHE=/models \
    PYTHONUNBUFFERED=1
VOLUME ["/app/data", "/models"]
EXPOSE 8800
CMD ["python", "app.py"]
