"""record-demo.mjs가 남긴 프레임으로 시연 영상(mp4)과 README 표지(png)를 만든다.

사용: python3 make-demo-video.py <녹화 폴더> <출력 mp4> [표지 png]
LLM을 기다린 구간은 MAX_WAIT초로 줄인다 (자막에 줄였다고 적혀 있다). ffmpeg가 필요하다.
"""
import json
import subprocess
import sys
import tempfile
from pathlib import Path

MAX_WAIT = 1.6      # 기다림 구간을 영상에서 이 길이로
TAIL = 0.5          # 마지막 프레임 유지


def durations(frames, waits, ended):
    times = [f["t"] for f in frames] + [ended]
    raw = [max(0.0, times[i + 1] - times[i]) for i in range(len(frames))]
    for w in waits:
        length = w["end"] - w["start"]
        if length <= MAX_WAIT:
            continue
        scale = MAX_WAIT / length
        for i, f in enumerate(frames):
            # 프레임 구간 [t_i, t_i + raw_i] 중 기다림과 겹치는 만큼만 줄인다
            a, b = f["t"], f["t"] + raw[i]
            overlap = max(0.0, min(b, w["end"]) - max(a, w["start"]))
            raw[i] -= overlap * (1 - scale)
    return raw


def main():
    rec, out = Path(sys.argv[1]), Path(sys.argv[2])
    poster = Path(sys.argv[3]) if len(sys.argv) > 3 else None
    m = json.loads((rec / "manifest.json").read_text())
    frames = m["frames"]
    d = durations(frames, m["waits"], m["endedAt"])
    d[-1] = max(d[-1], TAIL)
    with tempfile.NamedTemporaryFile("w", suffix=".txt", delete=False) as lst:
        for f, sec in zip(frames, d):
            if sec <= 0.0005:
                continue
            lst.write(f"file '{(rec / 'frames' / f['file']).resolve()}'\nduration {sec:.4f}\n")
        lst.write(f"file '{(rec / 'frames' / frames[-1]['file']).resolve()}'\n")
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", lst.name,
                    "-vf", "fps=30,scale=1280:-2:flags=lanczos,format=yuv420p", "-c:v", "libx264", "-preset", "slow",
                    "-crf", "26", "-movflags", "+faststart", "-an", str(out)], check=True)
    total = sum(x for x in d if x > 0.0005)
    print(f"{out}: {total:.1f}초, 프레임 {len(frames)}개, 기다림 {[round(w['end'] - w['start'], 1) for w in m['waits']]}초")
    if poster:
        make_poster(out, poster)


def make_poster(video, poster):
    """README에 놓을 표지: 해설 화면 한 장 위에 재생 표시."""
    from PIL import Image, ImageDraw
    tmp = poster.with_suffix(".raw.png")
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-ss", sys.argv[4] if len(sys.argv) > 4 else "14",
                    "-i", str(video), "-frames:v", "1", str(tmp)], check=True)
    img = Image.open(tmp).convert("RGB")
    draw = ImageDraw.Draw(img, "RGBA")
    cx, cy, r = img.width // 2, img.height // 2, 62
    draw.ellipse([cx - r, cy - r, cx + r, cy + r], fill=(15, 23, 42, 210))
    draw.polygon([(cx - 20, cy - 32), (cx - 20, cy + 32), (cx + 34, cy)], fill=(255, 255, 255, 255))
    img.save(poster, optimize=True)
    tmp.unlink()


if __name__ == "__main__":
    main()
