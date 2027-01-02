"""Stage pre-signed recovery APKs for the launcher release.

Rebuild each earlier desktop from its own source with its original versionName,
the upcoming versionCode and the same signing key. Never bundle another restore
directory in those builds. The reference APK is the previous signed release.
Use the printed Gradle property when assembling the new release.
"""
import argparse
import hashlib
import re
import shutil
import subprocess
import tempfile
import zipfile
from pathlib import Path


def require(ok, message):
    if not ok:
        raise ValueError(message)


def read_apk(apk, tools, java):
    aapt = tools / ("aapt.exe" if (tools / "aapt.exe").is_file() else "aapt")
    line = subprocess.check_output([aapt, "dump", "badging", apk],
                                   stderr=subprocess.PIPE).splitlines()[0].decode()
    match = re.search(r"name='com\.example\.carlauncher' versionCode='(\d+)' versionName='(\d+\.\d+\.\d+)'", line)
    require(match, "Expected a signed launcher APK")
    certs = subprocess.check_output([java, "-jar", tools / "lib/apksigner.jar", "verify",
                                     "--print-certs", apk]).decode("utf-8", "replace")
    digests = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})", certs)
    require(len(digests) == 1, "Expected one verified signing certificate")
    return int(match[1]), match[2], digests[0].lower()


def version(name):
    require(re.fullmatch(r"\d{1,5}\.\d{1,5}\.\d{1,5}", name), "Invalid version")
    return tuple(map(int, name.split(".")))


def stage(args):
    reference, _, expected = read_apk(args.reference, args.tools, args.java)
    require(reference < args.code, "The new code must be greater than the reference")
    require(len(args.packages) <= 12, "Too many rollback versions")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    require(not args.output.exists(), "Use a new output directory to avoid stale artifacts")
    with tempfile.TemporaryDirectory(dir=args.output.parent) as tmp:
        directory = Path(tmp) / "desktop-restore"
        directory.mkdir()
        lines = []
        for i, source in enumerate(args.packages):
            require(0 < source.stat().st_size <= 128 << 20, "Invalid APK size")
            staged = directory / f"candidate-{i}.apk"
            shutil.copyfile(source, staged)
            code, name, signer = read_apk(staged, args.tools, args.java)
            require(code == args.code and signer == expected, "Wrong build code or signing certificate")
            require(version(name) < version(args.version), "Not an older version")
            with zipfile.ZipFile(staged) as apk:
                require(not any(p.startswith("assets/desktop-restore/") for p in apk.namelist()),
                        "Rebuild the old version without bundled rollback assets")
            dest = directory / f"{name}.apk"
            require(not dest.exists(), "Duplicate version")
            staged.rename(dest)
            digest = hashlib.sha256(dest.read_bytes()).hexdigest()
            lines.append(f"{name} {dest.stat().st_size} {digest}\n")
        (directory / "index.txt").write_bytes("".join(lines).encode("ascii"))
        args.output.mkdir()
        directory.rename(args.output / directory.name)
    print(f"-PdesktopRestoreAssets={args.output.resolve().as_posix()}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tools", required=True, type=Path, help="Android SDK build-tools directory")
    parser.add_argument("--java", default="java")
    parser.add_argument("--reference", required=True, type=Path)
    parser.add_argument("--version", required=True)
    parser.add_argument("--code", required=True, type=int)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("packages", type=Path, nargs="+")
    stage(parser.parse_args())
