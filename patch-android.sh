#!/usr/bin/env bash
set -euo pipefail

PKG_DIR="android/app/src/main/java/com/future/rased"
mkdir -p "$PKG_DIR"
rm -f "$PKG_DIR/MainActivity.java"

cp MainActivity.kt ReceiptParser.kt ReceiptOcrEngine.kt ReceiptWatchWorker.kt RasedReceiptPlugin.kt "$PKG_DIR/"

# Download Arabic & English Tesseract fast traineddata into assets for 100% offline OCR inside the APK
TESS_DIR="android/app/src/main/assets/tessdata"
mkdir -p "$TESS_DIR"
echo "Downloading ara.traineddata & eng.traineddata..."
curl -fsSL "https://github.com/tesseract-ocr/tessdata_fast/raw/main/ara.traineddata" -o "$TESS_DIR/ara.traineddata"
curl -fsSL "https://github.com/tesseract-ocr/tessdata_fast/raw/main/eng.traineddata" -o "$TESS_DIR/eng.traineddata"

# Patch AndroidManifest.xml with MediaStore & boot permissions
MANIFEST="android/app/src/main/AndroidManifest.xml"
python3 - "$MANIFEST" << 'PY'
import sys
p = sys.argv[1]
txt = open(p, encoding='utf-8').read()
perms = '''
    <uses-permission android:name="android.permission.READ_MEDIA_IMAGES" />
    <uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE" android:maxSdkVersion="32" />
    <uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
'''
if 'READ_MEDIA_IMAGES' not in txt:
    txt = txt.replace('<uses-permission android:name="android.permission.INTERNET" />',
                      '<uses-permission android:name="android.permission.INTERNET" />\n' + perms)
open(p, 'w', encoding='utf-8').write(txt)
PY

# Patch android/app/build.gradle to enable Kotlin + Tesseract4Android + WorkManager + Coroutines
APP_GRADLE="android/app/build.gradle"
python3 - "$APP_GRADLE" << 'PY'
import sys
p = sys.argv[1]
txt = open(p, encoding='utf-8').read()
if "kotlin-android" not in txt:
    txt = txt.replace("apply plugin: 'com.android.application'",
                      "apply plugin: 'com.android.application'\napply plugin: 'org.jetbrains.kotlin.android'")
if "kotlinOptions" not in txt:
    txt = txt.replace("compileOptions {",
                      "kotlinOptions {\n        jvmTarget = '17'\n    }\n    compileOptions {")
extra_deps = """
    implementation 'cz.adaptech.tesseract4android:tesseract4android:4.7.0'
    implementation 'androidx.work:work-runtime-ktx:2.9.1'
    implementation 'org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1'
"""
if "tesseract4android" not in txt:
    txt = txt.replace("dependencies {", "dependencies {" + extra_deps)
open(p, 'w', encoding='utf-8').write(txt)
PY

# Ensure root build.gradle declares Kotlin Gradle plugin classpath
ROOT_GRADLE="android/build.gradle"
python3 - "$ROOT_GRADLE" << 'PY'
import sys
p = sys.argv[1]
txt = open(p, encoding='utf-8').read()
if "kotlin-gradle-plugin" not in txt:
    txt = txt.replace("dependencies {",
                      "dependencies {\n        classpath 'org.jetbrains.kotlin:kotlin-gradle-plugin:1.9.24'")
open(p, 'w', encoding='utf-8').write(txt)
PY

echo "Native OCR + MediaStore Watcher patched successfully!"
