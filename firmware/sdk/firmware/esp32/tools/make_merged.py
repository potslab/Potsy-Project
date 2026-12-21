#!/usr/bin/env python3
"""Build a merged flash image for a Potsy board and refresh SHA256SUMS.firmware.

Merged = bootloader@0x0 + partition table@0x8000 + app@0x20000, i.e. the whole
flash layout from address 0 (docs/08_ESP32_S3_BLE_SPEC.md §1, §7):

    cd firmware/sdk/firmware/esp32
    pio run -e xiaozhi-cube-154
    python3 tools/make_merged.py xiaozhi-cube-154
    python3 tools/make_merged.py zhengchen-154

Outputs go to <repo>/release/firmware/potsy-<env>-merged.bin and get one
line in <repo>/release/firmware/SHA256SUMS.firmware (other lines kept).

The zhengchen-154 board has a CH340 UART and no auto-reset: the owner holds
BOOT + taps RST, and esptool is called with --before no_reset (see the README).
"""
import argparse
import hashlib
import os
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[5]      # repo root
HERE = Path(__file__).resolve().parent          # firmware/sdk/firmware/esp32/tools
BUILD_ROOT = HERE.parent / ".pio" / "build"
DEFAULT_OUT = ROOT / "release" / "firmware"

FLASH_MODE = "dio"
FLASH_FREQ = "80m"
FLASH_SIZE = "16MB"
OFFSETS = (
    ("0x0", "bootloader.bin"),
    ("0x8000", "partitions.bin"),
    ("0x20000", "firmware.bin"),
)


def find_esptool():
    """esptool from PATH (prefer the non-deprecated binary), then PlatformIO's."""
    for name in ("esptool", "esptool.py"):
        exe = shutil.which(name)
        if exe:
            return [exe]
    candidates = [
        Path.home() / ".platformio" / "packages" / "tool-esptoolpy" / "esptool.py",
        Path.home() / ".platformio" / "tools" / "tool-esptoolpy" / "esptool.py",
    ]
    for path in candidates:
        if path.is_file():
            return [sys.executable, str(path)]
    raise SystemExit("esptool not found: install it (pip install esptool) or PlatformIO")


def esptool_dash_style(esptool):
    """esptool 5 renamed the commands/options to dashes; older ones use underscores."""
    try:
        out = subprocess.run(esptool + ["version"], capture_output=True, text=True, timeout=20).stdout
    except (OSError, subprocess.SubprocessError):
        return False
    for token in out.split():
        if token[:1].isdigit():
            parts = token.split(".")
            try:
                return int(parts[0]) >= 5
            except ValueError:
                return False
    return False


def merge(env: str, build_dir: Path, out_dir: Path) -> Path:
    missing = [name for _, name in OFFSETS if not (build_dir / name).is_file()]
    if missing:
        raise SystemExit(
            f"missing {', '.join(missing)} in {build_dir}; run `pio run -e {env}` first"
        )
    out_dir.mkdir(parents=True, exist_ok=True)
    out = out_dir / f"potsy-{env}-merged.bin"
    esptool = find_esptool()
    sep = "-" if esptool_dash_style(esptool) else "_"
    cmd = esptool + [
        "--chip", "esp32s3",
        f"merge{sep}bin",
        "-o", str(out),
        f"--flash{sep}mode", FLASH_MODE,
        f"--flash{sep}freq", FLASH_FREQ,
        f"--flash{sep}size", FLASH_SIZE,
    ]
    for offset, name in OFFSETS:
        cmd += [offset, str(build_dir / name)]
    print("+", " ".join(cmd))
    subprocess.run(cmd, check=True)
    return out


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def update_sums(out_dir: Path) -> Path:
    """Rewrite SHA256SUMS.firmware with one line per potsy-*-merged.bin."""
    sums = out_dir / "SHA256SUMS.firmware"
    lines = []
    for path in sorted(out_dir.glob("potsy-*-merged.bin")):
        lines.append(f"{sha256(path)}  {path.name}\n")
    sums.write_text("".join(lines), encoding="utf-8")
    return sums


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("env", help="PlatformIO environment (xiaozhi-cube-154, zhengchen-154)")
    ap.add_argument("--build-dir", type=Path, default=None)
    ap.add_argument("--out-dir", type=Path, default=DEFAULT_OUT)
    args = ap.parse_args()

    build_dir = args.build_dir or (BUILD_ROOT / args.env)
    out = merge(args.env, build_dir, args.out_dir)
    sums = update_sums(args.out_dir)
    size = out.stat().st_size
    print(f"merged: {out}  ({size} bytes, {size / (1024 * 1024):.2f} MiB)")
    print(f"sha256: {sha256(out)}")
    print(f"sums:   {sums}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
