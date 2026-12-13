#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""扫描相册：maxGain 分布 + 主图/蒙版统计 + 场景标签，输出 JSON 供挑选标定样本。

只读，不修改任何照片。

用法：
    python3 tools/calib/scan.py /sdcard/DCIM/Camera \
        --out /root/workspace/tmp/calib/scan.json
    # 只想快看分布、不解码图像：
    python3 tools/calib/scan.py /sdcard/DCIM/Camera --no-stats

输出 JSON 的结构：
    files    每张照片一行（maxGain、是否实况、蒙版尺寸、图像统计、场景标签）
    hist     maxGain 精确取值的计数
    buckets  按 maxGain 分组后的蒙版/主图统计均值（用来判断 maxGain 与蒙版的耦合）
    corr     maxGain 与各统计量的 Pearson / Spearman 相关
"""
import argparse
import collections
import json
import os
import sys

import numpy as np
from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from common import (lin, lum, load_mask, load_primary, pct, pearson, spearman, to_lin_rgb)
from vivo_tail import parse

MASK_EPS = 0.004  # 线性亮度高于它才算「蒙版有值」


def image_stats(path, info, div=8):
    """主图（1/div 解码）+ 蒙版（全分辨率）的统计。"""
    st = {}
    try:
        pim = load_primary(path, div=div)
    except Exception as e:  # noqa: BLE001
        return {'err_primary': str(e)}
    st['p_w'], st['p_h'] = pim.size
    pl = to_lin_rgb(pim)
    py = lum(pl)
    st['p_meanY'] = float(py.mean())
    st['p_p50Y'] = pct(py, 50)
    st['p_p99Y'] = pct(py, 99)
    st['p_fracY06'] = float((py > 0.6).mean())
    st['p_fracY09'] = float((py > 0.9).mean())
    enc_max = np.asarray(pim, dtype=np.float32).max(axis=2)
    st['p_fracClip'] = float((enc_max >= 250).mean())

    try:
        mim, _ = load_mask(path, info)
    except Exception as e:  # noqa: BLE001
        mim = None
        st['err_mask'] = str(e)
    if mim is None:
        st['m_present'] = False
        return st
    st['m_present'] = True
    st['m_w'], st['m_h'] = mim.size
    ml = to_lin_rgb(mim)
    my = lum(ml)
    st['m_max'] = float(my.max())
    st['m_p999'] = pct(my, 99.9)
    st['m_mean'] = float(my.mean())
    nz = my > MASK_EPS
    st['m_cover'] = float(nz.mean())
    st['m_cover02'] = float((my > 0.02).mean())
    if nz.sum() > 0:
        v = my[nz]
        st['m_nz_p50'] = pct(v, 50)
        st['m_nz_p90'] = pct(v, 90)
        st['m_nz_max'] = float(v.max())
        e = np.asarray(mim, dtype=np.float32)
        st['m_gray'] = float((np.abs(e[..., 0] - e[..., 1]) + np.abs(e[..., 1] - e[..., 2]))[nz].mean())
    else:
        st['m_nz_p50'] = st['m_nz_p90'] = st['m_nz_max'] = 0.0
        st['m_gray'] = 0.0
    # 蒙版与主图的空间一致性（方向是否一致）：蒙版降采样后与主图亮度的相关
    try:
        mm = mim.resize((pim.size[0], pim.size[1]), Image.BOX)
        my_s = lum(to_lin_rgb(mm))
        st['m_corr_pY'] = pearson(my_s, py)
    except Exception:  # noqa: BLE001
        st['m_corr_pY'] = float('nan')
    return st


def scene_label(st):
    if not st or 'p_meanY' not in st:
        return 'nostats'
    meanY = st['p_meanY']
    f06 = st['p_fracY06']
    cover = st.get('m_cover', 0.0)
    if meanY < 0.05:
        return 'night' if f06 < 0.05 else 'night_bright'
    if f06 > 0.25:
        return 'sky'
    if cover > 0.03:
        return 'backlit'
    if meanY > 0.35:
        return 'bright_flat'
    return 'indoor'


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('root', nargs='?', default='/sdcard/DCIM/Camera')
    ap.add_argument('--out', default='/root/workspace/tmp/calib/scan.json')
    ap.add_argument('--no-stats', action='store_true', help='只解析尾块，不解码图像')
    ap.add_argument('--limit', type=int, default=0, help='最多统计多少张（0=不限）')
    ap.add_argument('--tail-read', type=int, default=1 << 20)
    args = ap.parse_args()

    names = sorted(f for f in os.listdir(args.root) if f.lower().endswith('.jpg'))
    print('files:', len(names))

    files = []
    for i, name in enumerate(names):
        p = os.path.join(args.root, name)
        try:
            info = parse(p, tail_read=args.tail_read)
        except Exception as e:  # noqa: BLE001
            files.append({'name': name, 'path': p, 'err': str(e)})
            continue
        if not info['has_vivo_json']:
            continue
        row = {
            'name': name,
            'path': p,
            'size': info['size'],
            'maxGain': info['max_gain'],
            'version': info['version'],
            'live': bool(info['live_photo_id']),
            'edit': bool(info['edit_source']),
            'hasMask': info['has_mask'],
            'maskW': info['mask_w'],
            'maskH': info['mask_h'],
            'maskLen': info['mask_len'],
        }
        files.append(row)
        if (i + 1) % 200 == 0:
            print('  parsed %d/%d' % (i + 1, len(names)), flush=True)

    print('with vivo tail:', len(files))

    # ---- 图像统计 ----
    if not args.no_stats:
        todo = [r for r in files if r.get('hasMask') and not r.get('edit')]
        if args.limit:
            todo = todo[:args.limit]
        print('image stats for %d files...' % len(todo), flush=True)
        for i, row in enumerate(todo):
            try:
                st = image_stats(row['path'], None)
            except Exception as e:  # noqa: BLE001
                st = {'err': str(e)}
            row['stats'] = st
            row['scene'] = scene_label(st)
            if (i + 1) % 50 == 0:
                print('  stats %d/%d' % (i + 1, len(todo)), flush=True)

    # ---- maxGain 直方图 ----
    hist = collections.Counter()
    for r in files:
        g = r.get('maxGain')
        if g is not None:
            hist[repr(g)] += 1
    print('\nmaxGain exact values (value: count):')
    for k, c in sorted(hist.items(), key=lambda kv: -kv[1])[:40]:
        print('  %-22s %d' % (k, c))

    # ---- 按 maxGain 分组 ----
    buckets = collections.defaultdict(list)
    for r in files:
        g = r.get('maxGain')
        if g is None:
            continue
        key = '%.2f' % g
        buckets[key].append(r)

    def agg(rows, key, fn=np.mean):
        v = [r['stats'][key] for r in rows if 'stats' in r and key in r['stats']]
        return float(fn(v)) if v else float('nan')

    bucket_out = {}
    print('\nper-maxGain bucket:')
    print('  %-7s %5s %5s %8s %8s %8s %8s %8s  scenes' %
          ('gain', 'n', 'mask', 'm_max', 'm_nz50', 'cover', 'fracY09', 'meanY'))
    for key in sorted(buckets, key=lambda s: float(s)):
        rows = buckets[key]
        st = {
            'n': len(rows),
            'n_mask': sum(1 for r in rows if r.get('hasMask')),
            'm_max_mean': agg(rows, 'm_max'),
            'm_max_med': agg(rows, 'm_max', np.median),
            'm_nz_p50_mean': agg(rows, 'm_nz_p50'),
            'm_cover_mean': agg(rows, 'm_cover'),
            'p_fracY09_mean': agg(rows, 'p_fracY09'),
            'p_meanY_mean': agg(rows, 'p_meanY'),
        }
        scenes = collections.Counter(r.get('scene', '?') for r in rows)
        st['scenes'] = dict(scenes)
        bucket_out[key] = st
        print('  %-7s %5d %5d %8.4f %8.4f %8.4f %8.4f %8.4f  %s' % (
            key, st['n'], st['n_mask'], st['m_max_mean'], st['m_nz_p50_mean'],
            st['m_cover_mean'], st['p_fracY09_mean'], st['p_meanY_mean'],
            ','.join('%s:%d' % kv for kv in scenes.most_common())))

    # ---- maxGain 与统计量的相关性 ----
    corr = {}
    if not args.no_stats:
        pairs = [('m_max', 'm_max'), ('m_nz_p50', 'm_nz_p50'), ('m_cover', 'm_cover'),
                 ('m_mean', 'm_mean'), ('p_fracY09', 'p_fracY09'),
                 ('p_fracClip', 'p_fracClip'), ('p_meanY', 'p_meanY'),
                 ('p_p99Y', 'p_p99Y')]
        print('\ncorrelation with maxGain (files with maxGain>0 and mask):')
        sel = [r for r in files
               if r.get('maxGain') and r.get('maxGain') > 0 and 'stats' in r and r['stats'].get('m_present')]
        print('  n =', len(sel))
        g = np.array([r['maxGain'] for r in sel], dtype=np.float64)
        for label, key in pairs:
            v = np.array([r['stats'].get(key, np.nan) for r in sel], dtype=np.float64)
            ok = np.isfinite(v)
            if ok.sum() < 5:
                continue
            pr = pearson(g[ok], v[ok])
            sr = spearman(g[ok], v[ok])
            corr[key] = {'pearson': pr, 'spearman': sr, 'n': int(ok.sum())}
            print('  %-12s pearson=%+.3f spearman=%+.3f n=%d' % (key, pr, sr, int(ok.sum())))
        # 只看 maxGain>1 的子集（真正可能有 HDR 效果的）
        sel2 = [r for r in sel if r['maxGain'] > 1.0]
        if len(sel2) >= 5:
            g2 = np.array([r['maxGain'] for r in sel2], dtype=np.float64)
            for label, key in pairs:
                v = np.array([r['stats'].get(key, np.nan) for r in sel2], dtype=np.float64)
                ok = np.isfinite(v)
                if ok.sum() < 5:
                    continue
                corr[key + '_gt1'] = {'pearson': pearson(g2[ok], v[ok]),
                                      'spearman': spearman(g2[ok], v[ok]), 'n': int(ok.sum())}
            print('  (maxGain>1 subset n=%d also stored)' % len(sel2))

    out = {
        'root': args.root,
        'n_files': len(names),
        'files': files,
        'hist': dict(hist),
        'buckets': bucket_out,
        'corr': corr,
    }
    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, 'w', encoding='utf-8') as f:
        json.dump(out, f, ensure_ascii=False, indent=1, sort_keys=True, default=float)
    print('\nwrote', args.out)


if __name__ == '__main__':
    main()
