# Stretch avatar

Khon Fitness shows nine stretches in 3D. The athlete wears a crew-neck T-shirt and long training pants. Select Stone, Clay or Pine while the athlete moves. Drag to turn the camera, pinch to zoom or move the slider to any point in the cycle. **Mirror** changes sides. **Reset** returns the camera to the starting angle for that side. Turn on **Muscles** to see the highlight. In Elephant Walks, the highlight follows the straighter leg.

Open **Settings → 3D stretches** for all nine. To view one stretch, tap **3D** on its photo before you start or in the editor. Back returns to the same photo. The timer uses the photo instructions.

## Standalone Android preview

Use the following command from the repository root to build **Khon Stretches** for arm64 devices running Android 9 or later. The preview uses a separate application ID ending in `.stretchpreview`. It opens directly to the figure and reads local assets. The Gradle script disables release variants for this invocation.

```sh
./android/gradlew -p android -I "$PWD/tools/stretch-3d/preview.gradle" :app:assembleDebug --max-workers=4
```

The output is `android/app/build/outputs/apk/debug/app-debug.apk`. Copy it before building the regular debug app, which uses the same output path.

## Build and check

Run these commands from `tools/stretch-3d` on macOS. The proof renderer uses the installed Google Chrome. The geometry checks use the system C compiler.

```sh
guard_disk() { df -m / | awk 'NR==2 { print "available MiB", $4; exit($4 < 28611) }'; }
guard_disk && uv venv --python 3.12 work/env
guard_disk && uv pip install --python work/env numpy==2.5.5 scipy==1.18.1 pillow==13.0.0
guard_disk && npm --prefix work install --no-audit --no-fund --ignore-scripts --save-exact three@0.180.0 puppeteer-core@24.25.0 gltf-validator@2.0.0-dev.3.10 esbuild@0.25.11
export OPENBLAS_NUM_THREADS=1 VECLIB_MAXIMUM_THREADS=1 PYTHONDONTWRITEBYTECODE=1
model=../../android/app/src/main/assets/stretch_3d/man.glb
work/env/bin/python build.py
python3 check.py "$model"
node render.mjs validate
work/env/bin/python verify_poses.py "$model"
work/env/bin/python -m unittest -v test_player.py
work/env/bin/python surface_check.py "$model" --subdivisions 8 --report work/surface.json
work/env/bin/python guards.py "$model" --report work/guards.json --diagnostic work/worst-inside.png
```

The pose check samples all 61 keys and the 60 midpoints in each clip. It checks the entry and the release separately. It checks the motion of the joints and measures the surface after skinning and morphing. This catches sliding feet and floating palms even when a fingertip touches the floor.

The surface check reconstructs the positions that the player draws. With eight subdivisions, it measures 481 poses per clip at both ends of a breath. It checks that the seams stay closed, that all floor contacts stay on the mat and that 30 arm and thigh sections retain their shape. It tests nonadjacent body triangles for crossings. It checks the head against the body, including the neck. Each edge along the neck must have a matching edge on the head. The eyes, eyelids, scalp and hair overlap by design. Inspect the rendered views for defects in those layers.

The guard measures the posed GLB. Its rasterizer draws front faces white and back faces magenta. It counts both colors against black at 768 pixels square. Each sampled pose has 16 horizontal views at each of three elevations. For cross-sections, it tracks edges cut by a plane in the rest pose. It compares their projected convex hull areas in the best-fit plane at each frame. Intersections use triangles from separate anatomical regions. Triangles that share a vertex can meet along a seam. The floor check takes the lowest posed vertex.

Use `STRETCH_WORK` to select an empty scratch folder for a clean build. Keep the installed Node packages in `tools/stretch-3d/work`, or set `STRETCH_DEPS` to their parent folder. Supply `build.py --output FOLDER` to build a separate copy.

## Render a preview

Open `work/viewer.html` in a browser with WebGL 2. The file includes the model, textures, shaders and controls. The viewer command also tests the file with network requests blocked.

The renderer uses the Android shaders. The stills go to `work/stills/`. Both video commands need FFmpeg. The reel shows all nine movements in `work/stretches.mp4`. The orbit shows a full turn around each hold without muscle highlights in `work/orbit.mp4`. Both use H.264 at 60 fps. To render a selection, append a comma-separated list of clip names to the stills or video command.

```sh
node render.mjs viewer
node render.mjs stills
node render.mjs reel
node render.mjs orbit
```

For diagnostic views, copy `man.glb`, `glow/`, `kits/`, `light/` and `shade/` to `work/candidates/T3`. Set `STRETCH_OUTPUT` to that folder. The sheet tool checks that the render and candidate hashes match. With `--publish`, it also checks the Android GLB hash and copies the sheets to `work/proof`.

```sh
STRETCH_OUTPUT=work/candidates/T3 node render.mjs T3
work/env/bin/python sheets.py T3 --publish
```

## Model and motion

The build takes the 80-joint skeleton, hands and head from Rocketbox. At each key, `anatomy.py` builds the torso and limbs around the joint positions. `extremities.py` attaches the hands and shapes the socks. `refine.py` joins the fabric panels and settles the supports on the mat. `deformation.py` encodes the differences between the posed surface and the skeleton as sparse morph targets.

`portrait.py` reshapes the head, uses the eyelid weights for blinks and adds tapered strands along the hairline. `finish.py` exports the figure in metres with Y up. The first UV set maps the clothing, skin and hair. The GLB embeds the Stone outfit. The other two textures in `kits/` share the same coordinates and facial features.

Each clip has 61 keys on a normalized timeline of one second. Key 30 marks the deepest stretch or the opposite heel. Keys 31 through 60 follow a separate path back to the starting pose. The last key matches the first. For interpolation at the seam, the players use the keys on both sides of it.

The four durations in `phasesMs` set the length of a cycle. The start and hold times give the athlete time to settle on either side of each turn. Cat–Cow and Elephant Walks move continuously. The exporter gives the hands and feet more time to cover longer distances and change direction. `keyTimes` records the result in ten-thousandths of a cycle. `hullCm` gives the camera points around the body in centimetres.

Android prepares one clip at a time. It applies the joint and surface corrections at each key, then interpolates between those shapes on the GPU. The face and the two eyes each follow their own joint. The renderer reads their triangles in that order. The `eyelids` curve follows the gaze and combines with spontaneous blinks. The `neckJoin` list attaches 24 points to the head. Two points have extra copies at texture seams. The final two morph targets control breathing and blinking. After the paused pose settles, Android draws it at up to 1.5 times the screen resolution on each axis. The player saves the elapsed time and camera when the screen rotates. Filament can display the same GLB if the custom shaders fail.

The second UV set maps the muscle highlight. `glow/` contains one grayscale mask per clip. The GLB also embeds the hip flexor mask. Each file in `shade/` holds 31 mat shadows in an eight-column grid. Both shadow maps sample every other key across the entire cycle. The red channel holds contact and ambient shadows. Green and blue hold the direct shadows for the original and mirrored sides. The renderer blends adjacent shadows as the body moves.

`visibility.py` bakes soft shadows for both sides of the athlete. Each RGB image in `light/` stores ambient occlusion in red and the two directional shadows in green and blue. The shader uses the vertex index and the two nearest light samples to look up the lighting. Keep the vertex order and the images together when exporting.

## Diagnostic lighting

The settings below apply to the Three.js inspection sheets. The Android player and video use the shader files in `android/app/src/main/assets/stretch_3d/studio/`.

Use a black background, sRGB output, ACES filmic mapping and exposure 1. The directional lights are neutral white. Positions below are in metres. Aim all three at `(0, 0.75, 0)`. The strengths use Three.js units.

| Light | Position | Strength |
|---|---|---:|
| Key | (-2.2, 3.85, 2.4) | 1.49 |
| Fill | (2.4, 1.65, 2.1) | 0.67 |
| Low fill | (0, -1.40, 1.25) | 0.72 |
| Rim | (0.95, 2.85, -2.2) | 1.85 |

The key casts a 2048-square variance shadow on the mat. The light uses a 2.90 × 3.10 m shadow window, bias −0.00064, normal bias 0.0018 m, radius 5.5 and 12 blur samples. The hemisphere light has white sky, ground sRGB 189/255 and intensity 0.94. Ground-truth ambient occlusion in screen space uses a 0.19 m radius, thickness 0.075 m, 16 samples and blend 0.30.

The reflection environment has four white rectangular panels facing the origin. Their positions, dimensions and linear radiances are `(-2.4,3.2,2.7) 2.6×3.0 4.1`, `(2.2,1.4,2.5) 0.9×2.6 1.5`, `(1.0,2.7,-2.8) 1.2×3.2 2.5` and `(-0.45,0.72,3.4) 0.38×0.48 6.6`. The environment multiplier is 0.72. The live app can bake these panels into its indirect light.

## Source

| Asset | Pinned source | License | Local files |
|---|---|---|---|
| Sports_Male_01 mesh, rig and color maps | [Microsoft Rocketbox](https://github.com/microsoft/Microsoft-Rocketbox/tree/0943055db6ec570bcef9f2c8b41c9e5467c808f9/Assets/Avatars/Professions/Sports_Male_01) | Copyright (c) 2020 Microsoft, MIT | `rocketbox/Sports_Male_01.fbx`, `rocketbox/body.png`, `rocketbox/head.png`, `rocketbox/LICENSE.md` |

The two PNGs are 1024-pixel copies of `m021_body_color.tga` and `m021_head_color.tga`. The build reads the FBX, samples the hand colors from the body map and packs the face map with each outfit. It needs no network connection after dependency installation.
