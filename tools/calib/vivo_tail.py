#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""vivo 私有尾块的最小解析。

自包含（不依赖 /root/workspace/tmp），只读文件末尾的窗口，不做全文件扫描，
因此可以在 1300 张照片上快速跑完。

结构（见 docs/FINDINGS.md §1.2）：
    [主图 EOI] [130B 头] [streamdata + 高光蒙版 JPEG] [streaminfo ×N] [streamcount]
              [vivo + JSON + u32 BE 长度] [cameralbum! + ...]
"""
import json
import struct

TAIL_READ = 4 << 20  # 默认读文件末尾 4 MB


def be16(b, o):
    return struct.unpack('>H', b[o:o + 2])[0]


def be32(b, o):
    return struct.unpack('>I', b[o:o + 4])[0]


def _read_window(path, tail_read):
    with open(path, 'rb') as f:
        size = f.seek(0, 2)
        off = max(0, size - tail_read)
        f.seek(off)
        return f.read(), off, size


def _json_at(t, k):
    """k 是 b'vivo{' 的下标；返回 (JSON 文本, 右花括号之后的下标)。"""
    s = k + 4
    depth = 0
    instr = False
    esc = False
    for i in range(s, len(t)):
        c = t[i]
        if instr:
            if esc:
                esc = False
            elif c == 0x5C:
                esc = True
            elif c == 0x22:
                instr = False
            continue
        if c == 0x22:
            instr = True
        elif c == 0x7B:
            depth += 1
        elif c == 0x7D:
            depth -= 1
            if depth == 0:
                return t[s:i + 1], i + 1
    return None, None


def _jpeg_dims(t, soi):
    """解析 SOF 段，返回 (宽, 高, 分量数)；失败返回 (None, None, None)。

    SOFn 布局：marker(1) 长度(2) 精度(1) 高(2) 宽(2) 分量数(1)
    """
    i = soi + 2
    n = len(t)
    while i < n - 1:
        if t[i] != 0xFF:
            break
        j = i + 1
        while j < n and t[j] == 0xFF:
            j += 1
        if j + 3 > n:
            break
        m = t[j]
        if m in (0xDA, 0xD9):
            break
        ln = be16(t, j + 1)
        if m in (0xC0, 0xC1, 0xC2):
            if j + 9 > n:
                break
            return be16(t, j + 6), be16(t, j + 4), t[j + 8]
        if ln < 2:
            break
        i = j + 1 + ln
    return None, None, None


def _streaminfo(t):
    """返回 [(a, b, c, d), ...]（按文件顺序）。"""
    sc = t.rfind(b'streamcount')
    if sc < 0:
        return []
    p = sc
    while p - 19 >= 0 and t[p - 19:p - 9] == b'streaminfo':
        p -= 19
    out = []
    q = p
    while t[q:q + 10] == b'streaminfo' and q + 19 <= len(t):
        a, b, c, d = struct.unpack('>HHBI', t[q + 10:q + 19])
        out.append((a, b, c, d))
        q += 19
    return out


def parse(path, tail_read=TAIL_READ, want_mask=False):
    """返回 dict。字段：

    has_vivo_json / max_gain / version / live_photo_id / edit_source /
    has_mask / mask_len / mask_w / mask_h / mask_components / mask_jpeg(可选)
    """
    t, off, size = _read_window(path, tail_read)
    k = t.rfind(b'vivo{')
    if k < 0 and off > 0:
        t, off, size = _read_window(path, size)  # 退回读全文件
        k = t.rfind(b'vivo{')

    out = {
        'path': path,
        'size': size,
        'has_vivo_json': k >= 0,
        'max_gain': None,
        'version': None,
        'live_photo_id': None,
        'edit_source': None,
        'has_mask': False,
        'mask_len': None,
        'mask_w': None,
        'mask_h': None,
        'mask_components': None,
        'streaminfo': [],
    }
    if k < 0:
        return out

    raw, _je = _json_at(t, k)
    if raw is not None:
        try:
            j = json.loads(raw.decode('utf-8', 'replace'))
        except Exception:
            j = {}
        g = j.get('com.vivo.xdr.maxGain')
        out['max_gain'] = float(g) if isinstance(g, (int, float)) else None
        v = j.get('version')
        out['version'] = int(v) if isinstance(v, int) else v
        out['live_photo_id'] = j.get('com.android.camera.livephoto')
        out['edit_source'] = j.get('com.vivo.gallery.editSource')
        out['android_hdr'] = j.get('com.android.camera.hdr')
        out['json_keys'] = sorted(j.keys())

    infos = _streaminfo(t)
    out['streaminfo'] = [list(x) for x in infos]
    mask_len = None
    for a, b, c, d in infos:
        if a == 3:
            mask_len = d

    kk = t.rfind(b'streamdata\xff\xd8\xff')
    if kk >= 0:
        soi = kk + 10
        out['has_mask'] = True
        w, h, comps = _jpeg_dims(t, soi)
        out['mask_w'], out['mask_h'], out['mask_components'] = w, h, comps
        end = None
        if mask_len and soi + mask_len <= len(t) and t[soi + mask_len - 2:soi + mask_len] == b'\xff\xd9':
            end = soi + mask_len
        if end is None:
            # 退路：正向找 EOI
            i = soi + 2
            n = len(t)
            while i < n - 1:
                if t[i] != 0xFF:
                    break
                jj = i + 1
                while jj < n and t[jj] == 0xFF:
                    jj += 1
                if jj + 3 > n:
                    break
                m = t[jj]
                if m == 0xD9:
                    end = jj + 1
                    break
                if m == 0xDA:
                    q = jj + 1 + be16(t, jj + 1)
                    while q < n - 1:
                        if t[q] == 0xFF:
                            mm = t[q + 1]
                            if mm == 0x00 or 0xD0 <= mm <= 0xD7 or mm == 0xFF:
                                q += 2 if mm != 0xFF else 1
                                continue
                            i = q
                            break
                        q += 1
                    else:
                        break
                    continue
                ln = be16(t, jj + 1)
                if ln < 2:
                    break
                i = jj + 1 + ln
        out['mask_len'] = (end - soi) if end else mask_len
        if want_mask and end:
            out['mask_jpeg'] = t[soi:end]
    return out


if __name__ == '__main__':
    import sys
    for p in sys.argv[1:]:
        o = parse(p)
        o.pop('json_keys', None)
        print(p)
        for key in ('size', 'max_gain', 'version', 'live_photo_id', 'edit_source',
                    'has_mask', 'mask_len', 'mask_w', 'mask_h', 'mask_components',
                    'streaminfo'):
            print('   %-16s %s' % (key, o.get(key)))
