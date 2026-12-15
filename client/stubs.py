"""Generates the Python stubs from the .proto file and imports them.

The source is the same file the Java server uses. The stubs are generated automatically
on the first start and after every change of the contract.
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

# These imports only work after the generated folder has been added to sys.path
import flood_monitor_pb2 as pb
import flood_monitor_pb2_grpc as pb_grpc

__all__ = ["pb", "pb_grpc"]
