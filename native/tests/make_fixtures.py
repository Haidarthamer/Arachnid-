#!/usr/bin/env python3
"""Generates deterministic ZIP fixtures for the native archive tests.

Fixtures are produced at test time rather than committed, so the repository
carries no binary blobs. Run via scripts/build_host_tests.sh.
"""
import os
import sys
import zipfile


def write_zip(path, entries, compression):
    with zipfile.ZipFile(path, "w", compression=compression) as archive:
        for name, data in entries:
            info = zipfile.ZipInfo(name, date_time=(2024, 1, 1, 0, 0, 0))
            info.compress_type = compression
            info.external_attr = 0o644 << 16
            archive.writestr(info, data)


def main(out_dir):
    os.makedirs(out_dir, exist_ok=True)
    text = b"arachnid archive fixture\n" * 64
    binary = bytes((i * 37 + 11) & 0xFF for i in range(4096))

    write_zip(
        os.path.join(out_dir, "pkg_deflate.zip"),
        [("readme.txt", text), ("data/image.bin", binary), ("data/nested/deep.bin", binary[:512])],
        zipfile.ZIP_DEFLATED,
    )
    write_zip(
        os.path.join(out_dir, "pkg_stored.zip"),
        [("readme.txt", text), ("data/image.bin", binary)],
        zipfile.ZIP_STORED,
    )
    write_zip(
        os.path.join(out_dir, "evil_traversal.zip"),
        [("ok.txt", b"ok"), ("../escape.txt", b"escaped")],
        zipfile.ZIP_DEFLATED,
    )
    write_zip(
        os.path.join(out_dir, "evil_absolute.zip"),
        [("/etc/arachnid-evil", b"absolute")],
        zipfile.ZIP_DEFLATED,
    )
    write_zip(
        os.path.join(out_dir, "evil_backslash.zip"),
        [("..\\windows\\system32\\evil.dll", b"backslash")],
        zipfile.ZIP_DEFLATED,
    )
    write_zip(
        os.path.join(out_dir, "evil_reserved.zip"),
        [("CON.txt", b"reserved")],
        zipfile.ZIP_DEFLATED,
    )

    # Symlink entry: unix mode S_IFLNK (0xA1FF) in the high 16 bits.
    symlink_path = os.path.join(out_dir, "evil_symlink.zip")
    with zipfile.ZipFile(symlink_path, "w", zipfile.ZIP_DEFLATED) as archive:
        info = zipfile.ZipInfo("link", date_time=(2024, 1, 1, 0, 0, 0))
        info.external_attr = 0xA1FF << 16
        archive.writestr(info, b"/etc/passwd")
        archive.writestr("regular.txt", b"regular")

    # CRC corruption: flip one byte inside the compressed payload of pkg_stored.zip.
    with open(os.path.join(out_dir, "pkg_stored.zip"), "rb") as handle:
        data = bytearray(handle.read())
    marker = data.find(b"readme.txt") + len("readme.txt") + 10
    data[marker] ^= 0xFF
    with open(os.path.join(out_dir, "corrupt_crc.zip"), "wb") as handle:
        handle.write(data)

    # Many small entries for the entry-count test.
    write_zip(
        os.path.join(out_dir, "many_files.zip"),
        [(f"files/{i:04d}.txt", b"x") for i in range(300)],
        zipfile.ZIP_DEFLATED,
    )
    print(f"fixtures written to {out_dir}")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "build/fixtures")
