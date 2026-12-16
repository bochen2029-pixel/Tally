"""Fetch Tally's pinned Android libraries and English wake-word model."""

import argparse
import hashlib
import io
from pathlib import Path
import tarfile
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parents[1]
KWS = ROOT / "app/src/main/assets/kws"
SHERPA = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
PACKAGE = "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01"
ARCHIVE_SHA = "f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a"
LIBS = {
    "app/libs/sherpa.aar": (
        f"{SHERPA}/v1.12.36/sherpa-onnx-static-link-onnxruntime-1.12.36.aar",
        "4c55c99a8333862142675f24b2ce7f105d95df5c65fe9c4f6f299abe0114f4af",
    ),
    "app/libs/jump3r-1.0.5.jar": (
        "https://repo.maven.apache.org/maven2/de/sciss/jump3r/1.0.5/jump3r-1.0.5.jar",
        "89a5894eee514f9e86a61f01d59b2665af6eddcc25b01accc86514bae16f0054",
    ),
}
MODEL = {
    "decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx": "e40ff43297abe815e8898494c17e71bba2152d9d40fa3eb803f75d0f7533329a",
    "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx": "1e721676515bcd42a186979733981213c66c80db680e1cc582dfedf3be76e678",
    "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx": "eae9da0c7e1e6c6a3f4cc42d167899c388f6c6701b94cb96320e4f55df79624c",
    "tokens.txt": "fd2ded4050a55d2b1578870ba8697d02371980217806b7558bd0a5cc60f3ba53",
}


def verify(data, expected, name):
    if hashlib.sha256(data).hexdigest() != expected:
        raise SystemExit(f"SHA-256 mismatch for {name}. Check the file before retrying.")


def exists(path, digest, offline):
    if path != path.resolve() or not path.is_relative_to(ROOT):
        raise SystemExit(f"Unexpected link or path at {path}.")
    if path.is_file():
        verify(path.read_bytes(), digest, path.name)
        return True
    if offline:
        raise SystemExit(f"Missing {path.relative_to(ROOT)}. Run the script without --check.")
    return False


def fetch(url, digest):
    print("Fetching", url.rsplit("/", 1)[1], flush=True)
    with urlopen(url, timeout=120) as stream:
        if not stream.geturl().startswith("https://"):
            raise SystemExit("Expected an HTTPS download.")
        data = stream.read(64 * 1024 * 1024)
    verify(data, digest, url)
    return data


def write(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("xb") as stream:
        stream.write(data)


def prepare(offline):
    for name, (url, digest) in LIBS.items():
        if not exists(ROOT / name, digest, offline):
            write(ROOT / name, fetch(url, digest))

    missing = [name for name, digest in MODEL.items() if not exists(KWS / name, digest, offline)]
    if missing:
        archive = fetch(f"{SHERPA}/kws-models/{PACKAGE}.tar.bz2", ARCHIVE_SHA)
        # Read just four allowlisted files from the verified archive.
        with tarfile.open(fileobj=io.BytesIO(archive), mode="r:bz2") as tar:
            for name in missing:
                entry = tar.getmember(f"{PACKAGE}/{name}")
                if not entry.isfile():
                    raise SystemExit(f"Expected a regular file for {name}.")
                with tar.extractfile(entry) as stream:
                    data = stream.read()
                verify(data, MODEL[name], name)
                write(KWS / name, data)
    print("Verified two libraries and four keyword model files.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Check local files only, without downloads.")
    prepare(parser.parse_args().check)
