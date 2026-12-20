# LiveBridge 的 R8 规则。
# AndroidX / Compose 的 keep 规则由各自的 consumer rules 提供；
# Application / Activity / Service 由 AGP 按清单自动保留，这里不重复写。

# 保留堆栈行号和源文件名，配合构建产物里的 mapping.txt 还原崩溃位置。
# mapping.txt 位于 app/build/outputs/mapping/release/，不要提交到仓库。
-keepattributes LineNumberTable,SourceFile
-renamesourcefileattribute SourceFile

# core 是纯 Kotlin/JVM 库，带桌面 JVM 用的 java.awt / javax.imageio 兜底编码器与解码校验；
# Android 端在 App.onCreate 里注入了 Bitmap 实现，不会走到这些兜底。
# Android 运行时没有这些类，R8 只需忽略缺失类警告。
-dontwarn java.awt.**
-dontwarn javax.imageio.**
