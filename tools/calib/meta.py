#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""汇总多张照片的 fit.py 结果：检验 maxGain 的语义并做全局拟合。

用法：
    python3 tools/calib/meta.py "/root/workspace/tmp/calib/fit_*.json" \
        --out /root/workspace/tmp/calib/meta.json

要判定的三件事：
  1. maxGain 是「额外增益」还是「总倍率」：看自由斜率 k (G-1 = k·v) 是否 ≈ maxGain；
     再看零参数模型 1+maxGain·v 与 1+(maxGain-1)·v 的 RMSE 谁小。
  2. 蒙版用编码值 v 还是线性值 m：两个口径的全局 RMSE 谁小。
  3. 形状：G = 1 + maxGain·v^c 的 c，以及是否需要底噪项 v0。
"""
import argparse
import glob
import json
import os
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from common import pearson, spearman


def load(paths):
    out = []
    for p in paths:
        try:
            with open(p, 'r', encoding='utf-8') as f:
                d = json.load(f)
        except Exception as e:  # noqa: BLE001
            print('skip %s: %s' % (p, e))
            continue
        d['_path'] = p
        out.append(d)
    return out


def usable_buckets(d, space, max_sat=0.5, min_n=200):
    key = 'buckets_v' if space == 'enc' else 'buckets_m'
    base = d.get('base_ratio_p3') or 1.0
    if not np.isfinite(base):
        base = 1.0
    rows = []
    for r in d.get(key, []):
        if r.get('n', 0) < min_n or r.get('m_med', 0) <= 0:
            continue
        if r.get('sat_frac', 1.0) > max_sat:
            continue
        rows.append({'v': r['m_med'], 'G': r['ratio_med'] / base, 'n': r['n'],
                     'maxGain': d.get('maxGain')})
    return rows


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('fits', nargs='+')
    ap.add_argument('--out', default='/root/workspace/tmp/calib/meta.json')
    args = ap.parse_args()

    paths = []
    for a in args.fits:
        paths.extend(sorted(glob.glob(a)) if any(c in a for c in '*?[') else [a])
    data = load(paths)
    if not data:
        print('no fit json found')
        return 1
    print('loaded %d fit results\n' % len(data))

    res = {'photos': []}
    print('%-30s %7s %7s %7s %8s %9s %9s %7s' % (
        'photo', 'maxGain', 'base', 'peakG', 'k_free', 'rmseA', 'rmseD', 'sat'))
    for d in data:
        g = d.get('maxGain')
        base = d.get('base_ratio_p3') or 1.0
        if not np.isfinite(base):
            base = 1.0
        f = (d.get('fits') or {}).get('enc', {})
        rows = usable_buckets(d, 'enc')
        peak = max((r['G'] for r in rows), default=None)
        row = {
            'name': os.path.basename(d.get('photo', d['_path'])),
            'maxGain': g, 'base': base, 'ncc': d.get('ncc'),
            'sat_frac': d.get('sat_frac'), 'ref': d.get('reference'),
            'peakG': peak, 'n_buckets': len(rows),
            'k_free': f.get('free_linear', {}).get('k'),
            'c_free': f.get('free_power', {}).get('curve'),
            'rmseA': f.get('zero_1+maxGain*v', {}).get('rmse_log2'),
            'rmseD': f.get('zero_1+(maxGain-1)*v', {}).get('rmse_log2'),
            'rmseC': f.get('zero_2^(maxGain*v)', {}).get('rmse_log2'),
        }
        res['photos'].append(row)

        def fv(v, n=3):
            return ('%.*f' % (n, v)) if isinstance(v, float) and np.isfinite(v) else '-'
        print('%-30s %7s %7s %7s %8s %9s %9s %7s' % (
            row['name'][:30], fv(g), fv(base), fv(peak), fv(row['k_free'], 2),
            fv(row['rmseA'], 4), fv(row['rmseD'], 4), fv(row['sat_frac'])))
    print('（rmseA = 零参数模型 G=1+maxGain·v；rmseD = G=1+(maxGain-1)·v；单位 log2）')

    # ---- 1. 自由斜率 k 与 maxGain ----
    sel = [r for r in res['photos'] if r['maxGain'] and r['k_free'] is not None]
    if len(sel) >= 2:
        x = np.array([r['maxGain'] for r in sel], dtype=np.float64)
        y = np.array([r['k_free'] for r in sel], dtype=np.float64)
        slope = float((x * y).sum() / (x * x).sum())
        ss = float(((y - y.mean()) ** 2).sum())
        r2 = 1.0 - float(((y - slope * x) ** 2).sum()) / ss if ss > 0 else float('nan')
        res['k_vs_maxGain'] = {'slope_through_origin': slope, 'r2': r2,
                               'pearson': pearson(x, y), 'spearman': spearman(x, y), 'n': len(sel)}
        print('\n[G-1 = k·v] 对 maxGain 过原点回归：斜率=%.3f（≈1 → 语义是「额外增益」）'
              '  R2=%.3f  pearson=%.3f  n=%d' % (slope, r2, res['k_vs_maxGain']['pearson'], len(sel)))
        for r in sel:
            print('   %-30s maxGain=%.3f  k=%.3f  k/maxGain=%.3f' % (
                r['name'][:30], r['maxGain'], r['k_free'], r['k_free'] / r['maxGain']))

    # ---- 2/3. 全局拟合 ----
    for space in ('enc', 'lin'):
        pts = []
        for d in data:
            g = d.get('maxGain')
            if not g or g <= 0:
                continue
            pts.extend(usable_buckets(d, space))
        if len(pts) < 4:
            print('\n[%s] 全局拟合：数据点不足' % space)
            continue
        v = np.array([p['v'] for p in pts])
        gm = np.array([p['G'] for p in pts])
        mg = np.array([p['maxGain'] for p in pts])
        w = np.sqrt(np.array([p['n'] for p in pts], dtype=np.float64))
        w = w / w.sum()
        lg = np.log2(np.maximum(gm, 1e-6))
        ss_tot = float((w * (lg - (w * lg).sum()) ** 2).sum())

        def score(pred):
            lp = np.log2(np.maximum(pred, 1e-6))
            e = float(np.sqrt((w * (lp - lg) ** 2).sum()))
            r2 = 1.0 - float((w * (lp - lg) ** 2).sum()) / ss_tot if ss_tot > 0 else float('nan')
            return e, r2

        out = {'n_points': len(pts), 'n_photos': len(set(p['maxGain'] for p in pts))}
        out['zero_1+maxGain*v'] = dict(zip(('rmse_log2', 'r2'), score(1.0 + mg * v)))
        out['zero_1+(maxGain-1)*v'] = dict(zip(('rmse_log2', 'r2'), score(1.0 + (mg - 1.0) * v)))
        out['zero_2^(maxGain*v)'] = dict(zip(('rmse_log2', 'r2'), score(np.power(2.0, mg * v))))
        kg = float((w * v * (gm - 1.0)).sum() / (w * v * v).sum())
        out['global_1+k*v'] = dict(k=kg, **dict(zip(('rmse_log2', 'r2'), score(1.0 + kg * v))))
        best = None
        for s in np.arange(0.25, 2.01, 0.01):
            e, r2 = score(1.0 + s * mg * v)
            if best is None or e < best[0]:
                best = (e, s, r2)
        out['global_1+s*maxGain*v'] = {'s': best[1], 'rmse_log2': best[0], 'r2': best[2]}
        best = None
        for c in np.arange(0.25, 4.01, 0.025):
            e, r2 = score(1.0 + mg * np.power(v, c))
            if best is None or e < best[0]:
                best = (e, float(c), r2)
        out['global_1+maxGain*v^c'] = {'curve': best[1], 'rmse_log2': best[0], 'r2': best[2]}
        best = None
        for c in np.arange(0.25, 4.01, 0.05):
            for s in np.arange(0.5, 1.51, 0.025):
                e, r2 = score(1.0 + s * mg * np.power(v, c))
                if best is None or e < best[0]:
                    best = (e, {'s': float(s), 'curve': float(c), 'rmse_log2': e, 'r2': r2})
        out['global_1+s*maxGain*v^c'] = best[2]
        res['global_' + space] = out
        print('\n=== 全局拟合（蒙版口径 %s，%d 个桶 / %d 张照片）===' % (
            space, out['n_points'], out['n_photos']))
        for k in sorted(out):
            if k in ('n_points', 'n_photos'):
                continue
            print('  %-28s %s' % (k, {kk: (round(vv, 4) if isinstance(vv, float) else vv)
                                       for kk, vv in out[k].items()}))

    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, 'w', encoding='utf-8') as f:
        json.dump(res, f, ensure_ascii=False, indent=1, sort_keys=True, default=float)
    print('\nwrote', args.out)
    return 0


if __name__ == '__main__':
    sys.exit(main())
