"""Prepare the pinned Sherpa model from a standalone ZIP or full Shanye Voice APK."""
import argparse
import contextlib
import hashlib
import os
from pathlib import Path
import tempfile
from zipfile import ZipFile

MODELS = {
    "sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30.zip": (
        128003197, "fe837386269150926091bbc684d4c3787bb6ece14aafb435a06f633cbe63fb92"
    ),
}
ASSETS = Path(__file__).resolve().parents[1] / "voice/src/main/assets/offline"


def prepare(apk, output=ASSETS):
    output.mkdir(parents=True, exist_ok=True)
    standalone = apk.suffix.lower() == ".zip"
    source_file = contextlib.nullcontext() if standalone else ZipFile(apk)
    with source_file as archive, tempfile.TemporaryDirectory(dir=output) as temp:
        for name, (size, checksum) in MODELS.items():
            member = "assets/offline/" + name
            if standalone:
                if apk.stat().st_size != size:
                    raise ValueError(f"Wrong size: {name}")
            elif archive.namelist().count(member) != 1 or archive.getinfo(member).file_size != size:
                raise ValueError(f"Missing, duplicate or wrong size: {name}")
            digest = hashlib.sha256()
            stream = apk.open("rb") if standalone else archive.open(member)
            with stream as source, (Path(temp) / name).open("wb") as target:
                while block := source.read(128 * 1024):
                    digest.update(block)
                    target.write(block)
            if digest.hexdigest() != checksum:
                raise ValueError(f"Bad checksum: {name}")
        for name in MODELS:
            os.replace(Path(temp) / name, output / name)
            print("Verified", name)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    prepare(parser.parse_args().source)
