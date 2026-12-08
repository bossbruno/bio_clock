#!/usr/bin/env python3
"""Check every 64-bit native library's ELF and APK ZIP alignment (stdlib only)."""
import argparse
import struct
import zipfile

PAGE = 16384


def check_apk(path):
    errors = []
    checked = 0
    with zipfile.ZipFile(path) as apk, open(path, 'rb') as raw:
        for entry in apk.infolist():
            name = entry.filename
            if not name.startswith(('lib/arm64-v8a/', 'lib/x86_64/')) or not name.endswith('.so'):
                continue
            checked += 1
            data = apk.read(entry)
            failures = []
            if data[:6] != b'\x7fELF\x02\x01':
                failures.append('expected little-endian ELF64')
            else:
                offset = struct.unpack_from('<Q', data, 32)[0]
                size, count = struct.unpack_from('<HH', data, 54)
                loads = 0
                for index in range(count):
                    segment = struct.unpack_from('<IIQQQQQQ', data, offset + index * size)
                    kind, _, file_offset, address, _, _, _, alignment = segment
                    if kind == 1:  # PT_LOAD
                        loads += 1
                        if alignment < PAGE or alignment % PAGE or (address - file_offset) % PAGE:
                            failures.append(f'LOAD alignment={alignment}, offset={file_offset}, address={address}')
                if not loads:
                    failures.append('no LOAD segments')
            if entry.compress_type == zipfile.ZIP_STORED:
                raw.seek(entry.header_offset)
                header = raw.read(30)
                name_length, extra_length = struct.unpack_from('<HH', header, 26)
                payload = entry.header_offset + 30 + name_length + extra_length
                if payload % PAGE:
                    failures.append(f'uncompressed ZIP payload offset {payload} is not 16 KB aligned')
            print(('FAIL' if failures else 'PASS') + ' ' + name)
            errors.extend(f'{name}: {failure}' for failure in failures)
    if not checked:
        errors.append('No 64-bit native libraries found; cannot verify compatibility')
    if errors:
        raise ValueError('\n'.join(errors))
    print(f'Verified {checked} 64-bit libraries: ELF LOAD segments and uncompressed ZIP alignment.')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk')
    args = parser.parse_args()
    try:
        check_apk(args.apk)
    except (ValueError, OSError, struct.error, zipfile.BadZipFile) as error:
        parser.exit(1, f'16 KB check failed: {error}\n')
