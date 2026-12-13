#!/bin/bash
# 统一的构建入口：手机上内存只够一个 Gradle 进程，所以用文件锁串行化。
# 用法：tools/g.sh :core:test    /    tools/g.sh :app:assembleDebug
cd /root/workspace/LiveBridge || exit 1
. ./env.sh
exec flock /tmp/lb-gradle.lock gradle "$@"
