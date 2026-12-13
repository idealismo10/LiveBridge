#!/bin/bash
# 给 SDK 里所有 build-tools 的 x86_64 原生工具套上 qemu 包装（手机是 arm64）。
# AGP 首次构建会自动安装它默认版本的 build-tools，装完跑一次这个脚本。
set -e
for BT in /opt/android-sdk/build-tools/*/; do
  BT="${BT%/}"
  for t in aapt2 zipalign aapt aidl dexdump split-select; do
    if [ -f "$BT/$t" ] && [ ! -f "$BT/$t.real" ]; then
      mv "$BT/$t" "$BT/$t.real"
      printf '#!/bin/sh\nexec /usr/bin/qemu-x86_64-static -L /usr/x86_64-linux-gnu %s/%s.real "$@"\n' "$BT" "$t" > "$BT/$t"
      chmod +x "$BT/$t"
      echo "wrapped $BT/$t"
    fi
  done
done
