"""Export the Peter and Paul reconstruction with selectable architectural parts."""

from pathlib import Path

import bpy


PART_NAMES = {
    "01": "church_body",
    "02": "church_roof",
    "03": "west_gable",
    "04": "east_apse",
    "05": "light_drum",
    "06": "church_dome",
    "07": "south_chapel",
    "08": "west_porch",
    "09": "bell_tower",
    "10": "bells",
}

bpy.ops.object.select_all(action="DESELECT")
original_names = {}
for obj in bpy.context.scene.objects:
    if obj.type != "MESH":
        continue
    original_names[obj] = obj.name
    obj.name = PART_NAMES.get(obj.name.split(" ", 1)[0], obj.name)
    obj.select_set(True)

try:
    if not set(PART_NAMES.values()) <= {obj.name for obj in original_names}:
        raise RuntimeError("The scene is missing an architectural part")
    bpy.ops.export_scene.gltf(
        filepath=str(Path(bpy.data.filepath).with_suffix(".glb")),
        export_format="GLB",
        use_selection=True,
    )
finally:
    for obj, original_name in original_names.items():
        obj.name = original_name
