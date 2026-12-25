# Prepared 3D Model Assets (`models/`)

Place `.glb` (glTF 2.0 binary) or `.fbx` (binary or ASCII) files in this folder (or directly in the project root working directory) before building the app.

During the Gradle build, all `.glb` and `.fbx` files found here are automatically packaged into the app's assets and loaded on startup so they can be used as the **Main Model** (via **Add**, **Replace**, or **Import**) or placed as props.

## Auto-Select Default Main Model
- If you name a prepared file `main.glb` or `main.fbx` (case-insensitive), the app automatically activates it as the initial main model when the studio launches.
- Otherwise, all prepared `.glb` and `.fbx` files appear under **Prepared Models** in the **Replace**, **Add**, and **Import** menus with a one-tap **Set as Main** action.
