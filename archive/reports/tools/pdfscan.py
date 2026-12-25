"""python -E -P pdfscan.py <pdf> [<pdf> ...]
Counts the things that trip old pdf.js (2.10, inside the VS Code PDF add-on): fonts drawn as pictures (Type3) and
colour fills (shadings / patterns), both in the file's own text and inside its packed (Flate) streams."""
import re
import sys
import zlib
from pathlib import Path

KEYS = [b'/Type3', b'/ShadingType', b'/PatternType', b'/Shading', b'/Pattern']
STREAM = re.compile(rb'stream\r?\n(.*?)\r?\nendstream', re.S)

for name in sys.argv[1:]:
    data = Path(name).read_bytes()
    raw = {k.decode(): data.count(k) for k in KEYS}
    packed = dict.fromkeys(raw, 0)
    sh_ops = 0
    streams = bad = 0
    for m in STREAM.finditer(data):
        streams += 1
        try:
            body = zlib.decompress(m.group(1))
        except zlib.error:
            bad += 1
            continue
        for k in KEYS:
            packed[k.decode()] += body.count(k)
        sh_ops += len(re.findall(rb'/\w+\s+sh\b', body))  # "paint this shading" operator in drawing commands
    pages = len(re.findall(rb'/Type\s*/Page\b', data))
    print(f'{name}\n  pages {pages}, streams {streams} ({bad} not packed)')
    print('  in file text :', raw)
    print('  in streams   :', packed, f'| sh operators: {sh_ops}')
