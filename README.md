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


## Body morphs

Select an unlocked built-in character and open **Body → Morphs**. Drag a slider or tap its percentage to enter a value from −100 to +100. Use **±** to switch signs. Zero keeps the original size for that region.

- Edit the chest, breasts, shoulders, waist, hips, buttocks, thighs, upper arms, and calves independently.
- The panel stays locked to the displayed character while open. Tap another character and choose **Lock selected** to switch targets.
- **Reset body sizes** clears just these nine edits. **Sculpt → Reset Shape** also clears the preset, mesh overrides, and global sliders. Edits support undo, redo, duplication, and scene saves.
- Sculpted and organic bodies use tapered mesh deformation with approximate contact checks. Angular and cylindrical styles use segment scaling. Imported GLB and FBX rigs do not support this editor.

The controls follow [magicpose-rebuild](https://github.com/commummy83-blip/magicpose-rebuild/tree/0bba0cff3644936981b88f50d829889c44029f93), adapted for this app’s segmented Android renderer.

## Import and export

Use **Import → Choose files** or drop files into the viewport. For a model with external resources, select the model and companions together or use a ZIP that preserves the relative paths. Each ZIP loads one primary model. Put separate models in separate archives. The picker can open multiple ZIPs together. The limit is 48 MB for the selection and 48 MB for expanded ZIP contents.

| Input | What to include |
| --- | --- |
| GLB, glTF, FBX | For rigged figures, include the skeleton and any external textures or `.bin` files. Use **Map Bones** on an imported asset to review incomplete humanoid mappings. Choose **Set as Main** to pose a figure. |
| OBJ | Include the matching `.mtl` file and diffuse textures. Use a ZIP if multiple folders contain files with the same name. |
| USD, USDA, USDC, USDZ, STL, 3MF | Use for static geometry. The USD reader loads explicit mesh points and polygon indices in the first layer. It does not evaluate scene transforms, animation, subdivision, or references to other layers. STL and 3MF import triangle geometry, including 3MF build instances. |
| Scene or standalone pose JSON | Select a JSON file on its own. A scene opens in a new project slot. Drop a pose onto the pose library or viewport to add it to saved poses. |

Models arrive as props. **Map Bones** shows the current source assignments for the humanoid joints. Select a row to reassign it or choose **—** to clear it. Unmapped joints use estimated positions. The mapping is shared by instances of that model and persists on the device.

Material support includes OBJ diffuse color and `map_Kd`, glTF base color and base-color texture with `TEXCOORD_0`, and the first external FBX texture with polygon UVs. Remote resources are never fetched. Select all companion files locally.

### JSON interchange

Under **Import → Export JSON**, choose the scene or the selected character’s pose. A scene references imported model IDs in the local library. JSON does not embed those model files. PNG export remains available separately.

The JSON reader accepts this app’s scene and pose exports. For Atelier Pose JSON, the supported subset uses a `scene` object or top-level `characters` or `figures` array with compatible fields. Standalone poses use `joints`, `jointRotations`, or `bones`, optionally inside `pose`. Use three XYZ Euler angles in degrees per joint. For example, save the following as `turn.json` and import it into the pose library.

```json
{
  "name": "Turn",
  "pelvisOffsetY": 0,
  "joints": { "NECK": [0, 20, 0], "HEAD": [0, 10, 0] }
}
```

Compatibility with other Atelier Pose schemas has not been verified.
