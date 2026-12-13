import argparse
import subprocess
import tarfile
import zipfile

from common import CACHE, ROOT, read, sha256


def valid(path, file):
    return path.is_file() and path.stat().st_size == file["size"] and sha256(path) == file["sha256"]


def fetch(file):
    dest = CACHE / file["path"]
    if valid(dest, file):
        return dest
    dest.parent.mkdir(parents=True, exist_ok=True)
    partial = dest.with_name(dest.name + ".part")
    if partial.exists() and partial.stat().st_size >= file["size"]:
        if valid(partial, file):
            partial.replace(dest)
            return dest
        partial.unlink()
    command = ["curl.exe", "--fail", "--location", "--retry", "3", "--connect-timeout", "25",
               "--silent", "--show-error", "--continue-at", "-", "--output", str(partial),
               file["url"]]
    subprocess.run(command, check=True)
    if not valid(partial, file):
        raise ValueError(f"SHA-256 or size mismatch: {partial}")
    partial.replace(dest)
    return dest


def install(verify_only):
    manifest = read(ROOT / "models.json")
    for file in manifest["files"]:
        path = CACHE / file["path"]
        if verify_only:
            if not valid(path, file):
                raise ValueError(f"Missing or invalid: {path}")
        else:
            path = fetch(file)
            if path.suffix == ".zip":
                with zipfile.ZipFile(path) as archive:
                    archive.extractall(CACHE / ("llama-" + manifest["llamaCpp"]))
            elif path.name.endswith(".tar.bz2"):
                with tarfile.open(path) as archive:
                    archive.extractall(CACHE, filter="data")
        print(f"{file['path']}  {file['size']} bytes  {file['sha256']}", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--verify-only", action="store_true")
    install(parser.parse_args().verify_only)
