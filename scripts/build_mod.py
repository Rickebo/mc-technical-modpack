"""Build and validate one custom mod, without publishing it."""
import hashlib
import json
import subprocess
import zipfile

from jars import verify


def build_module(mod):
    command = mod["build"]
    if not isinstance(command, list) or not command or not all(isinstance(x, str) for x in command):
        raise ValueError("build must be a nonempty argument array")
    command = [part.replace("{version}", mod["release_version"]) for part in command]
    subprocess.run(command, cwd=mod["path"], check=True)
    jars = sorted(mod["path"].glob(mod["artifact"]))
    if len(jars) != 1 or not jars[0].is_file():
        raise ValueError(f"{mod['id']}: artifact must select exactly one runtime jar")
    jar = jars[0]
    data = jar.read_bytes()
    checksum = hashlib.sha512(data).hexdigest()
    verify(data, checksum)
    with zipfile.ZipFile(jar) as archive:
        metadata = json.loads(archive.read("fabric.mod.json"))
    if metadata["version"] != mod["release_version"]:
        raise ValueError(f"{mod['id']}: jar version must match {mod['release_version']}")
    return jar, checksum
