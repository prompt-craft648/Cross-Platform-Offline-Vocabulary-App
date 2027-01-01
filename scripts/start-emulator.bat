@echo off
chcp 65001 >nul
set JAVA_HOME=E:\Android\jdk-17
set ANDROID_SDK_ROOT=E:\Android\sdk
set ANDROID_HOME=E:\Android\sdk
set ANDROID_USER_HOME=E:\Android\android-home
set ANDROID_AVD_HOME=E:\Android\avd
echo 正在启动安卓 14 模拟器 (Beizeng_Pixel_API34)...
start "" "E:\Android\sdk\emulator\emulator.exe" -avd Beizeng_Pixel_API34 -netdelay none -netspeed full
