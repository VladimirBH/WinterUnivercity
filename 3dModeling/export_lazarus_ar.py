"""Export the Lazarus AR model with stable names for selectable parts.

Open Lazarus_1862_AR.blend and run this script in Blender.
"""

from pathlib import Path

import bpy


PART_NAMES = {
    "01": "church_body",
    "02": "church_cornice",
    "03": "round_windows",
    "04": "light_drum",
    "05": "church_roof",
    "06": "west_entrance",
}

scene = bpy.context.scene
parts = {obj.name.split(" ", 1)[0]: obj for obj in scene.objects if obj.type == "MESH"}
if not PART_NAMES.keys() <= parts.keys():
    raise RuntimeError("The Blender file is missing an architectural part")

bpy.ops.object.select_all(action="DESELECT")
original_names = {}
for prefix, name in PART_NAMES.items():
    obj = parts[prefix]
    original_names[obj] = obj.name
    obj.name = name
    obj.select_set(True)

try:
    bpy.ops.export_scene.gltf(
        filepath=str(Path(bpy.data.filepath).with_suffix(".glb")),
        export_format="GLB",
        use_selection=True,
    )
finally:
    for obj, original_name in original_names.items():
        obj.name = original_name
