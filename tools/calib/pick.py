#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""按「截屏能不能量出来」给照片排序，挑标定样本。

只读，不修改照片。

用法：
    python3 tools/calib/pick.py --scan /root/workspace/tmp/calib/scan.json \
        --out /root/workspace/tmp/calib/pick.json [--top 3]

背景：截屏的白 = SDR 白（对照照片 maxGain=0 的全亮度段比值是 0.99–1.00），
所以只有「提亮后仍不超过 SDR 白」的像素才量得出真实增益。
当前假设 G = 1 + maxGain·v（v = 蒙版编码值 0..1），
那么可测量条件是 (1 + maxGain·v)·Y_sdr <= 1。
高 maxGain 的照片只有蒙版落在很暗的像素上才有可测量的部分——
这正是「maxGain=3 那张什么也量不出来」的原因。
"""
import argparse
import collections
import json
import os
import sys

import numpy as np
from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from common import lum, load_mask, load_primary, to_lin_rgb
from vivo_tail import parse

BANDS = [(0.2, 0.7), (0.7, 1.2), (1.2, 2.0), (2.0, 3.5), (3.5, 4.6)]


def analyse(path, div=4):
    info = parse(path, want_mask=True)
    if not info['has_mask'] or info['max_gain'] is None:
        return None
    g = info['max_gain']
    pim = load_primary(path, div=div)
    mim, _ = load_mask(path, info)
    if mim is None:
        return None
    pw, ph = pim.size
    msmall = mim.resize((pw, ph), Image.BOX)
    pl = to_lin_rgb(pim)
    y = lum(pl)
    enc = np.asarray(msmall, dtype=np.float32) / 255.0      # 蒙版编码值（不线性化）
    v = enc.max(axis=2)                                     # 用最大通道
    v_lum = 0.2290 * enc[..., 0] + 0.6917 * enc[..., 1] + 0.0793 * enc[..., 2]
    ml = to_lin_rgb(msmall)
    m_lin = lum(ml)

    mass = v                                               # 蒙版「质量」按 v 加权
    tot = float(mass.sum())
    if tot <= 0:
        return None
    gain = 1.0 + g * v
    boosted = gain * y
    meas = (boosted <= 0.95) & (v > 0.004)
    meas_loose = (boosted <= 1.25) & (v > 0.004)
    nz = v > 0.004
    e255 = np.asarray(msmall, dtype=np.float32)
    gray_frac = float(((np.abs(e255[..., 0] - e255[..., 1]) < 3) &
                       (np.abs(e255[..., 1] - e255[..., 2]) < 3))[nz].mean()) if nz.any() else 1.0
    out = {
        'path': path,
        'name': os.path.basename(path),
        'maxGain': g,
        'version': info['version'],
        'live': bool(info['live_photo_id']),
        'mask_size': [info['mask_w'], info['mask_h']],
        'v_max': float(v.max()),
        'v_lum_max': float(v_lum.max()),
        'v_p99': float(np.percentile(v, 99)),
        'v_mean_nz': float(v[v > 0.004].mean()) if (v > 0.004).any() else 0.0,
        'mask_gray_frac': gray_frac,
        'm_lin_max': float(m_lin.max()),
        'cover': float((v > 0.004).mean()),
        'mass_frac_Y_lt_02': float(mass[y < 0.2].sum() / tot),
        'mass_frac_Y_02_08': float(mass[(y >= 0.2) & (y <= 0.8)].sum() / tot),
        'mass_frac_Y_gt_08': float(mass[y > 0.8].sum() / tot),
        'meas_frac': float(mass[meas].sum() / tot),
        'meas_loose_frac': float(mass[meas_loose].sum() / tot),
        'meas_px': int(meas.sum()),
        'y_mean': float(y.mean()),
    }
    if meas.sum() > 50:
        vv = v[meas]
        out['meas_v_p10'] = float(np.percentile(vv, 10))
        out['meas_v_p50'] = float(np.percentile(vv, 50))
        out['meas_v_p90'] = float(np.percentile(vv, 90))
        out['meas_v_spread'] = float(np.percentile(vv, 90) - np.percentile(vv, 10))
        out['meas_y_p50'] = float(np.median(y[meas]))
    else:
        out['meas_v_spread'] = 0.0
    # 分数：可测量质量 × v 的跨度（跨度大才能拟合形状）
    out['score'] = out['meas_loose_frac'] * (0.3 + out['meas_v_spread'])
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--scan', default='/root/workspace/tmp/calib/scan.json')
    ap.add_argument('--root', default='/sdcard/DCIM/Camera')
    ap.add_argument('--out', default='/root/workspace/tmp/calib/pick.json')
    ap.add_argument('--top', type=int, default=3, help='每个 maxGain 区间取前几张')
    ap.add_argument('--min-gain', type=float, default=0.2)
    ap.add_argument('--max-files', type=int, default=0)
    args = ap.parse_args()

    cand = []
    if os.path.exists(args.scan):
        d = json.load(open(args.scan, 'r', encoding='utf-8'))
        for r in d['files']:
            g = r.get('maxGain')
            if g is None or g < args.min_gain or not r.get('hasMask') or r.get('edit'):
                continue
            cand.append((r['path'], r.get('scene', '?')))
    else:
        for f in sorted(os.listdir(args.root)):
            if f.lower().endswith('.jpg'):
                cand.append((os.path.join(args.root, f), '?'))
    print('candidates:', len(cand))
    if args.max_files:
        cand = cand[:args.max_files]

    rows = []
    for i, (p, scene) in enumerate(cand):
        try:
            r = analyse(p)
        except Exception as e:  # noqa: BLE001
            print('  skip %s: %s' % (os.path.basename(p), e))
            continue
        if r:
            r['scene'] = scene
            rows.append(r)
        if (i + 1) % 25 == 0:
            print('  %d/%d' % (i + 1, len(cand)), flush=True)

    rows.sort(key=lambda r: -r['score'])
    print('\n%-34s %6s %6s %6s %7s %7s %7s %7s %6s %6s %5s  %s' % (
        'name', 'gain', 'v_max', 'cover', 'meas', 'measL', 'spread', 'mass<.2', 'mass>.8', 'live', 'gray', 'scene'))
    for r in rows[:60]:
        print('%-34s %6.3f %6.3f %6.3f %7.3f %7.3f %7.3f %7.3f %6.3f %6s %5.2f  %s' % (
            r['name'][:34], r['maxGain'], r['v_max'], r['cover'], r['meas_frac'],
            r['meas_loose_frac'], r['meas_v_spread'], r['mass_frac_Y_lt_02'],
            r['mass_frac_Y_gt_08'], 'Y' if r['live'] else 'n', r['mask_gray_frac'], r['scene']))

    # 按 maxGain 区间分层取样
    picked = []
    for lo, hi in BANDS:
        sel = [r for r in rows if lo <= r['maxGain'] < hi]
        sel.sort(key=lambda r: -r['score'])
        picked.extend(sel[:args.top])
    print('\n分层推荐（每个区间取前 %d）：' % args.top)
    for r in picked:
        print('  %-34s maxGain=%.3f meas=%.3f measL=%.3f spread=%.3f cover=%.3f scene=%s live=%s' % (
            r['name'], r['maxGain'], r['meas_frac'], r['meas_loose_frac'],
            r['meas_v_spread'], r['cover'], r['scene'], r['live']))

    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, 'w', encoding='utf-8') as f:
        json.dump({'rows': rows, 'picked': picked}, f, ensure_ascii=False, indent=1,
                  sort_keys=True, default=float)
    print('\nwrote', args.out)


if __name__ == '__main__':
    main()
