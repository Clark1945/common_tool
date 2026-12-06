# 後端映像檔：Spring Boot 加 gallery-dl、ffmpeg、libjxl(cjxl/djxl)
# 建置：在專案根目錄用 deploy/docker-compose.yml 的 docker compose build，不用手動跑這個檔

FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
# 先只複製 pom 抓相依套件，程式碼改了不用重抓
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B -DskipTests package

# 用 Ubuntu 24.04(noble)：22.04(jammy)的套件庫沒有 libjxl-tools
FROM eclipse-temurin:17-jre-noble
# ffmpeg/ffprobe：PNG 轉無損 WebP 與驗證；libjxl-tools：JPG 轉 JXL(cjxl/djxl)；python3：gallery-dl
RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg python3 python3-venv libjxl-tools tzdata ca-certificates curl \
    && rm -rf /var/lib/apt/lists/*
# gallery-dl 裝在獨立的 venv(新版 Ubuntu 不允許直接 pip install 到系統 Python)。
# 版本固定成本機驗證過的版本：X 常改版，gallery-dl 升級可能讓輸出格式變掉，要升級請先在本機測過
RUN python3 -m venv /opt/gdl && /opt/gdl/bin/pip install --no-cache-dir gallery-dl==1.32.14

ENV PATH="/opt/gdl/bin:${PATH}" \
    TZ=Asia/Taipei \
    SPRING_PROFILES_ACTIVE=prod \
    JAVA_OPTS="-Xmx512m"

WORKDIR /app
COPY --from=build /build/target/*.jar app.jar

# 資料庫在 /app/data(掛 volume)、圖片在 /media(掛 volume，application.yml 的 ../media 相對於 /app)
RUN useradd -r -u 10001 app && mkdir -p /app/data /media && chown -R app /app /media
USER app

EXPOSE 8080
# 沒登入打 /api/auth/me 會回 401，代表程式已經起來了
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
  CMD [ "$(curl -s -o /dev/null -w '%{http_code}' http://localhost:8080/api/auth/me)" = "401" ] || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
