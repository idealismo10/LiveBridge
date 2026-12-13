#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""截屏标定：把 vivo 相册全屏显示的照片区域与参考图逐像素比较，
按蒙版值分桶求亮度比值 G，再拟合 G(m, maxGain)。

只读，不修改照片。

用法（推荐：同一张照片 XDR 开 / 关 两张截屏互比）：
    python3 tools/calib/fit.py --shot on.png --shot-off off.png \
        --photo /sdcard/DCIM/Camera/IMG_xxx.jpg \
        --out /root/workspace/tmp/calib/fit_xxx.json [--debug-png ...]

    # 没有 off 截屏时，退回「截屏 vs 原 SDR 图」
    python3 tools/calib/fit.py --shot on.png --photo ... --out ...

    # 自动对齐失败时手动给照片区域（x0,y0,W,H，截屏像素）：
    ... --rect 0,469,1260,1862

蒙版口径：
    --mask-space enc  （默认）蒙版 JPEG 的 8 位编码值 v = max(R,G,B)/255，直接用
    --mask-space lin  线性化后的亮度 m
两个口径都会输出分桶表和拟合，谁的 RMSE 小就说明 vivo 用的是哪个口径。

判读要点：
  * base（v=0 桶）比值应当 ≈ 1；不是的话所有比值都按 base 归一化。
  * 截屏的白 = SDR 白，所以 (1+maxGain·v)·Y_sdr > 1 的像素被裁剪，
    这些桶的 sat_frac 会很高，拟合时应剔除。
"""
import argparse
import json
import os
import sys

import numpy as np
from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from common import enc, lum, load_mask, load_primary, pct, to_lin_rgb
from vivo_tail import parse

P3 = (0.2290, 0.6917, 0.0793)
SRGB = (0.2126, 0.7152, 0.0722)

V_EDGES = [0.0, 0.004, 0.02, 0.05, 0.1, 0.15, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9, 0.95, 1.01]
M_EDGES = [0.0, 0.002, 0.005, 0.01, 0.02, 0.035, 0.05, 0.075, 0.1, 0.15, 0.2, 0.3, 0.5, 1.01]
Y_EDGES = [0.0, 0.05, 0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9, 0.95, 1.01]
BASE_V = 0.004


# ---------------------------------------------------------------- 对齐
def ncc_best(S, T):
    """归一化互相关（S 为大图，T 为模板且完全落在 S 内）。

    返回 (best_ncc, dy, dx)，(dy, dx) 是 T 左上角在 S 中的位置。
    """
    Hs, Ws = S.shape
    Hd, Wd = T.shape
    if Hd > Hs or Wd > Ws:
        return -1.0, 0, 0
    Fs = np.fft.rfft2(S.astype(np.float64))
    Ft = np.fft.rfft2(T.astype(np.float64), s=S.shape)
    Fo = np.fft.rfft2(np.ones_like(T, dtype=np.float64), s=S.shape)
    corr = np.fft.irfft2(Fs * np.conj(Ft), s=S.shape)
    sumS = np.fft.irfft2(Fs * np.conj(Fo), s=S.shape)
    sumS2 = np.fft.irfft2(np.fft.rfft2((S * S).astype(np.float64)) * np.conj(Fo), s=S.shape)
    n = float(Hd * Wd)
    sumT = float(T.sum())
    sumT2 = float((T * T).sum())
    vy, vx = Hs - Hd + 1, Ws - Wd + 1
    c = corr[:vy, :vx]
    a = sumS[:vy, :vx]
    b = sumS2[:vy, :vx]
    num = c - a * sumT / n
    varS = b - a * a / n
    varT = sumT2 - sumT * sumT / n
    den = np.sqrt(np.maximum(varS, 1e-12) * max(varT, 1e-12))
    ncc = num / den
    idx = np.unravel_index(int(np.argmax(ncc)), ncc.shape)
    return float(ncc[idx]), int(idx[0]), int(idx[1])


def align(shot_y, photo_img, div=4):
    """在截屏里找照片的显示矩形。返回 (x0, y0, W, H, ncc)。"""
    Hs, Ws = shot_y.shape
    pw, ph = photo_img.size
    small = Image.fromarray(shot_y).resize((max(1, Ws // div), max(1, Hs // div)), Image.BOX)
    Sc = np.asarray(small, dtype=np.float32)
    best = (-2.0, None)
    step = max(2, Ws // 160)
    for Wd in range(int(0.30 * Ws), int(1.02 * Ws) + 1, step):
        Hd = int(round(Wd * ph / float(pw)))
        if Hd < 8 or Hd > Hs or Wd > Ws:
            continue
        t = photo_img.resize((max(1, Wd // div), max(1, Hd // div)), Image.BOX)
        T = lum(to_lin_rgb(t))
        if T.shape[0] > Sc.shape[0] or T.shape[1] > Sc.shape[1]:
            continue
        v, dy, dx = ncc_best(Sc, T)
        if v > best[0]:
            best = (v, (dx * div, dy * div, Wd, Hd))
    if best[1] is None:
        return None
    cx, cy, cW, cH = best[1]
    fine = (-2.0, None)
    for Wd in range(max(8, cW - 2 * div - 2), min(Ws, cW + 2 * div + 3)):
        Hd = int(round(Wd * ph / float(pw)))
        if Hd < 8 or Hd > Hs:
            continue
        t = photo_img.resize((Wd, Hd), Image.BOX)
        T = lum(to_lin_rgb(t))
        v, dy, dx = ncc_best(shot_y, T)
        if v > fine[0]:
            fine = (v, (dx, dy, Wd, Hd))
    if fine[1] is None:
        return None
    x0, y0, W, H = fine[1]
    return x0, y0, W, H, fine[0]


# ---------------------------------------------------------------- 统计
def bucket_table(ratio, m, yp, ys, sat, edges, key):
    out = []
    for i in range(len(edges) - 1):
        lo, hi = edges[i], edges[i + 1]
        sel = (m >= lo) & (m < hi) if key == 'm' else (yp >= lo) & (yp < hi)
        n = int(sel.sum())
        row = {'lo': lo, 'hi': hi, 'n': n}
        if n > 0:
            r = ratio[sel]
            row.update({
                'ratio_med': float(np.median(r)),
                'ratio_p25': pct(r, 25), 'ratio_p75': pct(r, 75),
                'log2_med': float(np.log2(max(np.median(r), 1e-6))),
                'm_med': float(np.median(m[sel])),
                'yp_mean': float(yp[sel].mean()), 'ys_mean': float(ys[sel].mean()),
                'sat_frac': float(sat[sel].mean()),
            })
        out.append(row)
    return out


def fit_models(mb, base, max_gain, max_sat=0.5, min_n=200):
    """mb: 按蒙版分桶的表。base: v=0 桶的比值。"""
    rows = [r for r in mb if r.get('n', 0) >= min_n and r.get('m_med', 0) > 0
            and r.get('sat_frac', 1.0) <= max_sat]
    if len(rows) < 3:
        return {'err': '可用桶不足（n=%d），可能是截屏被裁剪或蒙版落在纯白上' % len(rows)}
    m = np.array([r['m_med'] for r in rows])
    y = np.array([r['ratio_med'] / base for r in rows])      # 归一化后的实测增益
    ly = np.log2(np.maximum(y, 1e-6))
    w = np.sqrt(np.array([r['n'] for r in rows], dtype=np.float64))
    w = w / w.sum()

    def score(pred):
        lp = np.log2(np.maximum(pred, 1e-6))
        err = float(np.sqrt((w * (lp - ly) ** 2).sum()))
        ss = float((w * (ly - (w * ly).sum()) ** 2).sum())
        r2 = 1.0 - float((w * (lp - ly) ** 2).sum()) / ss if ss > 0 else float('nan')
        return err, r2

    def rec(params, pred):
        e, r2 = score(pred)
        d = dict(params)
        d['rmse_log2'] = e
        d['r2'] = r2
        return d

    out = {'buckets_used': len(rows), 'm_med': m.tolist(), 'G_meas': y.tolist(),
           'log2_meas': ly.tolist()}

    # ---- 自由模型（不假设 maxGain）----
    k = float((w * m * (y - 1.0)).sum() / (w * m * m).sum())
    out['free_linear'] = rec({'k': k}, 1.0 + k * m)
    best = None
    for c in np.arange(0.25, 4.01, 0.05):
        mc = np.power(m, c)
        kk = float((w * mc * (y - 1.0)).sum() / (w * mc * mc).sum())
        e, r2 = score(1.0 + kk * mc)
        if best is None or e < best[0]:
            best = (e, {'k': kk, 'curve': float(c)})
    out['free_power'] = rec(best[1], 1.0 + best[1]['k'] * np.power(m, best[1]['curve']))
    beta = float((w * m * ly).sum() / (w * m * m).sum())
    out['free_exp'] = rec({'beta': beta}, np.power(2.0, beta * m))
    best = None
    for m0 in np.arange(0.0, 0.2, 0.005):
        mm = np.maximum(m - m0, 0.0)
        if (mm > 0).sum() < 2:
            continue
        kk = float((w * mm * (y - 1.0)).sum() / (w * mm * mm).sum())
        e, r2 = score(1.0 + kk * mm)
        if best is None or e < best[0]:
            best = (e, {'k': kk, 'm0': float(m0)})
    if best:
        out['free_linear_offset'] = rec(best[1], 1.0 + best[1]['k'] * np.maximum(m - best[1]['m0'], 0.0))

    # ---- 带 maxGain 的模型 ----
    if max_gain is not None and max_gain > 0:
        g = float(max_gain)
        # 零自由参数的三种候选语义
        out['zero_1+maxGain*v'] = rec({}, 1.0 + g * m)
        out['zero_1+(maxGain-1)*v'] = rec({}, 1.0 + (g - 1.0) * m)
        out['zero_2^(maxGain*v)'] = rec({}, np.power(2.0, g * m))
        # 一个自由参数
        best = None
        for c in np.arange(0.25, 4.01, 0.05):
            e, r2 = score(1.0 + g * np.power(m, c))
            if best is None or e < best[0]:
                best = (e, {'curve': float(c)})
        out['B_1+maxGain*v^c'] = rec(best[1], 1.0 + g * np.power(m, best[1]['curve']))
        best = None
        for s in np.arange(0.25, 2.01, 0.025):
            e, r2 = score(1.0 + s * g * m)
            if best is None or e < best[0]:
                best = (e, {'scale': float(s)})
        out['E_1+s*maxGain*v'] = rec(best[1], 1.0 + best[1]['scale'] * g * m)
        best = None
        for v0 in np.arange(0.0, 0.3, 0.005):
            u = np.clip((m - v0) / max(1e-6, 1.0 - v0), 0.0, 1.0)
            e, r2 = score(1.0 + g * u)
            if best is None or e < best[0]:
                best = (e, {'v0': float(v0)})
        out['F_1+maxGain*clip((v-v0)/(1-v0))'] = rec(
            best[1], 1.0 + g * np.clip((m - best[1]['v0']) / max(1e-6, 1.0 - best[1]['v0']), 0.0, 1.0))
        # 峰值增益（模型预测）
        out['peak_gain_pred'] = {'1+maxGain': 1.0 + g, '1+(maxGain-1)': g,
                                 '2^maxGain': float(2.0 ** g)}
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--shot', required=True, help='XDR 开启时的截屏')
    ap.add_argument('--shot-off', default=None,
                    help='同一张照片在「图片 Ultra XDR 显示」关闭时的截屏（强烈建议）')
    ap.add_argument('--photo', required=True)
    ap.add_argument('--max-gain', type=float, default=None, help='默认从照片尾部 JSON 读取')
    ap.add_argument('--rect', default=None, help='x0,y0,W,H（截屏像素），给定时跳过自动对齐')
    ap.add_argument('--mask-space', default='enc', choices=['enc', 'lin'])
    ap.add_argument('--out', default=None)
    ap.add_argument('--debug-png', default=None, help='输出对齐后的对比图（左=参考 中=截屏 右=蒙版）')
    args = ap.parse_args()

    info = parse(args.photo, want_mask=True)
    max_gain = args.max_gain if args.max_gain is not None else info['max_gain']
    shot = Image.open(args.shot).convert('RGB')
    shot_off = Image.open(args.shot_off).convert('RGB') if args.shot_off else None
    pim = load_primary(args.photo, div=1)
    mim, _ = load_mask(args.photo, info)
    if mim is None:
        print('ERROR: 照片没有高光蒙版')
        return 2

    shot_lin = to_lin_rgb(shot)
    shot_y_p3 = lum(shot_lin)
    shot_y_srgb = (SRGB[0] * shot_lin[..., 0] + SRGB[1] * shot_lin[..., 1] +
                   SRGB[2] * shot_lin[..., 2]).astype(np.float32)
    shot_max_enc = np.asarray(shot, dtype=np.float32).max(axis=2)

    if shot_off is not None:
        off_lin = to_lin_rgb(shot_off)
        off_y = lum(off_lin)
        off_max_enc = np.asarray(shot_off, dtype=np.float32).max(axis=2)
        align_src = off_y
    else:
        off_lin = off_y = off_max_enc = None
        align_src = shot_y_p3

    if args.rect:
        x0, y0, W, H = [int(v) for v in args.rect.split(',')]
        ncc = float('nan')
    else:
        r = align(align_src, pim)
        if r is None:
            print('ERROR: 自动对齐失败，请用 --rect 手动给照片区域')
            return 3
        x0, y0, W, H, ncc = r
    print('photo rect in screenshot: x0=%d y0=%d W=%d H=%d  ncc=%.4f' % (x0, y0, W, H, ncc))
    if shot_off is not None and shot.size != shot_off.size:
        print('WARNING: 两张截屏尺寸不同 %s vs %s，rect 可能不对' % (shot.size, shot_off.size))

    ys_crop = shot_y_p3[y0:y0 + H, x0:x0 + W]
    ys_crop_srgb = shot_y_srgb[y0:y0 + H, x0:x0 + W]
    sat_crop = (shot_max_enc[y0:y0 + H, x0:x0 + W] >= 254.0)
    shot_rgb_crop = shot_lin[y0:y0 + H, x0:x0 + W]

    p_disp = pim.resize((W, H), Image.BOX)
    m_disp = mim.resize((W, H), Image.BOX)
    m_enc = np.asarray(m_disp, dtype=np.float32) / 255.0
    mv = m_enc.max(axis=2)
    mv_lum = (P3[0] * m_enc[..., 0] + P3[1] * m_enc[..., 1] + P3[2] * m_enc[..., 2]).astype(np.float32)
    my = lum(to_lin_rgb(m_disp))

    if shot_off is not None:
        ref_rgb = off_lin[y0:y0 + H, x0:x0 + W]
        yp = off_y[y0:y0 + H, x0:x0 + W]
        ref_max_enc = off_max_enc[y0:y0 + H, x0:x0 + W]
        ref_kind = 'shot_off'
        try:
            ncc2 = float(np.corrcoef(ys_crop.ravel()[::7], yp.ravel()[::7])[0, 1])
        except Exception:  # noqa: BLE001
            ncc2 = float('nan')
        print('on/off 两张截屏相关系数: %.4f（应 >0.98）' % ncc2)
    else:
        pl = to_lin_rgb(p_disp)
        yp = lum(pl)
        ref_rgb = pl
        ref_max_enc = np.asarray(p_disp, dtype=np.float32).max(axis=2)
        ref_kind = 'photo'
        ncc2 = float('nan')

    ratio = (ys_crop + 1e-4) / (yp + 1e-4)
    ratio_srgb = (ys_crop_srgb + 1e-4) / (yp + 1e-4)
    ratio_ch = [(shot_rgb_crop[..., c] + 1e-4) / (ref_rgb[..., c] + 1e-4) for c in range(3)]

    base_mask = mv < BASE_V
    base = float(np.median(ratio[base_mask])) if base_mask.sum() > 100 else float('nan')
    base_srgb = float(np.median(ratio_srgb[base_mask])) if base_mask.sum() > 100 else float('nan')
    print('reference=%s  maxGain=%s' % (ref_kind, max_gain))
    print('base ratio (v=0 桶): P3系数 %.4f  sRGB系数 %.4f  n=%d' % (
        base, base_srgb, int(base_mask.sum())))
    print('截屏照片区最大值 %.0f，>=254 的占比 %.4f；参考图 >=250 的占比 %.4f' % (
        float(shot_max_enc[y0:y0 + H, x0:x0 + W].max()), float(sat_crop.mean()),
        float((ref_max_enc >= 250.0).mean())))
    print('蒙版：v_max=%.3f  v_lum_max=%.3f  m_lin_max=%.4f  非零占比=%.4f' % (
        float(mv.max()), float(mv_lum.max()), float(my.max()), float((mv >= BASE_V).mean())))

    mb_v = bucket_table(ratio, mv, yp, ys_crop, sat_crop, V_EDGES, 'm')
    mb_m = bucket_table(ratio, my, yp, ys_crop, sat_crop, M_EDGES, 'm')
    yb = bucket_table(ratio, mv, yp, ys_crop, sat_crop, Y_EDGES, 'y')

    print('\n按蒙版编码值 v 分桶（ratio = 截屏/参考，线性亮度）：')
    print('  %-16s %9s %8s %8s %8s %8s %8s %7s' %
          ('v', 'n', 'ratio', 'p25', 'p75', 'Yref', 'Yshot', 'sat'))
    for r in mb_v:
        if r['n'] == 0:
            continue
        print('  [%.3f,%.3f) %9d %8.3f %8.3f %8.3f %8.3f %8.3f %7.3f' % (
            r['lo'], r['hi'], r['n'], r['ratio_med'], r['ratio_p25'], r['ratio_p75'],
            r['yp_mean'], r['ys_mean'], r['sat_frac']))

    print('\n按蒙版线性亮度 m 分桶：')
    print('  %-16s %9s %8s %8s %8s %7s' % ('m', 'n', 'ratio', 'p25', 'p75', 'sat'))
    for r in mb_m:
        if r['n'] == 0:
            continue
        print('  [%.3f,%.3f) %9d %8.3f %8.3f %8.3f %7.3f' % (
            r['lo'], r['hi'], r['n'], r['ratio_med'], r['ratio_p25'], r['ratio_p75'], r['sat_frac']))

    print('\n按参考图亮度 Y 分桶：')
    print('  %-16s %9s %8s %8s %8s %7s' % ('Y', 'n', 'ratio', 'p25', 'p75', 'sat'))
    for r in yb:
        if r['n'] == 0:
            continue
        print('  [%.2f,%.2f) %9d %8.3f %8.3f %8.3f %7.3f' % (
            r['lo'], r['hi'], r['n'], r['ratio_med'], r['ratio_p25'], r['ratio_p75'], r['sat_frac']))

    print('\n分通道比值（中位数）：')
    for i in range(len(V_EDGES) - 1):
        sel = (mv >= V_EDGES[i]) & (mv < V_EDGES[i + 1])
        if sel.sum() < 300:
            continue
        print('  v[%.3f,%.3f) n=%8d  R=%.3f G=%.3f B=%.3f' % (
            V_EDGES[i], V_EDGES[i + 1], int(sel.sum()),
            float(np.median(ratio_ch[0][sel])), float(np.median(ratio_ch[1][sel])),
            float(np.median(ratio_ch[2][sel]))))

    bn = base if np.isfinite(base) else 1.0
    fits_v = fit_models(mb_v, bn, max_gain)
    fits_m = fit_models(mb_m, bn, max_gain)
    fits = {'enc': fits_v, 'lin': fits_m}
    for space in ('enc', 'lin'):
        f = fits[space]
        print('\n=== 拟合（蒙版口径 %s）===' % space)
        if 'err' in f:
            print('  %s' % f['err'])
            continue
        for k in sorted(f):
            if k in ('buckets_used', 'm_med', 'G_meas', 'log2_meas', 'peak_gain_pred'):
                continue
            print('  %-36s %s' % (k, {kk: (round(vv, 4) if isinstance(vv, float) else vv)
                                       for kk, vv in f[k].items()}))
        if 'peak_gain_pred' in f:
            print('  模型预测的峰值增益: %s' % {kk: round(vv, 3)
                                              for kk, vv in f['peak_gain_pred'].items()})

    if args.debug_png:
        a = np.asarray(p_disp, dtype=np.uint8)
        if shot_off is not None:
            a = np.asarray(shot_off.crop((x0, y0, x0 + W, y0 + H)), dtype=np.uint8)
        b = np.asarray(shot.crop((x0, y0, x0 + W, y0 + H)), dtype=np.uint8)
        c = np.repeat(np.clip(m_enc.max(axis=2) * 255.0, 0, 255).astype(np.uint8)[..., None], 3, axis=2)
        side = Image.new('RGB', (W * 3 + 16, H), (255, 0, 255))
        side.paste(Image.fromarray(a), (0, 0))
        side.paste(Image.fromarray(b), (W + 8, 0))
        side.paste(Image.fromarray(c), (W * 2 + 16, 0))
        side.thumbnail((1800, 1800))
        os.makedirs(os.path.dirname(args.debug_png), exist_ok=True)
        side.save(args.debug_png, quality=90)
        print('debug png:', args.debug_png)

    res = {
        'shot': args.shot, 'shot_off': args.shot_off, 'photo': args.photo, 'maxGain': max_gain,
        'reference': ref_kind, 'mask_space': args.mask_space,
        'rect': [x0, y0, W, H], 'ncc': ncc, 'ncc_on_off': ncc2,
        'base_ratio_p3': base, 'base_ratio_srgb': base_srgb,
        'v_max': float(mv.max()), 'm_lin_max': float(my.max()),
        'mask_nonzero_frac': float((mv >= BASE_V).mean()),
        'shot_max_enc': float(shot_max_enc[y0:y0 + H, x0:x0 + W].max()),
        'sat_frac': float(sat_crop.mean()),
        'ref_sat_frac': float((ref_max_enc >= 250.0).mean()),
        'buckets_v': mb_v, 'buckets_m': mb_m, 'y_buckets': yb, 'fits': fits,
    }
    if args.out:
        os.makedirs(os.path.dirname(args.out), exist_ok=True)
        with open(args.out, 'w', encoding='utf-8') as f:
            json.dump(res, f, ensure_ascii=False, indent=1, sort_keys=True, default=float)
        print('wrote', args.out)
    return 0


if __name__ == '__main__':
    sys.exit(main())
