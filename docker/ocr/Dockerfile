FROM debian:bookworm-slim

# 공식 tesseract-ocr/tessdata_best 커밋 고정 (지시서 017, 2026-12-07)
ARG TESSDATA_BEST_COMMIT=e12c65a915945e4c28e237a9b52bc4a8f39a0cec
ARG KOR_BEST_SHA256=f888d4038348a0c3d25151e7f452bda0d74ca275b18cab146798bcbb94084fff
ARG ENG_BEST_SHA256=8280aed0782fe27257a68ea10fe7ef324ca0f8d85bd2fd145d1c2b560bcb66ba

RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        tesseract-ocr \
        tesseract-ocr-kor \
        ca-certificates \
        curl \
    && mkdir -p /usr/share/tesseract-ocr/5/tessdata_best \
    && curl -fsSL -o /usr/share/tesseract-ocr/5/tessdata_best/kor.traineddata \
        "https://raw.githubusercontent.com/tesseract-ocr/tessdata_best/${TESSDATA_BEST_COMMIT}/kor.traineddata" \
    && curl -fsSL -o /usr/share/tesseract-ocr/5/tessdata_best/eng.traineddata \
        "https://raw.githubusercontent.com/tesseract-ocr/tessdata_best/${TESSDATA_BEST_COMMIT}/eng.traineddata" \
    && echo "${KOR_BEST_SHA256}  /usr/share/tesseract-ocr/5/tessdata_best/kor.traineddata" | sha256sum -c - \
    && echo "${ENG_BEST_SHA256}  /usr/share/tesseract-ocr/5/tessdata_best/eng.traineddata" | sha256sum -c - \
    && ln -s /usr/share/tesseract-ocr/5/tessdata/configs /usr/share/tesseract-ocr/5/tessdata_best/configs \
    && ln -s /usr/share/tesseract-ocr/5/tessdata/tessconfigs /usr/share/tesseract-ocr/5/tessdata_best/tessconfigs \
    && apt-get purge -y --auto-remove curl \
    && rm -rf /var/lib/apt/lists/*

CMD ["sleep", "infinity"]
