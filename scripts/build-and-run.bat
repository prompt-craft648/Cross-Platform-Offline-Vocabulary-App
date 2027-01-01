@echo off
chcp 65001 >nul
set JAVA_HOME=E:\Android\jdk-17
set ANDROID_SDK_ROOT=E:\Android\sdk
set ANDROID_HOME=E:\Android\sdk
set ANDROID_USER_HOME=E:\Android\android-home
set ANDROID_AVD_HOME=E:\Android\avd
set GRADLE_USER_HOME=E:\Android\gradle-home
set PATH=E:\Android\jdk-17\bin;E:\Android\gradle-8.11.1\bin;E:\Android\sdk\platform-tools;%PATH%

cd /d E:\Projects\word-app-android
echo [1/3] 编译 Debug APK (含 x86_64 模拟器原生架构 + 离线 IPA 神经语音)...
call gradle assembleDebug
if errorlevel 1 exit /b 1

echo [2/3] 安装到正在运行的安卓模拟器...
adb install -r app\build\outputs\apk\debug\app-debug.apk
if errorlevel 1 exit /b 1

echo [3/3] 启动「倍增词典」...
adb shell am start -n com.beizeng.wordapp/.MainActivity
echo 已启动！
