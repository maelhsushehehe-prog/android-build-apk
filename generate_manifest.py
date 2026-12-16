#!/usr/bin/env python3
"""
Gera manifest.json para update diferencial.
Uso: python3 generate_manifest.py <pasta_assets> <versionCode> <versionName> <baseUrl> > manifest.json

Exemplo:
  python3 generate_manifest.py app/src/main/assets 112 build_1.0.7 https://pride-russia-game.ru/updates/files/ > manifest.json
"""

import os
import sys
import json
import hashlib
from pathlib import Path

def sha256_file(path):
    h = hashlib.sha256()
    with open(path, 'rb') as f:
        for chunk in iter(lambda: f.read(8192), b''):
            h.update(chunk)
    return h.hexdigest()

def main():
    if len(sys.argv) < 5:
        print("Uso: python3 generate_manifest.py <pasta_assets> <versionCode> <versionName> <baseUrl>", file=sys.stderr)
        sys.exit(1)

    assets_dir = Path(sys.argv[1])
    version_code = int(sys.argv[2])
    version_name = sys.argv[3]
    base_url = sys.argv[4]
    if not base_url.endswith('/'):
        base_url += '/'

    # Arquivos a monitorar (relativos a assets_dir)
    watch_patterns = [
        'cef/*.html',
        'cef/*.css',
        'cef/*.js',
        'assets/cef/*.html',
        'assets/cef/*.css',
        'assets/cef/*.js',
    ]

    files = {}
    for pattern in watch_patterns:
        for filepath in assets_dir.glob(pattern):
            if filepath.is_file():
                rel = filepath.relative_to(assets_dir).as_posix()
                stat = filepath.stat()
                file_hash = sha256_file(filepath)
                files[rel] = {
                    "hash": file_hash,
                    "size": stat.st_size
                }

    manifest = {
        "versionCode": version_code,
        "versionName": version_name,
        "baseUrl": base_url,
        "files": files
    }

    json.dump(manifest, sys.stdout, indent=2, ensure_ascii=False)
    print()

if __name__ == '__main__':
    main()
