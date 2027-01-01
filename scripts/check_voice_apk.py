"""Verify voice release APKs, then optionally export a static tools directory."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import struct
from tempfile import TemporaryDirectory
from zipfile import ZipFile

if __package__:
    from .prepare_voice_models import MODELS
else:
    from prepare_voice_models import MODELS

# ELF class (32/64 bit) and e_machine for each Android ABI.
ABIS = {"armeabi-v7a": (1, 40), "arm64-v8a": (2, 183), "x86": (1, 3), "x86_64": (2, 62)}
REQUIRED = {"libonnxruntime.so", "libsherpa-onnx-jni.so", "libspeexaec.so",
            "libjnidispatch.so", "libvosk.so"}
MAX_BYTES = 256 * 1024 * 1024  # ToolInstaller.maxToolBytes for com.shanoye.voice
DEFAULT = Path(__file__).resolve().parents[1] / "voice/build/outputs/apk/release"


def digest(stream):
    result = hashlib.sha256()
    while block := stream.read(1024 * 1024):
        result.update(block)
    return result.hexdigest()


def check(apk, expected, app_only=False):
    if not 0 < apk.stat().st_size <= MAX_BYTES:
        raise ValueError(f"{apk.name}: invalid size for ToolInstaller")
    with ZipFile(apk) as archive:
        names = archive.namelist()
        actual = {name.split("/")[1] for name in names
                  if name.startswith("lib/") and name.endswith(".so")}
        if actual != set(expected):
            raise ValueError(f"{apk.name}: unexpected ABIs {sorted(actual)}")
        for abi in expected:
            bits, machine = ABIS[abi]
            for library in sorted(REQUIRED):
                name = f"lib/{abi}/{library}"
                if names.count(name) != 1:
                    raise ValueError(f"{apk.name}: missing or duplicate {name}")
                with archive.open(name) as stream:
                    header = stream.read(20)
                if (len(header) != 20 or header[:4] != b"\x7fELF" or
                        header[4:6] != bytes((bits, 1)) or
                        struct.unpack_from("<H", header, 18)[0] != machine):
                    raise ValueError(f"{apk.name}: wrong ELF architecture for {name}")
        bundled = {n for n in names if n.startswith("assets/offline/") and n.endswith(".zip")}
        if bundled != (set() if app_only else {"assets/offline/" + n for n in MODELS}):
            raise ValueError(f"{apk.name}: unexpected bundled models: {bundled}")
        if not any(n.startswith("assets/sherpa_kws/") and n.endswith(".onnx") for n in names):
            raise ValueError(f"{apk.name}: missing wake model")
        if app_only:
            return
        for model, (size, checksum) in MODELS.items():
            name = "assets/offline/" + model
            if names.count(name) != 1 or archive.getinfo(name).file_size != size:
                raise ValueError(f"{apk.name}: missing or invalid {model}")
            with archive.open(name) as stream:
                if digest(stream) != checksum:
                    raise ValueError(f"{apk.name}: wrong checksum for {model}")


def release_set(folder, variant="release"):
    metadata = json.loads((folder / "output-metadata.json").read_text(encoding="utf-8"))
    if metadata["applicationId"] != "com.shanoye.voice" or metadata["variantName"] != variant:
        raise ValueError("Expected a release build of com.shanoye.voice")
    found = {}
    versions = set()
    for item in metadata["elements"]:
        filters = item["filters"]
        if item["type"] == "UNIVERSAL" and not filters:
            abi = "universal"
        elif (len(filters) == 1 and filters[0]["filterType"] == "ABI" and
              filters[0]["value"] in ABIS):
            abi = filters[0]["value"]
        else:
            raise ValueError("Unexpected APK filter")
        name = f"voice-{abi}-{variant}.apk"
        if abi in found or name != item["outputFile"]:
            raise ValueError(f"Incorrect APK metadata for {abi}")
        versions.add((item["versionCode"], item["versionName"]))
        found[abi] = folder / name
    if set(found) != set(ABIS) | {"universal"} or len(versions) != 1:
        raise ValueError("Incomplete package set or inconsistent versions")
    code, version = versions.pop()
    if code < 1 or not re.fullmatch(r"[0-9]+(?:[.][0-9]+)*", version):
        raise ValueError("Invalid release version")
    return code, version, found


def verify_and_export(folder, target=None, updates=None):
    code, version, packages = release_set(folder)
    compact = {}
    if updates:
        update_code, update_version, compact = release_set(updates, "appOnly")
        if (code, version) != (update_code, update_version):
            raise ValueError("Update package version differs from full voice package")
    if target is not None:
        if target.exists():
            raise FileExistsError(f"Choose a new output directory: {target}")
        target.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=target.parent if target else None) as work:
        stage = Path(work) / "tools"
        stage.mkdir()
        entries = {}
        for abi, apk in packages.items():
            name = f"Shanye-Voice-{version}-{abi}.apk"
            source = Path(shutil.copyfile(apk, stage / name)) if target else apk
            check(source, ABIS if abi == "universal" else [abi])
            size = source.stat().st_size
            print(f"{abi:12} {size / 2**20:7.2f} MiB")
            if target:
                with source.open("rb") as handle:
                    entries[abi] = dict(url=name, size=size, sha256=digest(handle))
        for abi, apk in compact.items():
            name = f"Shanye-Voice-update-{version}-{abi}.apk"
            source = Path(shutil.copyfile(apk, stage / name)) if target else apk
            check(source, ABIS if abi == "universal" else [abi], app_only=True)
            size = source.stat().st_size
            if size >= packages[abi].stat().st_size:
                raise ValueError("Update isn't smaller than the full installer")
            print(f"{abi:12} {size / 2**20:7.2f} MiB (app only)")
            if target:
                with source.open("rb") as handle:
                    entries[abi]["appOnly"] = dict(url=name, size=size, sha256=digest(handle))
        if target:
            # Old launchers only read the top level. New launchers select one complete APK.
            default = entries.pop("universal")
            manifest = dict(id="voice", name="山野语音", versionCode=code, versionName=version,
                            **default, variants=entries)
            (stage / "voice.json").write_text(
                json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            (stage / "SHA256SUMS.txt").write_text(
                "".join(f"{entry['sha256']}  {entry['url']}\n" for item in [default, *entries.values()]
                        for entry in ([item, item["appOnly"]] if "appOnly" in item else [item])),
                encoding="utf-8")
            stage.rename(target)
            print(f"Exported {target}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, default=DEFAULT, help="AGP release output directory")
    parser.add_argument("--export", type=Path, help="New directory for APKs, checksums and voice.json")
    parser.add_argument("--updates", type=Path, help="Optional appOnly APK directory")
    args = parser.parse_args()
    verify_and_export(args.input, args.export, args.updates)
