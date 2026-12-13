#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""标定脚本共用的小工具：线性化、亮度、图像载入、盒式模糊。"""
import io
import json
import os
import sys

import numpy as np
from PIL import Image, ImageOps

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

Image.MAX_IMAGE_PIXELS = None

# Display P3 的亮度系数（主图和蒙版都按 P3 解）
P3_LUM = (0.2290, 0.6917, 0.0793)


def lin(x):
    """sRGB / Display P3 共用的传递函数：编码值 → 线性。"""
    x = np.asarray(x, dtype=np.float32)
    return np.where(x <= 0.04045, x / 12.92, ((x + 0.055) / 1.055) ** 2.4).astype(np.float32)


def enc(x):
    """线性 → 编码值（截到 [0,1]）。"""
    x = np.clip(np.asarray(x, dtype=np.float32), 0.0, 1.0)
    return np.where(x <= 0.0031308, x * 12.92,
                    1.055 * np.power(x, 1 / 2.4) - 0.055).astype(np.float32)


def lum(lin_rgb):
    """线性 RGB → 亮度（Y）。"""
    return (P3_LUM[0] * lin_rgb[..., 0] + P3_LUM[1] * lin_rgb[..., 1] +
            P3_LUM[2] * lin_rgb[..., 2]).astype(np.float32)


def to_lin_rgb(img):
    """PIL RGB 图 → 线性 RGB float32 数组。"""
    a = np.asarray(img.convert('RGB'), dtype=np.float32) / 255.0
    return lin(a)


def load_primary(path, div=8):
    """按 1/div 的 DCT 缩放解码主图（快），再做 EXIF 方向校正。"""
    im = Image.open(path)
    w, h = im.size
    if div > 1:
        im.draft('RGB', (max(1, w // div), max(1, h // div)))
    im.load()
    im = ImageOps.exif_transpose(im)
    return im.convert('RGB')


def load_mask(path, info=None):
    """解码尾部的高光蒙版 JPEG；没有蒙版返回 (None, info)。"""
    from vivo_tail import parse
    if info is None or 'mask_jpeg' not in info:
        info = parse(path, want_mask=True)
    data = info.get('mask_jpeg')
    if not data:
        return None, info
    im = Image.open(io.BytesIO(data))
    im.load()
    im = ImageOps.exif_transpose(im)
    return im.convert('RGB'), info


def box_blur(a, r, passes=3):
    """三次盒式模糊 ≈ 高斯。a 是二维 float 数组。"""
    if r < 1:
        return a

    def blur1(x, axis):
        n = x.shape[axis]
        pad = [(0, 0)] * x.ndim
        pad[axis] = (r + 1, r)
        xp = np.pad(x, pad, mode='edge')
        c = np.cumsum(xp, axis=axis, dtype=np.float64)
        hi = np.take(c, np.arange(2 * r + 1, 2 * r + 1 + n), axis=axis)
        lo = np.take(c, np.arange(0, n), axis=axis)
        return ((hi - lo) / (2 * r + 1)).astype(np.float32)

    out = np.asarray(a, dtype=np.float32)
    for _ in range(passes):
        out = blur1(blur1(out, 0), 1)
    return out


def rankdata(x):
    """秩（平均秩，处理并列）。"""
    x = np.asarray(x).ravel()
    order = np.argsort(x, kind='mergesort')
    ranks = np.empty(len(x), dtype=np.float64)
    ranks[order] = np.arange(len(x), dtype=np.float64)
    # 并列取平均秩
    sx = x[order]
    i = 0
    n = len(x)
    while i < n:
        j = i
        while j + 1 < n and sx[j + 1] == sx[i]:
            j += 1
        if j > i:
            ranks[order[i:j + 1]] = (i + j) / 2.0
        i = j + 1
    return ranks


def pearson(a, b):
    a = np.asarray(a, dtype=np.float64).ravel()
    b = np.asarray(b, dtype=np.float64).ravel()
    if a.size < 3:
        return float('nan')
    a = a - a.mean()
    b = b - b.mean()
    d = np.sqrt((a * a).sum() * (b * b).sum())
    return float((a * b).sum() / d) if d > 0 else float('nan')


def spearman(a, b):
    return pearson(rankdata(a), rankdata(b))


def pct(x, q):
    x = np.asarray(x, dtype=np.float64).ravel()
    if x.size == 0:
        return float('nan')
    return float(np.percentile(x, q))


def jdump(obj, path):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, 'w', encoding='utf-8') as f:
        json.dump(obj, f, ensure_ascii=False, indent=1, sort_keys=True, default=float)
    print('wrote', path)
