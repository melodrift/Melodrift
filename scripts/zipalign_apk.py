#!/usr/bin/env python3
"""Zipalign an APK: 16 KiB align STORED .so files and 4-byte align other STORED entries."""

import struct
import sys


def parse_eocd(buf: bytes) -> tuple[int, int, int, bytes]:
    idx = buf.rfind(b"PK\x05\x06")
    if idx < 0 or len(buf) - idx < 22:
        raise ValueError("EOCD not found")
    sig, disk, cd_disk, n_disk, n_total, cd_size, cd_offset, cmt_len = struct.unpack_from(
        "<IHHHHIIH", buf, idx
    )
    if disk != 0 or cd_disk != 0 or n_disk != n_total:
        raise ValueError("Multi-disk zip unsupported")
    comment = buf[idx + 22 : idx + 22 + cmt_len]
    return n_total, cd_size, cd_offset, comment


def zipalign_apk(src_path: str, dst_path: str) -> None:
    with open(src_path, "rb") as f:
        buf = f.read()

    n_entries, cd_size, cd_offset, eocd_comment = parse_eocd(buf)
    cd_entries = []
    pos = cd_offset
    for orig_idx in range(n_entries):
        if buf[pos : pos + 4] != b"PK\x01\x02":
            raise ValueError(f"Bad CD signature at {pos}")
        (
            _sig,
            ver_made,
            ver_need,
            flags,
            method,
            mtime,
            mdate,
            crc,
            comp_size,
            uncomp_size,
            fn_len,
            ex_len,
            cmt_len,
            disk_start,
            int_attr,
            ext_attr,
            rel_offset,
        ) = struct.unpack_from("<IHHHHHHIIIHHHHHII", buf, pos)
        if comp_size == 0xFFFFFFFF or uncomp_size == 0xFFFFFFFF or rel_offset == 0xFFFFFFFF:
            raise ValueError("ZIP64 entries not supported")
        p = pos + 46
        filename = buf[p : p + fn_len]
        p += fn_len
        cd_extra = buf[p : p + ex_len]
        p += ex_len
        cd_comment = buf[p : p + cmt_len]
        pos = p + cmt_len
        cd_entries.append(
            {
                "orig_idx": orig_idx,
                "ver_made": ver_made,
                "ver_need": ver_need,
                "flags": flags,
                "method": method,
                "mtime": mtime,
                "mdate": mdate,
                "crc": crc,
                "comp_size": comp_size,
                "uncomp_size": uncomp_size,
                "disk_start": disk_start,
                "int_attr": int_attr,
                "ext_attr": ext_attr,
                "rel_offset": rel_offset,
                "filename": filename,
                "cd_extra": cd_extra,
                "cd_comment": cd_comment,
            }
        )

    # Sort physically by rel_offset to preserve exact physical order while aligning
    physical = sorted(cd_entries, key=lambda e: e["rel_offset"])
    out_chunks = []
    cur_offset = 0

    for entry in physical:
        off = entry["rel_offset"]
        if buf[off : off + 4] != b"PK\x03\x04":
            raise ValueError(f"Bad LFH signature at {off} for {entry['filename']!r}")
        (
            _sig,
            lfh_ver,
            lfh_flags,
            lfh_method,
            lfh_mtime,
            lfh_mdate,
            _lfh_crc,
            _lfh_comp,
            _lfh_uncomp,
            lfh_fn_len,
            lfh_ex_len,
        ) = struct.unpack_from("<IHHHHHIIIHH", buf, off)
        lfh_fn = buf[off + 30 : off + 30 + lfh_fn_len]
        lfh_ex = buf[off + 30 + lfh_fn_len : off + 30 + lfh_fn_len + lfh_ex_len]
        payload_start = off + 30 + lfh_fn_len + lfh_ex_len
        payload = buf[payload_start : payload_start + entry["comp_size"]]

        # Clear data descriptor bit (0x08) and populate exact sizes/CRC directly in LFH
        clean_lfh_flags = lfh_flags & ~0x08
        clean_cd_flags = entry["flags"] & ~0x08
        entry["flags"] = clean_cd_flags

        align = 1
        if entry["method"] == 0:
            name_str = entry["filename"].decode("utf-8", errors="replace")
            align = 16384 if name_str.endswith(".so") else 4

        base_payload_off = cur_offset + 30 + len(lfh_fn) + len(lfh_ex)
        pad = (align - (base_payload_off % align)) % align if align > 1 else 0
        new_lfh_ex = lfh_ex + (b"\x00" * pad)

        entry["new_rel_offset"] = cur_offset
        entry["payload_offset"] = cur_offset + 30 + len(lfh_fn) + len(new_lfh_ex)

        lfh = struct.pack(
            "<IHHHHHIIIHH",
            0x04034B50,
            lfh_ver,
            clean_lfh_flags,
            lfh_method,
            lfh_mtime,
            lfh_mdate,
            entry["crc"],
            entry["comp_size"],
            entry["uncomp_size"],
            len(lfh_fn),
            len(new_lfh_ex),
        )
        out_chunks.append(lfh)
        out_chunks.append(lfh_fn)
        out_chunks.append(new_lfh_ex)
        out_chunks.append(payload)
        cur_offset = entry["payload_offset"] + len(payload)

    new_cd_offset = cur_offset
    cd_chunks = []
    for entry in cd_entries:
        cd_rec = struct.pack(
            "<IHHHHHHIIIHHHHHII",
            0x02014B50,
            entry["ver_made"],
            entry["ver_need"],
            entry["flags"],
            entry["method"],
            entry["mtime"],
            entry["mdate"],
            entry["crc"],
            entry["comp_size"],
            entry["uncomp_size"],
            len(entry["filename"]),
            len(entry["cd_extra"]),
            len(entry["cd_comment"]),
            entry["disk_start"],
            entry["int_attr"],
            entry["ext_attr"],
            entry["new_rel_offset"],
        )
        cd_chunks.append(cd_rec)
        cd_chunks.append(entry["filename"])
        cd_chunks.append(entry["cd_extra"])
        cd_chunks.append(entry["cd_comment"])

    cd_bytes = b"".join(cd_chunks)
    eocd = struct.pack(
        "<IHHHHIIH",
        0x06054B50,
        0,
        0,
        len(cd_entries),
        len(cd_entries),
        len(cd_bytes),
        new_cd_offset,
        len(eocd_comment),
    ) + eocd_comment

    with open(dst_path, "wb") as f:
        for c in out_chunks:
            f.write(c)
        f.write(cd_bytes)
        f.write(eocd)

    # Verify alignment directly from written output file
    verify_alignment(dst_path)


def verify_alignment(apk_path: str) -> None:
    with open(apk_path, "rb") as f:
        buf = f.read()
    n_entries, _cd_size, cd_offset, _cmt = parse_eocd(buf)
    pos = cd_offset
    stored_total = 0
    so_total = 0
    unaligned = []
    for _ in range(n_entries):
        (
            _sig,
            _vm,
            _vn,
            _flags,
            method,
            _mt,
            _md,
            _crc,
            _cs,
            _us,
            fn_len,
            ex_len,
            cmt_len,
            _ds,
            _ia,
            _ea,
            rel_offset,
        ) = struct.unpack_from("<IHHHHHHIIIHHHHHII", buf, pos)
        name = buf[pos + 46 : pos + 46 + fn_len].decode("utf-8", errors="replace")
        pos += 46 + fn_len + ex_len + cmt_len
        if method == 0:
            stored_total += 1
            lfh_fn_len, lfh_ex_len = struct.unpack_from("<HH", buf, rel_offset + 26)
            payload_off = rel_offset + 30 + lfh_fn_len + lfh_ex_len
            req = 16384 if name.endswith(".so") else 4
            if name.endswith(".so"):
                so_total += 1
            if payload_off % req != 0:
                unaligned.append((name, payload_off, req))
    print(
        f"Verified {apk_path}: total={n_entries}, stored={stored_total}, "
        f"so_16k={so_total}, unaligned={len(unaligned)}"
    )
    if unaligned:
        for item in unaligned[:10]:
            print(f"  UNALIGNED: {item}")
        sys.exit(1)


if __name__ == "__main__":
    if len(sys.argv) == 2 and sys.argv[1] == "--verify-only":
        sys.exit(2)
    if sys.argv[1] == "--verify":
        verify_alignment(sys.argv[2])
    else:
        zipalign_apk(sys.argv[1], sys.argv[2])
