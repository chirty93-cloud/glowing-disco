# Magic Poser (Android)

Native Kotlin & Jetpack Compose rewrite of Magic Poser Web using OpenGL ES 3.0.

## Features
- **3D Articulated Character Models**: 6 character proportions (`1:6 Anime Girl`, `1:6 Anime Boy`, `Woman`, `Man`, `1:7 Woman`, `1:5 Girl`) with hierarchical skeletal joints and 5-finger articulated hands.
- **10 Geometric Props**: Sphere, Cube, Cone, Cylinder, Hex, Pyramid, Rectangle, Stairs, Torus, and Wall with per-axis scaling and translation.
- **Interactive 3D Gizmos & Camera**: Tap raycasting to select joints, heads, characters, props, or the directional light; 3D XYZ rotation rings and translation arrows; orbit, pinch-to-zoom, and two-finger pan.
- **25 Body Pose Presets & 30 Hand Pose Presets**: Left/right hand toggle and instant preset application.
- **16 Hairstyles + Hairless Mode**: Attach and tint 3D hair meshes on character heads.
- **Material & Lighting Studio**: HSV color sliders, material swatches, 15 skin tone swatches, Body/Hair toggles, directional light brightness, and hemisphere GI strength.
- **Scene Controls & Localization**: Full Undo/Redo history, Duplicate, Replace Model, Lock, Preview Mode, Camera Presets (Center, Perspective FOV, Left/Right/Top/Bottom/Front/Back), Ground Grid, Sky Dome, Sportswear toggle, and English / 中文 / 日本語 UI switching.


## Mesh View

Choose **Tools → Mesh View** to preview the selected built-in character in WebGL 2. Mesh View runs offline in Android System WebView. It starts with one character and its hair, colors and morphs. Use Native 3D for imported meshes and complete saved scenes. If the graphics context stops, **Retry Mesh View** creates a fresh viewer.

Tap to select a character or handle. Drag the background with one finger to orbit. Small movements while resting a finger are ignored. Spread two fingers to zoom in, pinch to zoom out, or move both together to pan. Lift both fingers before starting another orbit.

The APK bundles the matching loader, WebAssembly module and mesh archive from [magicpose-rebuild 0bba0cf](https://github.com/commummy83-blip/magicpose-rebuild/tree/0bba0cff3644936981b88f50d829889c44029f93/public/renderer). Keep these three files together when upgrading the engine.

After building, run `python3 scripts/check_mesh_viewer.py app/build/outputs/apk/debug/app-debug.apk` with Python 3.11 or later to verify the packaged assets. For a WebGL smoke test, run `node scripts/smoke_mesh_viewer.cjs` with Playwright and its Chromium browser installed. Set `CHROMIUM_PATH` to use an existing Chromium executable. The test covers worker and direct loading, a truncated archive, reload, zero-height WebView layouts, character selection, automatic morph targeting, edits after idle, lighting, the grid and WebGL context loss.

To test a built APK on Android 15, open **Actions → Android Mesh View → Run workflow**, select **mesh**, and enter the numeric run ID from the URL of a successful **Android CI** build. The emulator test installs that build’s debug APK, moves sliders and compares the rendered viewport before and after each edit. The **mesh-evidence** artifact includes screenshots and logs. Select **gestures** to test touch jitter, pinch zoom in both directions, and deliberate orbiting with the matching instrumentation APK.

## Body morphs

Select an unlocked built-in character and open **Body** in Native 3D or Mesh View. The panel opens on **Morphs** and follows the selected character automatically. Drag a slider or tap its percentage to enter a value from −100 to +100. Use **±** to switch signs. Zero keeps the original size for that region.

- Edit the chest, breasts, shoulders, waist, hips, buttocks, thighs, upper arms, and calves independently. Mesh View combines these percentages with the separate **Sculpt** sliders and limits the final adjustment for each region to −100% through +100%.
- Tap a different character to switch targets. The panel shows its name and number. **Sculpt** contains the whole-body muscle, weight, and skinny controls.
- **Reset body sizes** clears just these nine edits. **Sculpt → Reset Shape** also clears the preset, mesh overrides, and global sliders. Edits support undo, redo, duplication, and scene saves.
- Sculpted and organic bodies use tapered mesh deformation with approximate contact checks. Angular and cylindrical styles use segment scaling. Imported GLB and FBX rigs do not support this editor.

The controls follow [magicpose-rebuild](https://github.com/commummy83-blip/magicpose-rebuild/tree/0bba0cff3644936981b88f50d829889c44029f93), adapted for this app’s segmented Android renderer.

## Import and export

Use **Import → Choose files** or drop files into the viewport. For a model with external resources, select the model and companions together or use a ZIP that preserves the relative paths. Each ZIP loads one primary model. Put separate models in separate archives. The picker can open multiple ZIPs together. A standalone GLB or FBX can be up to 250 MB. Other selections and expanded ZIP contents are limited to 48 MB.

| Input | What to include |
| --- | --- |
| GLB, glTF, FBX | For rigged figures, include the skeleton and any external textures or `.bin` files. Use **Map Bones** on an imported asset to review incomplete humanoid mappings. Choose **Set as Main** to pose a figure. |
| OBJ | Include the matching `.mtl` file and diffuse textures. Use a ZIP if multiple folders contain files with the same name. |
| USD, USDA, USDC, USDZ, STL, 3MF | Use for static geometry. The USD reader loads explicit mesh points and polygon indices in the first layer. It does not evaluate scene transforms, animation, subdivision, or references to other layers. STL and 3MF import triangle geometry, including 3MF build instances. |
| Scene or standalone pose JSON | Select a JSON file on its own. A scene opens in a new project slot. Drop a pose onto the pose library or viewport to add it to saved poses. |

Importing or placing a model switches the viewport to **Native 3D**. Models arrive as props. **Map Bones** shows the current source assignments for the humanoid joints. Select a row to reassign it or choose **—** to clear it. Unmapped joints use estimated positions. The mapping is shared by instances of that model and persists on the device.

Material support includes OBJ diffuse color and `map_Kd`, glTF base color and base-color texture with `TEXCOORD_0`, and the first external FBX texture with polygon UVs. Remote resources are never fetched. Select all companion files locally.

### JSON interchange

Under **Import → Export JSON**, choose the scene or the selected character’s pose. Scene JSON stores the IDs of imported models. Keep the model files in the local library so the scene can reopen them. Use **Scenes → Export PNG** to save an image of the viewport to the gallery.

The JSON reader accepts this app’s scene and pose exports. For Atelier Pose JSON, the supported subset uses a `scene` object or top-level `characters` or `figures` array with compatible fields. Standalone poses use `joints`, `jointRotations`, or `bones`, optionally inside `pose`. Use three XYZ Euler angles in degrees per joint. For example, save the following as `turn.json` and import it into the pose library.

```json
{
  "name": "Turn",
  "pelvisOffsetY": 0,
  "joints": { "NECK": [0, 20, 0], "HEAD": [0, 10, 0] }
}
```

Compatibility with other Atelier Pose schemas has not been verified.

### Checking imports on Android

In **Actions → Android Mesh View → Run workflow**, select **imports** and enter the run ID of an **Android CI** build with both the app and instrumentation APKs. They must come from the same run because Android checks their signatures.

The Android 15 emulator loads a textured OBJ box, an ASCII FBX, a glTF with companion files, and a GLB with an embedded texture. It checks the rendered colors, reassigns a bone, poses the rig, exports a gallery PNG, and reopens the scene and pose JSON. The **import-evidence** artifact contains screenshots, exported files, and test logs.
