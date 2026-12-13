export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-arm64
export ANDROID_HOME=/opt/android-sdk
export ANDROID_SDK_ROOT=/opt/android-sdk
export PATH="$JAVA_HOME/bin:/opt/gradle-9.9.4/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
export GRADLE_USER_HOME=/root/.gradle
# aapt2 / zipalign 等官方只提供 x86_64 版本，本机是 arm64，用 qemu-user 模拟执行
export QEMU_X86="qemu-x86_64-static -L /usr/x86_64-linux-gnu"
