#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""蒙版与主图的逐像素关系：蒙版到底是「亮度的函数」还是「带语义信息的区域图」？

只读，不修改照片。

用法：
    python3 tools/calib/maskstats.py /sdcard/DCIM/Camera/IMG_xxx.jpg [...] \
        --out /root/workspace/tmp/calib/maskstats.json

回答的问题：
  Q1 蒙版是否为 0/灰度/彩色？值域上限是多少（线性、编码两个口径）？
  Q2 蒙版是不是主图亮度的确定性函数？（同一亮度窄区间内蒙版的离散程度）
  Q3 蒙版更像「逐像素亮度」还是「局部平均亮度」？（与不同模糊半径的相关性）
  Q4 蒙版在哪个亮度开始出现？高光处是否一定非 0？
  Q5 蒙版方向与主图是否一致？
"""
import argparse
import os
import sys

import numpy as np
from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from common import (box_blur, lum, load_mask, load_primary, pct, pearson, spearman, to_lin_rgb)
from vivo_tail import parse

MASK_EPS = 0.004


def analyse(path):
    info = parse(path, want_mask=True)
    out = {'path': path, 'maxGain': info['max_gain'], 'hasMask': info['has_mask']}
    if not info['has_mask']:
        return out

    pim_full = load_primary(path, div=1)          # 全分辨率主图
    mim, _ = load_mask(path, info)                # 蒙版（全分辨率）
    if mim is None:
        out['err'] = 'mask decode failed'
        return out
    out['primary_size'] = list(pim_full.size)
    out['mask_size'] = list(mim.size)
    out['mask_scale'] = [pim_full.size[0] / float(mim.size[0]),
                         pim_full.size[1] / float(mim.size[1])]
    try:
        icc = mim.info.get('icc_profile')
        out['mask_icc_bytes'] = len(icc) if icc else 0
    except Exception:  # noqa: BLE001
        out['mask_icc_bytes'] = 0

    # 主图缩到蒙版尺寸（面积平均），保证逐像素对齐
    pim = pim_full.resize(mim.size, Image.BOX)
    pl = to_lin_rgb(pim)
    py = lum(pl)
    pmax = pl.max(axis=2)
    ml = to_lin_rgb(mim)
    my = lum(ml)
    mmax = ml.max(axis=2)
    menc = np.asarray(mim, dtype=np.float32) / 255.0
    out['n_px'] = int(my.size)

    # ---- Q1 值域 / 灰度 ----
    nz = my > MASK_EPS
    out['mask_nonzero_frac'] = float(nz.mean())
    out['mask_linY'] = {'max': float(my.max()), 'p999': pct(my, 99.9), 'mean': float(my.mean())}
    out['mask_enc'] = {'max': float(menc.max()), 'p999': pct(menc.reshape(-1, 3).max(axis=1), 99.9),
                       'mean': float(menc.mean())}
    if nz.sum() > 0:
        v = my[nz]
        out['mask_nz_linY'] = {q: pct(v, q) for q in (1, 10, 25, 50, 75, 90, 99)}
        ve = menc.reshape(-1, 3).max(axis=1)[nz]
        out['mask_nz_enc'] = {q: pct(ve, q) for q in (1, 10, 25, 50, 75, 90, 99)}
        e = np.asarray(mim, dtype=np.float32)[nz]
        out['mask_chroma_enc'] = {
            'mean_abs_RG': float(np.abs(e[:, 0] - e[:, 1]).mean()),
            'mean_abs_GB': float(np.abs(e[:, 1] - e[:, 2]).mean()),
            'frac_gray': float(((np.abs(e[:, 0] - e[:, 1]) < 2) & (np.abs(e[:, 1] - e[:, 2]) < 2)).mean()),
        }
        # 蒙版三个通道相对亮度的比例（若恒定 → 蒙版是带固定色偏的标量图）
        with np.errstate(divide='ignore', invalid='ignore'):
            rr = (ml[..., 0][nz] / my[nz])
            gg = (ml[..., 1][nz] / my[nz])
            bb = (ml[..., 2][nz] / my[nz])
        out['mask_chan_ratio'] = {
            'R': [float(np.nanmedian(rr)), float(np.nanstd(rr))],
            'G': [float(np.nanmedian(gg)), float(np.nanstd(gg))],
            'B': [float(np.nanmedian(bb)), float(np.nanstd(bb))],
        }

    # ---- Q2 亮度分桶 ----
    edges = [0.0, 0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9, 0.95, 1.01]
    table = []
    for i in range(len(edges) - 1):
        lo, hi = edges[i], edges[i + 1]
        m = (py >= lo) & (py < hi)
        n = int(m.sum())
        if n == 0:
            table.append({'Y': [lo, hi], 'n': 0})
            continue
        mv = my[m]
        table.append({
            'Y': [lo, hi], 'n': n,
            'm_mean': float(mv.mean()), 'm_p10': pct(mv, 10), 'm_p50': pct(mv, 50),
            'm_p90': pct(mv, 90), 'm_max': float(mv.max()),
            'frac_zero': float((mv <= MASK_EPS).mean()),
            'cv': float(mv.std() / (mv.mean() + 1e-9)),
        })
    out['joint_table'] = table

    # ---- Q3 逐像素 vs 局部平均 ----
    sub = slice(None, None, 3)  # 抽样，降低计算量
    mys = my[sub, sub].ravel()
    cors = {}
    for label, arr in (('Y', py), ('maxRGB', pmax)):
        cors['px_' + label] = pearson(mys, arr[sub, sub].ravel())
    for r in (2, 4, 8, 16, 32, 64, 128):
        b = box_blur(py, r)
        cors['blur%d_Y' % r] = pearson(mys, b[sub, sub].ravel())
    out['corr_mask_vs'] = cors
    out['spearman_mask_vs_Y'] = spearman(mys, py[sub, sub].ravel())

    # ---- Q4 起始阈值 ----
    if nz.sum() > 0:
        out['primaryY_where_mask_on'] = {
            'p1': pct(py[nz], 1), 'p5': pct(py[nz], 5), 'p50': pct(py[nz], 50)}
        hi = py > 0.9
        if hi.sum() > 0:
            out['Y09_frac_mask_zero'] = float((my[hi] <= MASK_EPS).mean())
            out['Y09_mask_mean'] = float(my[hi].mean())

    # ---- Q5 方向一致性 ----
    try:
        pt = pim_full.transpose(Image.ROTATE_90).resize(mim.size, Image.BOX)
        pty = lum(to_lin_rgb(pt))
        out['orient_corr_same'] = pearson(my[sub, sub].ravel(), py[sub, sub].ravel())
        out['orient_corr_rot90'] = pearson(my[sub, sub].ravel(), pty[sub, sub].ravel())
    except Exception:  # noqa: BLE001
        pass

    # ---- 拟合：mask ≈ a * clip((Y - knee) / (1 - knee), 0, 1) ** c ----
    ys = py[sub, sub].ravel()
    ms = my[sub, sub].ravel()
    best = None
    for knee in (0.3, 0.4, 0.5, 0.55, 0.6, 0.65, 0.7, 0.75, 0.8):
        for c in (0.5, 1.0, 1.5, 2.0, 3.0):
            base = np.clip((ys - knee) / (1.0 - knee), 0.0, 1.0) ** c
            d = float((base * base).sum())
            if d <= 0:
                continue
            a = float((base * ms).sum() / d)
            resid = ms - a * base
            ss_tot = float(((ms - ms.mean()) ** 2).sum())
            r2 = 1.0 - float((resid ** 2).sum()) / ss_tot if ss_tot > 0 else float('nan')
            if best is None or r2 > best['r2']:
                best = {'knee': knee, 'curve': c, 'a': a, 'r2': r2}
    out['fit_mask_from_Y'] = best
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('files', nargs='+')
    ap.add_argument('--out', default='/root/workspace/tmp/calib/maskstats.json')
    args = ap.parse_args()

    res = []
    for p in args.files:
        print('=' * 90)
        print(p)
        try:
            o = analyse(p)
        except Exception as e:  # noqa: BLE001
            import traceback
            traceback.print_exc()
            o = {'path': p, 'err': str(e)}
        res.append(o)
        if 'err' in o:
            print('  ERROR', o['err'])
            continue
        print('  maxGain=%s  primary=%s mask=%s scale=%s' % (
            o.get('maxGain'), o.get('primary_size'), o.get('mask_size'),
            [round(x, 3) for x in o.get('mask_scale', [])]))
        print('  mask nonzero frac=%.5f  linY max=%.4f p999=%.4f  enc max=%.4f p999=%.4f' % (
            o['mask_nonzero_frac'], o['mask_linY']['max'], o['mask_linY']['p999'],
            o['mask_enc']['max'], o['mask_enc']['p999']))
        if 'mask_nz_linY' in o:
            print('  nz linY pct 1/10/25/50/75/90/99: %s' % (
                ' '.join('%.4f' % o['mask_nz_linY'][q] for q in (1, 10, 25, 50, 75, 90, 99))))
            print('  nz enc  pct 1/10/25/50/75/90/99: %s' % (
                ' '.join('%.3f' % o['mask_nz_enc'][q] for q in (1, 10, 25, 50, 75, 90, 99))))
            print('  chroma(enc): %s' % o['mask_chroma_enc'])
            print('  chan/linY ratio: %s' % o['mask_chan_ratio'])
        print('  joint Y-bin -> mask (n, mean, p10, p50, p90, fracZero, cv):')
        for r in o['joint_table']:
            if r['n'] == 0:
                continue
            print('    Y[%.2f,%.2f) n=%8d mean=%.4f p10=%.4f p50=%.4f p90=%.4f zero=%.3f cv=%.2f' % (
                r['Y'][0], r['Y'][1], r['n'], r['m_mean'], r['m_p10'], r['m_p50'], r['m_p90'],
                r['frac_zero'], r['cv']))
        print('  corr(mask, ...) = %s' % {k: round(v, 3) for k, v in o['corr_mask_vs'].items()})
        print('  spearman(mask, Y) = %.3f' % o['spearman_mask_vs_Y'])
        if 'primaryY_where_mask_on' in o:
            print('  primary Y where mask on: %s ; Y>0.9 mask-zero frac=%.3f mean=%.4f' % (
                {k: round(v, 3) for k, v in o['primaryY_where_mask_on'].items()},
                o.get('Y09_frac_mask_zero', float('nan')), o.get('Y09_mask_mean', float('nan'))))
        if 'orient_corr_same' in o:
            print('  orient corr same=%.3f rot90=%.3f' % (o['orient_corr_same'], o['orient_corr_rot90']))
        print('  fit mask=f(Y): %s' % o.get('fit_mask_from_Y'))

    import json
    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, 'w', encoding='utf-8') as f:
        json.dump(res, f, ensure_ascii=False, indent=1, sort_keys=True, default=float)
    print('\nwrote', args.out)


if __name__ == '__main__':
    main()
