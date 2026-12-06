#!/usr/bin/env python3
"""Build an unsigned, standalone IPC test APK from an already-built Hex debug APK."""
import argparse
import os
from pathlib import Path
import subprocess
import zipfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--stdlib", required=True, type=Path, help="Kotlin stdlib JAR from the Gradle dependency cache")
parser.add_argument("--output", required=True, type=Path, help="Temporary output directory outside the repository")
args = parser.parse_args()
root = Path(__file__).resolve().parents[3]
sdk = Path(os.environ["ANDROID_HOME"])
jdk = Path(os.environ["JAVA_HOME"])
android = sdk / "platforms/android-36/android.jar"
tools = sdk / "build-tools/36.0.0"
out = args.output.resolve()
for directory in (out, out / "classes", out / "dex"):
    directory.mkdir(parents=True, exist_ok=True)


def run(*command):
    subprocess.run([str(item) for item in command], check=True)


classpath = os.pathsep.join(map(str, (android, args.stdlib, root / "android/app/build/tmp/kotlin-classes/debug")))
run(jdk / "bin/javac", "-cp", classpath, "-d", out / "classes", Path(__file__).with_name("IpcCheck.java"))
run(tools / "d8", "--lib", android, "--classpath", args.stdlib, "--output", out / "dex",
    *list((out / "classes").rglob("*.class")))
(out / "AndroidManifest.xml").write_text('''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="ly.anoma.hex.gboardprobe">
<uses-sdk android:minSdkVersion="26" android:targetSdkVersion="36" />
<queries><package android:name="com.google.android.inputmethod.latin" /></queries>
<application android:label="Hex decoder test" android:allowBackup="false" android:debuggable="true">
<service android:name="ly.anoma.hex.typing.GboardService" android:process=":gboard" android:exported="false" />
</application>
<instrumentation android:name="ly.anoma.hex.typing.IpcCheck" android:targetPackage="ly.anoma.hex.gboardprobe" />
</manifest>''')
run(tools / "aapt2", "link", "-I", android, "--manifest", out / "AndroidManifest.xml", "-o", out / "test-unaligned.apk")
with zipfile.ZipFile(root / "android/app/build/outputs/apk/debug/app-debug.apk") as apk:
    with zipfile.ZipFile(out / "test-unaligned.apk", "a") as target:
        dex = [name for name in apk.namelist() if name.endswith(".dex")]
        for name in dex:
            target.writestr(name, apk.read(name))
        target.writestr(f"classes{len(dex) + 1}.dex", (out / "dex/classes.dex").read_bytes())
run(tools / "zipalign", "-f", "4", out / "test-unaligned.apk", out / "test-unsigned.apk")
print(out / "test-unsigned.apk")
