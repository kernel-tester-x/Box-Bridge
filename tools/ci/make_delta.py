#!/usr/bin/env python3
"""
Box Bridge Smart Delta Patch generator (BBDELTA1 format).
Produces a zlib-compressed binary patch that reconstructs the bit-for-bit identical
signed target APK from the installed base APK (preserving APK v2/v3 signatures).

Stream layout (inside zlib stream):
  Magic:  8 bytes  "BBDELTA1"
  Ops:    repeated until 0x00 (END):
    0x01  COPY   uint64_be(old_offset) + uint32_be(length)
    0x02  INSERT uint32_be(length)     + <length raw bytes>
    0x00  END
"""
import hashlib
import os
import struct
import sys
import zlib

MAGIC = b"BBDELTA1"
OP_END = 0
OP_COPY = 1
OP_INSERT = 2
BLOCK = 4096
MAX_CHUNK = 16 * 1024 * 1024  # 16 MB per op


def sha256_file(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while True:
            b = f.read(1024 * 1024)
            if not b:
                break
            h.update(b)
    return h.hexdigest()


def make_patch(old_path: str, new_path: str, out_path: str) -> None:
    with open(old_path, "rb") as f:
        old = f.read()
    with open(new_path, "rb") as f:
        new = f.read()

    old_len = len(old)
    new_len = len(new)

    index = {}
    for off in range(0, old_len - BLOCK + 1, BLOCK):
        key = old[off : off + BLOCK]
        if key not in index:
            index[key] = off

    comp = zlib.compressobj(level=6)
    with open(out_path, "wb") as out:
        def emit(data: bytes) -> None:
            c = comp.compress(data)
            if c:
                out.write(c)

        emit(MAGIC)

        lit_start = 0
        pos = 0

        def flush_lit(end_pos: int) -> None:
            nonlocal lit_start
            cur = lit_start
            while cur < end_pos:
                n = min(end_pos - cur, MAX_CHUNK)
                emit(struct.pack(">BI", OP_INSERT, n))
                emit(new[cur : cur + n])
                cur += n
            lit_start = end_pos

        while pos <= new_len - BLOCK:
            hit = index.get(new[pos : pos + BLOCK])
            if hit is not None:
                back = 0
                max_back = min(pos - lit_start, hit)
                while back < max_back and new[pos - back - 1] == old[hit - back - 1]:
                    back += 1
                match_new = pos - back
                match_old = hit - back

                if match_new > lit_start:
                    flush_lit(match_new)

                mlen = BLOCK + back
                while match_new + mlen + 65536 <= new_len and match_old + mlen + 65536 <= old_len:
                    if new[match_new + mlen : match_new + mlen + 65536] == old[match_old + mlen : match_old + mlen + 65536]:
                        mlen += 65536
                    else:
                        break
                while match_new + mlen + 1024 <= new_len and match_old + mlen + 1024 <= old_len:
                    if new[match_new + mlen : match_new + mlen + 1024] == old[match_old + mlen : match_old + mlen + 1024]:
                        mlen += 1024
                    else:
                        break
                while match_new + mlen < new_len and match_old + mlen < old_len and new[match_new + mlen] == old[match_old + mlen]:
                    mlen += 1

                c_off = match_old
                rem = mlen
                while rem > 0:
                    n = min(rem, MAX_CHUNK)
                    emit(struct.pack(">BQI", OP_COPY, c_off, n))
                    c_off += n
                    rem -= n

                pos = match_new + mlen
                lit_start = pos
            else:
                pos += 512

        if lit_start < new_len:
            flush_lit(new_len)

        emit(struct.pack(">B", OP_END))
        out.write(comp.flush())


def apply_patch(old_path: str, patch_path: str, out_path: str) -> None:
    with open(patch_path, "rb") as pf:
        raw = zlib.decompress(pf.read())
    assert raw[:8] == MAGIC, "Invalid BBDELTA1 magic"
    idx = 8
    with open(old_path, "rb") as old_f, open(out_path, "wb") as out_f:
        while idx < len(raw):
            op = raw[idx]
            idx += 1
            if op == OP_END:
                break
            elif op == OP_COPY:
                old_off, length = struct.unpack_from(">QI", raw, idx)
                idx += 12
                old_f.seek(old_off)
                rem = length
                while rem > 0:
                    chunk = old_f.read(min(rem, 262144))
                    if not chunk:
                        raise EOFError("Unexpected EOF in base APK")
                    out_f.write(chunk)
                    rem -= len(chunk)
            elif op == OP_INSERT:
                (length,) = struct.unpack_from(">I", raw, idx)
                idx += 4
                out_f.write(raw[idx : idx + length])
                idx += length
            else:
                raise ValueError(f"Unknown opcode {op}")


if __name__ == "__main__":
    if len(sys.argv) == 4:
        old_p, new_p, out_p = sys.argv[1], sys.argv[2], sys.argv[3]
        make_patch(old_p, new_p, out_p)
        print(
            f"Patch created: {out_p} ({os.path.getsize(out_p):,} bytes vs new {os.path.getsize(new_p):,} bytes)"
        )
    elif len(sys.argv) == 5 and sys.argv[1] == "--verify":
        old_p, new_p, patch_p = sys.argv[2], sys.argv[3], sys.argv[4]
        make_patch(old_p, new_p, patch_p)
        rebuilt = patch_p + ".rebuilt"
        apply_patch(old_p, patch_p, rebuilt)
        assert sha256_file(new_p) == sha256_file(rebuilt), "SHA-256 mismatch!"
        os.remove(rebuilt)
        print(
            f"Verified bit-for-bit match! patch={os.path.getsize(patch_p):,}B new={os.path.getsize(new_p):,}B"
        )
    else:
        print("Usage: make_delta.py <old.apk> <new.apk> <out.bbd>")
        sys.exit(1)
