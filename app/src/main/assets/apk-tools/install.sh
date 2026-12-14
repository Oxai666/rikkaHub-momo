#!/bin/sh
# APK 分析工具链安装脚本。
# 输入：/tmp/apk-tools 里的 5 个官方 artifact + cstool.py + file_editor.py
# 输出：/opt/eta/apk-analysis/current/{bin,lib,jadx}、/usr/local/bin 软链、/.eta-apk-analysis-ready
set -e

SRC=/tmp/apk-tools
ROOT=/opt/eta/apk-analysis
T="$ROOT/current.installing"
BIN=/usr/local/bin
export DEBIAN_FRONTEND=noninteractive

echo "[1/5] 依赖"
if ! command -v java >/dev/null 2>&1 || ! command -v unzip >/dev/null 2>&1; then
  apt-get update -qq >/dev/null 2>&1 || true
  apt-get install -y --no-install-recommends \
    openjdk-17-jdk-headless python3 python3-capstone unzip binutils >/dev/null 2>&1 || true
fi
command -v java >/dev/null 2>&1 || { echo JAVA_MISSING; exit 81; }
command -v unzip >/dev/null 2>&1 || { echo UNZIP_MISSING; exit 82; }

echo "[2/5] 解包"
rm -rf "$T"
mkdir -p "$T/bin" "$T/lib" "$T/jadx/bin" "$T/jadx/lib" "$T/licenses"

rm -rf "$SRC/jadx-unzip"
mkdir -p "$SRC/jadx-unzip"
unzip -o -q "$SRC/jadx-1.5.6.zip" bin/jadx lib/jadx-1.5.6-all.jar LICENSE -d "$SRC/jadx-unzip" \
  || { echo JADX_UNZIP_FAILED; exit 64; }
cp "$SRC/jadx-unzip/bin/jadx" "$T/jadx/bin/jadx"
cp "$SRC/jadx-unzip/lib/jadx-1.5.6-all.jar" "$T/jadx/lib/jadx-1.5.6-all.jar"
cp "$SRC/jadx-unzip/LICENSE" "$T/licenses/jadx-LICENSE" 2>/dev/null || true

cp "$SRC/apktool_3.0.3.jar" "$T/lib/apktool.jar"
cp "$SRC/APKEditor-1.4.9.jar" "$T/lib/APKEditor-1.4.9.jar"
cp "$SRC/smali-3.0.10-fat-release.jar" "$T/lib/smali-3.0.10-fat-release.jar"
cp "$SRC/baksmali-3.0.10-fat-release.jar" "$T/lib/baksmali-3.0.10-fat-release.jar"
cp "$SRC/cstool.py" "$T/lib/cstool.py"
cp "$SRC/file_editor.py" "$T/lib/file_editor.py"

echo "[3/5] 包装脚本"
cat > "$T/bin/java" <<'WRAP'
#!/bin/sh
exec /usr/bin/java "$@"
WRAP

cat > "$T/bin/apktool" <<'WRAP'
#!/bin/sh
case "${1:-}" in
  b|build)
    apk_tool_aapt2=$(command -v aapt2) || {
      echo "APKTOOL_AAPT2_MISSING: install aapt2 to rebuild resources" >&2
      exit 64
    }
    shift
    exec java -jar /opt/eta/apk-analysis/current/lib/apktool.jar build --aapt "$apk_tool_aapt2" "$@"
    ;;
esac
exec java -jar /opt/eta/apk-analysis/current/lib/apktool.jar "$@"
WRAP

cat > "$T/bin/apkeditor" <<'WRAP'
#!/bin/sh
exec java -jar /opt/eta/apk-analysis/current/lib/APKEditor-1.4.9.jar "$@"
WRAP

cat > "$T/bin/smali" <<'WRAP'
#!/bin/sh
exec java -jar /opt/eta/apk-analysis/current/lib/smali-3.0.10-fat-release.jar "$@"
WRAP

cat > "$T/bin/baksmali" <<'WRAP'
#!/bin/sh
exec java -jar /opt/eta/apk-analysis/current/lib/baksmali-3.0.10-fat-release.jar "$@"
WRAP

cat > "$T/bin/cstool" <<'WRAP'
#!/bin/sh
if [ -x /usr/bin/cstool ]; then
  exec /usr/bin/cstool "$@"
fi
exec /usr/bin/python3 /opt/eta/apk-analysis/current/lib/cstool.py "$@"
WRAP

cat > "$T/bin/file_editor" <<'WRAP'
#!/bin/sh
exec /usr/bin/python3 /opt/eta/apk-analysis/current/lib/file_editor.py "$@"
WRAP

chmod 0755 "$T/bin/java" "$T/bin/apktool" "$T/bin/apkeditor" "$T/bin/smali" \
  "$T/bin/baksmali" "$T/bin/cstool" "$T/bin/file_editor" "$T/jadx/bin/jadx"

echo "[4/5] 切换 current"
rm -rf "$ROOT/previous"
if [ -d "$ROOT/current" ]; then mv "$ROOT/current" "$ROOT/previous"; fi
mv "$T" "$ROOT/current"

for n in java apktool apkeditor smali baksmali cstool file_editor; do
  rm -f "$BIN/$n"
  ln -sf "/opt/eta/apk-analysis/current/bin/$n" "$BIN/$n"
done
rm -f "$BIN/jadx"
ln -sf /opt/eta/apk-analysis/current/jadx/bin/jadx "$BIN/jadx"

echo "[5/5] marker"
cat > /.eta-apk-analysis-ready <<'MARK'
profile=2
jadx=1.5.6
apktool=3.0.3
apkeditor=1.4.9
smali=3.0.10
MARK
chmod 0644 /.eta-apk-analysis-ready

echo "[verify]"
java -version >/dev/null 2>&1 || { echo VERIFY_JAVA_FAILED; exit 81; }
jadx --version >/dev/null 2>&1 || { echo VERIFY_JADX_FAILED; exit 82; }
apktool --version >/dev/null 2>&1 || { echo VERIFY_APKTOOL_FAILED; exit 83; }
smali --version >/dev/null 2>&1 || { echo VERIFY_SMALI_FAILED; exit 84; }
baksmali --version >/dev/null 2>&1 || { echo VERIFY_BAKSMALI_FAILED; exit 85; }
cstool arm64 c0035fd6 1000 >/dev/null 2>&1 || { echo VERIFY_CSTOOL_FAILED; exit 88; }
file_editor --help >/dev/null 2>&1 || { echo VERIFY_FILE_EDITOR_FAILED; exit 89; }

echo APK_TOOLS_READY
