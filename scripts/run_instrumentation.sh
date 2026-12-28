#!/usr/bin/env bash
# The application and instrumentation APK must come from the same signed build.
set -euo pipefail

app=com.aistudio.magicposer.kqmzxv
case "$1" in
  imports)
    test_class=ModelImportTest
    folder=import-evidence
    files=(OBJ.png FBX.png GLTF.png GLB.png rig-rest.png rig-posed.png scene-restored.png gallery-export.png scene.json pose.json)
    ;;
  gestures)
    test_class=MeshGestureTest
    folder=gesture-evidence
    files=(start.png hold.png zoom.png restored.png orbit.png)
    ;;
  *) exit 2 ;;
esac
mkdir -p evidence
adb install -r apk/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w -r -e class "com.example.$test_class" \
  "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee evidence/instrumentation.txt
adb logcat -d > evidence/logcat.txt
sed -En 's/^.*I (ModelTest|GestureTest): /::notice::/p' evidence/logcat.txt

# Save partial evidence on test failures, including the first unexpected render.
adb exec-out run-as "$app" tar -cf - -C "files/$folder" . | tar -xf - -C evidence || true
if ! grep -q 'OK (1 test)' evidence/instrumentation.txt; then
  echo "::error::$(grep -E 'Error|Exception|Failure|Test.kt|failed|INSTRUMENTATION_RESULT' evidence/instrumentation.txt | head -10 | tr '\n' ' ')"
  exit 1
fi
for file in "${files[@]}"; do
  test -s "evidence/$file" || { echo "::error::Missing $1 evidence $file"; exit 1; }
done
