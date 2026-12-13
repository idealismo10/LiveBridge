#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""自检：造一张带 vivo 尾块的假照片 + 一张假「截屏」，跑一遍 fit.py，
检查能否把已知的增益模型反推回来。

不碰 /sdcard，全部在临时目录里做。

用法：
    python3 tools/calib/selftest.py
    python3 tools/calib/selftest.py --keep /root/workspace/tmp/calib/selftest

模拟的显示端模型（真值）：
    G = 1 + maxGain * v          （v = 蒙版 8 位编码值 / 255）
截屏的白 = SDR 白（实测对照照片的比值是 0.99–1.00），所以提亮后超过 1 的部分被裁掉。
三种模式：
    clip      硬裁剪（最接近实测行为）
    reinhard  软色调映射（比值被压缩，拟合应变差但仍单调）
    sdr       完全丢掉 HDR（比值恒为 1，脚本应报告「可用桶不足」）
"""
import argparse
import io
import json
import os
import struct
import subprocess
import sys
import tempfile

import numpy as np
from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from common import enc, lum, to_lin_rgb

MAX_GAIN = 4.5
SCREEN = (1260, 2800)  # X100s Pro 竖屏


def build_photo(path, max_gain=MAX_GAIN):
    """1500x2000 主图 + 半分辨率蒙版 + vivo 尾块。

    蒙版故意放在「中等偏暗」的区域上（真机上高 maxGain 的照片只有这样才量得出来），
    另有一小块放在接近纯白的高光上（那一块会被截屏裁掉）。
    """
    w, h = 1500, 2000
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    base = 0.04 + 0.16 * (yy / h)
    mid = np.exp(-(((xx - w * 0.30) / (w * 0.16)) ** 2 + ((yy - h * 0.45) / (h * 0.12)) ** 2))
    lamp = np.exp(-(((xx - w * 0.75) / (w * 0.04)) ** 2 + ((yy - h * 0.80) / (h * 0.03)) ** 2))
    linrgb = np.stack([
        base + 0.30 * mid + 1.2 * lamp,
        base + 0.32 * mid + 1.2 * lamp,
        base + 0.34 * mid + 1.1 * lamp,
    ], axis=2)
    linrgb = np.clip(linrgb, 0.0, 1.0)
    primary = Image.fromarray((enc(linrgb) * 255.0 + 0.5).astype(np.uint8), 'RGB')

    # 蒙版：一大块平滑渐变（落在暗区，可测量）+ 一小块在高光上（会被裁）
    v = np.zeros((h, w), dtype=np.float32)
    blob = np.exp(-(((xx - w * 0.30) / (w * 0.22)) ** 2 + ((yy - h * 0.45) / (h * 0.18)) ** 2))
    v = np.maximum(v, np.clip(blob * 1.15, 0.0, 1.0))
    hot = np.exp(-(((xx - w * 0.75) / (w * 0.06)) ** 2 + ((yy - h * 0.80) / (h * 0.05)) ** 2))
    v = np.maximum(v, np.clip(hot * 1.2, 0.0, 1.0))
    v_small = np.asarray(Image.fromarray((v * 255.0 + 0.5).astype(np.uint8), 'L')
                         .resize((w // 2, h // 2), Image.BOX), dtype=np.float32) / 255.0
    mask = Image.fromarray((v_small * 255.0 + 0.5).astype(np.uint8), 'RGB')

    pb = io.BytesIO()
    primary.save(pb, 'JPEG', quality=95, subsampling=0)
    primary_bytes = pb.getvalue()
    mb = io.BytesIO()
    mask.save(mb, 'JPEG', quality=92, subsampling=0)
    mask_bytes = mb.getvalue()

    js = json.dumps({'com.vivo.xdr.maxGain': max_gain, 'version': 2107,
                     'com.android.camera.takenmodel': 'vivo X100s Pro'}).encode('utf-8')
    tail = b'\x00' * 130
    tail += b'streamdata' + mask_bytes
    tail += b'streaminfo' + struct.pack('>HHBI', 2, 108, 10, 4)
    tail += b'streaminfo' + struct.pack('>HHBI', 2, 107, 10, len(js))
    tail += b'streaminfo' + struct.pack('>HHBI', 3, 1, 1, len(mask_bytes))
    tail += b'streamcount' + struct.pack('>H', 3)
    tail += b'vivo' + js + struct.pack('>I', len(js))
    tail += b'cameralbum!' + struct.pack('>H', 0) + struct.pack('>I', 31) + b'\x00' * 16
    tail += b'\xff\xff\xff\xff' + bytes([0x1b, 0x2a, 0x39, 0x48, 0x57, 0x66, 0x75, 0x84, 0x93, 0xa2, 0xb3])
    with open(path, 'wb') as f:
        f.write(primary_bytes + tail)
    return path


def build_screenshot(photo_path, shot_path, mode='clip', screen=SCREEN):
    """模拟相册全屏显示：等比缩放到屏幕宽，上下留黑边，套增益模型，白 = SDR 白。"""
    from common import load_mask, load_primary
    from vivo_tail import parse
    info = parse(photo_path, want_mask=True)
    pim = load_primary(photo_path, div=1)
    mim, _ = load_mask(photo_path, info)
    sw, sh = screen
    dw = sw
    dh = int(round(dw * pim.size[1] / float(pim.size[0])))
    y0 = (sh - dh) // 2
    p_disp = pim.resize((dw, dh), Image.BOX)
    m_disp = mim.resize((dw, dh), Image.BOX)
    pl = to_lin_rgb(p_disp)
    v = np.asarray(m_disp, dtype=np.float32).max(axis=2) / 255.0
    if mode == 'sdr':
        g = np.ones_like(v)
    else:
        g = 1.0 + info['max_gain'] * v
    out = pl * g[..., None]
    if mode == 'reinhard':
        out = out / (1.0 + out)
    out = np.clip(out, 0.0, 1.0)
    canvas = np.zeros((sh, sw, 3), dtype=np.float32)
    canvas[y0:y0 + dh, 0:dw] = out
    img = Image.fromarray((enc(canvas) * 255.0 + 0.5).astype(np.uint8), 'RGB')
    px = np.asarray(img).copy()
    px[0:80, :] = 20        # 假状态栏
    px[sh - 160:, :] = 12   # 假底栏
    Image.fromarray(px, 'RGB').save(shot_path)
    return shot_path


def run_fit(photo, shot, out):
    cmd = [sys.executable, os.path.join(os.path.dirname(os.path.abspath(__file__)), 'fit.py'),
           '--shot', shot, '--photo', photo, '--out', out]
    r = subprocess.run(cmd, capture_output=True, text=True)
    if r.returncode != 0:
        print(r.stdout[-4000:])
        print(r.stderr[-4000:])
        raise SystemExit('fit.py failed: %d' % r.returncode)
    return json.load(open(out, 'r', encoding='utf-8'))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--keep', default=None, help='保留中间文件到这个目录')
    args = ap.parse_args()
    d = args.keep or tempfile.mkdtemp(prefix='calib-selftest-')
    os.makedirs(d, exist_ok=True)
    photo = build_photo(os.path.join(d, 'IMG_selftest.jpg'))
    ok = True
    for mode in ('clip', 'reinhard', 'sdr'):
        shot = build_screenshot(photo, os.path.join(d, 'shot_%s.png' % mode), mode=mode)
        res = run_fit(photo, shot, os.path.join(d, 'fit_%s.json' % mode))
        f = (res.get('fits') or {}).get('enc', {})
        base = res['base_ratio_p3']
        print('\n--- mode=%s ---' % mode)
        print('  ncc=%.4f base=%.4f sat_frac=%.4f v_max=%.3f' % (
            res['ncc'], base, res['sat_frac'], res['v_max']))
        if 'err' in f:
            print('  拟合: %s' % f['err'])
        else:
            print('  free_linear k=%.3f (真值 maxGain=%.3f)' % (
                f.get('free_linear', {}).get('k', float('nan')), MAX_GAIN))
            for name in ('zero_1+maxGain*v', 'zero_1+(maxGain-1)*v', 'zero_2^(maxGain*v)'):
                if name in f:
                    print('  %-24s rmse_log2=%.4f r2=%.4f' % (
                        name, f[name]['rmse_log2'], f[name]['r2']))
        if mode == 'clip':
            k = f.get('free_linear', {}).get('k')
            ra = f.get('zero_1+maxGain*v', {}).get('rmse_log2')
            rd = f.get('zero_1+(maxGain-1)*v', {}).get('rmse_log2')
            good = (k is not None and abs(k - MAX_GAIN) / MAX_GAIN < 0.10
                    and abs(base - 1.0) < 0.05
                    and ra is not None and rd is not None and ra < rd)
            print('  %s' % ('PASS' if good else 'FAIL：没能还原已知模型'))
            ok = ok and good
        if mode == 'sdr':
            worst = max((r.get('ratio_med', 1.0) for r in res['buckets_v'] if r.get('n', 0) > 0),
                        default=1.0)
            print('  sdr 模式下最大比值=%.3f（应当 ≈1）' % worst)
    print('\n%s' % ('SELFTEST PASS' if ok else 'SELFTEST FAIL'))
    return 0 if ok else 1


if __name__ == '__main__':
    sys.exit(main())
