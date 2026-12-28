"""Check the offline Mesh View bundle inside a built Android APK."""

import hashlib
import sys
import zipfile

# The generated loader's byte offsets, shader archive and WASM exports must match.
# Update these together when upgrading magicpose-rebuild (currently 0bba0cf).
ENGINE = {
    "index.data": "a84bf007b406a22b2e617720e1949b2cee4014503abafe4c9427f2e434da3db6",
    "index.wasm": "c87f7e3f7bb7b66eb1521bc88df9e3d988a6726c71e8b7ee505be5b1f965f873",
    "index.js": "51fa6aba5518bf0eaa5f4202cbb982512dbd6d0d21016ecd72897b690ce07e37",
}


def check(apk):
    with zipfile.ZipFile(apk) as bundle:
        for name in (*ENGINE, "viewer.html", "initWasmFunctions.js", "mesh_gestures.js", "mesh_loader_worker.js"):
            path = "assets/renderer/" + name
            if path not in bundle.namelist() or not bundle.getinfo(path).file_size:
                raise SystemExit(f"{apk} is missing {path}")
            if name in ENGINE:
                with bundle.open(path) as asset:
                    digest = hashlib.file_digest(asset, "sha256").hexdigest()
                if digest != ENGINE[name]:
                    raise SystemExit(f"{path} does not match the pinned Mesh View engine")
    print(f"Verified the Mesh View bundle in {apk}")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        raise SystemExit("Pass at least one APK path to check")
    for filename in sys.argv[1:]:
        check(filename)
