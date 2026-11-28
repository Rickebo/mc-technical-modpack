"""Jar validation shared by custom builds and third-party downloads."""
import hashlib
import io
from pathlib import Path
import zipfile


def safe_filename(name):
    if not name or Path(name).name != name or "\\" in name or not name.endswith(".jar"):
        raise ValueError(f"Invalid jar filename: {name}")
    return name


def verify(data, expected):
    if hashlib.sha512(data).hexdigest() != expected:
        raise ValueError("SHA-512 mismatch")
    with zipfile.ZipFile(io.BytesIO(data)) as jar:
        if jar.testzip() is not None or "fabric.mod.json" not in jar.namelist():
            raise ValueError("Invalid Fabric jar")
    return data
