"""합성 결과지 PDF를 스캔·사진처럼 망가뜨린 PNG 평가셋으로 바꾼다 (ADR 0018, 지시서 015).

사용법 (eval/ 폴더에서):
    .venv/bin/python -m synth.scan --level light
    .venv/bin/python -m synth.scan --level heavy
    .venv/bin/python -m synth.scan --level light --seed 20261207 \\
        --inputs ../data/synthetic/extraction/heldout-v1 ../data/synthetic/extraction/heldout-v2 ../data/synthetic/extraction/heldout-v3 \\
        --out ../data/synthetic/extraction/heldout-scan-light

강도별 변환 (150dpi 렌더링 뒤 Pillow 적용):
    light : 기울기 ±1°, 약한 흐림(r=0.5), 잡음 없음, JPEG 품질 85
    heavy : 기울기 ±3°, 중간 흐림(r=1.1), 가우시안 잡음(σ=10), 밝기 불균일, JPEG 품질 50

같은 시드와 입력이면 바이트 단위로 같은 PNG가 나온다. PNG는 gitignore 대상이며 시드로 재생성한다.
"""
from __future__ import annotations

import argparse
import io
import json
import math
import random
import shutil
from pathlib import Path
from statistics import NormalDist

import pymupdf
from PIL import Image, ImageChops, ImageFilter

EVAL_DIR = Path(__file__).resolve().parent.parent
DATA_ROOT = EVAL_DIR.parent / "data" / "synthetic" / "extraction"
DEFAULT_INPUTS = [DATA_ROOT / "heldout-v1", DATA_ROOT / "heldout-v2", DATA_ROOT / "heldout-v3"]
DEFAULT_SEED = 20261207
DEFAULT_DPI = 150

LEVELS = {
    "light": {"max_angle": 1.0, "blur_radius": 0.5, "noise_sigma": 0.0, "uneven_light": False, "jpeg_quality": 85},
    "heavy": {"max_angle": 3.0, "blur_radius": 1.1, "noise_sigma": 10.0, "uneven_light": True, "jpeg_quality": 50},
}


def _gaussian_luts(sigma: float) -> tuple[bytes, bytes]:
    """균등 바이트(0~255)를 양·음 가우시안 오프셋(0~255)으로 바꾸는 변환표."""
    dist = NormalDist(0.0, sigma)
    pos = bytearray(256)
    neg = bytearray(256)
    for b in range(256):
        p = (b + 0.5) / 256.0
        val = round(dist.inv_cdf(p))
        if val >= 0:
            pos[b] = min(255, val)
        else:
            neg[b] = min(255, -val)
    return bytes(pos), bytes(neg)


def _apply_gaussian_noise(img: Image.Image, sigma: float, rng: random.Random) -> Image.Image:
    w, h = img.size
    pos_lut, neg_lut = _gaussian_luts(sigma)
    raw = rng.randbytes(w * h)
    pos = Image.frombytes("L", (w, h), raw.translate(pos_lut)).convert("RGB")
    neg = Image.frombytes("L", (w, h), raw.translate(neg_lut)).convert("RGB")
    return ImageChops.subtract(ImageChops.add(img, pos), neg)


def _apply_uneven_lighting(img: Image.Image, rng: random.Random) -> Image.Image:
    """휴대폰 촬영·스캐너 그늘처럼 가장자리 밝기가 고르지 않은 효과를 넣는다."""
    grid = 64
    theta = rng.uniform(0.0, 2.0 * math.pi)
    dx, dy = math.cos(theta), math.sin(theta)
    low = rng.uniform(0.76, 0.84)
    high = rng.uniform(0.98, 1.0)
    cx = rng.uniform(0.25, 0.75)
    cy = rng.uniform(0.25, 0.75)
    buf = bytearray(grid * grid)
    idx = 0
    for y in range(grid):
        ny = y / (grid - 1)
        for x in range(grid):
            nx = x / (grid - 1)
            # 선형 기울기 + 약한 비네팅 조합
            linear = 0.5 + 0.5 * ((nx - 0.5) * dx + (ny - 0.5) * dy)
            dist = math.hypot(nx - cx, ny - cy)
            vignette = max(0.0, 1.0 - 0.18 * dist)
            factor = (low + (high - low) * max(0.0, min(1.0, linear))) * vignette
            buf[idx] = max(0, min(255, round(factor * 255)))
            idx += 1
    mask = Image.frombytes("L", (grid, grid), bytes(buf)).resize(img.size, Image.Resampling.BILINEAR).convert("RGB")
    return ImageChops.multiply(img, mask)


def degrade_image(img: Image.Image, level: str, rng: random.Random) -> Image.Image:
    """PIL RGB 이미지 한 장을 지정한 강도(light/heavy)로 망가뜨린다."""
    if level not in LEVELS:
        raise ValueError(f"지원하지 않는 강도: {level} (가능: {list(LEVELS)})")
    cfg = LEVELS[level]
    out = img.convert("RGB")

    # 1. 기울기 (흰 배경으로 채우고 잘리지 않게 expand=True)
    angle = rng.uniform(-cfg["max_angle"], cfg["max_angle"])
    out = out.rotate(angle, resample=Image.Resampling.BICUBIC, expand=True, fillcolor=(255, 255, 255))

    # 2. 흐림
    if cfg["blur_radius"] > 0:
        out = out.filter(ImageFilter.GaussianBlur(radius=cfg["blur_radius"]))

    # 3. 밝기 불균일
    if cfg["uneven_light"]:
        out = _apply_uneven_lighting(out, rng)

    # 4. 가우시안 잡음
    if cfg["noise_sigma"] > 0:
        out = _apply_gaussian_noise(out, cfg["noise_sigma"], rng)

    # 5. JPEG 압축 손실
    buf = io.BytesIO()
    out.save(buf, format="JPEG", quality=cfg["jpeg_quality"])
    buf.seek(0)
    with Image.open(buf) as jpeg_img:
        return jpeg_img.convert("RGB").copy()


def render_pdf_pages(pdf_path: Path, dpi: int = DEFAULT_DPI) -> list[Image.Image]:
    """PDF 모든 페이지를 지정 dpi의 RGB PIL 이미지 목록으로 그린다."""
    pages: list[Image.Image] = []
    with pymupdf.open(pdf_path) as doc:
        for page in doc:
            pix = page.get_pixmap(dpi=dpi, alpha=False)
            pages.append(Image.frombytes("RGB", (pix.width, pix.height), pix.samples))
    return pages


def generate_scanset(inputs: list[Path], out: Path, level: str, seed: int = DEFAULT_SEED,
                     dpi: int = DEFAULT_DPI) -> dict:
    """입력 폴더들의 PDF를 스캔셋 폴더 하나로 만든다."""
    out.mkdir(parents=True, exist_ok=True)
    merged_manifest: list[dict] = []
    seen_ids: set[str] = set()
    total_pages = 0

    for src_dir in inputs:
        manifest_path = src_dir / "manifest.jsonl"
        rows = [json.loads(line) for line in manifest_path.read_text(encoding="utf-8").splitlines() if line.strip()]
        for row in rows:
            report_id = row["id"]
            if report_id in seen_ids:
                raise ValueError(f"중복 보고서 id: {report_id}")
            seen_ids.add(report_id)

            pdf_path = src_dir / f"{report_id}.pdf"
            if not pdf_path.exists():
                raise FileNotFoundError(f"PDF 없음: {pdf_path}")
            expected_path = src_dir / f"{report_id}.expected.json"
            shutil.copyfile(expected_path, out / f"{report_id}.expected.json")

            pages = render_pdf_pages(pdf_path, dpi=dpi)
            for page_no, page_img in enumerate(pages, start=1):
                rng = random.Random(f"{seed}:{level}:{report_id}:p{page_no}")
                degraded = degrade_image(page_img, level, rng)
                degraded.save(out / f"{report_id}-p{page_no}.png", format="PNG", optimize=False)
                total_pages += 1

            merged_manifest.append({**row, "pages": len(pages)})

    with (out / "manifest.jsonl").open("w", encoding="utf-8") as f:
        for row in merged_manifest:
            f.write(json.dumps(row, ensure_ascii=False) + "\n")

    return {"reports": len(merged_manifest), "pages": total_pages, "level": level, "seed": seed, "out": str(out)}


def main() -> None:
    parser = argparse.ArgumentParser(description="합성 스캔 결과지 이미지 생성기")
    parser.add_argument("--level", choices=sorted(LEVELS), required=True, help="열화 강도 (light | heavy)")
    parser.add_argument("--seed", type=int, default=DEFAULT_SEED, help=f"난수 시드 (기본 {DEFAULT_SEED})")
    parser.add_argument("--dpi", type=int, default=DEFAULT_DPI, help=f"렌더링 DPI (기본 {DEFAULT_DPI})")
    parser.add_argument("--inputs", type=Path, nargs="+", default=DEFAULT_INPUTS,
                        help="입력 데이터 폴더 목록 (기본: heldout-v1, heldout-v2, heldout-v3)")
    parser.add_argument("--out", type=Path, default=None,
                        help="출력 폴더 (기본: ../data/synthetic/extraction/heldout-scan-<level>)")
    args = parser.parse_args()

    out = args.out or (DATA_ROOT / f"heldout-scan-{args.level}")
    summary = generate_scanset(args.inputs, out, args.level, seed=args.seed, dpi=args.dpi)
    print(f"스캔셋 생성 완료 ({summary['level']}, seed={summary['seed']}): "
          f"보고서 {summary['reports']}개, 페이지 {summary['pages']}장 → {out}")


if __name__ == "__main__":
    main()
