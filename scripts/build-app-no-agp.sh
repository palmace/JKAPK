#!/usr/bin/env bash
set -euo pipefail

PROJECT_ROOT="${1:-$HOME/download/CodeAssistProjects/JKAPK}"
cd "$PROJECT_ROOT"

OUT_DIR="$PROJECT_ROOT/build/manual-apk"
RES_COMPILED="$OUT_DIR/res-compiled"
GEN_SRC="$OUT_DIR/gen-src"
CLASSES_DIR="$OUT_DIR/classes"
DEX_DIR="$OUT_DIR/dex"
KEYSTORE_FILE="$OUT_DIR/jkapk-debug.keystore"
UNSIGNED_APK="$OUT_DIR/jkapk-app-unsigned.apk"
ALIGNED_APK="$OUT_DIR/jkapk-app-aligned.apk"
SIGNED_APK="$OUT_DIR/jkapk-app-debug.apk"

rm -rf "$RES_COMPILED" "$GEN_SRC" "$CLASSES_DIR" "$DEX_DIR" "$UNSIGNED_APK" "$ALIGNED_APK" "$SIGNED_APK"
mkdir -p "$RES_COMPILED" "$GEN_SRC" "$CLASSES_DIR" "$DEX_DIR"

ANDROID_JAR="/data/data/com.termux/files/home/Android/Sdk/platforms/android-35/android.jar"
if [[ -z "$ANDROID_JAR" ]]; then
  ANDROID_JAR="$(find "$HOME" /data/data/com.termux/files/usr -name "android.jar" 2>/dev/null | head -n 1 || true)"
fi
if [[ -z "$ANDROID_JAR" || ! -f "$ANDROID_JAR" ]]; then
  echo "ERROR: No se encontro android.jar. Exporta ANDROID_JAR=/ruta/a/android.jar" >&2
  exit 1
fi

AAPT2_BIN="${AAPT2_BIN:-$(command -v aapt2 || true)}"
if [[ -z "$AAPT2_BIN" ]]; then
  AAPT2_BIN="$(find "$HOME" /data/data/com.termux/files/usr -name "*aapt2*" -type f 2>/dev/null | head -n 1 || true)"
fi
if [[ -z "$AAPT2_BIN" || ! -x "$AAPT2_BIN" ]]; then
  echo "ERROR: No se encontro aapt2 ejecutable. Exporta AAPT2_BIN=/ruta/a/aapt2" >&2
  exit 1
fi

KOTLINC_BIN="${KOTLINC_BIN:-$(command -v kotlinc || true)}"
if [[ -z "$KOTLINC_BIN" ]]; then
  echo "ERROR: No se encontro kotlinc en PATH." >&2
  exit 1
fi

echo "[1/6] Compilando :engine..."
gradle :engine:jar --offline || gradle :engine:jar
ENGINE_JAR="$(find "$PROJECT_ROOT/engine/build/libs" -name "*.jar" ! -name "*-sources.jar" ! -name "*-javadoc.jar" | head -n 1)"
if [[ -z "$ENGINE_JAR" || ! -f "$ENGINE_JAR" ]]; then
  echo "ERROR: No se genero el JAR de :engine." >&2
  exit 1
fi

CACHE_JARS_FILE="$OUT_DIR/classpath.txt"
: > "$CACHE_JARS_FILE"
printf "%s\n" "$ENGINE_JAR" >> "$CACHE_JARS_FILE"

printf "%s\n" "$ANDROID_JAR" >> "$CACHE_JARS_FILE"

for stdlib_cand in \
  "/data/data/com.termux/files/usr/opt/gradle/lib/kotlin-stdlib-2.4.21.jar" \
  "/data/data/com.termux/files/usr/opt/kotlin/lib/kotlin-stdlib.jar"
do
  if [[ -f "$stdlib_cand" ]]; then
    printf "%s\n" "$stdlib_cand" >> "$CACHE_JARS_FILE"
    break
  fi
done

find "$HOME/.gradle/caches/modules-2/files-2.1" -name "*.jar" 2>/dev/null \
  | grep -vE "sources\.jar$|javadoc\.jar$|pom\.jar$" \
  | grep -vE '/kotlin-stdlib(-[0-9].*)?\.jar$' \
  | grep -E "kotlinx-coroutines|appcompat|material|core-ktx|core-|lifecycle|fragment|activity|annotation|collection|drawerlayout|viewpager|coordinatorlayout|r8|apksig|bcprov" \
  | grep -vE 'kotlinx-coroutines-core-jvm-1\.5\.0\.jar|kotlinx-coroutines-test-jvm-.*\.jar|/annotations-13\.0\.jar$' \
  | awk -F/ '{ if (!seen[$NF]++) print $0 }' >> "$CACHE_JARS_FILE"

# Buscar kotlin-compiler-embeddable en la cache de Gradle primero
KC_GRADLE="$PROJECT_ROOT/app/src/main/assets/kotlin-compiler-embeddable.jar"
if [[ -n "$KC_GRADLE" && -f "$KC_GRADLE" ]]; then
  printf "%s\n" "$KC_GRADLE" >> "$CACHE_JARS_FILE"
else
  # Fallback a rutas locales
  for kc_cand in \
    "$OUT_DIR/kotlin-compiler-android-no-jmx.jar" \
    "/data/data/com.termux/files/usr/opt/gradle/lib/kotlin-compiler-embeddable-2.4.21-min.jar" \
    "/data/data/com.termux/files/usr/opt/kotlin/lib/kotlin-compiler.jar"
  do
    if [[ -f "$kc_cand" ]]; then
      printf "%s\n" "$kc_cand" >> "$CACHE_JARS_FILE"
      break
    fi
  done
fi

M3_AAR_DIR="$OUT_DIR/m3-aars"
M3_RES_COMPILED="$OUT_DIR/res-m3-compiled"
M3_EXT_DIR="$OUT_DIR/m3-extracted"
mkdir -p "$M3_AAR_DIR" "$M3_RES_COMPILED" "$M3_EXT_DIR"

if [[ -f "$M3_AAR_DIR/material-1.12.0.aar" && ! -d "$M3_EXT_DIR/material-1.12.0" ]]; then
  unzip -qo "$M3_AAR_DIR/material-1.12.0.aar" -d "$M3_EXT_DIR/material-1.12.0"
fi

# Deduplicacion automatica por artefacto (conserva la version mas alta)
DEDUP_PY_HELPER="$(python3 - << 'DEDUP_EOF'
import os, re

raw = os.environ.get("RAW_EXTRA_JARS", "")
items = [line.strip().rstrip("\\").strip() for line in raw.splitlines() if line.strip().rstrip("\\").strip()]

def ver_key(v):
    parts = []
    for tok in re.split(r"[.-]", v):
        if tok.isdigit():
            parts.append((0, int(tok), tok))
        elif tok.startswith("alpha"):
            parts.append((1, -3, tok))
        elif tok.startswith("beta"):
            parts.append((1, -2, tok))
        elif tok.startswith("rc"):
            parts.append((1, -1, tok))
        else:
            parts.append((1, 0, tok))
    return tuple(parts)

ver_pat = re.compile(r"^(.*)-(\d+\.\d+(?:\.\d+)?(?:-[A-Za-z0-9.]+)?)$")
best, order, other = {}, [], []

for item in items:
    mm = re.search(r"\$M3_EXT_DIR/([^/]+)/", item)
    if not mm:
        if item not in other:
            other.append(item)
        continue
    vm = ver_pat.match(mm.group(1))
    if not vm:
        if item not in other:
            other.append(item)
        continue
    art, ver = vm.group(1), vm.group(2)
    key = "collection" if art in ("collection", "collection-jvm") else art
    if key not in best or ver_key(ver) >= ver_key(best[key][0]):
        if key not in best:
            order.append(key)
        best[key] = (ver, item)

print("\n".join(other + [best[k][1] for k in order]))
DEDUP_EOF
)"

for extra_jar in \
  "$M3_EXT_DIR/appcompat-1.7.0/classes.jar" \
  "$M3_EXT_DIR/appcompat-resources-1.7.0/classes.jar" \
  "$M3_EXT_DIR/interpolator-1.0.0/classes.jar" \
  "$M3_EXT_DIR/core-1.13.1/classes.jar" \
  "$M3_EXT_DIR/drawerlayout-1.2.0/classes.jar" \
  "$M3_EXT_DIR/cardview-1.0.0/classes.jar" \
  "$M3_EXT_DIR/coordinatorlayout-1.2.0/classes.jar" \
  "$M3_EXT_DIR/constraintlayout-2.1.4/classes.jar" \
  "$M3_EXT_DIR/collection-1.4.2/jars/collection-jvm-1.4.2.jar" \
  "$M3_EXT_DIR/vectordrawable-1.2.0/classes.jar" \
  "$M3_EXT_DIR/emoji2-views-helper-1.4.0/classes.jar" \
  "$M3_EXT_DIR/emoji2-1.4.0/classes.jar" \
  "$M3_EXT_DIR/emoji2-emojipicker-1.4.0/classes.jar" \
  "$M3_EXT_DIR/emoji2-bundled-1.4.0/classes.jar" \
  "$M3_EXT_DIR/emoji2-views-1.4.0/classes.jar" \
  "$M3_EXT_DIR/annotation-1.6.0/jars/annotation-1.6.0.jar" \
  "$M3_EXT_DIR/lifecycle-process-2.6.2/classes.jar" \
  "$M3_EXT_DIR/startup-runtime-1.1.1/classes.jar" \
  "$M3_EXT_DIR/activity-1.8.0/classes.jar" \
  "$M3_EXT_DIR/dynamicanimation-1.0.0/classes.jar" \
  "$M3_EXT_DIR/annotation-experimental-1.4.0/classes.jar" \
  "$M3_EXT_DIR/fragment-1.5.4/classes.jar" \
  "$M3_EXT_DIR/lifecycle-runtime-2.6.2/classes.jar" \
  "$M3_EXT_DIR/recyclerview-1.2.1/classes.jar" \
  "$M3_EXT_DIR/resourceinspection-annotation-1.0.1/jars/resourceinspection-annotation-1.0.1.jar" \
  "$M3_EXT_DIR/transition-1.5.0/classes.jar" \
  "$M3_EXT_DIR/viewpager2-1.0.0/classes.jar" \
  "$M3_EXT_DIR/core-ktx-1.13.0/classes.jar" \
  "$M3_EXT_DIR/cursoradapter-1.0.0/classes.jar" \
  "$M3_EXT_DIR/lifecycle-viewmodel-2.6.2/classes.jar" \
  "$M3_EXT_DIR/profileinstaller-1.3.1/classes.jar" \
  "$M3_EXT_DIR/savedstate-1.2.1/classes.jar" \
  "$M3_EXT_DIR/vectordrawable-animated-1.1.0/classes.jar" \
  "$M3_EXT_DIR/versionedparcelable-1.1.1/classes.jar" \
  "$M3_EXT_DIR/tracing-1.0.0/classes.jar" \
  "$M3_EXT_DIR/activity-compose-1.8.0/classes.jar" \
  "$M3_EXT_DIR/activity-ktx-1.8.0/classes.jar" \
  "$M3_EXT_DIR/lifecycle-viewmodel-savedstate-2.6.2/classes.jar" \
  "$M3_EXT_DIR/customview-1.1.0/classes.jar" \
  "$M3_EXT_DIR/constraintlayout-solver-2.0.1/jars/constraintlayout-solver-2.0.1.jar" \
  "$M3_EXT_DIR/legacy-support-core-utils-1.0.0/classes.jar" \
  "$M3_EXT_DIR/viewpager-1.0.0/classes.jar" \
  "$M3_EXT_DIR/loader-1.0.0/classes.jar" \
  "$M3_EXT_DIR/lifecycle-livedata-core-2.6.2/classes.jar" \
  "$M3_EXT_DIR/lifecycle-common-2.6.2/jars/lifecycle-common-2.6.2.jar" \
  "$M3_EXT_DIR/core-common-2.2.0/jars/core-common-2.2.0.jar" \
  "$M3_EXT_DIR/legacy-support-core-ui-1.0.0/classes.jar" \
  "$M3_EXT_DIR/transition-ktx-1.5.0/classes.jar" \
  "$M3_EXT_DIR/core-testing-1.13.0/classes.jar" \
  "$M3_EXT_DIR/concurrent-futures-1.1.0/jars/concurrent-futures-1.1.0.jar" \
  "$M3_EXT_DIR/lifecycle-common-java8-2.6.2/jars/lifecycle-common-java8-2.6.2.jar" \
  "$M3_EXT_DIR/lifecycle-compiler-2.6.2/jars/lifecycle-compiler-2.6.2.jar" \
  "$M3_EXT_DIR/lifecycle-livedata-2.6.2/classes.jar" \
  "$M3_EXT_DIR/lifecycle-livedata-core-ktx-2.6.2/classes.jar" \
  "$M3_EXT_DIR/lifecycle-livedata-ktx-2.6.2/classes.jar" \
  "$M3_EXT_DIR/lifecycle-reactivestreams-2.6.2/classes.jar" \
  "$M3_EXT_DIR/lifecycle-reactivestreams-ktx-2.6.2/classes.jar" \
  "$M3_EXT_DIR/lifecycle-runtime-compose-2.6.2/classes.jar" \
  "$M3_EXT_DIR/lifecycle-runtime-ktx-2.6.2/classes.jar" \
  "$M3_EXT_DIR/lifecycle-runtime-testing-2.6.2/classes.jar" \
  "$M3_EXT_DIR/lifecycle-service-2.6.2/classes.jar" \
  "$M3_EXT_DIR/lifecycle-viewmodel-compose-2.6.2/classes.jar" \
  "$M3_EXT_DIR/lifecycle-viewmodel-ktx-2.6.2/classes.jar" \
  "$M3_EXT_DIR/core-runtime-2.2.0/classes.jar" \
  "$M3_EXT_DIR/savedstate-ktx-1.2.1/classes.jar" \
  "$M3_EXT_DIR/runtime-1.0.1/classes.jar" \
  "$M3_EXT_DIR/runtime-saveable-1.0.1/classes.jar" \
  "$M3_EXT_DIR/ui-1.0.1/classes.jar" \
  "$M3_EXT_DIR/documentfile-1.0.0/classes.jar" \
  "$M3_EXT_DIR/localbroadcastmanager-1.0.0/classes.jar" \
  "$M3_EXT_DIR/print-1.0.0/classes.jar" \
  "$M3_EXT_DIR/slidingpanelayout-1.0.0/classes.jar" \
  "$M3_EXT_DIR/swiperefreshlayout-1.0.0/classes.jar" \
  "$M3_EXT_DIR/asynclayoutinflater-1.0.0/classes.jar" \
  "$M3_EXT_DIR/autofill-1.0.0/classes.jar" \
  "$M3_EXT_DIR/material-1.12.0/classes.jar"
do
  if [[ -f "$extra_jar" ]]; then
    printf "%s\n" "$extra_jar" >> "$CACHE_JARS_FILE"
  fi
done

CLASSPATH="$(paste -sd: "$CACHE_JARS_FILE")"

EXTRA_FLAT_ARGS=()
for extra_res_pair in \
  "appcompat:$PROJECT_ROOT/app/libs/appcompat-extracted/res" \
  "appcompat-resources:$M3_EXT_DIR/appcompat-resources-1.6.1/res" \
  "core:$M3_EXT_DIR/core-1.13.1/res" \
  "drawerlayout:$M3_EXT_DIR/drawerlayout-1.2.0/res" \
  "cardview:$M3_EXT_DIR/cardview-1.0.0/res" \
  "coordinatorlayout:$M3_EXT_DIR/coordinatorlayout-1.2.0/res" \
  "constraintlayout:$M3_EXT_DIR/constraintlayout-2.1.4/res" \
  "material112:$M3_EXT_DIR/material-1.12.0/res"
do
  tag="${extra_res_pair%%:*}"
  rdir="${extra_res_pair#*:}"
  if [[ -d "$rdir" ]]; then
    out_sub="$M3_RES_COMPILED/$tag"
    mkdir -p "$out_sub"
    while IFS= read -r -d '' rfile; do
      "$AAPT2_BIN" compile -o "$out_sub" "$rfile"
    done < <(find "$rdir" -type f -print0)
    while IFS= read -r -d '' ffile; do
      EXTRA_FLAT_ARGS+=("-R" "$ffile")
    done < <(find "$out_sub" -name "*.flat" -print0)
  fi
done

echo "[2/6] Compilando recursos con aapt2..."
while IFS= read -r -d '' res_file; do
  "$AAPT2_BIN" compile -o "$RES_COMPILED" "$res_file"
done < <(find "$PROJECT_ROOT/app/src/main/res" -type f -print0)

FLAT_RES_ARGS=()
while IFS= read -r -d '' flat_file; do
  FLAT_RES_ARGS+=("-R" "$flat_file")
done < <(find "$RES_COMPILED" -name "*.flat" -print0)

LINKED_APK="$OUT_DIR/linked.apk"
rm -f "$LINKED_APK"
"$AAPT2_BIN" link \
  -I "$ANDROID_JAR" \
  --manifest "$PROJECT_ROOT/app/src/main/AndroidManifest.xml" \
  --version-code 1 \
  --version-name "1.0" \
  --min-sdk-version 24 \
  --target-sdk-version 35 \
  --java "$GEN_SRC" \
  --auto-add-overlay \
  --custom-package "com.palmace.jkapk.app" \
  --extra-packages "androidx.appcompat.resources:androidx.core:androidx.appcompat:com.google.android.material:androidx.drawerlayout:androidx.cardview:androidx.coordinatorlayout:androidx.constraintlayout" \
  -o "$LINKED_APK" \
  "${FLAT_RES_ARGS[@]}" \
  "${EXTRA_FLAT_ARGS[@]}"

R_JAVA_FILES=()
while IFS= read -r -d '' rj; do
  R_JAVA_FILES+=("$rj")
done < <(find "$GEN_SRC" -name "*.java" -print0)

if [[ ${#R_JAVA_FILES[@]} -gt 0 ]]; then
  javac -source 17 -target 17 -cp "$CLASSPATH" -d "$CLASSES_DIR" "${R_JAVA_FILES[@]}"
fi

echo "[3/6] Compilando Kotlin de :app..."
KT_FILES=()
while IFS= read -r -d '' kt; do
  KT_FILES+=("$kt")
done < <(find "$PROJECT_ROOT/app/src/main/kotlin" -name "*.kt" -print0)

"$KOTLINC_BIN" \
  -jvm-target 17 \
  -no-stdlib \
  -cp "$CLASSPATH:$CLASSES_DIR" \
  -d "$CLASSES_DIR" \
  "${KT_FILES[@]}"

echo "[4/6] Generando classes.dex..."
D8_BIN="${D8_BIN:-$(command -v d8 || true)}"
R8_JAR="$(find "$HOME/.gradle/caches/modules-2/files-2.1" -path "*/com.android.tools/r8/*/*.jar" | head -n 1 || true)"

mkdir -p "$CLASSES_DIR/META-INF/services"
printf '%s\n' "com.palmace.jkapk.app.coroutines.AndroidMainDispatcherFactory" > "$CLASSES_DIR/META-INF/services/kotlinx.coroutines.internal.MainDispatcherFactory"
APP_CLASSES_JAR="$OUT_DIR/app_classes.jar"
rm -f "$APP_CLASSES_JAR"
(
  cd "$CLASSES_DIR" || exit 1
  class_files=()
  while IFS= read -r -d '' cf; do
    class_files+=("${cf#./}")
  done < <(find . -name "*.class" -print0)
  if [[ ${#class_files[@]} -gt 0 ]]; then
    if [[ -f "META-INF/services/kotlinx.coroutines.internal.MainDispatcherFactory" ]]; then
      jar cf "$APP_CLASSES_JAR" "${class_files[@]}" META-INF/services/kotlinx.coroutines.internal.MainDispatcherFactory
    else
      jar cf "$APP_CLASSES_JAR" "${class_files[@]}"
    fi
  else
    echo "ERROR: No se generaron archivos .class en $CLASSES_DIR" >&2
    exit 1
  fi
)

DEX_INPUTS=("$APP_CLASSES_JAR" "$ENGINE_JAR")
for _m3_jar in \
  "$M3_EXT_DIR/appcompat-1.7.0/classes.jar" \
  "$M3_EXT_DIR/interpolator-1.0.0/classes.jar" \
  "$M3_EXT_DIR/core-1.13.1/classes.jar" \
  "$M3_EXT_DIR/drawerlayout-1.2.0/classes.jar" \
  "$M3_EXT_DIR/cardview-1.0.0/classes.jar" \
  "$M3_EXT_DIR/coordinatorlayout-1.2.0/classes.jar" \
  "$M3_EXT_DIR/constraintlayout-2.1.4/classes.jar" \
  "$M3_EXT_DIR/material-1.12.0/classes.jar"
do
  if [[ -f "$_m3_jar" ]]; then
    DEX_INPUTS+=("$_m3_jar")
  fi
done
if [[ -n "$R8_JAR" && -f "$R8_JAR" ]]; then
  DEX_INPUTS+=("$R8_JAR")
fi
# compose-compiler-plugin.jar va solo en assets, no en classes*.dex
while IFS= read -r jar_line; do
  case "$jar_line" in
    "$ENGINE_JAR"|"$ANDROID_JAR"|*kotlin-compiler-embeddable*|*compose-compiler-plugin*|*/r8-*.jar) ;;
    *) DEX_INPUTS+=("$jar_line") ;;
  esac
done < "$CACHE_JARS_FILE"

DEDUP_DEX_INPUTS=()
declare -A SEEN_DEX=()
for dex_item in "${DEX_INPUTS[@]}"; do
  if [[ -n "$dex_item" && -f "$dex_item" && -z "${SEEN_DEX[$dex_item]:-}" ]]; then
    SEEN_DEX["$dex_item"]=1
    DEDUP_DEX_INPUTS+=("$dex_item")
  fi
done
DEX_INPUTS=("${DEDUP_DEX_INPUTS[@]}")

if [[ -n "$D8_BIN" ]]; then
  "$D8_BIN" --min-api 26 --lib "$ANDROID_JAR" --output "$DEX_DIR" "${DEX_INPUTS[@]}"
elif [[ -n "$R8_JAR" ]]; then
  java -cp "$R8_JAR" com.android.tools.r8.D8 --min-api 26 --lib "$ANDROID_JAR" --output "$DEX_DIR" "${DEX_INPUTS[@]}"
else
  echo "ERROR: No se encontro ni d8 ni r8.jar para generar classes.dex." >&2
  exit 1
fi

echo "[5/6] Empaquetando APK..."
cp "$LINKED_APK" "$UNSIGNED_APK"

if [[ -d "$PROJECT_ROOT/app/src/main/jniLibs" ]] && find "$PROJECT_ROOT/app/src/main/jniLibs" -type f | grep -q .; then
  JNI_STAGE="$OUT_DIR/jni-stage/lib"
  rm -rf "$OUT_DIR/jni-stage"
  mkdir -p "$JNI_STAGE"
  cp -r "$PROJECT_ROOT/app/src/main/jniLibs/." "$JNI_STAGE/"
  (cd "$OUT_DIR/jni-stage" && zip -qr0 "$UNSIGNED_APK" lib)
fi

if [[ -d "$PROJECT_ROOT/app/src/main/assets" && -n "$(ls -A "$PROJECT_ROOT/app/src/main/assets" 2>/dev/null || true)" ]]; then
  (cd "$PROJECT_ROOT/app/src/main" && zip -qr0 "$UNSIGNED_APK" assets)
fi

(cd "$DEX_DIR" && zip -qj "$UNSIGNED_APK" classes*.dex)

ZIPALIGN_BIN="${ZIPALIGN_BIN:-$(command -v zipalign || true)}"
APK_TO_SIGN="$UNSIGNED_APK"
if [[ -n "$ZIPALIGN_BIN" ]]; then
  "$ZIPALIGN_BIN" -f -p 4 "$UNSIGNED_APK" "$ALIGNED_APK"
  APK_TO_SIGN="$ALIGNED_APK"
fi

if [[ -f "$CLASSES_DIR/META-INF/services/kotlinx.coroutines.internal.MainDispatcherFactory" ]]; then
  for _apk in "$OUT_DIR/jkapk-app-unsigned.apk" "$OUT_DIR/jkapk-app-aligned.apk" "$OUT_DIR/jkapk-app-debug.apk"; do
    if [[ -f "$_apk" ]]; then
      (
        cd "$CLASSES_DIR" &&         (zip -q "$_apk" META-INF/services/kotlinx.coroutines.internal.MainDispatcherFactory 2>/dev/null || jar uf "$_apk" META-INF/services/kotlinx.coroutines.internal.MainDispatcherFactory 2>/dev/null || true)
      )
    fi
  done
fi
echo "[6/6] Firmando APK..."
if [[ ! -f "$KEYSTORE_FILE" ]]; then
  keytool -genkeypair \
    -keystore "$KEYSTORE_FILE" \
    -storepass "jkapkdebug" \
    -keypass "jkapkdebug" \
    -alias "jkapkdebug" \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=JKAPK, OU=Dev, O=Palmace, L=Maripa, S=Bolivar, C=VE"
fi

APKSIGNER_BIN="${APKSIGNER_BIN:-$(command -v apksigner || true)}"
APKSIG_JAR="$(find "$HOME/.gradle/caches/modules-2/files-2.1" -path "*/com.android.tools.build/apksig/*/*.jar" | head -n 1 || true)"

if [[ -n "$APKSIGNER_BIN" ]]; then
  "$APKSIGNER_BIN" sign \
    --ks "$KEYSTORE_FILE" \
    --ks-key-alias "jkapkdebug" \
    --ks-pass "pass:jkapkdebug" \
    --key-pass "pass:jkapkdebug" \
    --out "$SIGNED_APK" \
    "$APK_TO_SIGN"
elif [[ -n "$APKSIG_JAR" ]]; then
  cp "$APK_TO_SIGN" "$SIGNED_APK"
  jarsigner -keystore "$KEYSTORE_FILE" -storepass "jkapkdebug" -keypass "jkapkdebug" "$SIGNED_APK" "jkapkdebug"
else
  echo "ERROR: No se encontro apksigner ni jarsigner para firmar el APK." >&2
  exit 1
fi

# Copiar solo a /sdcard/Download (sin subcarpetas, sin duplicados)
cp -f "$SIGNED_APK" "/sdcard/Download/jkapk-app-debug.apk"
echo "APK copiado a: /sdcard/Download/jkapk-app-debug.apk"
echo "APK listo en: $SIGNED_APK"

cp -f "$SIGNED_APK" "/sdcard/Download/jkapk-app-debug.apk" 2>/dev/null || true
mkdir -p "$HOME/storage/downloads" && cp -f "$SIGNED_APK" "$HOME/storage/downloads/jkapk-app-debug.apk" 2>/dev/null || true

# Verificacion automatica de clases criticas de Material 3 / Emoji2 en los DEX
if [ -f "build/manual-apk/jkapk-app-debug.apk" ]; then
  python3 - << 'VERIFY_EOF'
import zipfile
from pathlib import Path

apk_path = Path("build/manual-apk/jkapk-app-debug.apk")
with zipfile.ZipFile(apk_path) as zf:
    dex_names = sorted(n for n in zf.namelist() if n.startswith("classes") and n.endswith(".dex"))
    all_dex = b"".join(zf.read(n) for n in dex_names)

emoji_cnt = all_dex.count(b"EmojiCompat")
til_cnt = all_dex.count(b"TextInputLayout")
print(f"[Verify DEX] EmojiCompat={emoji_cnt} | TextInputLayout={til_cnt} | dex_files={len(dex_names)}")
if emoji_cnt == 0:
    raise SystemExit("ERROR: EmojiCompat no encontrado en los DEX del APK.")
VERIFY_EOF
fi
