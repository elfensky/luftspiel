#!/usr/bin/env python3
"""Host regressions against the committed UxPlay source; no Android SDK required.

Uses real buffer/RTP/timeline/pairing code. In the RTP test, crypto and sender clock synchronization are
stubbed: these tests validate sequencing and recovery, not decoding or devices.
"""
import argparse
import io
import os
from pathlib import Path
import subprocess
import sys
import tarfile
import tempfile

ROOT = Path(__file__).resolve().parents[2]
CPP = ROOT / 'app/src/main/cpp'
UX = CPP / 'third_party/UxPlay'


def run(*args, cwd=None):
    print('+', ' '.join(args), flush=True)
    subprocess.run(args, cwd=cwd, check=True, timeout=60)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--baseline', action='store_true', help='run against unpatched upstream (expected failure)')
    parser.add_argument('--no-sanitize', action='store_true', help='disable host sanitizers')
    parser.add_argument('--sanitize', default='undefined', help='sanitizers (default: undefined; optionally address,undefined)')
    parser.add_argument('--udp', action='store_true', help='also test real local UDP sockets')
    args = parser.parse_args()
    if args.udp:
        os.environ['AIRPLAY_TEST_UDP'] = '1'
    rev = subprocess.check_output(['git', '-C', str(ROOT), 'rev-parse', 'HEAD:app/src/main/cpp/third_party/UxPlay'], text=True).strip()
    with tempfile.TemporaryDirectory(prefix='airplay-native-') as tmp:
        tmp = Path(tmp)
        archive = subprocess.check_output(['git', '-C', str(UX), 'archive', rev, 'lib'])
        with tarfile.open(fileobj=io.BytesIO(archive)) as tar:
            for entry in tar.getmembers():
                if entry.isfile():
                    dest = tmp / entry.name
                    dest.parent.mkdir(parents=True, exist_ok=True)
                    dest.write_bytes(tar.extractfile(entry).read())
        if not args.baseline:
            # Isolate from the caller's Git checkout; verify the complete ordered
            # patch series exactly as Gradle's applyUxplayPatches task does.
            run('git', 'init', '-q', str(tmp))
            for patch in sorted((CPP / 'patches/UxPlay').glob('*.patch')):
                run('git', 'apply', '--unidiff-zero', str(patch), cwd=tmp)
        native = ROOT / 'tests/native'
        common = ['-g', '-fno-omit-frame-pointer']
        if not args.no_sanitize:
            common += [f'-fsanitize={args.sanitize}', '-fno-sanitize-recover=all']
        platform = (['-include', 'libkern/OSByteOrder.h',
                     '-Dhtonll=OSSwapHostToBigInt64', '-Dntohll=OSSwapBigToHostInt64']
                    if sys.platform == 'darwin' else ['-D_DEFAULT_SOURCE'])
        run('clang', '-std=c17', '-D_POSIX_C_SOURCE=200809L', *common,
            *platform,
            '-I', str(tmp / 'lib'), str(native / 'raop_audio_test.c'),
            str(tmp / 'lib/byteutils.c'), str(tmp / 'lib/logger.c'),
            str(tmp / 'lib/netutils.c'), '-pthread', '-lm', '-o', str(tmp / 'raop_test'))
        run(str(tmp / 'raop_test'))
        run('clang', '-std=gnu17', *common, *platform, '-I', str(tmp / 'lib'), '-I', str(CPP / 'third_party/libplist/include'),
            str(native / 'mirror_stop_test.c'), *(str(tmp / 'lib' / name) for name in ('byteutils.c', 'logger.c', 'netutils.c')),
            '-pthread', '-o', str(tmp / 'mirror_test'))
        run(str(tmp / 'mirror_test'))
        run('clang++', '-std=c++17', *common, '-Wall', '-Wextra', '-Werror',
            '-I', str(CPP), str(native / 'timeline_test.cpp'), '-pthread',
            '-o', str(tmp / 'timeline_test'))
        run(str(tmp / 'timeline_test'))
        run('clang', '-std=gnu17', *common, *platform, '-I', str(native / 'android_stubs'), '-I', str(CPP),
            '-I', str(tmp / 'lib'), str(native / 'callbacks_test.c'), '-pthread', '-o', str(tmp / 'callbacks_test'))
        run(str(tmp / 'callbacks_test'))
        # the client half of SRP is in the source, but switched off
        for name in ('srp.c', 'srp.h'):
            source = tmp / 'lib' / name
            source.write_text(source.read_text().replace('#if 0', '#if 1'))
        openssl = subprocess.check_output(['pkg-config', '--cflags', '--libs', 'libcrypto'], text=True).split()
        run('clang', '-std=gnu17', *common, *platform, '-I', str(tmp / 'lib'), str(native / 'pin_pairing_test.c'),
            *(str(tmp / 'lib' / name) for name in ('pairing.c', 'crypto.c', 'srp.c', 'utils.c')),
            *openssl, '-lm', '-o', str(tmp / 'pin_test'))
        run(str(tmp / 'pin_test'), str(tmp / 'key.pem'))
        run('clang', '-std=gnu17', *common, '-Wall', '-Wextra', '-Werror', '-I', str(CPP),
            str(native / 'registered_clients_test.c'), '-o', str(tmp / 'registered_test'))
        run(str(tmp / 'registered_test'), str(tmp / 'clients'))
        # access_test.c includes httpd.c and raop.c. UxPlay's own code has findings of UBSan and leaks: only AddressSanitizer
        lib, plist = tmp / 'lib', CPP / 'third_party/libplist'
        sources = [p for d in ('', 'llhttp', 'playfair', 'fairplay_v2') for p in sorted((lib / d).glob('*.c'))
                   if p.name not in ('httpd.c', 'raop.c')]
        sources += [CPP / 'android_dnssd_shim.c', *sorted((plist / 'src').glob('*.c')),
                    plist / 'libcnary/node.c', plist / 'libcnary/node_list.c']
        includes = [lib, lib / 'llhttp', lib / 'playfair', lib / 'fairplay_v2', CPP, plist / 'include', plist / 'src',
                    plist / 'libcnary/include']
        run('clang', '-std=gnu17', '-g', '-w', *([] if args.no_sanitize else ['-fsanitize=address']), *platform,
            '-D_GNU_SOURCE', '-DHAVE_STRNDUP', '-DPACKAGE_VERSION="2.6.0"', '-DPLIST_210', '-DPLIST_230',
            *(f'-I{path}' for path in includes), str(native / 'access_test.c'), *map(str, sources),
            *openssl, '-pthread', '-lm', '-o', str(tmp / 'access_test'))
        os.environ['ASAN_OPTIONS'] = 'detect_leaks=0'
        run(str(tmp / 'access_test'), str(tmp / 'key.pem'))


if __name__ == '__main__':
    main()
