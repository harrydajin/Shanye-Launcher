"""Extract only the two pinned, redistributable model ZIPs from a Shanye Voice release."""
import argparse
import hashlib
import os
from pathlib import Path
import tempfile
from zipfile import ZipFile

MODELS = {
    "sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30.zip": (
        128003197, "fe837386269150926091bbc684d4c3787bb6ece14aafb435a06f633cbe63fb92"
    ),
    "vosk-model-small-cn-0.22.zip": (
        44294157, "f652529f6c6e75d342b8cd5ed9410071bc160233feb9f0260c04adefc19b5b2d"
    ),
}
ASSETS = Path(__file__).resolve().parents[1] / "voice/src/main/assets/offline"


def prepare(apk, output=ASSETS):
    output.mkdir(parents=True, exist_ok=True)
    with ZipFile(apk) as archive, tempfile.TemporaryDirectory(dir=output) as temp:
        for name, (size, checksum) in MODELS.items():
            member = "assets/offline/" + name
            if archive.namelist().count(member) != 1 or archive.getinfo(member).file_size != size:
                raise ValueError(f"Missing, duplicate or wrong size: {name}")
            digest = hashlib.sha256()
            with archive.open(member) as source, (Path(temp) / name).open("wb") as target:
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
    parser.add_argument("apk", type=Path)
    prepare(parser.parse_args().apk)
