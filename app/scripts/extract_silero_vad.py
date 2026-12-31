#!/usr/bin/env python3
"""
Extracts the 16 kHz float32 weights verbatim from the official MIT-licensed
Silero VAD v6.3 ONNX model (`snakers4/silero-vad`) into a compact binary
asset for Chimahon's zero-dependency Kotlin SileroVad scorer.

Upstream source:
  https://github.com/snakers4/silero-vad/blob/master/src/silero_vad/data/silero_vad.onnx
Upstream license: MIT License (Copyright (c) 2020-present Silero Team)

Usage:
  python3 app/scripts/extract_silero_vad.py <path/to/silero_vad.onnx> [output.bin]
  python3 app/scripts/extract_silero_vad.py --verify <path/to/silero_vad.onnx> [output.bin]
"""

import hashlib
import pathlib
import struct
import sys

EXPECTED_ONNX_SHA256 = (
    "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"
)
MAGIC = b"SVAD"
FORMAT_VERSION = 1

# Exact 16 kHz tensor order expected by SileroVad.kt (14 tensors; STFT basis is
# omitted because it equals the exact periodic Hann-windowed 256-point FFT).
TENSOR_SPEC = [
    ("16k/encoder.0.reparam_conv.weight", 128 * 129 * 3),
    ("16k/encoder.0.reparam_conv.bias", 128),
    ("16k/encoder.1.reparam_conv.weight", 64 * 128 * 3),
    ("16k/encoder.1.reparam_conv.bias", 64),
    ("16k/encoder.2.reparam_conv.weight", 64 * 64 * 3),
    ("16k/encoder.2.reparam_conv.bias", 64),
    ("16k/encoder.3.reparam_conv.weight", 128 * 64 * 3),
    ("16k/encoder.3.reparam_conv.bias", 128),
    ("16k/decoder.rnn.weight_ih", 512 * 128),
    ("16k/decoder.rnn.weight_hh", 512 * 128),
    ("16k/decoder.rnn.bias_ih", 512),
    ("16k/decoder.rnn.bias_hh", 512),
    ("16k/decoder.decoder.2.weight", 128),
    ("16k/decoder.decoder.2.bias", 1),
]


def read_varint(buf: memoryview, pos: int) -> tuple[int, int]:
    result = 0
    shift = 0
    while True:
        byte = buf[pos]
        pos += 1
        result |= (byte & 0x7F) << shift
        if not (byte & 0x80):
            return result, pos
        shift += 7


def parse_fields(buf: memoryview) -> list[tuple[int, int, object]]:
    fields = []
    pos = 0
    end = len(buf)
    while pos < end:
        tag, pos = read_varint(buf, pos)
        fn = tag >> 3
        wt = tag & 7
        if wt == 0:
            val, pos = read_varint(buf, pos)
            fields.append((fn, wt, val))
        elif wt == 1:
            fields.append((fn, wt, buf[pos : pos + 8]))
            pos += 8
        elif wt == 2:
            length, pos = read_varint(buf, pos)
            fields.append((fn, wt, buf[pos : pos + length]))
            pos += length
        elif wt == 5:
            fields.append((fn, wt, buf[pos : pos + 4]))
            pos += 4
        else:
            raise ValueError(f"Unsupported protobuf wire type {wt}")
    return fields


def collect_initializers(graph_buf: memoryview, out: dict[str, bytes]) -> None:
    for fn, _, val in parse_fields(graph_buf):
        if fn == 5:
            name = ""
            raw = None
            for tfn, _, tv in parse_fields(val):
                if tfn == 8:
                    name = bytes(tv).decode("utf-8")
                elif tfn == 9:
                    raw = bytes(tv)
            if name and raw is not None:
                out[name] = raw
        elif fn == 1:
            for nfn, _, nv in parse_fields(val):
                if nfn == 5:
                    for afn, _, av in parse_fields(nv):
                        if afn == 6:
                            collect_initializers(av, out)


def build_binary(onnx_bytes: bytes) -> bytes:
    sha = hashlib.sha256(onnx_bytes).hexdigest()
    if sha != EXPECTED_ONNX_SHA256:
        raise SystemExit(
            f"Unexpected silero_vad.onnx SHA-256: {sha} (expected {EXPECTED_ONNX_SHA256})"
        )

    root_graph = None
    for fn, _, val in parse_fields(memoryview(onnx_bytes)):
        if fn == 7:
            root_graph = val
    if root_graph is None:
        raise SystemExit("ONNX root graph not found")

    tensors: dict[str, bytes] = {}
    collect_initializers(root_graph, tensors)

    chunks = [MAGIC, struct.pack("<I", FORMAT_VERSION)]
    for name, expected_count in TENSOR_SPEC:
        raw = tensors.get(name)
        if raw is None:
            raise SystemExit(f"Missing tensor {name}")
        if len(raw) != expected_count * 4:
            raise SystemExit(
                f"Tensor {name} byte length {len(raw)} != {expected_count * 4}"
            )
        chunks.append(raw)
    return b"".join(chunks)


def main(argv: list[str]) -> int:
    verify_only = len(argv) >= 1 and argv[0] == "--verify"
    positional = argv[1:] if verify_only else argv
    if not positional:
        print(
            "Usage: python3 app/scripts/extract_silero_vad.py [--verify] <silero_vad.onnx> [output.bin]",
            file=sys.stderr,
        )
        return 1

    input_path = pathlib.Path(positional[0])
    output_path = (
        pathlib.Path(positional[1])
        if len(positional) > 1
        else pathlib.Path("app/src/main/assets/vad/silero_vad_16k.bin")
    )

    binary = build_binary(input_path.read_bytes())
    out_sha = hashlib.sha256(binary).hexdigest()

    if verify_only:
        existing = output_path.read_bytes()
        if binary != existing:
            print(
                f"Mismatch: {output_path} does not match extracted weights",
                file=sys.stderr,
            )
            return 1
        print(f"Verified {output_path} ({len(binary)} bytes, sha256={out_sha})")
    else:
        output_path.parent.mkdir(parents=True, exist_ok=True)
        output_path.write_bytes(binary)
        print(f"Wrote {output_path} ({len(binary)} bytes, sha256={out_sha})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
