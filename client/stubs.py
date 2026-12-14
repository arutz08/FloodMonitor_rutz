"""Erzeugt die Python-Stubs aus der .proto-Datei und importiert sie.

Quelle ist dieselbe Datei wie beim Java-Server. Die Stubs werden beim ersten Start
und nach jeder Änderung des Vertrags automatisch neu erzeugt.
"""
import importlib.resources
import sys
from pathlib import Path

PROTO = Path(__file__).resolve().parent.parent / "src/main/proto/flood_monitor.proto"
OUT = Path(__file__).resolve().parent / "generated"


def _generate() -> None:
    from grpc_tools import protoc

    OUT.mkdir(exist_ok=True)
    well_known = importlib.resources.files("grpc_tools") / "_proto"
    result = protoc.main([
        "protoc", f"-I{PROTO.parent}", f"-I{well_known}",
        f"--python_out={OUT}", f"--grpc_python_out={OUT}", PROTO.name,
    ])
    if result != 0:
        raise RuntimeError("Die Python-Stubs konnten nicht erzeugt werden")


_target = OUT / "flood_monitor_pb2_grpc.py"
if not _target.exists() or _target.stat().st_mtime < PROTO.stat().st_mtime:
    _generate()
sys.path.insert(0, str(OUT))

import flood_monitor_pb2 as pb  # noqa: E402
import flood_monitor_pb2_grpc as pb_grpc  # noqa: E402

__all__ = ["pb", "pb_grpc"]
