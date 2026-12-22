"""synth/scan.py 단위 테스트.  실행: .venv/bin/python -m unittest discover -s synth -t ."""
from __future__ import annotations

import hashlib
import json
import random
import tempfile
import unittest
from pathlib import Path

import pymupdf
from PIL import Image, ImageDraw

from synth.scan import degrade_image, generate_scanset


def _make_sample_image() -> Image.Image:
    img = Image.new("RGB", (400, 300), (255, 255, 255))
    draw = ImageDraw.Draw(img)
    draw.rectangle((40, 40, 360, 260), outline=(0, 0, 0), width=2)
    draw.text((80, 120), "FASTING GLUCOSE 112 mg/dL", fill=(0, 0, 0))
    return img


def _make_sample_pdf(path: Path, pages: int = 2) -> None:
    doc = pymupdf.open()
    for i in range(1, pages + 1):
        page = doc.new_page(width=595, height=842)
        page.insert_text((72, 100), f"Sample checkup report page {i}: FBS 112 mg/dL")
    doc.save(path)
    doc.close()


class ScanDegradeTest(unittest.TestCase):

    def test_same_seed_produces_identical_image(self):
        base = _make_sample_image()
        for level in ("light", "heavy"):
            a = degrade_image(base, level, random.Random(f"seed-1:{level}"))
            b = degrade_image(base, level, random.Random(f"seed-1:{level}"))
            self.assertEqual(a.tobytes(), b.tobytes(), f"{level}에서 같은 시드의 출력이 다름")
            self.assertEqual(a.size, b.size)

    def test_different_seed_produces_different_image(self):
        base = _make_sample_image()
        for level in ("light", "heavy"):
            a = degrade_image(base, level, random.Random(f"seed-1:{level}"))
            b = degrade_image(base, level, random.Random(f"seed-2:{level}"))
            self.assertNotEqual((a.size, a.tobytes()), (b.size, b.tobytes()))

    def test_generate_scanset_reproducible_and_merges_manifests(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src1, src2 = root / "s1", root / "s2"
            src1.mkdir()
            src2.mkdir()
            for src, rid in ((src1, "lab-001"), (src2, "guide-001")):
                _make_sample_pdf(src / f"{rid}.pdf", pages=2 if rid == "guide-001" else 1)
                (src / f"{rid}.expected.json").write_text(json.dumps({"items": []}), encoding="utf-8")
                (src / "manifest.jsonl").write_text(json.dumps({"id": rid, "pii": {"NAME": ["홍*동"]}}) + "\n",
                                                    encoding="utf-8")

            out1, out2 = root / "out1", root / "out2"
            s1 = generate_scanset([src1, src2], out1, level="heavy", seed=42)
            s2 = generate_scanset([src1, src2], out2, level="heavy", seed=42)

            self.assertEqual(s1["reports"], 2)
            self.assertEqual(s1["pages"], 3)
            self.assertEqual(s2["pages"], 3)

            expected_files = {"lab-001-p1.png", "guide-001-p1.png", "guide-001-p2.png",
                              "lab-001.expected.json", "guide-001.expected.json", "manifest.jsonl"}
            self.assertEqual({p.name for p in out1.iterdir()}, expected_files)
            for name in expected_files:
                h1 = hashlib.sha256((out1 / name).read_bytes()).hexdigest()
                h2 = hashlib.sha256((out2 / name).read_bytes()).hexdigest()
                self.assertEqual(h1, h2, f"{name} 해시가 시드 고정인데 다름")

            rows = [json.loads(line) for line in (out1 / "manifest.jsonl").read_text(encoding="utf-8").splitlines()]
            self.assertEqual([(r["id"], r["pages"]) for r in rows], [("lab-001", 1), ("guide-001", 2)])


if __name__ == "__main__":
    unittest.main()
